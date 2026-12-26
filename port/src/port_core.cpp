// SPDX-License-Identifier: GPL-3.0-or-later
// ra2_port core: logging, last-error, the handle table, DOS path mapping and
// the host hooks shared by the Win32 seam files.
#include "ra2port/win32_port.hpp"
#include "ra2port/mod_resources.hpp"
#include "os.hpp"

#include <ctype.h>
#include <dirent.h>
#include "ra2port/backtrace_port.hpp"   // <execinfo.h>, or its Android stand-in
#include <signal.h>
#include <map>
#include <mutex>
#include <thread>
#include <chrono>
#include <atomic>
#include <random>
#include <set>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <string>
#include <strings.h>
#include <sys/stat.h>
#include <vector>

#if defined(__ANDROID__)
// libc++ 18's <cstdlib> names aligned_alloc, which bionic declares only from API 28
// (yr_prelude.h declares it for the headers). C11's contract: size a multiple of alignment.
extern "C" void *aligned_alloc(size_t alignment, size_t size)
{
    void *p = nullptr;
    if (posix_memalign(&p, alignment, size)) return nullptr;
    return p;
}
// bionic's stdlib.h declares atexit, but the NDK stubs do not export it (libc++_shared's
// copy is hidden): the C library's __cxa_atexit is the implementation.
extern "C" int __cxa_atexit(void (*func)(void *), void *arg, void *dso_handle);
extern "C" int atexit(void (*fn)(void))
{
    return __cxa_atexit((void (*)(void *))fn, nullptr, nullptr);
}
#endif

