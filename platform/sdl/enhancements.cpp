// SPDX-License-Identifier: GPL-3.0-or-later
// Enhancements (native additions, not in the original; the Outpost 2 port's model,
// docs/HANDOFF.md "ENHANCEMENTS MENU MODEL"). Every setting is off by default: with
// the defaults (and with the ORIGINAL preset) the app looks and behaves as before (iOS: Pinch zoom
// starts on, default_value below)
// (tests/enhancements_frames.py proves the frames identical). Settings live in the
// native app's own settings file (main.cpp, key=value lines beside RA2.INI's folder),
// never in RA2.INI; RA2_NATIVE_ENHANCEMENTS="key=value,..." sets them for one run
// (tests; not saved). The page itself is a native dialog reached from the shell
// Options dialog (link/native_enhancements.cpp; port/src/native_dialogs.cpp).
//
// Rows appear only when something backs them: map zoom and interface size come with
// their own work item, not as dead controls.
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <string>
#include <map>
#include <vector>
#if defined(__APPLE__)
#include <TargetConditionals.h>
#endif

void ra2_host_set_picture_scaling(int mode);
void ra2_host_set_vsync(bool on);
void ra2_host_set_menu_fill(int mode);
void ra2_host_set_fullscreen(bool on);
bool ra2_host_is_fullscreen();
bool ra2_host_touch();

// The host's fullscreen shortcut (host.cpp): Alt+Return on Windows, the Command key's on the Mac.
#if defined(_WIN32)
#define RA2_FULLSCREEN_KEYS "Alt+Return"
#else
#define RA2_FULLSCREEN_KEYS "Cmd+Return or Cmd+F"
#endif

