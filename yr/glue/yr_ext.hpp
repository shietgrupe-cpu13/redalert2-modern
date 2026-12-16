// SPDX-License-Identifier: GPL-3.0-or-later
// The extension foundation for mod capabilities ported from Ares and Phobos
// (docs/MOD-PORT-ROADMAP.md, gate M0). Their hook DLLs store per-object data in
// side tables; here the engine's classes are real source, so only two pieces are
// kept: the typed INI vocabulary and the named-type registries.
// Pure C++ (no game headers), so the host tests compile it alone.
#pragma once

#include <cctype>
#include <cstdlib>
#include <memory>
#include <string>
#include <vector>

namespace yr_ext {

// Type names are matched case-insensitively, as the engine's INI keys and
// Phobos's _strcmpi do (declared first: Enumerable's templates use it).
inline bool same_name(std::string const &a, std::string const &b)
{
    if (a.size() != b.size()) return false;
    for (size_t i = 0; i < a.size(); ++i)
        if (tolower((unsigned char)a[i]) != tolower((unsigned char)b[i])) return false;
    return true;
}

// The INI source an extension reads from. The engine adapts CCINIClass to it; a
// host test uses a map. A missing key gives the empty string (the caller's default).
class IniSource {
public:
    virtual ~IniSource() = default;
    virtual std::string read(std::string const &section, std::string const &key) const = 0;
    // The keys of a section, in file order (for the [TypeLists] registries).
    virtual std::vector<std::string> entries(std::string const &section) const = 0;
};

// One typed INI field: the value read, or the C++ default when the key is absent.
// The special value "<none>" (Ares/Phobos convention) resets it to the default.
template <typename T>
struct Valueable {
    T value{};
    T initial{};        // what "<none>" and a bad value fall back to
    bool specified = false;
    explicit Valueable(T const &default_value = T{}) : value(default_value), initial(default_value) {}
    Valueable &read(IniSource const &ini, std::string const &section, std::string const &key);
    T const &get() const { return value; }
    operator T const &() const { return value; }
};

// A field that can be absent: no default of its own, the caller's fallback decides.
template <typename T>
struct Nullable {
    T value{};
    bool present = false;
    Nullable &read(IniSource const &ini, std::string const &section, std::string const &key);
    bool has_value() const { return present; }
    T const &get_or(T const &fallback) const { return present ? value : fallback; }
};

// A list of values ("1,2,3" or "1 2 3"; empty when absent): Ares/Phobos list tags.
template <typename T>
struct ValueableVector {
    std::vector<T> values;
    bool specified = false;
    ValueableVector &read(IniSource const &ini, std::string const &section, std::string const &key);
};

// A number that may be written as a percentage ("50%"): value is then the fraction
// (0.5) with percent set, as Ares/Phobos rate tags use it.
struct Promotable {
    double value = 0;
    bool specified = false, percent = false;
    Promotable &read(IniSource const &ini, std::string const &section, std::string const &key);
};

// A named type list from a main section ([ArmorTypes], [ShieldTypes], ...): each
// entry name=value makes (or finds) the type `name`. `none` is reserved and never
// created. Order is the file's, so indices are stable per run (not across edits).
template <typename T>
class Enumerable {
public:
    T &find_or_create(std::string const &name)
    {
        for (auto &item : items_)
            if (same_name(item->name, name)) return *item;
        items_.push_back(std::make_unique<T>());
        items_.back()->name = name;
        return *items_.back();
    }
    T *find(std::string const &name) const
    {
        for (auto const &item : items_)
            if (same_name(item->name, name)) return item.get();
        return nullptr;
    }
    T &at(size_t index) { return *items_[index]; }
    T const &at(size_t index) const { return *items_[index]; }
    size_t size() const { return items_.size(); }
    void clear() { items_.clear(); }
    // Loads every entry of the section: name = the INI's value string.
    void load(IniSource const &ini, std::string const &section)
    {
        for (std::string const &name : ini.entries(section)) {
            if (name == "none") continue;
            T &item = find_or_create(name);
            on_load(item, ini.read(section, name));
        }
    }
    // A type's own fields from its value string ("name=..."? the section's value).
    void (*on_load)(T &, std::string const &) = nullptr;

private:
    std::vector<std::unique_ptr<T>> items_;
};

// A type named in an INI key, looked up in its Enumerable list ([ArmorTypes]...):
// the index and the type, or -1 and null when the key is absent or unknown.
template <typename T>
struct TypeRef {
    int index = -1;
    T *type = nullptr;
    bool read(Enumerable<T> &registry, IniSource const &ini, std::string const &section, std::string const &key)
    {
        std::string name = ini.read(section, key);
        index = -1;
        type = nullptr;
        if (name.empty() || name == "none" || name == "<none>") return false;
        type = registry.find(name);
        for (size_t i = 0; type && i < registry.size(); ++i)
            if (&registry.at(i) == type) { index = (int)i; break; }
        return type != nullptr;
    }
};

// ---- the readers ------------------------------------------------------------------
// Ares/Phobos spell booleans yes/no (also true/false, on/off, 1/0); anything else is
// the caller's fallback.
inline bool parse_bool(std::string const &text, bool fallback)
{
    if (text == "yes" || text == "true" || text == "on" || text == "1") return true;
    if (text == "no" || text == "false" || text == "off" || text == "0") return false;
    return fallback;
}
// Decimal or 0x hexadecimal; a bad number is the fallback, never zero by accident.
inline int parse_int(std::string const &text, int fallback)
{
    if (text.empty()) return fallback;
    char *end = nullptr;
    long value = strtol(text.c_str(), &end, 0);
    return end && *end == 0 ? (int)value : fallback;
}
inline double parse_double(std::string const &text, double fallback)
{
    if (text.empty()) return fallback;
    char *end = nullptr;
    double value = strtod(text.c_str(), &end);
    return end && *end == 0 ? value : fallback;
}
// A colour as the game writes it: six hex digits (RRGGBB) or eight with alpha
// (AARRGGBB), with or without 0x; -1 / <none> is the fallback.
inline unsigned parse_color(std::string const &text, unsigned fallback)
{
    std::string hex = text;
    if (hex.size() > 2 && hex[0] == '0' && (hex[1] == 'x' || hex[1] == 'X')) hex = hex.substr(2);
    if (hex.size() != 6 && hex.size() != 8) return fallback;
    char *end = nullptr;
    unsigned long value = strtoul(hex.c_str(), &end, 16);
    if (!end || *end != 0) return fallback;
    return hex.size() == 6 ? (unsigned)(0xFF000000u | value) : (unsigned)value;
}

// A "1,2,3" style list of names: commas and/or spaces, empty entries dropped.
inline std::vector<std::string> split_names(std::string const &text)
{
    std::vector<std::string> names;
    for (size_t at = 0; at < text.size();) {
        while (at < text.size() && (text[at] == ',' || text[at] == ' ' || text[at] == '\t')) ++at;
        size_t end = at;
        while (end < text.size() && text[end] != ',' && text[end] != ' ' && text[end] != '\t') ++end;
        if (end > at) names.push_back(text.substr(at, end - at));
        at = end;
    }
    return names;
}

template <>
inline Valueable<bool> &Valueable<bool>::read(IniSource const &ini, std::string const &section, std::string const &key)
{
    std::string text = ini.read(section, key);
    if (text == "<none>") { value = initial; specified = false; }
    else if (!text.empty()) { value = parse_bool(text, initial); specified = true; }
    return *this;
}

template <>
inline Valueable<int> &Valueable<int>::read(IniSource const &ini, std::string const &section, std::string const &key)
{
    std::string text = ini.read(section, key);
    if (text == "<none>") { value = initial; specified = false; }
    else if (!text.empty()) { value = parse_int(text, initial); specified = true; }
    return *this;
}

template <typename T>
Nullable<T> &Nullable<T>::read(IniSource const &ini, std::string const &section, std::string const &key)
{
    std::string text = ini.read(section, key);
    if (text == "<none>" || text.empty()) { present = false; }
    else { value = T{}; present = true; }   // the specializations below set the value
    return *this;
}

template <>
inline Nullable<int> &Nullable<int>::read(IniSource const &ini, std::string const &section, std::string const &key)
{
    std::string text = ini.read(section, key);
    if (text == "<none>" || text.empty()) { present = false; }
    else { value = parse_int(text, 0); present = true; }
    return *this;
}

// "1,2,3" or "1 2 3": separated by commas and/or spaces.
template <>
inline ValueableVector<int> &ValueableVector<int>::read(IniSource const &ini, std::string const &section, std::string const &key)
{
    values.clear();
    specified = false;
    std::string text = ini.read(section, key);
    if (text.empty() || text == "<none>") return *this;
    specified = true;
    for (size_t at = 0; at < text.size();) {
        while (at < text.size() && (text[at] == ',' || text[at] == ' ')) ++at;
        size_t end = at;
        while (end < text.size() && text[end] != ',' && text[end] != ' ') ++end;
        if (end > at) values.push_back(parse_int(text.substr(at, end - at), 0));
        at = end;
    }
    return *this;
}

inline Promotable &Promotable::read(IniSource const &ini, std::string const &section, std::string const &key)
{
    std::string text = ini.read(section, key);
    specified = percent = false;
    value = 0;
    if (text.empty() || text == "<none>") return *this;
    if (text.back() == '%') { percent = true; text.pop_back(); }
    value = parse_double(text, 0);
    if (percent) value /= 100.0;
    specified = true;
    return *this;
}

}  // namespace yr_ext