namespace ra2port {

namespace {
std::mutex &table_lock() { static std::mutex m; return m; }
std::vector<HandleObject *> &table() { static std::vector<HandleObject *> t; return t; }
thread_local DWORD last_error = 0;
std::string &data_root() { static std::string d; return d; }
// Write overlay (--write-dir; always set by --run-to): files the game creates or
// writes land here instead of the user's installation, which stays read-only;
// reads look here first so the game sees its own writes.
std::string &write_root() { static std::string d; return d; }
// Mod folder (--mod / RA2_NATIVE_MOD; lane C16, mod support level 1): a read layer ahead of the
// write overlay and the installation. A file or folder the mod has (any case, the same path
// below it as below the installation) is the one the game reads: loose rules.ini, art.ini,
// string tables and shapes, expand##.mix (Init_Bootstrap_Mixfiles lists them through
// FindFirstFileA, which lists the layers merged). The mod folder is never written.
// The mod's file renames ([Renames] in its mod.ini; set by the app): a lookup
// of a name the mod maps goes to the mapped name (Mental Omega's EXPANDMD##.MIX
// is EXPANDMO##.MIX). Writes resolve through the same path (host_path_write),
// so they follow the mod's name too, as the reference does.
modres::RenameTable &mod_renames() { static modres::RenameTable t; return t; }
modres::SourceTable &mod_sources() { static modres::SourceTable t; return t; }
std::string &mod_root() { static std::string d; return d; }
// Map packs (Options > Enhancements > Mod settings; set_pack_dirs): read layers after the mod's and ahead of the write overlay and
// the installation, in the order given. A pack is loose map files (.map, .mpr, .yrm, .mmx, .yro and their
// previews) the game finds by listing its folder (FindFirstFileA merges the layers' listings).
std::vector<std::string> &pack_roots() { static std::vector<std::string> d; return d; }
// name renamed by the mod's [Renames] (set_mod_renames), or as it is.
// The read layers in order: the mod, the map packs, the write overlay, the installation (empty ones skipped).
std::vector<const std::string *> read_roots()
{
    std::vector<const std::string *> roots;
    if (!mod_root().empty()) roots.push_back(&mod_root());
    for (const std::string &p : pack_roots()) if (!p.empty()) roots.push_back(&p);
    if (!write_root().empty()) roots.push_back(&write_root());
    if (!data_root().empty()) roots.push_back(&data_root());
    return roots;
}
const Host *current_host = nullptr;
const uintptr_t HANDLE_BASE = 0x100;
}

void unimplemented(const char *name)
{
    static std::mutex m;
    static std::set<std::string> seen;
    std::lock_guard<std::mutex> g(m);
    if (seen.insert(name).second && getenv("RA2_PORT_QUIET") == nullptr)
        fprintf(stderr, "ra2_port: %s not implemented (returns failure)\n", name);
    progress_count("unported imports", name);
}

void trace(const char *fmt, ...)
{
    if (getenv("RA2_PORT_TRACE") == nullptr) return;
    va_list ap;
    va_start(ap, fmt);
    fprintf(stderr, "ra2_port: ");
    vfprintf(stderr, fmt, ap);
    fputc('\n', stderr);
    va_end(ap);
}

void set_last_error(DWORD code) { last_error = code; }

HANDLE handle_new(HandleObject *object)
{
    std::lock_guard<std::mutex> g(table_lock());
    auto &t = table();
    for (size_t i = 0; i < t.size(); ++i) {
        if (t[i] == nullptr) {
            t[i] = object;
            return (HANDLE)(HANDLE_BASE + i * 4);
        }
    }
    t.push_back(object);
    return (HANDLE)(HANDLE_BASE + (t.size() - 1) * 4);
}

HandleObject *handle_get(HANDLE handle, int kind)
{
    uintptr_t v = (uintptr_t)handle;
    if (v < HANDLE_BASE || (v - HANDLE_BASE) % 4) return nullptr;
    std::lock_guard<std::mutex> g(table_lock());
    size_t i = (v - HANDLE_BASE) / 4;
    auto &t = table();
    if (i >= t.size() || t[i] == nullptr) return nullptr;
    if (kind && t[i]->kind != kind) return nullptr;
    return t[i];
}

HandleObject *handle_acquire(HANDLE handle, int kind)
{
    uintptr_t v = (uintptr_t)handle;
    if (v < HANDLE_BASE || (v - HANDLE_BASE) % 4) return nullptr;
    std::lock_guard<std::mutex> g(table_lock());
    size_t i = (v - HANDLE_BASE) / 4;
    auto &t = table();
    if (i >= t.size() || t[i] == nullptr) return nullptr;
    if (kind && t[i]->kind != kind) return nullptr;
    t[i]->refs.fetch_add(1, std::memory_order_acq_rel);
    return t[i];
}

void handle_release(HandleObject *object)
{
    if (!object) return;
    if (object->refs.fetch_sub(1, std::memory_order_acq_rel) == 1) {
        delete object;
    }
}

bool handle_close(HANDLE handle)
{
    uintptr_t v = (uintptr_t)handle;
    if (v < HANDLE_BASE || (v - HANDLE_BASE) % 4) return false;
    HandleObject *object = nullptr;
    {
        std::lock_guard<std::mutex> g(table_lock());
        size_t i = (v - HANDLE_BASE) / 4;
        auto &t = table();
        if (i >= t.size() || t[i] == nullptr) return false;
        object = t[i];
        t[i] = nullptr;
    }
    handle_release(object);
    return true;
}

std::string overlay_path(const std::string &host);
void set_data_dir(const char *dir) { data_root() = dir ? dir : ""; }
const char *data_dir() { return data_root().empty() ? "." : data_root().c_str(); }

// Diagnostics for the link closure (link_closure.c): when the marker file exists the run
// continues past a trap and lists every one on the path (the effect of
// RA2_NATIVE_TRAP_CONTINUE), instead of stopping at the first. Read once.
extern "C" int ra2port_trap_continue(void)
{
    static int cached = -1;
    if (cached < 0) {
        char path[1024];
        host_path_write("trap-continue", path, sizeof path);
        FILE *f = fopen(path, "rb");
        cached = f ? 1 : 0;
        if (f) fclose(f);
    }
    return cached;
}

// File-system operations on the game's behalf (Scout1209 diagnostics).
namespace {
std::atomic<unsigned long> fs_counts[FS_OP_KINDS];
}
void keep_alive()
{
    static std::atomic<uint64_t> next{0};
    uint64_t now = os::monotonic_ns();
    uint64_t due = next.load(std::memory_order_relaxed);
    if (now < due || !next.compare_exchange_strong(due, now + 50000000u)) return;
    const Host *h = host();
    if (h && h->keep_alive) h->keep_alive();
}

void fs_op(FsOp kind)
{
    keep_alive();
    fs_counts[kind].fetch_add(1, std::memory_order_relaxed);
    // Only the operations that are a round trip on a network volume (metadata
    // and opens); reads and seeks within an open file are served by the
    // client's cache.
    static long latency_us = [] { const char *v = getenv("RA2_NATIVE_FS_LATENCY_US"); return v ? atol(v) : 0L; }();
    if (latency_us > 0 && kind <= FS_OPEN) std::this_thread::sleep_for(std::chrono::microseconds(latency_us));
}
unsigned long fs_op_count(FsOp kind) { return fs_counts[kind].load(std::memory_order_relaxed); }

// Case-insensitive lookups from cached directory listings (Scout1209).
// The game probes thousands of names while it starts and loads a map: each
// lookup tries a loose file in the game folder before the MIX files, and most
// do not exist (about 16,000 opens before a skirmish's first frame). Each probe
// used to stat the name, read the whole folder (some 350 entries), stat the
// write folder's twin and try to open it: four file-system round trips, which
// on a network volume (the user's game folder) made start-up and loading take
// many times longer. A directory's listing, folded to lower case, now answers
// both "is it there" and "how is it spelled". A listing is checked against the
// directory's modification time at most every 2 s, and read again after the
// port resolved a path to write (host_path_write: it creates, deletes or
// renames a file), so the port's own changes are always seen.
namespace {
struct DirListing {
    bool valid = false;
    time_t mtime = 0;
    unsigned generation = 0;
    std::chrono::steady_clock::time_point checked;
    std::map<std::string, std::string> by_folded;   // lower-case name -> real name
};
std::mutex &dir_cache_lock_() { static std::mutex *m = new std::mutex; return *m; }
#define dir_cache_lock (dir_cache_lock_())
std::map<std::string, DirListing> dir_cache;
unsigned dir_generation = 1;
// The folders the port just resolved a path to write in, and when (Scout1281). host_path_write
// runs before the caller creates, deletes or renames the file, and its own lookups list the
// folder again at once, so that listing could miss the file about to be made: RandMap.Sed,
// saved by the random map dialog and read back by Select_Scenario 0x005C7C30 within the 2 s
// recheck, was "missing" ("Unable to read scenario!"). These folders are listed afresh for 2 s.
std::map<std::string, std::chrono::steady_clock::time_point> dir_written;
std::string folded(const std::string &name)
{
    std::string f = name;
    for (auto &c : f) c = (char)tolower((unsigned char)c);
    return f;
}
enum Lookup { FOUND, ABSENT, NO_DIR };
Lookup lookup(const std::string &dir, const std::string &name, std::string *real)
{
    *real = name;
    const std::string where = dir.empty() ? "/" : dir;
    auto now = std::chrono::steady_clock::now();
    std::lock_guard<std::mutex> g(dir_cache_lock);
    DirListing &l = dir_cache[where];
    auto written = dir_written.find(where);
    bool in_write_root = !write_root().empty() &&
                         where.size() >= write_root().size() &&
                         where.compare(0, write_root().size(), write_root()) == 0;
    auto ttl = in_write_root ? std::chrono::seconds(2) : std::chrono::seconds(60);
    bool fresh_write = in_write_root && written != dir_written.end() && now - written->second < std::chrono::seconds(2);
    if (!l.valid || l.generation != dir_generation || fresh_write || now - l.checked >= ttl) {
        struct stat st;
        fs_op(FS_STAT);
        if (stat(where.c_str(), &st) != 0 || !S_ISDIR(st.st_mode)) { l.valid = false; return NO_DIR; }
        if (!l.valid || l.generation != dir_generation || fresh_write || l.mtime != st.st_mtime) {
            l.by_folded.clear();
            fs_op(FS_LIST);
            if (DIR *d = opendir(where.c_str())) {
                // The first spelling readdir returns wins, as the old scan did.
                while (struct dirent *e = readdir(d)) l.by_folded.emplace(folded(e->d_name), e->d_name);
                closedir(d);
            }
            l.mtime = st.st_mtime;
        }
        l.valid = true;
        l.generation = dir_generation;
        l.checked = now;
    }
    auto it = l.by_folded.find(folded(name));
    if (it == l.by_folded.end()) return ABSENT;
    *real = it->second;
    return FOUND;
}
// What the calling thread's last host_path found: 0 the file exists (or was not
// looked up), 2 the last component is missing, 3 a folder on the way is missing
// (Win32's ERROR_FILE_NOT_FOUND and ERROR_PATH_NOT_FOUND).
thread_local int last_lookup = 0;

// A path below root ("/A/B/c.ini"), each component spelled as it already exists
// there in any case, or as given from the first missing one on (Scout1247: the
// write folder on a case-sensitive volume, as iOS's is: the game names a file
// RA2.INI in one place and ra2.ini in another, and a folder "Saved Games" and
// "SAVED GAMES"; each must stay one file and one folder). found: all exist.
std::string resolve_below(const std::string &root, const std::string &rel, bool *found)
{
    std::string result = root;
    bool all = true;
    size_t start = 0;
    while (start <= rel.size()) {
        size_t slash = rel.find('/', start);
        std::string part = rel.substr(start, slash == std::string::npos ? std::string::npos : slash - start);
        if (!part.empty()) {
            std::string real = part;
            if (all && lookup(result, part, &real) != FOUND) all = false;
            result += "/" + real;
        }
        if (slash == std::string::npos) break;
        start = slash + 1;
    }
    if (found) *found = all;
    return result;
}
// A host path's part below the installation, the write folder or the mod folder ("/A/b.ini"),
// or "" when it is below none of them.
std::string layer_relative(const std::string &host)
{
    for (const std::string *root : read_roots()) {
        if (root->empty()) continue;
        if (host.compare(0, root->size(), *root) == 0 && (host.size() == root->size() || host[root->size()] == '/'))
            return host.size() == root->size() ? std::string("/") : host.substr(root->size());
    }
    return std::string();
}
}  // namespace

// The folders that hold a host folder's files for the game, in the order they are read: the mod's
// twin, the write folder's twin, the installation's (those that exist; lane C16). FindFirstFileA
// lists them merged, the first spelling of a name winning.
std::vector<std::string> layer_dirs(const std::string &host_dir)
{
    std::vector<std::string> dirs;
    std::string rel = layer_relative(host_dir);
    if (rel.empty()) {
        dirs.push_back(host_dir);
        return dirs;
    }
    for (const std::string *root : read_roots()) {
        if (root->empty()) continue;
        bool found = false;
        std::string d = rel == "/" ? *root : resolve_below(*root, rel, &found);
        if (rel == "/") found = true;
        struct stat st;
        if (!found || stat(d.c_str(), &st) != 0 || !S_ISDIR(st.st_mode)) continue;
        bool listed = false;
        for (const std::string &e : dirs) listed = listed || e == d;
        if (!listed) dirs.push_back(d);
    }
    if (dirs.empty()) dirs.push_back(host_dir);
    return dirs;
}

void set_mod_dir(const char *dir) { mod_root() = dir ? dir : ""; }
void set_pack_dirs(const std::vector<std::string> &dirs) { pack_roots() = dirs; }
bool mod_renames_empty() { return mod_renames().empty(); }
bool &mod_skip_startup() { static bool skip = false; return skip; }
void set_mod_skip_startup(bool skip)
{
    mod_skip_startup() = skip;
    if (skip) fprintf(stderr, "mod: start-up movies and screen skipped, as its launcher does\n");
}
void set_mod_sources(const std::vector<std::pair<std::string, std::string>> &sources)
{
    mod_sources() = modres::SourceTable{};
    for (const auto &s : sources) {
        std::string why;
        if (!mod_sources().add(s.first, s.second, &why))
            fprintf(stderr, "mod: source %s=%s not used: %s\n", s.first.c_str(), s.second.c_str(), why.c_str());
        else fprintf(stderr, "mod: file %s taken from %s\n", s.first.c_str(), s.second.c_str());
    }
}
// The first use of each rename and archive choice goes to the log (tests check a mod's mod.ini took effect).
void note_once(const char *what, const std::string &name, const std::string &to)
{
    static std::mutex lock;
    static std::set<std::string> noted;
    std::lock_guard<std::mutex> hold(lock);
    if (!noted.insert(std::string(what) + name).second) return;
    fprintf(stderr, "mod: %s %s %s\n", name.c_str(), what, to.c_str());
}
std::string renamed_file(const std::string &name)
{
    std::string to = mod_renames().apply(name);
    if (to != name) note_once("opened as", name, to);
    return to;
}
void set_mod_renames(const std::vector<std::pair<std::string, std::string>> &renames)
{
    mod_renames() = modres::RenameTable{};
    for (const auto &rename : renames) {
        std::string why;
        if (!mod_renames().add(rename.first, rename.second, &why))
            fprintf(stderr, "mod: rename %s=%s not used: %s\n", rename.first.c_str(),
                    rename.second.c_str(), why.c_str());
    }
}
const char *mod_dir() { return mod_root().empty() ? nullptr : mod_root().c_str(); }

// Effective mod strings are held outside engine classes. CSF tables are
// layered first, mod.ini [Strings] last; YR and the optional Ares bridge read
// this registry through the existing string adapters.
modres::StringTable &mod_strings() { static modres::StringTable t; return t; }
static modres::StringTable &mod_csf_strings() { static modres::StringTable t; return t; }
static modres::StringTable &mod_ini_strings() { static modres::StringTable t; return t; }
unsigned int &mod_strings_generation() { static unsigned int generation = 1; return generation; }

static void rebuild_mod_strings()
{
    modres::StringTable merged = mod_csf_strings();
    std::string why;
    if (!merged.apply(mod_ini_strings(), &why))
        fprintf(stderr, "mod: final [Strings] precedence could not be applied: %s\n", why.c_str());
    mod_strings() = std::move(merged);
}

void set_mod_strings(const std::string &ini_text)
{
    ++mod_strings_generation();
    mod_strings() = modres::StringTable{};
    mod_csf_strings() = modres::StringTable{};
    mod_ini_strings() = modres::StringTable{};
    if (ini_text.empty()) return;
    std::string why;
    if (!modres::add_strings_ini(ini_text, mod_ini_strings(), &why))
        fprintf(stderr, "mod: [Strings] not used: %s\n", why.c_str());
    rebuild_mod_strings();
}

void add_mod_string_overrides(const std::string &ini_text)
{
    if (ini_text.empty()) return;
    std::string why;
    if (!modres::add_strings_ini(ini_text, mod_ini_strings(), &why))
        fprintf(stderr, "mod: [Strings] overrides not used: %s\n", why.c_str());
    rebuild_mod_strings();
    ++mod_strings_generation();
}

static bool g_csf_dirty = false;

static bool add_mod_csf_ex(const void *data, size_t size, const char *source, bool rebuild_now)
{
    modres::StringTable incoming;
    std::string why;
    if (!modres::parse_csf(data, size, incoming, &why)) {
        fprintf(stderr, "mod: CSF %s not loaded: %s\n", source ? source : "(unnamed)", why.c_str());
        return false;
    }
    if (!mod_csf_strings().apply(incoming, &why)) {
        fprintf(stderr, "mod: CSF %s not merged: %s\n", source ? source : "(unnamed)", why.c_str());
        return false;
    }
    if (rebuild_now) {
        rebuild_mod_strings();
        ++mod_strings_generation();
        g_csf_dirty = false;
    } else {
        g_csf_dirty = true;
    }
    fprintf(stderr, "mod: CSF %s merged (%zu labels)\n", source ? source : "(unnamed)", incoming.size());
    return true;
}

bool add_mod_csf(const void *data, size_t size, const char *source)
{
    return add_mod_csf_ex(data, size, source, true);
}

extern "C" int ra2port_mod_active()
{
    return mod_dir() ? 1 : 0;
}

extern "C" const char *ra2port_mod_root()
{
    return mod_dir() ? mod_dir() : "";
}

extern "C" int ra2port_add_mod_rename(const char *from, const char *to)
{
    if (!from || !to || !*from || !*to) return 0;
    if (mod_renames().apply(from) != from) return 0;
    std::string why;
    if (!mod_renames().add(from, to, &why)) return 0;
    fprintf(stderr, "mod: auto-rename %s -> %s\n", from, to);
    return 1;
}

extern "C" int ra2port_add_mod_csf(const void *data, unsigned int size, const char *source)
{
    return add_mod_csf_ex(data, static_cast<size_t>(size), source, true) ? 1 : 0;
}

extern "C" int ra2port_add_mod_csf_deferred(const void *data, unsigned int size, const char *source)
{
    return add_mod_csf_ex(data, static_cast<size_t>(size), source, false) ? 1 : 0;
}

extern "C" void ra2port_finish_mod_csf(void)
{
    if (!g_csf_dirty) return;
    rebuild_mod_strings();
    ++mod_strings_generation();
    g_csf_dirty = false;
}

void set_mod_sources(const std::string &ini_text)
{
    mod_sources() = modres::SourceTable{};
    if (ini_text.empty()) return;
    std::string why;
    bool complete = modres::add_sources_ini(ini_text, mod_sources(), &why);
    if (!complete || !why.empty())
        fprintf(stderr, "mod: [Sources] %s: %s\n", complete ? "skipped invalid entries" : "not fully loaded",
                why.empty() ? "table limit reached" : why.c_str());
}

// The YR MIX lookup asks for the preferred archive names in mod.ini order.
// Pointers refer to the active table and remain valid for the current run.
extern "C" bool ra2port_mod_source(const char *file, int index, const char **archive)
{
    if (!file || index < 0 || !archive) return false;
    const std::vector<std::string> entries = mod_sources().archives(file);
    if (static_cast<size_t>(index) >= entries.size()) return false;
    // Keep the returned pointer stable in the table rather than a temporary list.
    static thread_local std::string selected;
    selected = entries[static_cast<size_t>(index)];
    *archive = selected.c_str();
    return true;
}

// The C symbol Ares's CSF glue calls: entry `index` of the mod's [Strings]
// (the label and text pointers live in the table). False past the end.
extern "C" bool ra2port_mod_string(int index, const char **label, const char **text)
{
    if (index < 0 || label == nullptr || text == nullptr) return false;
    const std::vector<modres::StringEntry> &entries = mod_strings().entries();
    if ((size_t)index >= entries.size()) return false;
    *label = entries[(size_t)index].label.c_str();
    *text = entries[(size_t)index].text.c_str();
    return true;
}

extern "C" unsigned int ra2port_mod_string_generation()
{
    return mod_strings_generation();
}

extern "C" int ra2port_mod_string_utf16(char const *label, unsigned short *output, unsigned int capacity)
{
    if (!label) return -1;
    const std::string *text = mod_strings().find(label);
    if (!text) return -1;
    std::u16string decoded;
    if (!modres::utf8_to_utf16(*text, decoded)) return -2;
    if (decoded.size() > 0x7FFFFFFF) return -2;
    if (!output) return (int)decoded.size();
    if (capacity <= decoded.size()) return -3;
    for (size_t i = 0; i < decoded.size(); ++i) output[i] = (unsigned short)decoded[i];
    output[decoded.size()] = 0;
    return (int)decoded.size();
}

int host_path_missing() { return last_lookup; }

char *host_path(const char *game_path, char *out, size_t n)
{
    static const bool trace_io = getenv("RA2_NATIVE_TRACE_IO") != nullptr;
    static unsigned trace_count = 0;
    const bool trace_path = trace_io && __atomic_add_fetch(&trace_count, 1, __ATOMIC_RELAXED) <= 24;
    if (trace_path) {
        fprintf(stderr, "host_path: enter arg=%p output=%p capacity=%zu\n", (const void *)game_path, (void *)out, n);
        fflush(stderr);
    }
    last_lookup = 0;
    std::string p = game_path ? game_path : "";
    if (trace_path) fprintf(stderr, "host_path: copied input=%s size=%zu\n", p.c_str(), p.size());
    for (auto &c : p) if (c == '\\') c = '/';
    // The mod may name its files differently ([Renames], e.g. Mental Omega's
    // EXPANDMD##.MIX as EXPANDMO##.MIX): the read goes to the mapped name.
    if (!mod_renames().empty()) {
        size_t slash = p.find_last_of('/');
        std::string name = slash == std::string::npos ? p : p.substr(slash + 1);
        std::string mapped = mod_renames().apply(name);
        if (mapped != name)
            p = (slash == std::string::npos ? std::string() : p.substr(0, slash + 1)) + mapped;
    }
    // A drive-qualified path ("C:/...") is taken relative to the data root:
    // the game only names its own installation and save folders.
    bool drive = p.size() >= 2 && p[1] == ':';
    if (drive) p = p.substr(2);
    std::string base = data_dir();
    if (!p.empty() && p[0] == '/' && drive) {
        p = p.substr(1);     // "C:\" is the data root, never the host's root folder (Scout1247)
    } else if (!p.empty() && p[0] == '/') {
        // An absolute host path that exists stays as it is.
        struct stat st;
        fs_op(FS_STAT);
        if (stat(p.c_str(), &st) == 0) { snprintf(out, n, "%s", p.c_str()); return out; }
        p = p.substr(1);
    }
    if (!mod_renames().empty()) {
        size_t slash = p.find_last_of('/');
        std::string name = slash == std::string::npos ? p : p.substr(slash + 1);
        std::string to = renamed_file(name);
        if (to != name) p = (slash == std::string::npos ? "" : p.substr(0, slash + 1)) + to;
    }
    std::string result = base;
    size_t start = 0;
    while (start <= p.size()) {
        if (trace_path) {
            fprintf(stderr, "host_path: split input=%s size=%zu start=%zu\n", p.c_str(), p.size(), start);
            fflush(stderr);
        }
        size_t slash = p.find('/', start);
        std::string part = p.substr(start, slash == std::string::npos ? std::string::npos : slash - start);
        if (!part.empty() && part != ".") {
            // Below a missing folder the rest keeps the game's spelling (Scout1247: it was
            // dropped, and a write into a folder the installation lacks lost its file name).
            std::string real = part;
            if (trace_path)
                fprintf(stderr, "host_path: component path=%s parent=%s component=%s\n", p.c_str(), result.c_str(), part.c_str());
            Lookup found = last_lookup == 3 ? NO_DIR : lookup(result, part, &real);
            if (trace_path)
                fprintf(stderr, "host_path: resolved parent=%s component=%s found=%d real=%s\n", result.c_str(), part.c_str(), (int)found, real.c_str());
            if (found != FOUND) last_lookup = (found == NO_DIR || slash != std::string::npos) ? 3 : 2;
            result += "/" + real;
        }
        if (slash == std::string::npos) break;
        start = slash + 1;
    }
    if (!mod_root().empty() || !pack_roots().empty()) {
        // The mod's twin, then a map pack's, when it exists (any case), is the file the game reads
        // (lane C16): ahead of the write folder's and the installation's.
        // Files only: a folder stays the installation's (or the write folder's), and its listing
        // merges the mod's and the packs' (layer_dirs).
        std::string rel = layer_relative(result);
        // A mod's own game.exe / gamemd.exe (some mods ship a patched one) is never the one read: the port
        // reads its data from the installed, supported executable.
        std::string lower_rel = rel;
        for (auto &c : lower_rel) c = (char)tolower((unsigned char)c);
        if (lower_rel == "/game.exe" || lower_rel == "/gamemd.exe") rel.clear();
        if (!rel.empty() && rel != "/") {
            std::vector<const std::string *> layers;
            if (!mod_root().empty()) layers.push_back(&mod_root());
            for (const std::string &p : pack_roots()) if (!p.empty()) layers.push_back(&p);
            for (const std::string *layer : layers) {
                bool found = false;
                std::string twin = resolve_below(*layer, rel, &found);
                struct stat st;
                if (found && stat(twin.c_str(), &st) == 0 && S_ISREG(st.st_mode)) {
                    // A file the game wrote over the mod's (its settings: a mod may ship its own settings INI,
                    // the game saves the player's choices to the write folder) is read back from there
                    // when it is newer than the mod's: else the settings never came back (the side
                    // chosen, the colour). A mod updated since keeps its own.
                    // Only the two per-game player settings files need this
                    // write-through exception. Treating every mod file as a
                    // settings file lets stale write-overlay content shadow
                    // mod rules, art, maps, and archives.
                    bool player_settings = lower_rel == "/ra2.ini" || lower_rel == "/ra2md.ini";
                    if (layer == &mod_root() && player_settings && !write_root().empty()) {
                        std::string w = overlay_path(result);
                        bool wfound = false;
                        if (w.size() > write_root().size()) {
                            std::string wtwin = resolve_below(write_root(), w.substr(write_root().size()), &wfound);
                            struct stat wst;
                            if (wfound && stat(wtwin.c_str(), &wst) == 0 && S_ISREG(wst.st_mode) && wst.st_mtime >= st.st_mtime) {
                                last_lookup = 0;
                                snprintf(out, n, "%s", wtwin.c_str());
                                return out;
                            }
                        }
                    }
                    last_lookup = 0;
                    snprintf(out, n, "%s", twin.c_str());
                    return out;
                }
            }
        }
    }
    if (!write_root().empty()) {
        // The write folder's twin, when it exists (any case), is the file the game sees.
        std::string w = overlay_path(result);
        bool found = false;
        if (w.size() > write_root().size()) {
            std::string twin = resolve_below(write_root(), w.substr(write_root().size()), &found);
            if (found) {
                result = twin;
                last_lookup = 0;
            }
        }
    }
    snprintf(out, n, "%s", result.c_str());
    return out;
}

void set_write_dir(const char *dir) { write_root() = dir ? dir : ""; }
const char *write_dir() { return write_root().empty() ? nullptr : write_root().c_str(); }

// The overlay twin of a host path: paths under the data root keep their
// relative part, others their last component.
std::string overlay_path(const std::string &host)
{
    if (write_root().empty()) return std::string();
    const std::string &base = data_root();
    std::string rel;
    if (!base.empty() && host.compare(0, base.size(), base) == 0 &&
        (host.size() == base.size() || host[base.size()] == '/'))
        rel = host.substr(base.size());
    else if (host.compare(0, write_root().size(), write_root()) == 0)
        return host;
    else if (!mod_root().empty() && host.compare(0, mod_root().size(), mod_root()) == 0 &&
             (host.size() == mod_root().size() || host[mod_root().size()] == '/'))
        rel = host.substr(mod_root().size());     // a write over a mod's file goes to the write folder (lane C16)
    else if ([&] {
                 for (const std::string &p : pack_roots())
                     if (!p.empty() && host.compare(0, p.size(), p) == 0 && (host.size() == p.size() || host[p.size()] == '/')) {
                         rel = host.substr(p.size());     // and over a map pack's
                         return true;
                     }
                 return false;
             }())
        ;
    else
        rel = "/" + host.substr(host.rfind('/') == std::string::npos ? 0 : host.rfind('/') + 1);
    return write_root() + rel;
}

char *host_path_write(const char *game_path, char *out, size_t n)
{
    host_path(game_path, out, n);
    {
        // The caller is about to create or change a file: listings read from here
        // on are read again (match_component).
        std::lock_guard<std::mutex> g(dir_cache_lock);
        ++dir_generation;
    }
    if (write_root().empty()) return out;
    std::string w = overlay_path(out);
    // The components that exist already keep their spelling (any case); then the
    // overlay's missing parent directories are created.
    if (w.size() > write_root().size()) w = resolve_below(write_root(), w.substr(write_root().size()), nullptr);
    {
        size_t slash = w.rfind('/');
        std::lock_guard<std::mutex> g(dir_cache_lock);
        dir_written[slash == std::string::npos || slash == 0 ? std::string("/") : w.substr(0, slash)] = std::chrono::steady_clock::now();
    }
    for (size_t i = write_root().size() + 1; i < w.size(); ++i) {
        if (w[i] == '/') mkdir(w.substr(0, i).c_str(), 0755);
    }
    snprintf(out, n, "%s", w.c_str());
    return out;
}

size_t wlen(const WCHAR *s)
{
    size_t n = 0;
    while (s && s[n]) ++n;
    return n;
}

void set_host(const Host *h) { current_host = h; }
const Host *host() { return current_host; }

// Host pause (win32_port.hpp, Scout1247).
namespace {
std::atomic<bool> pause_wanted{false};
std::atomic<bool> holding{false};
std::mutex &game_clock_lock_() { static std::mutex *m = new std::mutex; return *m; }
#define game_clock_lock (game_clock_lock_())
uint64_t held_since_ns = 0;      // monotonic time the hold began (0: not held)
uint64_t held_total_ns = 0;      // time spent in earlier holds
}
std::atomic<bool> checkpoint_wanted{false};
std::atomic<uint64_t> checkpoint_asked_ns{0};
void request_pause(bool on) { pause_wanted = on; }
namespace {
std::atomic<uint32_t> install_id{0};
std::atomic<bool> install_id_set{false};
}
void set_install_id(uint32_t id)
{
    install_id = id;
    install_id_set = true;
}
void request_checkpoint()
{
    checkpoint_asked_ns = os::monotonic_ns();
    checkpoint_wanted = true;
}
bool pause_requested() { return pause_wanted; }
bool held() { return holding; }
// The frame clock (lane P33; the step server's runs, RA2_NATIVE_FRAME_CLOCK=1): while it runs the game's clock
// advances by one SystemTimerClass tick (16 ms) a loop frame and stands still between frames, so whatever the game
// paces by the clock (speech and its gaps, stream fades, the radar's Bink movies, a trigger's Pause for N seconds,
// the scenario's elapsed timer) lasts the same number of loop frames on any machine at any load. Uncapped, the step
// server's ticks are loop frames; with the wall clock a radar movie's hold began 79 game frames apart in two runs of
// one replay (Allied 11), so every later input landed at another game frame. A frame that takes more than five
// seconds of wall time (a busy wait on the clock inside one frame) lets the clock follow the wall clock from there.
namespace {
bool frame_clock_on = false;
uint64_t frame_clock_value = 0;       // the game's clock while the frame clock runs
uint64_t frame_clock_wall = 0;        // the wall clock at the last frame
bool frame_clock_slipped = false;
std::thread::id frame_clock_thread;   // the game's thread (only its reads let the clock slip)
}
uint64_t game_clock_ns()
{
    std::lock_guard<std::mutex> g(game_clock_lock);
    if (frame_clock_on) {
        uint64_t now = os::monotonic_ns();
        if (now - frame_clock_wall > 5000000000ull && std::this_thread::get_id() == frame_clock_thread) {
            if (!frame_clock_slipped) fprintf(stderr, "port: frame clock: a frame ran over 5 s: the clock follows the wall clock in it\n");
            frame_clock_slipped = true;
            frame_clock_value += now - frame_clock_wall - 5000000000ull;
            frame_clock_wall = now - 5000000000ull;
        }
        return frame_clock_value;
    }
    return (held_since_ns ? held_since_ns : os::monotonic_ns()) - held_total_ns;
}
void frame_clock(int what)
{
    std::lock_guard<std::mutex> g(game_clock_lock);
    uint64_t now = os::monotonic_ns();
    if (what == 1 && !frame_clock_on) {           // start: from the game's clock now
        frame_clock_value = (held_since_ns ? held_since_ns : now) - held_total_ns;
        frame_clock_wall = now;
        frame_clock_thread = std::this_thread::get_id();
        frame_clock_on = true;
        fprintf(stderr, "port: frame clock: the game's clock advances 16 ms a loop frame\n");
    } else if (what == 2 && frame_clock_on) {     // one loop frame
        frame_clock_value += 16000000ull;
        frame_clock_wall = now;
    } else if (what == 3 && frame_clock_on) {     // the step server answered a command: its wait is not a frame's
        frame_clock_wall = now;
    } else if (what == 0 && frame_clock_on) {     // stop: the wall clock goes on from the frame clock's reading
        held_total_ns = (held_since_ns ? held_since_ns : now) - frame_clock_value;
        frame_clock_on = false;
        fprintf(stderr, "port: frame clock: stopped\n");
    }
}
void hold_if_paused()
{
    if (!pause_wanted || holding) return;
    // A checkpoint asked for with the pause is saved first (its Main_Loop pass ends
    // after this read), unless no game takes it within a second (menus, movies).
    if (checkpoint_wanted && os::monotonic_ns() - checkpoint_asked_ns < 1000000000u) return;
    const Host *h = host();
    {
        std::lock_guard<std::mutex> g(game_clock_lock);
        held_since_ns = os::monotonic_ns();
    }
    holding = true;
    if (h && h->held) h->held(true);
    fprintf(stderr, "port: pause: game held (clocks stopped)\n");
    while (pause_wanted) {
        if (h && h->pump_events) h->pump_events();
        std::this_thread::sleep_for(std::chrono::milliseconds(10));
    }
    uint64_t length;
    {
        std::lock_guard<std::mutex> g(game_clock_lock);
        length = os::monotonic_ns() - held_since_ns;
        held_total_ns += length;
        held_since_ns = 0;
    }
    holding = false;
    if (h && h->held) h->held(false);
    fprintf(stderr, "port: pause: game resumed after %llu ms\n", (unsigned long long)(length / 1000000u));
}

}  // namespace ra2port