namespace {

struct Row {
    const char *key;
    const char *label;
    const char *help;
    std::vector<std::string> values;   // the first is the default (the original look)
    std::vector<std::string> names;    // shown on the page
    bool preset;                       // set by the presets (fullscreen is a choice they leave alone)
};

const std::vector<Row> &rows()
{
    static const std::vector<Row> r = {
        {"fullscreen", "Fullscreen", "Fill the screen (also " RA2_FULLSCREEN_KEYS ").",
         {"off", "on"}, {"Off", "On"}, false},
        {"vsync", "Vertical sync", "Draw in step with the display to avoid tearing.",
         {"off", "on"}, {"Off", "On"}, true},
        {"uisize", "Game interface size", "The sidebar in play, larger than the map. From the next game.",
         {"1", "1.25", "1.5", "2"}, {"1x", "1.25x", "1.5x", "2x"}, true},
        {"mapzoom", "Map zoom", "The map in play shown larger. From the next game. Below 1x: the zoom row.",
         {"1", "1.25", "1.5", "2"}, {"1x", "1.25x", "1.5x", "2x"}, true},
        {"scaling", "Picture scaling", "Sharp keeps pixel edges, Nearest is blocky, Smooth softens.",
         {"sharp", "nearest", "smooth"}, {"Sharp", "Nearest", "Smooth"}, true},
        // Lane C12 (from the C11 prototype; the user's "no black bars"): in the menus the
        // 800x600 panel is centred and the rest of the screen is black on a wider or taller
        // screen; Blurred backdrop fills it with the panel itself, enlarged, blurred and
        // darkened (host.cpp fill_menu_bands). Menus only: play and movies draw as before.
        // Lane Y11b (user decision 2026-11-17): Scale to fit shows the 800x600 menu panel as large as
        // the screen holds, keeping its aspect (host.cpp update_layout), in both games.
        {"menufill", "Menu fill", "Menus on large screens: the bands show the menu blurred, or the menu is scaled to fit.",
         {"off", "backdrop", "fit"}, {"Off", "Blurred backdrop", "Scale to fit"}, true},
        // Lane C16 (user, 2026-11-14): Shift with a click on a build icon in the sidebar queues
        // five of it, Shift with a right click removes five (link/native_queue_five.cpp). Only
        // the clicks' own events repeat: the game's production events, so no simulation change.
        {"queuefive", "Queue five with Shift", "Shift-click a build icon: five of it; Shift-right-click: five fewer.",
         {"off", "on"}, {"Off", "On"}, true},
        // Lane C16 (user, 2026-11-14): Modern: left click selects, right click orders
        // (link/native_modern_controls.cpp). Only local input decisions change: the orders are
        // the original's events. The Enhanced preset leaves it alone (a change of habit, not a look).
        // Mobile and Hybrid are the touchscreen schemes: a tap selects and orders as the
        // original's left click does, with tap-again deployment; Hybrid adds double-tap type
        // selection (Mobile has none) and is the default on Android.
        {"controls", "Control scheme", "Classic is the original mouse. Modern: left selects, right orders. Mobile and Hybrid are for touch.",
         {"classic", "modern", "mobile", "hybrid"}, {"Classic", "Modern", "Mobile", "Hybrid"}, true},
        // The touchscreen controls (Android; the touch layer, platform/sdl/touch.cpp).
        {"tapagain", "Tap again to deploy", "Tap a selected unit again: it deploys or undeploys when the game allows it.",
         {"on", "off"}, {"On", "Off"}, true},
        {"doubletap", "Double-tap type select", "A double tap selects your units of that type (never in Mobile).",
         {"on", "off"}, {"On", "Off"}, true},
        {"twofinger", "Two-finger tap", "Two fingers tapped together: a right click (cancel, deselect) or nothing.",
         {"rightclick", "none"}, {"Right click", "Nothing"}, true},
        {"holdms", "Long-press time", "How long a still finger takes to be a held tap or start a selection box.",
         {"450", "350", "600"}, {"450 ms", "350 ms", "600 ms"}, true},
        {"doubletapms", "Double-tap time", "The longest gap between two taps still taken as a double tap.",
         {"500", "300", "700"}, {"500 ms", "300 ms", "700 ms"}, true},
        {"touchslop", "Gesture sensitivity", "How far a finger moves before it is a swipe or drag; lower is more sensitive.",
         {"10", "6", "16"}, {"Normal", "High", "Low"}, true},
        {"camspeed", "Camera speed", "How far the map moves with the finger.",
         {"100", "50", "150", "200"}, {"100%", "50%", "150%", "200%"}, true},
        // PLAN2/PLAN1 U4: the SKEYS command rail's size beside the map
        // (command_rail::Config::scale, read in host.cpp rail_load).
        {"railscale", "Command rail size", "The shortcuts rail beside the map, smaller or larger.",
         {"100", "85", "70"}, {"100%", "85%", "70%"}, false},
        // PLAN1 U5/U6: the three-finger overlay and the five-second log line are
        // measurements; off by default so a player pays nothing for them (the benchmark
        // runner turns them on with RA2_NATIVE_ENHANCEMENTS=perflog=on).
        {"perflog", "Performance stats", "The three-finger overlay and its log line: FPS, game ticks, stage times.",
         {"off", "on"}, {"Off", "On"}, true},
        {"edgescroll", "Edge scrolling", "The map scrolls by itself when the pointer stays at the picture's edge.",
         {"on", "off"}, {"On", "Off"}, true},
        {"haptics", "Haptics", "A short vibration when a held tap fires or two fingers tap.",
         {"off", "on"}, {"Off", "On"}, true},
        {"resetctl", "Reset controls", "Put every control setting back to its default.",
         {"keep", "reset"}, {"Keep", "Reset"}, false},
        // Lane C16 (user, 2026-11-14): voxel vehicles and their shadows drawn at 2x the picture's
        // resolution (link/native_hd_vehicles.cpp); the game's own drawing is unchanged.
        // Lane C16 (user, 2026-11-14): the map zoom follows the wheel and a trackpad pinch (Mac,
        // Windows) or a two-finger pinch (touch) in play; Map zoom above is the zoom a game starts at.
        {"zoomgestures", "Trackpad and wheel zoom", "The wheel or a trackpad pinch over the map zooms it in play, 0.5x to 3x (Map zoom is where it starts).",
         {"off", "on"}, {"Off", "On"}, true},
        // Lane C17 (user, 2026-11-15): 3x as well, aircraft and voxel building parts with them; at 3x
        // a game whose 3x work runs over the frame budget drops to 2x (the Enhanced preset keeps 2x).
        {"hdvehicles", "HD vehicles", "Vehicles, aircraft and voxel building parts at two or three times the detail. From the next game.",
         {"off", "2", "3"}, {"Off", "2x", "3x"}, true},
    };
    return r;
}

const std::map<std::string, std::string> &preset_values(bool enhanced)
{
    static const std::map<std::string, std::string> original = {{"vsync", "off"}, {"scaling", "sharp"}, {"uisize", "1"}, {"mapzoom", "1"},
                                                                         {"menufill", "off"}, {"queuefive", "off"},
                                                                         {"controls", "classic"}, {"hdvehicles", "off"},
                                                                         {"zoomgestures", "off"}};
    static const std::map<std::string, std::string> better = {{"vsync", "on"}, {"scaling", "smooth"}, {"menufill", "backdrop"},
                                                                       {"queuefive", "on"}, {"hdvehicles", "2"}};
    return enhanced ? better : original;
}

std::map<std::string, std::string> current, pending;
std::string (*store_get)(const char *key) = nullptr;
// Mods (lane C16, level 2): the last row, "Mod", lists None and the mod folders the app found
// (main.cpp: Mods/<name> in the app's folder and the game folder). The mod running is the one the
// game started with; a different one chosen is used from a fresh start (mod_switch: main.cpp saves
// it and starts the app again, or on iOS says it is used at the next start). Not a preset row.
std::vector<std::string> (*mod_list)() = nullptr;
void (*mod_switch)(const char *name) = nullptr;
std::string mod_running;
std::vector<std::string> mod_names;     // the row's values after None (taken when the page opens)
// Level 3 (lane C16): a mod's mod.ini names it on the row and describes it under the page.
bool (*mod_info)(const char *folder, std::string *name, std::string *description) = nullptr;
std::vector<std::string> mod_titles, mod_descriptions;   // beside mod_names
bool mod_restarts = true;               // the app starts again for a new mod (not on iOS: at the next start)
bool mod_row() { return mod_list != nullptr; }
void (*store_set)(const char *key, const char *value) = nullptr;
bool loaded = false;

const Row *find_row(const std::string &key)
{
    for (const Row &r : rows()) if (key == r.key) return &r;
    return nullptr;
}

// A setting's value before the player chooses one: the row's first value (the original look), except
// Pinch zoom on the iPhone/iPad app, which starts on (the user, 2026-11-24, via the owner: the played
// app is used with it on, and zooming the map out below 1x, to 0.5x, needs it: render scale 2,
// ra2/glue/zoom_native.inc). The Original preset still turns it off; the Mac and Windows keep off.
const std::string &default_value(const Row &r)
{
#if defined(TARGET_OS_IOS) && TARGET_OS_IOS
    // Pinch zoom starts on in the iPhone/iPad app (the user, 2026-11-24 via the owner); the
    // Android launcher's default is the same value it always had. The Original preset still
    // turns it off; the Mac and Windows keep off.
    static const std::string on = "on";
    if (std::string(r.key) == "zoomgestures") return on;
#endif
#if defined(__ANDROID__)
    // A new Android install starts with the Mobile touch profile (PLAN1 U1); a stored
    // choice still wins (only rows with no saved value use the default).
    static const std::string mobile = "mobile";
    if (std::string(r.key) == "controls") return mobile;
#endif
    return r.values[0];
}

bool valid(const Row &r, const std::string &v)
{
    for (const std::string &x : r.values) if (x == v) return true;
    return false;
}

void set_value(std::map<std::string, std::string> &s, const std::string &key, const std::string &value)
{
    if (key == "preset") {
        if (value == "original" || value == "enhanced")
            for (auto &kv : preset_values(value == "enhanced")) s[kv.first] = kv.second;
        return;
    }
    const Row *r = find_row(key);
    if (r && valid(*r, value)) s[key] = value;
}

void apply()
{
    const std::string &scaling = current["scaling"];
    ra2_host_set_picture_scaling(scaling == "nearest" ? 1 : scaling == "smooth" ? 2 : 0);
    ra2_host_set_vsync(current["vsync"] == "on");
    ra2_host_set_menu_fill(current["menufill"] == "backdrop" ? 1 : current["menufill"] == "fit" ? 2 : 0);
}

void load()
{
    if (loaded) return;
    loaded = true;
    for (const Row &r : rows()) current[r.key] = default_value(r);
    if (store_get)
        for (const Row &r : rows())
            if (r.preset) set_value(current, r.key, store_get((std::string("enh_") + r.key).c_str()));
    if (const char *env = getenv("RA2_NATIVE_ENHANCEMENTS")) {    // tests: one run, not saved
        std::string s = env;
        size_t at = 0;
        while (at <= s.size()) {
            size_t end = s.find(',', at);
            if (end == std::string::npos) end = s.size();
            std::string item = s.substr(at, end - at);
            size_t eq = item.find('=');
            if (eq != std::string::npos) set_value(current, item.substr(0, eq), item.substr(eq + 1));
            at = end + 1;
        }
        store_set = nullptr;
    }
    fprintf(stderr, "enhancements: vsync %s, scaling %s, interface %sx, map zoom %sx, menu fill %s, queue five %s, controls %s, hd vehicles %s\n",
            current["vsync"].c_str(), current["scaling"].c_str(), current["uisize"].c_str(), current["mapzoom"].c_str(),
            current["menufill"].c_str(), current["queuefive"].c_str(), current["controls"].c_str(), current["hdvehicles"].c_str());
}

bool automatic(const Row &r) { return std::string(r.key) == "fullscreen" && ra2_host_touch(); }

// The rows that name an input name the input of the platform the page runs on (user report,
// 2026-11-16: the page spoke of gestures on the Mac and Windows): a touch screen's taps and
// pinches (iOS; RA2_NATIVE_TOUCH_UI on the Mac), the Mac's trackpad and mouse, Windows' mouse.
// The table above holds the Mac's words.
enum class Input { touch, mac, windows };
Input platform_input()
{
    if (ra2_host_touch()) return Input::touch;
#if defined(_WIN32)
    return Input::windows;
#else
    return Input::mac;
#endif
}
const char *platform_label(const Row &r)
{
    if (std::string(r.key) == "zoomgestures") {
        switch (platform_input()) {
        case Input::touch: return "Pinch zoom";
        case Input::windows: return "Wheel zoom";
        case Input::mac: return "Trackpad and wheel zoom";
        }
    }
    return r.label;
}
const char *platform_help(const Row &r)
{
    std::string key = r.key;
    Input in = platform_input();
    if (key == "zoomgestures")
        // Lane P102 (a player asked for zooming out below 1x, which this row gives): the range said.
        return in == Input::touch ? "Two fingers pinching over the map zoom it in play, 0.5x to 3x (Map zoom is where it starts)."
             : in == Input::windows ? "The mouse wheel over the map zooms it in play, 0.5x to 3x (Map zoom is where it starts)."
             : "The wheel or a trackpad pinch over the map zooms it in play, 0.5x to 3x (Map zoom is where it starts).";
    if (in == Input::touch && key == "controls")
        return "Modern: a tap selects, a two-finger tap or a held tap orders, a swipe scrolls.";
    if (in == Input::touch && key == "queuefive")
        return "With the toolbar's Add on, a tap on a build icon queues five, a held tap removes five.";
    return r.help;
}

std::string value_of(const std::map<std::string, std::string> &s, const Row &r)
{
    if (std::string(r.key) == "fullscreen") {
        auto it = s.find("fullscreen");
        return it == s.end() ? (ra2_host_is_fullscreen() ? "on" : "off") : it->second;
    }
    auto it = s.find(r.key);
    return it == s.end() ? default_value(r) : it->second;
}

std::string preset_of(const std::map<std::string, std::string> &s)
{
    for (int e = 0; e < 2; ++e) {
        bool all = true;
        for (auto &kv : preset_values(e == 1)) {
            auto it = s.find(kv.first);
            if (it == s.end() || it->second != kv.second) all = false;
        }
        if (all) return e ? "Enhanced" : "Original";
    }
    return "Custom";
}

}  // namespace

