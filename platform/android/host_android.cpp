// SPDX-License-Identifier: GPL-3.0-or-later
// Android implementation of the host's operating-system services
// (host_os.hpp). The Android counterpart of host_apple.mm: the only host file
// with Android-only calls. Like the iOS side of host_apple.mm, Android is an
// app that cannot read an arbitrary folder from one start to the next, so the
// game files are imported into app storage (app_mode.hpp import_game_files);
// the system folder picker is bridged to the Java activity by the process-wide
// android_import_bridge.cpp.
//
// Storage layout (each folder created by the caller):
//   settings_dir:   <internal files>/RA2Native      (the settings file)
//   game_write_dir: <internal files>/RA2Native/Game  (RA2.INI and saved games)
//   log_dir:        <internal files>/RA2Native/Logs
//   the imported game files live in app_mode.hpp game_data_dir():
//   <settings_dir>/GameData.
#include "../sdl/host_os.hpp"

#include <jni.h>
#include <SDL3/SDL.h>
#include <SDL3/SDL_system.h>

#include <errno.h>
#include <limits.h>
#include <signal.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/ucontext.h>
#include <unistd.h>

namespace hostos {

bool android_pick_import_folder(const std::string &staging, void (*done)(void *, const char *), void *user);

bool fault_pc(void *context, uintptr_t *pc)
{
    if (!context) return false;
#if defined(__aarch64__)
    *pc = (uintptr_t)((ucontext_t *)context)->uc_mcontext.pc;
    return true;
#elif defined(__x86_64__)
    *pc = (uintptr_t)((ucontext_t *)context)->uc_mcontext.gregs[REG_RIP];
    return true;
#else
    return false;
#endif
}

// The arm64 sigcontext is the kernel's (asm/sigcontext.h): fault_address, x0..x30, sp,
// pc, pstate - the same struct bionic's ucontext_t embeds, so the field offsets are the
// compiler's, not hand-computed ones.
bool fault_info(void *context, FaultInfo *out)
{
    if (!context || !out) return false;
#if defined(__aarch64__)
    const struct sigcontext &sc = ((ucontext_t *)context)->uc_mcontext;
    out->fault_address = (uintptr_t)sc.fault_address;
    out->pc = (uintptr_t)sc.pc;
    out->sp = (uintptr_t)sc.sp;
    out->pstate = (uint64_t)sc.pstate;
    for (int i = 0; i < 31; ++i) out->regs[i] = (uint64_t)sc.regs[i];
    out->lr = (uintptr_t)sc.regs[30];
    out->fp = (uintptr_t)sc.regs[29];
    out->registers = true;
    out->general = true;
    return true;
#elif defined(__x86_64__)
    const mcontext_t &mc = ((ucontext_t *)context)->uc_mcontext;
    out->pc = (uintptr_t)mc.gregs[REG_RIP];
    out->sp = (uintptr_t)mc.gregs[REG_RSP];
    out->fp = (uintptr_t)mc.gregs[REG_RBP];
    out->registers = true;
    return true;
#else
    (void)out;
    return false;
#endif
}

// Android app-private storage: no permission is needed and it survives an
// update (uninstalling removes it). SDL reports the paths once the app is
// initialized; a missing path falls back to the process's working directory so
// a headless test run still has somewhere to write.
static std::string internal_dir()
{
    const char *p = SDL_GetAndroidInternalStoragePath();
    return p && *p ? p : ".";
}

// mkdir -p (the port's folders: the settings, saves, mods and logs).
static bool make_dirs(const std::string &path)
{
    for (size_t i = 1; i <= path.size(); ++i) {
        if (i != path.size() && path[i] != '/') continue;
        std::string part = path.substr(0, i);
        if (mkdir(part.c_str(), 0755) != 0 && errno != EEXIST) return false;
    }
    return true;
}

static bool copy_small(const std::string &from, const std::string &to)
{
    FILE *in = fopen(from.c_str(), "rb");
    if (!in) return false;
    FILE *out = fopen(to.c_str(), "wb");
    bool ok = out != nullptr;
    char buf[4096];
    size_t n;
    while (ok && (n = fread(buf, 1, sizeof buf, in)) > 0) ok = fwrite(buf, 1, n, out) == n;
    fclose(in);
    if (out) fclose(out);
    return ok;
}

// The user's data folder: Documents/Ra2Native on the shared storage when the app
// may write it (All-files access), so settings, mods, configs and saves are the
// user's own visible files; otherwise the app-private folder (the same layout).
// SDL reports the external root once initialized.
static std::string user_root()
{
    static std::string root;
    if (!root.empty()) return root;
    std::string internal = internal_dir() + "/RA2Native";
    const char *external = SDL_GetAndroidExternalStoragePath();
    std::string shared;
    if (external && *external) {
        std::string base = external;
        size_t at = base.find("/Android/");
        if (at != std::string::npos) shared = base.substr(0, at) + "/Documents/Ra2Native";
    }
    if (!shared.empty() && make_dirs(shared) && access(shared.c_str(), W_OK | X_OK) == 0) {
        // Carry the small files of an earlier install over (the imported game files
        // are large and stay where they are; this is the settings and the folder
        // read in place).
        make_dirs(internal);
        for (const char *name : {"settings", "in_place"}) {
            std::string from = internal + "/" + name, to = shared + "/" + name;
            if (access(to.c_str(), F_OK) != 0 && access(from.c_str(), F_OK) == 0) copy_small(from, to);
        }
        root = shared;
    } else {
        root = internal;
    }
    return root;
}

void exclude_from_backup(const char *path)
{
    // Android has no per-file backup exclusion call here; the app's
    // android:allowBackup setting covers it.
    (void)path;
}

std::string executable_path()
{
    char buf[PATH_MAX];
    ssize_t n = readlink("/proc/self/exe", buf, sizeof buf - 1);
    if (n <= 0) return "";
    buf[n] = 0;
    return buf;
}

// Always started from the launcher (or adb am start), never from a terminal.
bool launched_as_app() { return true; }

std::string settings_dir() { return user_root(); }
std::string game_write_dir() { return user_root() + "/Game"; }
std::string log_dir() { return user_root() + "/Logs"; }

// Android cannot exec another copy of the app as a crash dialog (the app is a
// single activity); the report is shown at the next start, as on iOS.
bool start_crash_report(const char *, const char *) { return false; }
bool crash_report_at_next_start() { return true; }
bool relaunch(const char *, const std::vector<std::string> &) { return false; }
void wait_for_process(long) {}
bool relaunch_supported() { return false; }
void reveal_file(const char *) {}

// No system event queue to post into (tests drive SDL events directly).
bool post_system_click(void *, double, double) { return false; }
bool post_system_keys(void *, const char *) { return false; }

// The game files are imported into the app (as on iOS): the system folder picker
// (RA2Activity.java, ACTION_OPEN_DOCUMENT_TREE) copies the chosen tree into a
// staging folder, and app_mode.hpp's import_game_files reads it and copies the
// game's data files into GameData.
bool imports_game_files() { return true; }
// The message box before the picker shows no buttons on a phone (SDL's Android
// dialog): the picker is the first screen.
bool import_picks_directly() { return true; }

bool pick_import_folder(void *, void (*done)(void *, const char *), void *user)
{
    std::string staging = settings_dir() + "/ImportSource";
    return android_pick_import_folder(staging, done, user);
}

namespace {
// RA2Activity.vibrate(int): the device's short haptic feedback.
void vibrate_java(int milliseconds)
{
    JNIEnv *env = (JNIEnv *)SDL_GetAndroidJNIEnv();
    jobject activity = (jobject)SDL_GetAndroidActivity();
    if (!env || !activity) return;
    jclass cls = env->GetObjectClass(activity);
    if (!cls) return;
    jmethodID method = env->GetStaticMethodID(cls, "vibrate", "(I)V");
    if (method) env->CallStaticVoidMethod(cls, method, (jint)milliseconds);
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(cls);
}
}  // namespace

void vibrate(int milliseconds)
{
    if (milliseconds > 0) vibrate_java(milliseconds);
}

// The whole window is usable for now; display cutouts and the navigation bar
// are handled by the SDL window and the immersive fullscreen mode.
bool usable_rect(void *, Rect *) { return false; }

void watch_audio_interruptions(void (*)(bool)) {}

// One line for the log: the device's total and available memory.
std::string device_report()
{
    FILE *f = fopen("/proc/meminfo", "r");
    if (!f) return "";
    char line[256];
    std::string total, avail;
    while (fgets(line, sizeof line, f)) {
        if (!strncmp(line, "MemTotal:", 9)) total = line;
        else if (!strncmp(line, "MemAvailable:", 13)) avail = line;
    }
    fclose(f);
    for (std::string *s : {&total, &avail}) {
        while (!s->empty() && (s->back() == '\n' || s->back() == ' ')) s->pop_back();
    }
    if (total.empty()) return "";
    return "memory " + total + ", " + avail;
}

// The touch controls are drawn by the SDL host itself (platform/sdl/touch.cpp);
// there is no system toolbar here.
bool toolbar_create(void *, ToolbarItem const *, int, void (*)(int)) { return false; }
void toolbar_set(int, bool, const char *) {}
void toolbar_place(Rect) {}
bool toolbar_hit(double, double) { return false; }
void toolbar_show(bool) {}
void skip_button_create(void *, void (*)()) {}
void skip_button_show(bool) {}
void keys_button_create(void *, void (*)()) {}
void keys_button_show(bool) {}
void keys_button_set(bool) {}
void keys_button_place(Rect) {}

// The activity is in the foreground while the game runs; SDL reports the
// lifecycle events the host handles.
bool app_active() { return true; }

// Android's lifecycle pause is handled through SDL's events; no background
// task request is made here (the game does not keep simulating while paused).
bool background_task_begin(const char *) { return false; }
void background_task_end() {}
bool background_task_expired() { return false; }
double background_time_remaining() { return -1; }

}  // namespace hostos