extern "C" char const *ra2port_mod_rename(char const *filename)
{
    if (!filename || ra2port::mod_renames().empty()) return nullptr;
    static thread_local std::string mapped;
    mapped = ra2port::mod_renames().apply(filename);
    return mapped == filename ? nullptr : mapped.c_str();
}

// The game side's end of a Main_Loop pass takes a checkpoint request (Scout1248).
// The frame clock (game_clock_ns): 1 starts it, 2 counts a loop frame, 3 marks a step-server wait's end, 0 stops it (glue/stepserver_native.inc).
extern "C" void ra2port_frame_clock(int what) { ra2port::frame_clock(what); }
extern "C" int ra2port_take_checkpoint(void) { return ra2port::checkpoint_wanted.exchange(false) ? 1 : 0; }

// Checkpoints saved, and resuming one at start (lane I; win32_port.hpp).
namespace ra2port {
namespace {
std::atomic<uint64_t> checkpoint_saved_at{0};
std::string resume_file;
}
uint64_t last_checkpoint_saved_ns() { return checkpoint_saved_at; }
void request_resume(const char *file) { resume_file = file ? file : ""; }
bool resume_pending() { return !resume_file.empty(); }
// Single Player (0x683) in the main menu 0xE2 (procedure 0x005171D0: choice 1), then
// Load Saved Game (0x689) in the single-player menu 0x100 (procedure 0x00513290:
// choice 9, Select_Game's Load_Dialog case).
int resume_dialog_command(unsigned dialog)
{
    if (resume_file.empty()) return 0;
    return dialog == 0xE2 ? 0x683 : dialog == 0x100 ? 0x689 : 0;
}
}  // namespace ra2port
extern "C" void ra2port_checkpoint_saved(void) { ra2port::checkpoint_saved_at = ra2port::os::monotonic_ns(); }
// The Load dialog's entry (link/behaviour_m15.cpp) takes the resume request once:
// the file to load, or null.
extern "C" const char *ra2port_take_resume(void)
{
    static std::string taken;
    if (ra2port::resume_file.empty()) return nullptr;
    taken = ra2port::resume_file;
    ra2port::resume_file.clear();
    return taken.c_str();
}