// Where the app keeps its settings (main.cpp, app mode); without it nothing is saved.
void ra2_enhancements_store(std::string (*get)(const char *), void (*set)(const char *, const char *))
{
    store_get = get;
    store_set = set;
}
// At the host's start (create_window): the saved (or RA2_NATIVE_ENHANCEMENTS) settings.
void ra2_enhancements_start()
{
    load();
    apply();
}

// Mods (lane C16): the folders to list, the mod the game runs ("" for none) and what a different
// choice does (main.cpp).
void ra2_enhancements_mods(std::vector<std::string> (*list)(), const char *running, void (*switch_to)(const char *),
                           bool restarts)
{
    mod_restarts = restarts;
    mod_list = list;
    mod_running = running ? running : "";
    mod_switch = switch_to;
}

void ra2_enhancements_mod_info(bool (*info)(const char *folder, std::string *name, std::string *description))
{
    mod_info = info;
}

// The page (link/native_enhancements.cpp) works on a pending copy: the dropdowns and the
// presets edit it, ACCEPT applies and saves it, CANCEL drops it.
extern "C" {
int ra2_enh_rows(void) { return (int)rows().size() + (mod_row() ? 1 : 0); }
static bool is_mod_row(int i) { return mod_row() && i == (int)rows().size(); }
const char *ra2_enh_label(int i)
{
    if (is_mod_row(i)) return "Mod";
    return i >= 0 && i < (int)rows().size() ? platform_label(rows()[i]) : "";
}
const char *ra2_enh_help(int i)
{
    if (is_mod_row(i)) {
        static std::string text;
        for (size_t k = 0; k < mod_names.size(); ++k)
            if (mod_names[k] == pending["mod"] && !mod_descriptions[k].empty()) return (text = mod_descriptions[k]).c_str();
    }
    if (is_mod_row(i))
        return mod_names.empty() ? (mod_restarts ? "No mods: put a mod's folder in a Mods folder. Restarts the game."
                                                 : "No mods: put a mod's folder in a Mods folder. From the next start.")
                                 : (mod_restarts ? "Game files from a folder in Mods; saves kept per mod. Restarts the game."
                                                 : "Game files from a folder in Mods; saves kept per mod. From the next start.");
    if (i < 0 || i >= ra2_enh_rows())
        return "Native additions, not in the original. Each is off in the Original preset.";
    if (automatic(rows()[i])) return "Fullscreen follows the display here.";
    return platform_help(rows()[i]);
}
int ra2_enh_automatic(int i) { return i >= 0 && i < (int)rows().size() && automatic(rows()[i]); }
const char *ra2_enh_preset(void)
{
    static std::string text;
    return (text = "Preset: " + preset_of(pending)).c_str();
}
void ra2_enh_begin(void)
{
    load();
    pending = current;
    pending["fullscreen"] = ra2_host_is_fullscreen() ? "on" : "off";
    if (mod_row()) {
        mod_names = mod_list();
        // The mod running stays listed even when its folder has gone.
        bool listed = mod_running.empty();
        for (const std::string &n : mod_names) listed = listed || n == mod_running;
        if (!listed) mod_names.insert(mod_names.begin(), mod_running);
        mod_titles.assign(mod_names.size(), std::string());
        mod_descriptions.assign(mod_names.size(), std::string());
        for (size_t k = 0; k < mod_names.size(); ++k) {
            std::string name, description;
            if (mod_info) mod_info(mod_names[k].c_str(), &name, &description);
            mod_titles[k] = name.empty() ? mod_names[k] : name;
            mod_descriptions[k] = description;
        }
        std::string shown = "None";
        for (const std::string &t : mod_titles) shown += ", " + t;
        fprintf(stderr, "enhancements: Mod row: %s\n", shown.c_str());
        pending["mod"] = mod_running;
    }
}
// Each row's dropdown (link/native_enhancements.cpp): its values' names, the one chosen,
// and a choice. An Automatic row has its one name and takes no choice.
int ra2_enh_value_count(int i)
{
    if (is_mod_row(i)) return 1 + (int)mod_names.size();
    if (i < 0 || i >= ra2_enh_rows()) return 0;
    return automatic(rows()[i]) ? 1 : (int)rows()[i].values.size();
}
const char *ra2_enh_value_name(int i, int k)
{
    if (is_mod_row(i)) return k <= 0 ? "None" : k <= (int)mod_titles.size() ? mod_titles[k - 1].c_str() : "";
    if (i < 0 || i >= ra2_enh_rows() || k < 0 || k >= ra2_enh_value_count(i)) return "";
    if (automatic(rows()[i])) return "Automatic";
    return rows()[i].names[k].c_str();
}
int ra2_enh_value_index(int i)
{
    if (is_mod_row(i)) {
        for (size_t k = 0; k < mod_names.size(); ++k) if (mod_names[k] == pending["mod"]) return (int)k + 1;
        return 0;
    }
    if (i < 0 || i >= ra2_enh_rows() || automatic(rows()[i])) return 0;
    const Row &r = rows()[i];
    std::string v = value_of(pending, r);
    for (size_t k = 0; k < r.values.size(); ++k) if (r.values[k] == v) return (int)k;
    return 0;
}
void ra2_enh_set_value(int i, int k)
{
    if (is_mod_row(i)) {
        if (k >= 0 && k <= (int)mod_names.size()) pending["mod"] = k == 0 ? "" : mod_names[k - 1];
        return;
    }
    if (i < 0 || i >= ra2_enh_rows() || automatic(rows()[i])) return;
    const Row &r = rows()[i];
    if (k >= 0 && k < (int)r.values.size()) pending[r.key] = r.values[k];
}
void ra2_enh_set_preset(int enhanced) { set_value(pending, "preset", enhanced ? "enhanced" : "original"); }
void ra2_enh_accept(void)
{
    if (pending["resetctl"] == "reset") {
        for (const Row &r : rows()) {
            if (std::string(r.key) == "resetctl") continue;
            pending[r.key] = default_value(r);
        }
        pending["resetctl"] = "keep";
        fprintf(stderr, "enhancements: the control settings are reset to their defaults\n");
    }
    bool full = pending["fullscreen"] == "on";
    pending.erase("fullscreen");
    std::string mod = pending["mod"];
    pending.erase("mod");
    current = pending;
    apply();
    if (!ra2_host_touch() && full != ra2_host_is_fullscreen()) ra2_host_set_fullscreen(full);
    if (store_set)
        for (const Row &r : rows())
            if (r.preset) store_set((std::string("enh_") + r.key).c_str(), current[r.key].c_str());
    fprintf(stderr, "enhancements: accepted vsync %s, scaling %s, interface %sx, map zoom %sx, menu fill %s, queue five %s, controls %s, fullscreen %s\n",
            current["vsync"].c_str(), current["scaling"].c_str(), current["uisize"].c_str(), current["mapzoom"].c_str(),
            current["menufill"].c_str(), current["queuefive"].c_str(), current["controls"].c_str(), full ? "on" : "off");
    if (mod_row() && mod != mod_running) {
        fprintf(stderr, "enhancements: mod %s chosen (running %s)\n", mod.empty() ? "none" : mod.c_str(),
                mod_running.empty() ? "none" : mod_running.c_str());
        if (mod_switch) mod_switch(mod.c_str());
    }
}
// Queue five with Shift (lane C16): the game's sidebar asks at each production click
// (link/native_queue_five.cpp). Off by default and in the Original preset.
int ra2_enh_queue_five(void)
{
    load();
    return current["queuefive"] == "on";
}
// Controls: Classic / Modern / Mobile / Hybrid (lane C16, and the touchscreen schemes): the
// map's and the radar's mouse clicks ask at each click (link/native_modern_controls.cpp).
// 0 Classic, 1 Modern, 2 Mobile, 3 Hybrid.
int ra2_enh_controls_mode(void)
{
    load();
    if (current["controls"] == "modern") return 1;
    if (current["controls"] == "mobile") return 2;
    if (current["controls"] == "hybrid") return 3;
    return 0;
}
// Modern's click rules: Modern itself and Hybrid (which adds double-tap type selection).
int ra2_enh_modern_controls(void)
{
    int mode = ra2_enh_controls_mode();
    return mode == 1 || mode == 3;
}
int ra2_enh_tap_again(void)
{
    load();
    return current["tapagain"] == "on";
}
int ra2_enh_double_tap(void)
{
    load();
    return current["doubletap"] == "on" && current["controls"] != "mobile";
}
int ra2_enh_two_finger_clicks(void)
{
    load();
    return current["twofinger"] == "rightclick";
}
// The measurement overlay and log line (PLAN1 U5): off unless chosen.
int ra2_enh_perf_log(void)
{
    load();
    return current["perflog"] == "on";
}
int ra2_enh_hold_ms(void)
{
    load();
    return atoi(current["holdms"].c_str());
}
int ra2_enh_double_tap_ms(void)
{
    load();
    return atoi(current["doubletapms"].c_str());
}
int ra2_enh_touch_slop(void)
{
    load();
    return atoi(current["touchslop"].c_str());
}
int ra2_enh_camera_speed(void)
{
    load();
    return atoi(current["camspeed"].c_str());
}
int ra2_enh_edge_scroll(void)
{
    load();
    return current["edgescroll"] == "on";
}
int ra2_enh_haptics(void)
{
    load();
    return current["haptics"] == "on";
}
// HD vehicles (lane C16): 0 off, 2 for 2x; a game takes it when it starts or loads
// (link/native_hd_vehicles.cpp).
// Zoom gestures (lane C16): the host's wheel, trackpad pinch and two-finger pinch zoom the map in play.
int ra2_enh_zoom_gestures(void)
{
    load();
    return current["zoomgestures"] == "on";
}
int ra2_enh_hd_vehicles(void)
{
    load();
    return current["hdvehicles"] == "3" ? 3 : current["hdvehicles"] == "2" ? 2 : 0;
}
}