extern "C" {
DWORD GetLastError(void) { return ra2port::last_error; }
void SetLastError(DWORD code) { ra2port::last_error = code; }
}

// Start-up progress (diagnostic). native_units.py puts a call at the head of
// every unit that owns original _initterm entries, with the index of its first
// one, so the last index recorded names the unit whose initialisers were
// running when a trap or crash stopped start-up. RA2_NATIVE_INIT_TRACE=1
// prints each mark as it is reached.
namespace {
int initterm_last = -1;
int initterm_units = 0;

// RA2_NATIVE_CRASH_TRACE=1: a fault prints the start-up position and a
// backtrace (diagnostics while the tree is still being closed).
void crash_trace(int sig)
{
    fprintf(stderr, "ra2-native: signal %d after initterm #%d (%d units)\n", sig, initterm_last, initterm_units);
    void *frames[48];
    int n = backtrace(frames, 48);
    backtrace_symbols_fd(frames, n, 2);
    signal(sig, SIG_DFL);
    raise(sig);
}
}

extern "C" int ra2port_initterm_mark(int index)
{
    if (initterm_units == 0 && getenv("RA2_NATIVE_CRASH_TRACE") != nullptr) {
        signal(SIGSEGV, crash_trace);
        signal(SIGBUS, crash_trace);
        signal(SIGABRT, crash_trace);
        signal(SIGILL, crash_trace);
    }
    initterm_last = index;
    ++initterm_units;
    if (getenv("RA2_NATIVE_INIT_TRACE") != nullptr)
        fprintf(stderr, "ra2-native: initterm #%d\n", index);
    return index;
}