// ---- Game interface size (v2 part 1, C3): the sidebar larger than the map ------------
// The game draws the sidebar on its own surface (Allocate_Surfaces' callers, the sidebar
// layout 0x006F4C90). Natively that surface may be shorter than the screen (native
// fixups ask ra2_enh_sidebar_height), and the host shows the sidebar column that many
// times larger than the picture's base scale (host.cpp, the split layout), so it fills the
// height again. The map's own scale is the separate Map zoom below (v2 part 2): the two
// are independent, each relative to the picture's base scale.
namespace {
constexpr int kSidebarMinHeight = 360;     // three cameo rows below the radar and tabs (tried at 384: plays)
int sidebar_for = 0, sidebar_rows = 0;     // the last screen height asked about and the answer
}
// Whether the sidebar's bottom buttons (the two cameo scroll buttons, 27 rows tall) lie inside
// a sidebar this many rows tall. SidebarClass::Unknown_0067B910 (0x0067B910) gives the cameo
// strips the rows below y 158 less the bottom piece (18 rows, 26 in the other side's art) and
// 76 more, in whole cameo rows of 50, and puts the scroll buttons 0xEA below that (C7: at
// 1.5x they once sat at y 734 of a 512-row sidebar, and the native layout now takes the
// sidebar's height: link/native_map_zoom.cpp Native_Sidebar_Bottom). Some heights leave the
// buttons up to 9 rows past the bottom (the original's own 960-row screen among them); the
// interface sizes avoid those.
extern "C" int ra2_enh_sidebar_buttons_inside(int rows)
{
    for (int piece : {18, 26}) {
        int strips = (rows - 158 - piece - 76) / 50 * 50;
        if (strips + 0xEA + 27 > rows) return 0;
    }
    return 1;
}
// The render scale (lane C16, zooming out below 1x): with Zoom gestures on, the game's screen in
// play is this many times the window's (link/native_map_zoom.cpp Native_Render_Size, taken when the
// game sets its display mode): the map column and its height less the command bar, so the map can show
// more than the window at the art's own pixels. The sidebar and the command bar are shown this many
// times larger (with the interface size), the menus and dialogs are shown from the screen's centre at
// the window's scale (host.cpp). 1 without it (the original's screen).
namespace {
int render_scale = 1;
constexpr int kCommandBar = 32;    // the command bar's rows below the tactical area (1024x768: 856x736)
}
extern "C" void ra2_enh_set_render_scale(int scale) { render_scale = scale > 1 ? scale : 1; }
extern "C" int ra2_enh_render_scale(void) { return render_scale; }
// The in-play dialogs laid out at the window's size at the screen's top left (lane C16,
// link/native_map_zoom.cpp Native_Dialog_Screen).
int dialog_screen = 0;
extern "C" void ra2_enh_set_dialog_screen(int on) { dialog_screen = on; }
extern "C" int ra2_enh_dialog_screen(void) { return dialog_screen; }
// The in-play dialogs' box (lane P100, user report 2026-12-03 from the Mac: the in-game menu at a widescreen mode had its
// backdrop at the screen's top left and its column at the right edge, black between): the in-play dialogs' art (the
// backdrop, the column, the command bar's pieces) fits 1024x768, 800x600 and 640x480 exactly, so on a screen where they would stand apart the
// game lays them out at the largest of those the screen holds, at its top left (ra2/glue/zoom_native.inc RB_Dialog_Screen,
// yr/glue/yr_map_zoom.cpp Yr_Dialog_Screen), and the host shows that box centred (host.cpp update_layout), as the menus'
// 800x600. 0x0: no box (the dialogs fill the screen, as in the original at its own modes).
int dialog_box_w = 0, dialog_box_h = 0;
extern "C" void ra2_enh_set_dialog_box(int w, int h)
{
    dialog_box_w = w > 0 && h > 0 ? w : 0;
    dialog_box_h = w > 0 && h > 0 ? h : 0;
}
bool ra2_enh_dialog_box(int *w, int *h)
{
    *w = dialog_box_w;
    *h = dialog_box_h;
    return dialog_box_w > 0;
}
// The rows alone, nothing noted (lane P100: the Mac's widescreen asks it for every listed mode at each shell idle step,
// host.cpp widescreen_mode; through ra2_enh_sidebar_height that logged a line per mode per step, some 300,000 lines a
// minute in the menus, and left the noted height at the last listed mode's).
extern "C" int ra2_enh_sidebar_rows_for(int screen_height)
{
    load();
    double ratio = atof(current["uisize"].c_str());
    int h = screen_height;
    if (render_scale > 1) {
        // The sidebar's rows shown render_scale (times the interface size) larger fill the map column's
        // height on the window: the tactical area and the command bar shown render_scale larger.
        ratio = (ratio > 1.0 ? ratio : 1.0) * render_scale;
        h = (int)((screen_height + kCommandBar * (render_scale - 1)) / ratio + 0.5) & ~1;
        if (h < kSidebarMinHeight) h = kSidebarMinHeight;
        while (h < screen_height && !ra2_enh_sidebar_buttons_inside(h)) h += 2;
        if (h > screen_height) h = screen_height;
    } else if (ratio > 1.0) {
        h = (int)(screen_height / ratio + 0.5) & ~1;
        if (h < kSidebarMinHeight) h = kSidebarMinHeight;
        while (h < screen_height && !ra2_enh_sidebar_buttons_inside(h)) h += 2;   // a few rows less enlarged
        if (h > screen_height) h = screen_height;
    }
    return h;
}
extern "C" int ra2_enh_sidebar_height(int screen_height)
{
    int h = ra2_enh_sidebar_rows_for(screen_height);
    if (h != sidebar_rows || screen_height != sidebar_for)
        fprintf(stderr, "enhancements: sidebar %d of %d screen rows (interface %sx)\n", h, screen_height, current["uisize"].c_str());
    sidebar_for = screen_height;
    sidebar_rows = h;
    return h;
}
// The host's question (host.cpp): for a picture this tall, is the sidebar column shorter
// than the screen, and by what ratio is it shown larger? False when it fills the height.
bool ra2_enh_sidebar_split(int picture_height, double *ratio)
{
    if (sidebar_for != picture_height || sidebar_rows <= 0 || sidebar_rows >= picture_height) return false;
    *ratio = (double)(picture_height + kCommandBar * (render_scale - 1)) / sidebar_rows;
    return true;
}

// ---- Map zoom (v2 part 2, C4): the map larger than the interface ------------------------
// The game's screen keeps its size (so every dialog, the menus and the sidebar work as in
// the original); only the tactical view is made smaller: Set_View_Dimensions 0x00498C80
// (native fixup) keeps the view rectangle divided by the zoom (link/native_enhancements.cpp
// Native_Map_View), and the host shows that smaller view over the whole map area, the zoom
// times larger (host.cpp, the zoom layout). The zoom a game uses is taken when it starts
// (Start_Scenario, a load); with 1x nothing changes.
namespace {
int view_rect[4] = {0, 0, 0, 0}, full_rect[4] = {0, 0, 0, 0};   // the view and the tactical rectangle it stands for
double show_rect[4] = {0, 0, 0, 0};    // the part of the view shown (continuous zoom: fractional; lane C16)
int show_generation = 0;               // counts the changes of view and shown part (the host's layout follows)
bool in_play = false;          // a game frame ran since the last scenario start or load, and the game goes on
bool loading = false;          // a scenario started or a game was loaded, and no game frame has run since (lane P100)
}
// The zoom for the game that starts now (the setting; 1 without one).
extern "C" double ra2_enh_map_zoom(void)
{
    load();
    double z = atof(current["mapzoom"].c_str());
    return z >= 1.0 && z <= 4.0 ? z : 1.0;
}
// The game's view rectangle as Set_View_Dimensions keeps it, and the tactical rectangle it
// was asked for (equal at 1x).
extern "C" void ra2_enh_map_view(int x, int y, int w, int h, int full_x, int full_y, int full_w, int full_h)
{
    int v[4] = {x, y, w, h}, f[4] = {full_x, full_y, full_w, full_h};
    if (memcmp(v, view_rect, sizeof v) || memcmp(f, full_rect, sizeof f))
        fprintf(stderr, "enhancements: map view %dx%d at %d,%d for %dx%d (map zoom %.2fx)\n", w, h, x, y, full_w, full_h,
                w > 0 ? (double)full_w / w : 1.0);
    if (memcmp(v, view_rect, sizeof v) || memcmp(f, full_rect, sizeof f)) ++show_generation;
    memcpy(view_rect, v, sizeof v);
    memcpy(full_rect, f, sizeof f);
}
// The part of the view the host shows (link/native_map_zoom.cpp; lane C16): game pixels, a fraction
// of a pixel in and the tactical rectangle divided by the zoom.
extern "C" void ra2_enh_map_show(double x, double y, double w, double h)
{
    double s[4] = {x, y, w, h};
    if (memcmp(s, show_rect, sizeof s)) ++show_generation;
    memcpy(show_rect, s, sizeof s);
}
int ra2_enh_map_generation() { return show_generation; }
// The host's question with the shown part (lane C16): is the map shown zoomed, and which part of
// the view (game pixels, fractional) stands for the tactical rectangle (full)?
bool ra2_enh_map_shown(int picture_width, int picture_height, double show[4], int full[4])
{
    if (!in_play || show_rect[2] <= 0 || show_rect[3] <= 0) return false;
    if (show_rect[2] >= full_rect[2] && show_rect[3] >= full_rect[3]) return false;
    if (full_rect[0] < 0 || full_rect[1] < 0 || full_rect[0] + full_rect[2] > picture_width || full_rect[1] + full_rect[3] > picture_height)
        return false;
    memcpy(show, show_rect, sizeof show_rect);
    memcpy(full, full_rect, sizeof full_rect);
    return true;
}
// The tactical rectangle (game pixels) of the game in play, zoomed or not: false before a game.
bool ra2_enh_tactical_rect(int full[4])
{
    if (!in_play || full_rect[2] <= 0) return false;
    memcpy(full, full_rect, sizeof full_rect);
    return true;
}
// In play (a game frame ran) or not (a scenario starting or loading: its loading screen
// and movies are shown whole).
extern "C" void ra2_enh_in_play(int on)
{
    in_play = on != 0;
    if (in_play) loading = false;
}
// A scenario starts or a game is loaded (lane P100, user report 2026-12-03: the loading screen ignored Menu fill's Scale
// to fit): its loading screen (LoadProgressManager, an 800x600 picture centred on the screen as the menus' panel) is
// shown as the menus are until the game's first frame (host.cpp menu_like).
extern "C" void ra2_enh_loading(void) { loading = true; }
bool ra2_enh_loading_shown() { return loading && !in_play; }
// The host's question (the touch controls, lane C10; the split layout, C11): has a game frame
// run since the last scenario start or load, and is the game still on? Cleared when Main_Loop
// reports the game over (the score screen, the next mission's movies and the menus).
bool ra2_enh_game_in_play() { return in_play; }
// The host's question: is the map shown zoomed now, for a picture this size? view and full
// get the two rectangles (game pixels).
bool ra2_enh_map_zoomed(int picture_width, int picture_height, int view[4], int full[4])
{
    if (!in_play || view_rect[2] <= 0 || view_rect[3] <= 0) return false;
    if (view_rect[2] >= full_rect[2] && view_rect[3] >= full_rect[3]) return false;
    if (full_rect[0] < 0 || full_rect[1] < 0 || full_rect[0] + full_rect[2] > picture_width || full_rect[1] + full_rect[3] > picture_height)
        return false;
    memcpy(view, view_rect, sizeof view_rect);
    memcpy(full, full_rect, sizeof full_rect);
    return true;
}