extern "C" int ra2port_initterm_last(int *units)
{
    if (units) *units = initterm_units;
    return initterm_last;
}

// The session UniqueID's per-installation part (win32_port.hpp set_install_id; lane C20).
extern "C" uint32_t ra2port_install_id(void)
{
    if (!ra2port::install_id_set) {
        std::random_device random;
        ra2port::set_install_id((uint32_t)random());
    }
    return ra2port::install_id;
}

// The game's file names as the mod renames them (yr/fixups.json, CCFileClass: a file inside a MIX
// is looked up by name, which host_path never sees). Unchanged without renames. The buffer is the
// caller's thread's until its next call: Set_Name copies the name.
extern "C" const char *ra2port_game_file_name(const char *name)
{
    if (!name || ra2port::mod_renames_empty()) return name;
    static thread_local char buffer[512];
    std::string base = name, dir;
    size_t slash = base.find_last_of("/\\");
    if (slash != std::string::npos) { dir = base.substr(0, slash + 1); base = base.substr(slash + 1); }
    std::string to = ra2port::renamed_file(base);
    if (to == base) return name;
    snprintf(buffer, sizeof buffer, "%s%s", dir.c_str(), to.c_str());
    return buffer;
}

// The archive the mod takes a file from (set_mod_sources; its mod.ini [Sources]), or NULL: MixFileClass::Offset
// (yr/fixups.json) looks there first. name: the name the game asks for, any case.
extern "C" const char *ra2port_mod_file_source(const char *name)
{
    if (!name) return nullptr;
    const char *base = name;
    for (const char *p = name; *p; ++p) if (*p == '/' || *p == '\\') base = p + 1;
    const std::vector<std::string> archives = ra2port::mod_sources().archives(base);
    if (archives.empty()) return nullptr;
    static thread_local std::string selected;
    selected = archives.front();
    ra2port::note_once("looked up first in", base, selected);
    return selected.c_str();
}

// Whether the mod's launcher skips the start-up movies and screen (set_mod_skip_startup).
extern "C" bool ra2port_mod_skip_startup(void) { return ra2port::mod_skip_startup(); }

// The running mod's folder for the game's glue (yr/glue/yr_game_mode.cpp), or NULL without a mod.
extern "C" const char *ra2port_mod_dir_c(void) { return ra2port::mod_dir(); }

namespace {
char g_crash_note[192] = "";
}

extern "C" void ra2port_set_crash_note(const char *phase, const char *detail)
{
    if (!phase) phase = "";
    if (!detail || !*detail) {
        snprintf(g_crash_note, sizeof(g_crash_note), "%s", phase);
    } else {
        snprintf(g_crash_note, sizeof(g_crash_note), "%s (%s)", phase, detail);
    }
}

extern "C" const char *ra2port_crash_note(void)
{
    return g_crash_note;
}
