// SPDX-License-Identifier: GPL-3.0-or-later
// The SDL3 side of the Win32 seam (ra2port::Host): the game's main window, the
// event pump that turns SDL input into the Win32 messages the recovered window
// procedure expects, and presentation of the DirectDraw primary surface.
#include <SDL3/SDL.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdarg.h>
#include <string.h>
#include <strings.h>
#include <unistd.h>
#if defined(__ARM_NEON)
#include <arm_neon.h>
#endif
#include <string>
#include <vector>

#if defined(RA2_NATIVE_PGO_GENERATE)
extern "C" int __llvm_profile_set_filename(const char *filename);
extern "C" int __llvm_profile_write_file(void);
#endif
#include <atomic>
#include <filesystem>
#include <system_error>

#include "ra2port/win32_port.hpp"
#include "ra2port/mod_menu_theme.hpp"
#include "host_os.hpp"
#include "touch.hpp"
#include "command_rail.hpp"
#include "perf_stats.hpp"
#include "ra2port/phase_timer.hpp"
#include <algorithm>

namespace ra2port { void set_key_state(int vk, bool down); }
void ra2_enhancements_start();   // platform/sdl/enhancements.cpp
bool ra2_enh_sidebar_split(int picture_height, double *ratio);   // platform/sdl/enhancements.cpp
bool ra2_enh_map_shown(int picture_width, int picture_height, double show[4], int full[4]);   // platform/sdl/enhancements.cpp
int ra2_enh_map_generation();
bool ra2_enh_tactical_rect(int full[4]);
extern "C" int ra2_enh_zoom_gestures(void);
bool ra2_enh_game_in_play();   // platform/sdl/enhancements.cpp: a game frame ran since the scenario started
bool ra2_enh_loading_shown();  // platform/sdl/enhancements.cpp: a scenario's loading screen, before its first frame (P100)
bool ra2_enh_dialog_box(int *w, int *h);   // platform/sdl/enhancements.cpp: the in-play dialogs' box (P100)
// A scripted point "@ID..." as game pixels (port/src/run_progress.cpp asks the
// skirmish harness); 0 when it has no answer.
extern "C" int ra2port_resolve_point(const char *spec, int *x, int *y);

// Trackpad scrolling over the tactical view pans the map (README "Mac app"):
// the game side answers through this hook, called at the start of a Main_Loop
// frame with the pixels the fingers moved since the last frame (dx right,
// dy down: the view moves that way) and the cursor's game pixel. The weak
// default answers 0 (not handled): the host then posts the vertical part as
// WM_MOUSEWHEEL (the sidebar scroll), as a mouse wheel does. A strong
// definition in the game tree (native/link) replaces it.
extern "C" __attribute__((weak)) int ra2_native_scroll_map(int, int, int, int) { return 0; }
// Quitting (Cmd+Q, the app menu's Quit, the window's close button) saves the
// game's settings (RA2.INI) as the main menu's Exit Game does, through this
// hook (weak default: nothing to save; native/link may define it).
extern "C" __attribute__((weak)) void ra2_native_save_settings(void) {}
// A network game runs (LAN lobby or game; native/link may define it): the host pause
// on focus loss would stall the other players, so the game goes on in the background
// there, as the original does on Windows. Weak default: no network game.
extern "C" __attribute__((weak)) int ra2_native_network_game(void) { return 0; }
// Leave the network game in play (link/harness_skirmish.cpp: Queue_Exit's EXIT event; lane C22),
// for an iOS background whose time runs out. Weak default: nothing to leave (0).
extern "C" __attribute__((weak)) int ra2_native_leave_network_game(void) { return 0; }
// The touch app hides the game's own cursor, each mouse the game makes once (Scout1249;
// link/native_touch_cursor.cpp). Weak defaults: nothing to hide/show.
extern "C" __attribute__((weak)) int ra2_native_hide_game_cursor(void) { return 1; }
extern "C" __attribute__((weak)) int ra2_native_show_game_cursor(void) { return 1; }
extern "C" __attribute__((weak)) int ra2_enh_controls_mode(void) { return 2; }
extern "C" int ra2port_last_frame(void);
extern "C" int ra2port_text_input_wanted(void);   // port/src/user32.cpp: an edit control has the focus
extern "C" int ra2port_focus_at(int x, int y);   // port/src/user32.cpp: the pixel is on the focused control
// The game's own text fields (lane C14; link/native_text_entry.cpp): a Westwood NewEdit control
// (the player-name fields) has the focus; the message list's edit line (chat, beacon text) is
// open. Weak defaults: never.
extern "C" __attribute__((weak)) int ra2_native_new_edit_focused(void) { return 0; }
extern "C" __attribute__((weak)) int ra2_native_message_edit_open(void) { return 0; }
// Text can be typed into a control with the focus: a Win32 edit control or a NewEdit.
bool text_field_focused() { return ra2port_text_input_wanted() || ra2_native_new_edit_focused(); }
extern "C" int ra2port_menu_shown(void);          // port/src/user32.cpp: a menu dialog is shown (no sidebar)
extern "C" void ra2port_coverage_dump(void);      // port/src/run_progress.cpp (lane C21)
extern "C" uintptr_t ra2port_top_dialog(void);    // port/src/user32.cpp: the topmost shown dialog (0: none)
extern "C" int ra2port_top_dialog_rect(int r[4]);   // its rectangle in game pixels (0: none; lane C16)
extern "C" int ra2port_top_dialog_controls(int (*r)[4], int max);   // its visible controls' rectangles (lane C16)
extern "C" int ra2port_menu_is_sidebar_only(void);
extern "C" int ra2port_menu_sidebar_buttons(int *ids, int (*rects)[4], int *states, int max_out, int *is_main_menu);
extern "C" __attribute__((weak)) bool ra2port_presents_held(void);   // port/src/user32.cpp

namespace {
SDL_Window *window = nullptr;
// The activation state the game was last told (USER32 activates it when its first window shows).
bool game_active = true;
// The window's focus as SDL last reported it, and when (the game hears of a change once it has
// held for kFocusSettleMs; see pump_events).
bool window_focused = true;
Uint64 window_focus_ms = 0;
constexpr Uint64 kFocusSettleMs = 150;
SDL_Renderer *renderer = nullptr;
SDL_Texture *texture = nullptr;
int tex_w = 0, tex_h = 0;
// The picture and overlay textures dropped so the next present makes them again (SDL's render
// device reset, below). Defined after hd_texture.
void drop_picture_textures();
// The picture texture's format: RGB565, the game's, where the renderer takes it; else a 32-bit format
// the picture is widened into here (texture_wide). SDL's renderers on this port's systems (Metal,
// OpenGL ES, Direct3D 11) have no RGB565 textures: SDL made a 32-bit one and widened every picture
// itself, a table look-up per pixel; this loop does the same widening (each channel's bits repeated
// into its low bits, as SDL's tables do), which the compiler vectorises.
bool texture_wide = false;
SDL_PixelFormat picture_texture_format()
{
    const SDL_PixelFormat *formats = (const SDL_PixelFormat *)SDL_GetPointerProperty(SDL_GetRendererProperties(renderer),
                                                                                     SDL_PROP_RENDERER_TEXTURE_FORMATS_POINTER, nullptr);
    bool argb = false, xrgb = false;
    for (const SDL_PixelFormat *f = formats; f && *f != SDL_PIXELFORMAT_UNKNOWN; ++f) {
        if (*f == SDL_PIXELFORMAT_RGB565) return SDL_PIXELFORMAT_RGB565;
        if (*f == SDL_PIXELFORMAT_XRGB8888) xrgb = true;
        if (*f == SDL_PIXELFORMAT_ARGB8888) argb = true;
    }
    return xrgb ? SDL_PIXELFORMAT_XRGB8888 : argb ? SDL_PIXELFORMAT_ARGB8888 : SDL_PIXELFORMAT_RGB565;
}
void widen_565(const uint16_t *src, uint32_t *dst, int n)
{
    int i = 0;
#if defined(__ARM_NEON)
    const uint8x8_t a8 = vdup_n_u8(0xFF);
    const uint16x8_t mask6 = vdupq_n_u16(63);
    const uint16x8_t mask5 = vdupq_n_u16(31);
    for (; i + 8 <= n; i += 8) {
        uint16x8_t px = vld1q_u16(src + i);
        uint16x8_t r5 = vshrq_n_u16(px, 11);
        uint16x8_t g6 = vandq_u16(vshrq_n_u16(px, 5), mask6);
        uint16x8_t b5 = vandq_u16(px, mask5);
        uint8x8_t r8 = vmovn_u16(vorrq_u16(vshlq_n_u16(r5, 3), vshrq_n_u16(r5, 2)));
        uint8x8_t g8 = vmovn_u16(vorrq_u16(vshlq_n_u16(g6, 2), vshrq_n_u16(g6, 4)));
        uint8x8_t b8 = vmovn_u16(vorrq_u16(vshlq_n_u16(b5, 3), vshrq_n_u16(b5, 2)));
        uint8x8x4_t bgra;
        bgra.val[0] = b8;
        bgra.val[1] = g8;
        bgra.val[2] = r8;
        bgra.val[3] = a8;
        vst4_u8(reinterpret_cast<uint8_t *>(dst + i), bgra);
    }
#endif
    for (; i < n; ++i) {
        uint32_t c = src[i], r = c >> 11, g = (c >> 5) & 63, b = c & 31;
        dst[i] = 0xFF000000u | (r << 3 | r >> 2) << 16 | (g << 2 | g >> 4) << 8 | (b << 3 | b >> 2);
    }
}
// Only the part of the picture that changed goes up: the rows that differ from the picture last
// uploaded (kept in last_picture), from the first column that differs to the last. In play most of
// the picture stays as it was from one frame to the next (a unit moving, the radar, the cursor), and
// often none of it, so most of the copy (and on OpenGL ES the driver's copy) goes. The whole picture
// goes up when the texture is new or the renderer may have lost it (picture_upload_all).
std::vector<uint16_t> last_picture;
bool picture_upload_all = true;
bool hd_upload_all = true;       // the HD overlay's texture is new or may have lost its pixels
bool upload_picture(const void *pixels, int width, int height, int pitch)
{
    if (picture_upload_all || last_picture.size() != (size_t)width * height) {
        last_picture.resize((size_t)width * height);
        for (int y = 0; y < height; ++y)
            memcpy(&last_picture[(size_t)y * width], (const unsigned char *)pixels + (size_t)y * pitch, (size_t)width * 2);
        picture_upload_all = false;
        if (!texture_wide) {
            SDL_UpdateTexture(texture, nullptr, pixels, pitch);
            return true;
        }
        void *out = nullptr;
        int out_pitch = 0;
        if (!SDL_LockTexture(texture, nullptr, &out, &out_pitch)) return true;
        for (int y = 0; y < height; ++y)
            widen_565(&last_picture[(size_t)y * width], (uint32_t *)((unsigned char *)out + (size_t)y * out_pitch), width);
        SDL_UnlockTexture(texture);
        return true;
    }
    int y0 = -1, y1 = -1, x0 = width, x1 = -1;
    static std::vector<uint16_t> line;
    if (line.size() < (size_t)width) line.resize((size_t)width);
    for (int y = 0; y < height; ++y) {
        const uint16_t *row = (const uint16_t *)((const unsigned char *)pixels + (size_t)y * pitch);
        uint16_t *kept = &last_picture[(size_t)y * width];
        if (!memcmp(row, kept, (size_t)width * 2)) continue;
        // The game's mouse thread may draw in this row meanwhile (the cursor erased): the row is copied, then
        // compared again, since the loops below stop only at a pixel that differs.
        memcpy(line.data(), row, (size_t)width * 2);
        row = line.data();
    int a = 0, b = width - 1;
        while (a + 4 <= b) {
            uint64_t r64, k64;
            memcpy(&r64, row + a, 8);
            memcpy(&k64, kept + a, 8);
            if (r64 != k64) break;
            a += 4;
        }
        while (a < width && row[a] == kept[a]) ++a;
        if (a >= width) continue; // reverted while snapshotting
        while (b - 4 >= a) {
            uint64_t r64, k64;
            memcpy(&r64, row + b - 3, 8);
            memcpy(&k64, kept + b - 3, 8);
            if (r64 != k64) break;
            b -= 4;
        }
        while (b > a && row[b] == kept[b]) --b;
        memcpy(kept + a, row + a, (size_t)(b - a + 1) * 2);
        if (y0 < 0) y0 = y;
        y1 = y;
        if (a < x0) x0 = a;
        if (b > x1) x1 = b;
    }
    if (y0 < 0) return false;     // the same picture
    SDL_Rect r = {x0, y0, x1 - x0 + 1, y1 - y0 + 1};
    if (!texture_wide) {
        SDL_UpdateTexture(texture, &r, &last_picture[(size_t)y0 * width + x0], width * 2);
        return true;
    }
    void *out = nullptr;
    int out_pitch = 0;
    if (!SDL_LockTexture(texture, &r, &out, &out_pitch)) return true;
    for (int y = 0; y < r.h; ++y)
        widen_565(&last_picture[(size_t)(y0 + y) * width + x0], (uint32_t *)((unsigned char *)out + (size_t)y * out_pitch), r.w);
    SDL_UnlockTexture(texture);
    return true;
}
// Enhancements (platform/sdl/enhancements.cpp; native additions, off by default): how the
// game picture is scaled to the window (the original look: SDL_SCALEMODE_PIXELART, sharp
// pixels at any scale) and whether presents wait for the display (off: the game paces itself).
SDL_ScaleMode picture_scale_mode = SDL_SCALEMODE_PIXELART;
bool picture_vsync = false;

// Mac app options (main.cpp, ra2_sdl_host_options): start in fullscreen; ask
// before quitting a game; what to save before a quit ends the process.
bool want_fullscreen = false;
bool app_mode = false;
// The host pause (ra2port::request_pause, Scout1247) when the window loses the focus:
// on in the app while Pause when unfocused is on, off in test runs; RA2_NATIVE_FOCUS_PAUSE=1
// or 0 overrides either.
bool pause_on_focus_loss = false;
// Whether the system's focus reports are passed on to the game (WM_ACTIVATEAPP). The original
// pauses when its window loses the focus: told of a loss, the game stops where it is --
// `Sync_Delay` -> `Wait_Delay` calls `Wait_For_Focus` (MSEngine 0x005B3670's neighbour,
// msengine.cpp:418), which pauses every animation and sleeps until the focus is back, and the
// startup movie pauses with it (BinkHandle::Draw_Frame). That is the default and the Original
// preset's behaviour. Enhancements > Pause when unfocused off tells the game nothing
// (`GameInFocus` stays true), so it keeps playing unfocused -- the owner's report, 2026-12-12:
// "its pausing when it looses focus. it should not".
//
// The host's own pause follows the same row: the packaged app pauses on a loss while Pause
// when unfocused is on, and a launch from a terminal does not pause the host on its own.
// Both are set by ra2_host_set_focus_pause (enhancements.cpp apply); RA2_NATIVE_IGNORE_FOCUS=1
// or 0 overrides the game side and RA2_NATIVE_FOCUS_PAUSE=1 or 0 the host's (test runs, C5: a
// second test window on a busy machine takes the focus, and the run then waited for it until
// its time limit). The scripted blur/focus lines still apply.
bool ignore_system_focus = false;
bool ignore_focus_forced = false;   // RA2_NATIVE_IGNORE_FOCUS named the answer
bool pause_focus_forced = false;    // RA2_NATIVE_FOCUS_PAUSE named the answer
constexpr Sint32 kScriptedFocus = 0x52413246;   // window.data1 of a scripted blur/focus ('RA2F')
// iOS: the app is in the background (nothing may be drawn there).
bool in_background = false;
// iOS in a network game (lane C22, the user's LAN report of 2026-11-16: the game held its clocks
// for an edge swipe, and the other players' games waited at the reconnect dialog). A resign
// active (Notification or Control Center, a system alert, the app switcher's first moment) only
// marks the app inactive: the game runs on and draws. In the background the game runs on (not
// drawn) on the background time the system gives (hostos::background_task_begin); when that is
// nearly up, or the system ends it, the game leaves the session (Queue_Exit's EXIT event,
// sent while it still runs) and only then holds, so the others drop it rather than stall.
bool net_inactive = false;        // resigned active in a network game, not paused
bool background_runs = false;     // in the background in a network game, running on
bool background_leaving = false;  // the EXIT was queued; the hold follows
Uint64 background_leave_ms = 0;
constexpr double kLeaveSeconds = 5.0;     // background time left when the game leaves
constexpr Uint64 kLeaveRunMs = 2500;      // the game runs on this long after the EXIT (sent, acknowledged)
// Why the host pause is wanted (Scout1248; update_pause): the window lost the focus
// (settled), the device is folded or turned so the usable part is too small, an
// audio-session interruption (a call).
bool focus_paused = false, folded = false, audio_interrupted = false;
// Checkpoint saves (ra2port::request_checkpoint): when the app goes to the background
// and every checkpoint_period_ms of play (0: never); on in the iOS app.
bool checkpoints = false;
Uint64 checkpoint_period_ms = 0, last_checkpoint_ms = 0;

// The layout (Scout1248): the usable part of the window in points (hostos::usable_rect:
// the whole window everywhere since lane C13; the touch controls keep a small margin in) and the game picture
// fitted into it, aspect kept, in points. Window coordinates convert to the game's
// pixels through it (the renderer draws in device pixels, no logical presentation).
hostos::Rect usable = {0, 0, 800, 600};
hostos::Rect picture = {0, 0, 800, 600};
int pic_w = 800, pic_h = 600;     // the game picture's size in game pixels
// The split layout (Game interface size above 1x, platform/sdl/enhancements.cpp): in play the
// game's sidebar surface is shorter than the screen, and the sidebar column (the picture's right
// kSidebarWidth pixels, its top pic_h / split_ratio rows) is shown split_ratio times larger than
// the map. picture is then the whole window area used; split_scale is the map's scale.
constexpr int kSidebarWidth = 168;
bool split_on = false;            // drawn and mapped split now (in play, no dialog up)
bool split_fitted = false;        // the window was sized for the split picture
double split_ratio = 1.0, split_scale = 1.0;
// The zoom layout (Map zoom above 1x, platform/sdl/enhancements.cpp; C4): in play the game's view
// rectangle (zoom_view, game pixels) is smaller than the tactical area it stands for (zoom_full),
// and is shown over that whole area, map_zoom times larger; the command bar below it and the
// sidebar column keep their own scales. Off with a dialog up, a movie playing or a scenario starting.
bool zoom_on = false;
double zoom_show[4] = {0, 0, 0, 0};   // the part of the view shown (fractional with a continuous zoom, lane C16)
int zoom_full[4] = {0, 0, 0, 0};
int zoom_generation = -1;
double map_zoom = 1.0;
// The picture's regions while split or zoomed (each a rectangle of game pixels shown at a
// rectangle of window points); none: the whole picture at one scale.
struct Region { double sx, sy, sw, sh; double dx, dy, dw, dh; };
std::vector<Region> regions;
bool layout_dirty = true;
bool menu_fill_on = false;        // the Menu fill enhancement (fill_menu_bands)
bool menu_scale_fit = false;      // Menu fill: Scale to fit (update_layout)
bool menu_like();                 // a menu, or a scenario's loading screen, is shown (below)
bool dialog_box_shown(int *w, int *h);

// The touch controls (Scout1248): on where the screen is touched (iOS; Linux from its first touch,
// touch_at_first_touch), or with RA2_NATIVE_TOUCH_UI=1 (tests). A column of toggles at the usable part's left edge:
// force fire (Ctrl), force move (Alt), add to the selection (Shift) stay held while on;
// attack-move (Ctrl and Shift held together, the original's keyboard form:
// Unknown_Can_Force_Order 0x006F6670 reads 0x00A40BAC and 0x00A40BB4, Options +0x94
// KeyForceAttack (Ctrl) and +0x9C KeySelect (Shift)) stays on too, every tap an attack-move.
// Those four are modes, one at a time (lane C10, user): turning one on turns the others off,
// tapping the lit one turns it off. Guard (the G key, GuardObject's default); the keyboard;
// Escape (a key press). (Lane I: attack-move, Deploy, Guard, Escape; Deploy left with lane P108,
// the player's word: the command bar's own Deploy button, easier to tap now, covers it.)
// They are the game's commands, shown in play only (lane C10): in the
// menus a floating Keys button alone (the keyboard for names and save descriptions), during a
// cutscene the Skip button alone (Controls). The interface scale item is gone: Game interface
// size is on the Enhancements page.
bool touch_ui = false;
// Linux (lane L13): a touch screen there is mostly a laptop's or a convertible's, used with the
// mouse and keyboard as well. The touch controls come on at the first touch from a touch screen
// (SDL_TOUCH_DEVICE_DIRECT), not at start because one is present, so a player who never touches it
// keeps the desktop's window: no toolbar over the map, the game's cursor shown. Turned on that way
// (touch_auto) the mouse stays the pointer: the game's cursor is not hidden, the Keys controls are
// not shown (no SDL on-screen keyboard there: SDL_HasScreenKeyboardSupport is false, text input
// stays on for the keyboard), and the Enhancements page stays the desktop's. A Steam Deck (SDL's
// SteamDeck hint) or a Wayland seat with no keyboard has SDL's on-screen keyboard: the touch
// controls are on from the start there, as on iOS. RA2_NATIVE_TOUCH_UI=1/0 still decides alone.
#if defined(__linux__)
bool touch_at_first_touch = true;
#else
bool touch_at_first_touch = false;
#endif
bool touch_auto = false;
bool system_toolbar = false;   // the iOS glass toolbar holds the toggles (hostos::toolbar_create; Scout1249)
struct Toggle { const char *label; int vk; bool on; };
Toggle toggles[] = {{"FIRE", 0x11, false}, {"MOVE", 0x12, false}, {"ADD", 0x10, false}, {"A-MOVE", 0, false},
                    {"GUARD", 0, false}, {"KEYS", 0, false}, {"ESC", 0, false},
                    {"STOP", 0, false}, {"SCATTER", 0, false}, {"BASE", 0, false}};
// After Esc, so the input script's item numbers stay as they were: Stop, Scatter and Base
// (CenterBase), run as the game's own commands by name (ra2_native_command), whatever key they are
// bound to. Selecting, deselecting and deploying stay with the command bar (PR 11 review), and a
// selection box with Enhancements > Long press time. Fire, Move and A-Move last for one tap on the
// map with Enhancements > One-shot orders on (the default; release_modes; user: they stayed on
// after use). Add always stays on, so several units can be added one tap at a time (PR 11 review).
constexpr int kToggleCount = 10, kFireToggle = 0, kMoveToggle = 1, kAddToggle = 2, kAttackMove = 3, kGuardItem = 4,
              kKeysToggle = 5, kEscItem = 6, kStopItem = 7, kScatterItem = 8, kBaseItem = 9;
// The floating buttons, as the input script's "toolbar ITEM" and RA2_NATIVE_TOOLBAR_TAPS name
// them: -2 Skip (lane I), -3 Keys (lane C10).
constexpr int kSkipButton = -2, kKeysButton = -3;
// Which touch controls are shown (lane C10): the toolbar in play (a game frame ran, no dialog
// up, no movie), the Keys button in the menus (a dialog up, in play too: Options, save
// descriptions), the Skip button during a cutscene, nothing otherwise (start-up, loading).
enum class Controls { none, play, menu, movie };
Controls controls = Controls::none;
constexpr Uint64 kModeReleaseMs = 250;
Uint64 mode_release_ms = 0;   // when the one-shot modes go off (release_modes; 0: not due)
bool oneshot_orders = false;  // Enhancements > One-shot orders (off by default) (ra2_host_set_touch_oneshot)
bool text_input_on = false;
// The on-screen keyboard put away with the Keys button (lane C13, user: no way to dismiss it):
// while set, an edit control's focus does not bring it back. Cleared when the focus leaves the
// edit control, at a screen change (another dialog on top, the controls changing) or when
// Keys is tapped again.
bool keys_dismissed = false;
uintptr_t top_dialog = 0;      // the topmost dialog last seen (a change is a screen change)
SDL_TouchID const script_touch = 0x5C5D;   // scripted fingers: coordinates in game pixels
SDL_FingerID toggle_finger = 0;            // the finger that pressed a toggle (its gesture is the toggle's)
Uint32 const kScriptedToolbar = SDL_EVENT_USER + 0x5C;   // input script "toolbar ITEM" (never pushed to SDL)
Uint32 const kScriptedZoom = SDL_EVENT_USER + 0x5D;      // input script "zoom FACTOR X Y" (lane C16)
Uint32 const kScriptedMapCheck = SDL_EVENT_USER + 0x5E;  // input script "mapcheck" (lane C16)
Uint32 const kScriptedDump = SDL_EVENT_USER + 0x5F;      // input script "dump" (lane C16)
Uint32 const kScriptedWindow = SDL_EVENT_USER + 0x60;    // input script "window W H|minimize|restore|maximize" (lane P48)
Uint32 const kScriptedExitGame = SDL_EVENT_USER + 0x61;  // input script "exitgame" (lane P106)
std::string window_dump_to;    // lane P21: the step server's screenshot file (ra2port_screenshot)
bool window_dump_now = false;   // the next present writes RA2_NATIVE_WINDOW_DUMP's picture whatever its period
void (*before_exit)() = nullptr;     // the app's settings (main.cpp)
// The last pointer position in game pixels (the trackpad hook's cursor).
float pointer_x = 0, pointer_y = 0;
// Trackpad motion not yet handed to the game (pixels), applied at the next frame.
float pan_dx = 0, pan_dy = 0;
Uint64 pan_last_ms = 0;
// The vertical pan the game did not take (no hook), as wheel notches.
float pan_wheel = 0;

// Mouse events the input script pushes carry this mouse id: their coordinates
// are already the game's (the presented surface's pixels).
SDL_MouseID const script_mouse = 0x5C5C;
SDL_KeyboardID const script_keyboard = 0x5C5E;   // scripted keys (lane P21: told apart from a player's under RA2_NATIVE_SCRIPT_ONLY)

// SDL keycodes to Win32 virtual keys (the subset the game binds).
int virtual_key(SDL_Keycode k)
{
    if (k >= SDLK_A && k <= SDLK_Z) return 'A' + (int)(k - SDLK_A);
    if (k >= SDLK_0 && k <= SDLK_9) return '0' + (int)(k - SDLK_0);
    if (k >= SDLK_F1 && k <= SDLK_F12) return 0x70 + (int)(k - SDLK_F1);
    switch (k) {
    case SDLK_BACKSPACE: return 0x08; case SDLK_TAB: return 0x09; case SDLK_RETURN: return 0x0D;
    case SDLK_LSHIFT: case SDLK_RSHIFT: return 0x10; case SDLK_LCTRL: case SDLK_RCTRL: return 0x11;
    case SDLK_LALT: case SDLK_RALT: return 0x12; case SDLK_PAUSE: return 0x13; case SDLK_CAPSLOCK: return 0x14;
    // Android's Back (SDL_ANDROID_TRAP_BACK_BUTTON, android/app's manifest; lane A1) is the game's Escape.
    case SDLK_ESCAPE: case SDLK_AC_BACK: return 0x1B; case SDLK_SPACE: return 0x20; case SDLK_PAGEUP: return 0x21;
    case SDLK_PAGEDOWN: return 0x22; case SDLK_END: return 0x23; case SDLK_HOME: return 0x24;
    case SDLK_LEFT: return 0x25; case SDLK_UP: return 0x26; case SDLK_RIGHT: return 0x27; case SDLK_DOWN: return 0x28;
    case SDLK_INSERT: return 0x2D; case SDLK_DELETE: return 0x2E;
    // The punctuation and keypad keys (Scout1236): the in-game chat line opens on
    // the backslash key too (Message_Input 0x00540C20), and ToAscii gives these
    // keys their characters.
    case SDLK_SEMICOLON: return 0xBA; case SDLK_EQUALS: return 0xBB; case SDLK_COMMA: return 0xBC;
    case SDLK_MINUS: return 0xBD; case SDLK_PERIOD: return 0xBE; case SDLK_SLASH: return 0xBF;
    case SDLK_GRAVE: return 0xC0; case SDLK_LEFTBRACKET: return 0xDB; case SDLK_BACKSLASH: return 0xDC;
    case SDLK_RIGHTBRACKET: return 0xDD; case SDLK_APOSTROPHE: return 0xDE;
    case SDLK_KP_ENTER: return 0x0D; case SDLK_KP_MULTIPLY: return 0x6A; case SDLK_KP_PLUS: return 0x6B;
    case SDLK_KP_MINUS: return 0x6D; case SDLK_KP_PERIOD: return 0x6E; case SDLK_KP_DIVIDE: return 0x6F;
    }
    if (k >= SDLK_KP_1 && k <= SDLK_KP_9) return 0x61 + (int)(k - SDLK_KP_1);   // SDL orders KP_1..KP_9, then KP_0
    if (k == SDLK_KP_0) return 0x60;
    return 0;
}

LPARAM mouse_lparam(float x, float y) { return (LPARAM)(((int)y & 0xFFFF) << 16 | ((int)x & 0xFFFF)); }

// A window point converted to the game's pixels lies outside the picture when
// it is over a letterbox bar (fullscreen on a display of another aspect). The
// game reads the cursor as the screen's, so it is held on the picture's edge:
// at the display's edge the game sees its own screen edge and edge-scrolls.
void clamp_to_picture(float &x, float &y)
{
    if (tex_w <= 0 || tex_h <= 0) return;
    if (x < 0) x = 0;
    if (y < 0) y = 0;
    if (x > tex_w - 1) x = (float)(tex_w - 1);
    if (y > tex_h - 1) y = (float)(tex_h - 1);
}

// Fullscreen (Cmd+Return, Cmd+F, Alt+Return; README "Mac app"): a borderless
// window over the whole display (no Spaces animation, the menu bar and Dock
// hidden, so the top edge scrolls the map), the picture scaled to fit with
// its aspect kept. The mouse is confined to the window in fullscreen so the
// display's edges reach the game's edge scroll.
void apply_mouse_grab()
{
    if (!window) return;
    bool fullscreen = (SDL_GetWindowFlags(window) & SDL_WINDOW_FULLSCREEN) != 0;
    SDL_SetWindowMouseGrab(window, fullscreen);
}
// The fullscreen state as it was last changed, for the quit path (Scout1250). `save_app_settings`
// asks for the window's live state at exit and the window can already be gone by then -- measured:
// launched with `fullscreen=1`, never toggled, quit, and the settings file got `fullscreen=0`, so
// the player had to set it again at every start. Every change passes through set_fullscreen, and
// the window's own SDL_EVENT_WINDOW_ENTER/LEAVE_FULLSCREEN covers the rest, so the latch is as
// current as the window was.
bool fullscreen_latched = false;

void set_fullscreen(bool on)
{
    if (!window) return;
    SDL_SetWindowFullscreen(window, on);
    fullscreen_latched = on;
    SDL_SyncWindow(window);
    apply_mouse_grab();
    fprintf(stderr, "host: %s\n", on ? "fullscreen" : "windowed");
}
bool is_fullscreen() { return window && (SDL_GetWindowFlags(window) & SDL_WINDOW_FULLSCREEN) != 0; }

// The window in points for a game resolution: the game's pixels at one
// point each (two device pixels on a Retina display), smaller only when that
// does not fit the display's usable area.
int render_scale = 1;                       // the game's screen to the window's (lane C16; update_layout_scaled)
extern "C" int ra2_enh_render_scale(void);
extern "C" int ra2_enh_sidebar_height(int screen_height);   // enhancements.cpp: the sidebar surface's rows (widescreen)
extern "C" int ra2_enh_sidebar_rows_for(int screen_height); // enhancements.cpp: the same, nothing noted or logged (P100)
extern "C" int ra2_enh_dialog_screen(void);   // platform/sdl/enhancements.cpp: in-play dialogs at the window's size (C16)
// Widescreen (lane Y8; link/native_widescreen.cpp): the Mac app's game mode follows its window, so
// after the window's first size the game's mode changes never resize the window.
bool widescreen = false;            // the Mac app (not a touch host); RA2_NATIVE_WIDESCREEN=1 in tests
bool window_sized = false;          // fit_window has given the window its first size
bool widescreen_own_change = false; // the next new picture size is widescreen's own (not the player's lines)
int widescreen_lines = 0;           // the lines the player chose (the mode's height before widescreen widened it)
Uint64 window_resized_ms = 0;       // the window's last resize (a change waits until it has settled)
bool widescreen_on()
{
    // RA2_NATIVE_WIDESCREEN=1 turns it on for a test run, =0 off for an app-mode test of the
    // window's own layout (native-enhancements-newgame: the window widened for the sidebar column).
    static const char *env = getenv("RA2_NATIVE_WIDESCREEN");
    if (env && *env == '0') return false;
    return widescreen || (env && *env == '1');
}
void fit_window(int width, int height)
{
    // Whether the split layout applies to this picture is noted first, also in fullscreen (lane
    // C18): present_now compares it with ra2_enh_sidebar_split each present, and in fullscreen (the
    // iOS app always) it stayed false, so every present laid the picture out again (the Duo's log:
    // the play layout logged at every frame).
    double ratio = 1.0;
    split_fitted = ra2_enh_sidebar_split(height, &ratio);
    if (!window || is_fullscreen()) return;
    if (widescreen_on() && window_sized) return;     // the window is the player's: the mode follows it
    window_sized = true;
    int w = width, h = height;
    // The split layout's window: the map at one point per pixel, the sidebar column larger.
    if (split_fitted) w = (int)(width - kSidebarWidth + kSidebarWidth * ratio + 0.5);
    // A render scale (lane C16): the window the screen's own size before it was scaled (the map
    // column and the height above the command bar render_scale times smaller), with the sidebar
    // column at its interface size.
    int r = ra2_enh_render_scale();
    if (r > 1) {
        h = (height - 32) / r + 32;
        double side = split_fitted ? kSidebarWidth * ratio / r : kSidebarWidth;
        w = (int)((width - kSidebarWidth) / r + side + 0.5);
    }
    // RA2_NATIVE_WINDOW_ZOOM=<factor> (tests): the window that many times the picture, so
    // the picture is scaled (tests/enhancements_frames.py compares the scaling modes).
    static const double zoom = getenv("RA2_NATIVE_WINDOW_ZOOM") ? atof(getenv("RA2_NATIVE_WINDOW_ZOOM")) : 0.0;
    if (zoom > 0) {
        w = (int)(w * zoom);
        h = (int)(h * zoom);
    }
    // RA2_NATIVE_WINDOW_SIZE=<w>x<h> (tests): the window keeps that size in points over the game's
    // own mode changes too (lane N28: a phone-shaped window for the menus' layout ctest).
    if (const char *v = getenv("RA2_NATIVE_WINDOW_SIZE")) {
        int ew = 0, eh = 0;
        if (sscanf(v, "%dx%d", &ew, &eh) == 2 && ew > 0 && eh > 0) {
            w = ew;
            h = eh;
        }
    }
    SDL_Rect usable;
    SDL_DisplayID display = SDL_GetDisplayForWindow(window);
    if (display && SDL_GetDisplayUsableBounds(display, &usable) && usable.w > 0 && usable.h > 0) {
        int max_w = usable.w, max_h = usable.h - 28;     // the title bar
        if (w > max_w || h > max_h) {
            double scale = SDL_min((double)max_w / w, (double)max_h / h);
            w = (int)(w * scale);
            h = (int)(h * scale);
        }
    }
    SDL_SetWindowSize(window, w, h);
}

struct Deferred { const void *pixels; int width, height, pitch; };
std::atomic<bool> deferred_pending{false};
Deferred deferred;
Uint64 last_present_ms = 0;
SDL_Mutex *deferred_lock = nullptr;

void sync_toolbar();
void toolbar_tapped(int i);
void pencil_squeezed(int phase, bool hovering, double wx, double wy);
void keys_button_tapped();
void show_controls();
// The main menu's idle step for the app (main.cpp, ra2_sdl_host_main_menu_handler): a restart for a mod chosen on the
// Mod settings page waits for the main menu, the one screen the game can end from.
void (*main_menu_idle)() = nullptr;
void press_escape();
void set_attack_move(bool on);
void sync_toolbar();
hostos::Rect keys_rect();
bool drawable_waiting = false;   // the window's drawable had no size at the last present (lane P32)
void redraw();
// The layout's log line, written when it differs from the last one (lane C18: a layout made
// again with the same result logs nothing, so one that changes for a frame shows in the log).
void log_layout(const char *format, ...) __attribute__((format(printf, 1, 2)));
void log_layout(const char *format, ...)
{
    static char last[256];
    char line[256];
    va_list args;
    va_start(args, format);
    vsnprintf(line, sizeof line, format, args);
    va_end(args);
    if (strcmp(line, last) == 0) return;
    snprintf(last, sizeof last, "%s", line);
    fprintf(stderr, "%s", line);
}
float pixel_density()
{
    int ww = 0, wh = 0, pw = 0, ph = 0;
    if (!window || !SDL_GetWindowSize(window, &ww, &wh) || !SDL_GetWindowSizeInPixels(window, &pw, &ph) || ww <= 0) return 1.0f;
    return (float)pw / (float)ww;
}
// The menus' presentation (Menu fill: the panel centred, at the picture's scale or scaled to fit, the bands black or
// blurred) is also the loading screen's (lane P100, user report 2026-12-03 from the Mac: "the loading screen doesn't
// follow the scale setting": with Scale to fit the menus filled the window and the mission's or skirmish's loading
// screen, LoadProgressManager's 800x600 picture centred on the screen as the menus' panel, was shown at the picture's
// scale, small in the middle). Not during a movie or in play.
bool menu_like()
{
    if (ra2port::movie_playing() || ra2_enh_game_in_play()) return false;
    return ra2port_menu_shown() || ra2_enh_loading_shown();
}
// The in-play dialogs laid out in a box at the screen's top left (lane P100: the in-game menu at a widescreen mode or
// 1280x1024; ra2/glue/zoom_native.inc RB_Dialog_Screen): shown centred as the menus' panel.
bool dialog_box_shown(int *w, int *h)
{
    if (!ra2_enh_dialog_box(w, h) || !ra2_enh_game_in_play() || !ra2port_menu_shown() || ra2port::movie_playing()) return false;
    return *w <= pic_w && *h <= pic_h;
}
// The split layout applies in play only (C11, user report 2026-11-13): the sidebar surface is
// made shorter from the start (the next game's interface size), but the menus, the movies
// (the Movies menu's, a mission's briefing) and the loading and score screens draw over the
// whole picture. Before, only a shown dialog turned the split off, so a movie played from the
// Movies menu (no dialog shown while it plays) was cut at the sidebar's edge and its right
// part drawn lower down and larger, in the sidebar column.
bool split_wanted(double *ratio)
{
    *ratio = 1.0;
    if (ra2port_menu_shown() || ra2port::movie_playing() || !ra2_enh_game_in_play()) return false;
    return ra2_enh_sidebar_split(pic_h, ratio);
}
// The layout with a render scale above 1 (lane C16): the game's screen is render_scale times the
// window's in its map column and above the command bar (its 168 sidebar columns and 32 command bar rows
// keep their sizes). In play (no dialog up, no movie) the map is shown through the zoom (the game's
// zoom is render_scale times the player's; 1 is the player's 0.5x, the art's own pixels), the command
// bar's left part and the sidebar render_scale times larger, so the window holds what it held without
// it. Elsewhere (the menus, dialogs, movies, loading and score screens, all centred on the screen) the
// screen's centre, the window's size at render_scale's divided size, is shown at the window's scale:
// the picture's rectangle is the whole screen at that scale, larger than the window (the drawing
// clips; the mouse maps through it as ever). True when it laid the picture out.
bool update_layout_scaled()
{
    const int r = render_scale, kCmd = 32;
    double nominal_w = (pic_w - kSidebarWidth) / (double)r + kSidebarWidth, nominal_h = (pic_h - kCmd) / (double)r + kCmd;
    int full[4];
    bool play = split_on && ra2_enh_tactical_rect(full);
    if (!play) {
        double scale = SDL_min(usable.w / nominal_w, usable.h / nominal_h);
        split_on = zoom_on = false;
        split_scale = scale;
        if (ra2_enh_dialog_screen()) {
            // The in-play dialogs laid out at the window's size at the screen's top left (lane C16,
            // link/native_map_zoom.cpp Native_Dialog_Screen): that part at the window's scale, as the
            // original at the window's size. In a box when the window's size is not one their art fits
            // (lane P100): the box centred, as large as the window holds with Menu fill's Scale to fit.
            double dw = nominal_w, dh = nominal_h;
            int bw = 0, bh = 0;
            bool boxed = dialog_box_shown(&bw, &bh);
            if (boxed) {
                dw = bw;
                dh = bh;
                if (menu_scale_fit) scale = SDL_min(usable.w / dw, usable.h / dh);
            }
            double px = usable.x + (usable.w - dw * scale) / 2, py = usable.y + (usable.h - dh * scale) / 2;
            picture = boxed ? hostos::Rect{px, py, pic_w * scale, pic_h * scale} : hostos::Rect{px, py, nominal_w * scale, nominal_h * scale};
            regions.clear();
            // Only that part is shown (lane N20): with a Game interface size the window is wider than the
            // part, and the rest of the screen (the last game frame past the dialogs) showed beside it.
            regions.push_back(Region{0, 0, dw, dh, px, py, dw * scale, dh * scale});
            log_layout("host: layout: in-play dialogs at %.0fx%.0f%s, the screen's top left\n", dw, dh, boxed ? " in a box" : "");
            if (system_toolbar) hostos::keys_button_place(keys_rect());
            return true;
        }
        int d[4];
        if (ra2_enh_game_in_play() && ra2port_menu_shown() && !ra2port::movie_playing() && ra2port_top_dialog_rect(d)) {
            // A dialog in play (the in-game menu and the dialogs it opens). The game lays it out for
            // its larger screen: the menu's backdrop at the map column's top left at its own size,
            // its buttons in the sidebar column (at the top, Resume at the bottom of the column),
            // the command bar's left part at the bottom, and the dialogs it opens at the map
            // column's centre. Shown as the window's layout: a window's size of the map column
            // (the backdrop, or the part around the dialog on top), the command bar's left part,
            // and the sidebar column's top and bottom.
            double map_w = pic_w - kSidebarWidth, map_h = pic_h - kCmd;
            double cw = map_w / r, ch = map_h / r;
            double sx = 0, sy = 0;
            if (d[2] < map_w || d[3] < map_h) {
                sx = SDL_clamp(d[0] + d[2] / 2.0 - cw / 2, 0.0, map_w - cw);
                sy = SDL_clamp(d[1] + d[3] / 2.0 - ch / 2, 0.0, map_h - ch);
            }
            double px = usable.x + (usable.w - nominal_w * scale) / 2, py = usable.y + (usable.h - nominal_h * scale) / 2;
            picture = hostos::Rect{px, py, nominal_w * scale, nominal_h * scale};
            regions.clear();
            auto add = [](double sx, double sy, double sw, double sh, double dx, double dy, double dw, double dh) {
                if (sw > 0 && sh > 0 && dw > 0 && dh > 0) regions.push_back(Region{sx, sy, sw, sh, dx, dy, dw, dh});
            };
            const double bottom = 100;   // the sidebar column's bottom rows (the Resume button)
            double top = nominal_h - bottom;
            if (sx == 0 && sy == 0) {
                // The menu's own screens (Save, Load, Game Controls) keep its backdrop at the top left
                // and centre their controls in the map column: with controls there (above the command
                // bar, whose own controls keep their place) past the backdrop's window, the window's
                // size at the map column's centre is shown (where the original puts them at the
                // window's size; the backdrop's lower right quarter shows behind them).
                int c[64][4];
                int n = ra2port_top_dialog_controls(c, 64);
                for (int i = 0; i < n; ++i) {
                    if (c[i][0] >= map_w || c[i][1] >= map_h || (c[i][0] + c[i][2] <= cw && c[i][1] + c[i][3] <= ch)) continue;
                    sx = (map_w - cw) / 2;
                    sy = (map_h - ch) / 2;
                    break;
                }
            }
            add(sx, sy, cw, ch, px, py, cw * scale, ch * scale);
            add(0, map_h, cw, kCmd, px, py + ch * scale, cw * scale, kCmd * scale);
            add(map_w, 0, kSidebarWidth, top, px + cw * scale, py, kSidebarWidth * scale, top * scale);
            add(map_w, pic_h - bottom, kSidebarWidth, bottom, px + cw * scale, py + top * scale, kSidebarWidth * scale, bottom * scale);
            log_layout("host: layout: dialog in play %dx%d at %d,%d: map column from %.0f,%.0f\n", d[2], d[3], d[0], d[1], sx, sy);
            if (system_toolbar) hostos::keys_button_place(keys_rect());
            return true;
        }
        double cx = usable.x + usable.w / 2, cy = usable.y + usable.h / 2;
        // Menu fill's Scale to fit (lane N28, user report 2026-11-21 from the Duo: Red Alert 2's menus
        // letterboxed on all four sides with Zoom gestures on): the 800x600 menu at the screen's centre
        // as large as the window holds, as update_layout shows it without a render scale.
        bool fit = menu_scale_fit && menu_like() && pic_w >= 800 && pic_h >= 600;
        if (fit) scale = SDL_min(usable.w / 800, usable.h / 600);
        picture = hostos::Rect{cx - pic_w * scale / 2, cy - pic_h * scale / 2, pic_w * scale, pic_h * scale};
        regions.clear();
        if (fit)
            log_layout("host: layout: menu %dx%d at the scale of 800x600: picture %.0f,%.0f %.0fx%.0f in %.0fx%.0f\n", pic_w, pic_h,
                       picture.x, picture.y, picture.w, picture.h, usable.w, usable.h);
        else
            log_layout("host: layout: the screen's centre at %.3f (render scale %d)\n", scale, r);
        if (system_toolbar) hostos::keys_button_place(keys_rect());
        return true;
    }
    double map_w = pic_w - kSidebarWidth, tac_h = full[1] + full[3], cmd = pic_h - tac_h;
    double rows = (pic_h + kCmd * (r - 1)) / split_ratio;
    double W = map_w + kSidebarWidth * split_ratio, H = tac_h + cmd * r;
    double scale = SDL_min(usable.w / W, usable.h / H);
    split_scale = scale;
    double px = usable.x + (usable.w - W * scale) / 2, py = usable.y + (usable.h - H * scale) / 2;
    picture = hostos::Rect{px, py, W * scale, H * scale};
    regions.clear();
    auto add = [](double sx, double sy, double sw, double sh, double dx, double dy, double dw, double dh) {
        if (sw > 0 && sh > 0 && dw > 0 && dh > 0) regions.push_back(Region{sx, sy, sw, sh, dx, dy, dw, dh});
    };
    // The map (the zoom region first: map_anchor takes it): the part shown, or the whole tactical area.
    if (zoom_on) add(zoom_show[0], zoom_show[1], zoom_show[2], zoom_show[3], px + full[0] * scale, py + full[1] * scale, full[2] * scale, full[3] * scale);
    else add(full[0], full[1], full[2], full[3], px + full[0] * scale, py + full[1] * scale, full[2] * scale, full[3] * scale);
    // The command bar's left part, render_scale times larger, under the map.
    add(0, tac_h, map_w / r, cmd, px, py + tac_h * scale, map_w * scale, cmd * r * scale);
    add(map_w, 0, kSidebarWidth, rows, px + map_w * scale, py, kSidebarWidth * split_ratio * scale, rows * split_ratio * scale);
    const Region &side = regions.back();
    log_layout("host: layout: map zoom %.3f (render scale %d), sidebar %.1f,%.1f %.1fx%.1f\n", map_zoom / r, r, side.dx, side.dy,
               side.dw, side.dh);
    if (system_toolbar) hostos::keys_button_place(keys_rect());
    return true;
}

// The window's usable part now: the device's own (hostos::usable_rect), else the whole window. The layout and its
// twice-a-second check (present) both read it here, so they cannot disagree. *native: what hostos takes for the window.
bool read_usable(hostos::Rect *out, void **native)
{
    int ww = 0, wh = 0;
    SDL_GetWindowSize(window, &ww, &wh);
    *out = hostos::Rect{0, 0, (double)ww, (double)wh};
    *native = SDL_GetPointerProperty(SDL_GetWindowProperties(window), SDL_PROP_WINDOW_UIKIT_WINDOW_POINTER, nullptr);
#ifdef __ANDROID__
    *native = window;     // hostos::usable_rect: the window less the cut-out and rounded corners (lane A3)
#endif
    hostos::Rect r;
    bool device = *native && hostos::usable_rect(*native, &r);
    if (device && r.w > 0 && r.h > 0) *out = r;
    return device;
}

void update_layout()
{
    layout_dirty = false;
    if (!window) return;
    void *native = nullptr;
    bool device = read_usable(&usable, &native);
    // Folded (the iPhone Duo's outer display) or upright: too small for the game. (The
    // Duo's inner display in landscape leaves about 594x432 points clear in the Simulator.)
    bool was = folded;
    folded = device && (usable.w < 480 || usable.h < 320 || usable.w < usable.h);
    if (folded != was) fprintf(stderr, "host: usable area %.0fx%.0f points: %s\n", usable.w, usable.h, folded ? "too small (folded?): pause" : "fits");
    if (touch_ui && !system_toolbar && native) {
        static const hostos::ToolbarItem items[kToggleCount] = {
            {"scope", "Fire"}, {"arrow.up.and.down.and.arrow.left.and.right", "Move"},
            {"plus.square.on.square", "Add"}, {"target", "A-Move"},
            {"shield", "Guard"},
            {"keyboard", "Keys"}, {"escape", "Esc"},
            {"stop.circle", "Stop"}, {"arrow.up.left.and.arrow.down.right", "Scatter"}, {"house", "Base"}};
        system_toolbar = hostos::toolbar_create(native, items, kToggleCount, toolbar_tapped);
        if (system_toolbar) hostos::skip_button_create(native, press_escape);
        if (system_toolbar) hostos::pencil_squeeze_watch(native, pencil_squeezed);
        if (system_toolbar) hostos::keys_button_create(native, keys_button_tapped);
        if (system_toolbar) {
            // Made visible: set to the controls shown now (show_controls follows each change).
            hostos::toolbar_show(controls == Controls::play);
            hostos::keys_button_show(controls == Controls::menu);
            hostos::skip_button_show(controls == Controls::movie);
            sync_toolbar();
        }
    }
    if (system_toolbar) hostos::toolbar_place(usable);
    // Split (Game interface size): in play with no dialog up and a sidebar surface shorter
    // than the screen. Dialogs in play draw over the whole picture, which is then shown whole.
    split_ratio = 1.0;
    split_on = split_wanted(&split_ratio);
    // Zoom (Map zoom): in play, no dialog up, no movie playing, the view smaller than the
    // tactical area. The picture keeps its size and base scale; only the view is shown larger.
    zoom_on = !ra2port_menu_shown() && !ra2port::movie_playing() && ra2_enh_map_shown(pic_w, pic_h, zoom_show, zoom_full);
    zoom_generation = ra2_enh_map_generation();
    map_zoom = zoom_on ? (double)zoom_full[2] / zoom_show[2] : 1.0;
    // The render scale (lane C16, Zoom gestures: the game's screen twice the window's in its map
    // column and above the command bar; link/native_map_zoom.cpp Native_Render_Size).
    render_scale = ra2_enh_render_scale();
    if (render_scale > 1 && update_layout_scaled()) return;
    double pw = split_on ? pic_w - kSidebarWidth + kSidebarWidth * split_ratio : pic_w;
    // The menus' size (lane Y11b, user rule 2026-11-17: the original by default, filling as an
    // enhancement). By default each game as its original: Red Alert 2 runs its menus at the game
    // resolution with the 800x600 menu centred (game.exe 0x005115F0); Yuri's Revenge runs them in a
    // separate 800x600 display mode, GameOptionsClass::ShellWidth x ShellHeight (gamemd.exe WinMain
    // 0x006BDB7E-0x006BDB90), so its menu fills the screen as the picture does. Menu fill's Scale to
    // fit shows the 800x600 menu as large as the window holds, keeping its aspect, in both games (the
    // rest of a larger screen, black, overflows the window and is cut). Menus only, not during a movie
    // or in play.
    double fit_w = pw, fit_h = pic_h;
    if (menu_scale_fit && !split_on && !zoom_on && menu_like() && pic_w >= 800 && pic_h >= 600) {
        fit_w = 800;
        fit_h = 600;
    }
    double scale = SDL_min(usable.w / fit_w, usable.h / fit_h);
    split_scale = scale;
    regions.clear();
    int bw = 0, bh = 0;
    if (!split_on && !zoom_on && dialog_box_shown(&bw, &bh)) {
        // The in-play dialogs in a box at the screen's top left (lane P100): the box centred, at the picture's scale
        // (as the menus' 800x600 panel), or as large as the window holds with Menu fill's Scale to fit; only the box is
        // shown (the rest of the screen holds the last game frame).
        if (menu_scale_fit) scale = SDL_min(usable.w / bw, usable.h / bh);
        split_scale = scale;
        double px = usable.x + (usable.w - bw * scale) / 2, py = usable.y + (usable.h - bh * scale) / 2;
        picture = hostos::Rect{px, py, pic_w * scale, pic_h * scale};
        regions.push_back(Region{0, 0, (double)bw, (double)bh, px, py, bw * scale, bh * scale});
        log_layout("host: layout: in-play dialogs in a box %dx%d of %dx%d: %.0f,%.0f %.0fx%.0f in %.0fx%.0f\n", bw, bh, pic_w, pic_h,
                   px, py, bw * scale, bh * scale, usable.w, usable.h);
        if (system_toolbar) hostos::keys_button_place(keys_rect());
        return;
    }
    picture = hostos::Rect{usable.x + (usable.w - pw * scale) / 2, usable.y + (usable.h - pic_h * scale) / 2, pw * scale, pic_h * scale};
    if (fit_w != pw || fit_h != pic_h || (ra2port_menu_shown() && !ra2_enh_game_in_play()) || menu_like())
        log_layout("host: layout: %s %dx%d at the scale of %.0fx%.0f: picture %.0f,%.0f %.0fx%.0f in %.0fx%.0f\n",
                   ra2port_menu_shown() ? "menu" : "loading screen", pic_w, pic_h,
                   fit_w, fit_h, picture.x, picture.y, picture.w, picture.h, usable.w, usable.h);
    if (split_on || zoom_on) {
        double map_w = pic_w - kSidebarWidth;
        auto add = [](double sx, double sy, double sw, double sh, double dx, double dy, double dw, double dh) {
            if (sw > 0 && sh > 0 && dw > 0 && dh > 0) regions.push_back(Region{sx, sy, sw, sh, dx, dy, dw, dh});
        };
        double px = picture.x, py = picture.y;
        if (zoom_on) {
            // The view over the tactical area; the rest of the map side (the command bar
            // below the tactical area, any part right of it) at the base scale.
            double fx = zoom_full[0], fy = zoom_full[1], fw = zoom_full[2], fh = zoom_full[3];
            add(zoom_show[0], zoom_show[1], zoom_show[2], zoom_show[3], px + fx * scale, py + fy * scale, fw * scale, fh * scale);
            add(0, fy + fh, map_w, pic_h - fy - fh, px, py + (fy + fh) * scale, map_w * scale, (pic_h - fy - fh) * scale);
            add(fx + fw, fy, map_w - fx - fw, fh, px + (fx + fw) * scale, py + fy * scale, (map_w - fx - fw) * scale, fh * scale);
            add(0, 0, map_w, fy, px, py, map_w * scale, fy * scale);
        } else {
            add(0, 0, map_w, pic_h, px, py, map_w * scale, pic_h * scale);
        }
        add(map_w, 0, kSidebarWidth, pic_h / split_ratio, px + map_w * scale, py, kSidebarWidth * split_ratio * scale, pic_h * scale);
        // The sidebar's place in the window (lane C16: the zoom never moves it; tests compare it).
        const Region &side = regions.back();
        log_layout("host: layout: map zoom %.3f, sidebar %.1f,%.1f %.1fx%.1f\n", map_zoom, side.dx, side.dy, side.dw, side.dh);
    }
    if (system_toolbar) hostos::keys_button_place(keys_rect());
}
// Window points to game pixels and back through the regions (split or zoom layout); a point
// outside every region (a letterbox bar) is taken at the nearest region's edge.
bool region_to_game(float wx, float wy, float *gx, float *gy)
{
    if (regions.empty()) return false;
    const Region *best = nullptr;
    double best_d = 0;
    for (const Region &r : regions) {
        double cx = SDL_clamp((double)wx, r.dx, r.dx + r.dw), cy = SDL_clamp((double)wy, r.dy, r.dy + r.dh);
        double d = (cx - wx) * (cx - wx) + (cy - wy) * (cy - wy);
        bool inside = wx >= r.dx && wx < r.dx + r.dw && wy >= r.dy && wy < r.dy + r.dh;
        if (inside) { best = &r; break; }
        if (!best || d < best_d) { best = &r; best_d = d; }
    }
    // A hair added (lane C16): a window point made from a game pixel by region_to_window comes back
    // as that pixel when truncated, not a rounding error below it (fractional zoom regions).
    *gx = (float)(best->sx + (wx - best->dx) * best->sw / best->dw + 1e-4);
    *gy = (float)(best->sy + (wy - best->dy) * best->sh / best->dh + 1e-4);
    return true;
}
bool region_to_window(float gx, float gy, float *wx, float *wy)
{
    if (regions.empty()) return false;
    const Region *best = nullptr;
    for (const Region &r : regions)
        if (gx >= r.sx && gx < r.sx + r.sw && gy >= r.sy && gy < r.sy + r.sh) { best = &r; break; }
    if (!best) return false;
    *wx = (float)(best->dx + (gx - best->sx) * best->dw / best->sw);
    *wy = (float)(best->dy + (gy - best->sy) * best->dh / best->sh);
    return true;
}
void window_to_game(float wx, float wy, float *gx, float *gy)
{
    if (region_to_game(wx, wy, gx, gy)) return;
    *gx = picture.w > 0 ? (float)((wx - picture.x) * pic_w / picture.w) : wx;
    *gy = picture.h > 0 ? (float)((wy - picture.y) * pic_h / picture.h) : wy;
}
void game_to_window(float gx, float gy, float *wx, float *wy)
{
    if (region_to_window(gx, gy, wx, wy)) return;
    *wx = (float)(picture.x + gx * picture.w / pic_w);
    *wy = (float)(picture.y + gy * picture.h / pic_h);
}

// Zoom gestures (lane C16; Enhancements "Zoom gestures"): the wheel and a trackpad pinch over the map
// (anchored at the pointer), a two-finger pinch (touch.cpp; anchored at its middle). The anchor goes
// to the game as game pixels across the tactical rectangle from its corner (the point of the map
// there stays put: link/native_map_zoom.cpp ra2_native_zoom_by), taken through the zoom region's
// own mapping so it is exactly the point shown.
extern "C" __attribute__((weak)) void ra2_native_zoom_by(double, double, double) {}
bool map_anchor(float wx, float wy, double *ax, double *ay)
{
    if (!ra2_enh_zoom_gestures() || ra2port_menu_shown() || ra2port::movie_playing() || !ra2_enh_game_in_play()) return false;
    if (zoom_on && !regions.empty()) {
        const Region &r = regions.front();      // the view over the tactical area (update_layout adds it first)
        if (wx < r.dx || wy < r.dy || wx >= r.dx + r.dw || wy >= r.dy + r.dh) return false;
        *ax = (wx - r.dx) * zoom_full[2] / r.dw;
        *ay = (wy - r.dy) * zoom_full[3] / r.dh;
        return true;
    }
    int full[4];
    if (!ra2_enh_tactical_rect(full)) return false;
    float gx = 0, gy = 0;
    window_to_game(wx, wy, &gx, &gy);
    if (gx < full[0] || gy < full[1] || gx >= full[0] + full[2] || gy >= full[1] + full[3]) return false;
    *ax = gx - full[0];
    *ay = gy - full[1];
    return true;
}
bool zoom_at(double factor, float wx, float wy)
{
    double ax = 0, ay = 0;
    if (factor <= 0 || !map_anchor(wx, wy, &ax, &ay)) return false;
    ra2_native_zoom_by(factor, ax, ay);
    return true;
}
// A mouse event's window coordinates to the game's pixels (what the renderer's logical
// presentation did before Scout1248).
void convert_event(SDL_Event &e)
{
    double sx = picture.w > 0 ? pic_w / picture.w : 1, sy = picture.h > 0 ? pic_h / picture.h : 1;
    if (e.type == SDL_EVENT_MOUSE_MOTION) {
        window_to_game(e.motion.x, e.motion.y, &e.motion.x, &e.motion.y);
        e.motion.xrel = (float)(e.motion.xrel * sx);
        e.motion.yrel = (float)(e.motion.yrel * sy);
    } else if (e.type == SDL_EVENT_MOUSE_BUTTON_DOWN || e.type == SDL_EVENT_MOUSE_BUTTON_UP) {
        window_to_game(e.button.x, e.button.y, &e.button.x, &e.button.y);
    } else if (e.type == SDL_EVENT_MOUSE_WHEEL) {
        window_to_game(e.wheel.mouse_x, e.wheel.mouse_y, &e.wheel.mouse_x, &e.wheel.mouse_y);
    }
}
// The Keys button's place in window points (lane C13, user: at the top left of the screen, a
// toggle). Its corner is the usable area's top left (the "…" toolbar's, shown in play only;
// Skip takes the top right during movies), a small fixed margin in. The full capsule when the
// band left of the menus' 800x600 panel holds it, else the keyboard symbol alone in a 48-point
// circle (less of the panel's art covered). (Lane C12 had put it right of the panel.)
// Window units per point (lane A3): the drawn touch controls are sized in points, the same on the glass everywhere.
// Apple's window coordinates are points; Android's and Windows' are pixels (on Android the controls were a third of
// their size on a phone).
double units_per_point()
{
    float density = window ? SDL_GetWindowPixelDensity(window) : 1, scale = window ? SDL_GetWindowDisplayScale(window) : 1;
    return density > 0 && scale > 0 ? scale / density : 1;
}
hostos::Rect keys_rect()
{
    const double k = units_per_point();
    const double bar = 48 * k, wide = 96 * k, margin = 8 * k;
    double left = usable.w;
    if (pic_w >= 800 && pic_h >= 600 && picture.h > 0) {
        double scale = picture.h / pic_h;
        left = picture.x + (pic_w - 800) / 2 * scale - usable.x;
    }
    return hostos::Rect{usable.x + margin, usable.y + margin, left >= wide + 2 * margin ? wide : bar, bar};
}
// The SKEYS command rail (PLAN1 U4): the shortcuts of command_rail::Config, drawn over the
// picture in screen space (a battlefield zoom never touches it), hit-tested before the
// battlefield gestures, and kept in the one settings file ("enh_rail", the launcher's key).
command_rail::Config rail;
bool rail_loaded = false;
std::filesystem::file_time_type rail_settings_stamp{};   // when enh_rail was last read
int rail_scroll = 0;
float rail_scroll_rest = 0;
enum class RailGrab { none, grip, body, resize };
RailGrab rail_grab = RailGrab::none;
uint64_t rail_finger = 0;
int rail_tile = -1;
float rail_down_x = 0, rail_down_y = 0, rail_last_y = 0, rail_origin_x = 0, rail_origin_y = 0;
int rail_origin_scale = 100;
bool rail_moved = false;
Uint64 rail_down_ms = 0;          // a group tap assigns; a hold recalls
void press_toggle(int i);
void press_key(SDL_Keycode key, SDL_Scancode code, const char *name);
void queue_command(const char *name);
void hold_modifier(int vk, bool on);
void set_attack_move(bool on);
void set_modifier_toggle(int i, bool on);
void rail_tapped(int index);
int rail_at(float wx, float wy);
void rail_save();
void draw_rail(float density);
constexpr int kRailGripHit = -2, kRailBodyHit = -3, kRailResizeHit = -4;
// ---- the SKEYS command rail ------------------------------------------------
// The rail's settings are the launcher's: the same "enh_rail" line of the one
// settings file (read and rewritten here for the rail's own drag place and collapsed
// state; the launcher edits the rest).
std::string settings_file_path()
{
    // RA2_NATIVE_SETTINGS: another settings file (tests of the first run), as app_mode's.
    const char *s = getenv("RA2_NATIVE_SETTINGS");
    return s && *s ? s : hostos::settings_dir() + "/settings";
}
std::string settings_get(char const *key)
{
    FILE *f = fopen(settings_file_path().c_str(), "r");
    if (!f) return "";
    std::string prefix = std::string(key) + "=", value, line(4096, '\0');
    while (fgets(&line[0], (int)line.size(), f)) {
        std::string s(&line[0]);
        while (!s.empty() && (s.back() == '\n' || s.back() == '\r')) s.pop_back();
        if (s.compare(0, prefix.size(), prefix) == 0) value = s.substr(prefix.size());
    }
    fclose(f);
    return value;
}
void settings_put(char const *key, std::string const &value)
{
    std::string path = settings_file_path(), prefix = std::string(key) + "=";
    std::vector<std::string> lines;
    if (FILE *f = fopen(path.c_str(), "r")) {
        std::string line(4096, '\0');
        while (fgets(&line[0], (int)line.size(), f)) {
            std::string s(&line[0]);
            while (!s.empty() && (s.back() == '\n' || s.back() == '\r')) s.pop_back();
            lines.push_back(s);
        }
        fclose(f);
    }
    bool replaced = false;
    for (std::string &l : lines)
        if (l.compare(0, prefix.size(), prefix) == 0) { l = prefix + value; replaced = true; break; }
    if (!replaced) lines.push_back(prefix + value);
    if (FILE *f = fopen(path.c_str(), "w")) {
        for (std::string const &l : lines) fprintf(f, "%s\n", l.c_str());
        fclose(f);
    }
}
void rail_load()
{
    if (rail_loaded) return;
    rail_loaded = true;
    std::error_code rail_stamp_error;
    rail_settings_stamp = std::filesystem::last_write_time(settings_file_path(), rail_stamp_error);
    std::string saved = settings_get("enh_rail");
    rail = command_rail::parse(saved);
    // One-time migration from the old launcher size row. Once the rail has its
    // own saved config, its in-game resize value is authoritative.
    if (saved.empty()) {
        int scale = atoi(settings_get("railscale").c_str());
        if (scale == 70 || scale == 85 || scale == 100) rail.scale = scale;
    }
    fprintf(stderr, "host: command rail %d shortcuts (zoom %d, scale %d, at %d,%d%s)\n", (int)rail.items.size(), rail.zoom,
            rail.scale, rail.x, rail.y, rail.collapsed ? ", collapsed" : "");
}
void rail_save()
{
    settings_put("enh_rail", command_rail::serialize(rail));
    std::error_code error;
    rail_settings_stamp = std::filesystem::last_write_time(settings_file_path(), error);
}

// The launcher's SKEYS editor writes the same enh_rail line while the game may be
// running: re-read it when the file changes, unless a drag is in progress (then
// the rail itself is the writer).
void rail_reload_if_changed()
{
    if (!rail_loaded || rail_grab != RailGrab::none) return;
    static Uint64 last_check_ms = 0;
    Uint64 now_ms = SDL_GetTicks();
    if (now_ms - last_check_ms < 500) return;
    last_check_ms = now_ms;
    std::error_code error;
    auto stamp = std::filesystem::last_write_time(settings_file_path(), error);
    if (error || stamp == rail_settings_stamp) return;
    rail_loaded = false;
    rail_load();
}

constexpr double kRailWidth = 78;   // window points at a 100% rail scale (the reference's)
constexpr double kRailGrip = 20;
constexpr int kRailRowsMax = 10;    // about ten shortcuts at normal zoom
// The overlay is drawn in the game's own units: it follows the picture's scale
// (the Mac's window is the 800x600 picture, scale 1). The device density alone
// was too much on a phone (the rail covered most of the screen).
double rail_ui() { return units_per_point(); }
// The rail's own footprint scale (25-250%, command_rail::Config::scale) multiplies the
// width, the grip and the tiles; the tile zoom multiplies only the tiles.
double rail_scale() { return rail.scale / 100.0; }
double rail_width() { return kRailWidth * rail_ui() * rail_scale(); }
double rail_grip() { return kRailGrip * rail_ui() * rail_scale(); }
// 30 points: ten tiles and the grip fit the POCO's 375-point landscape height (PLAN1 U4);
// a smaller viewport shows fewer rows, never a rail taller than the screen.
double rail_tile_height() { return 30.0 * rail_ui() * rail.zoom / 100.0 * rail_scale(); }
int rail_rows()
{
    double tile = rail_tile_height(), gap = 4 * rail_ui();
    int rows = (int)((usable.h - rail_grip() - 4) / (tile + gap));
    if (rows > kRailRowsMax) rows = kRailRowsMax;
    if (rows < 1) rows = 1;
    return rows;
}
std::vector<int> const &rail_visible()
{
    static std::vector<int> list;
    list.clear();
    for (size_t i = 0; i < rail.items.size(); ++i)
        if (rail.items[i].visible) list.push_back((int)i);
    int max_scroll = (int)list.size() - rail_rows();
    if (max_scroll < 0) max_scroll = 0;
    if (rail_scroll > max_scroll) rail_scroll = max_scroll;
    if (rail_scroll < 0) rail_scroll = 0;
    return list;
}
hostos::Rect rail_rect()
{
    rail_reload_if_changed();
    rail_load();
    double tile = rail_tile_height(), gap = 4 * rail_ui();
    int rows = (int)rail_visible().size();
    if (rows > rail_rows()) rows = rail_rows();
    double width = rail_width(), grip = rail_grip();
    double height = rail.collapsed ? grip : grip + 4 + rows * (tile + gap);
    double x = rail.x >= 0 ? rail.x : usable.x + 6;
    double y = rail.y >= 0 ? rail.y : usable.y + 6;
    if (x + width > usable.x + usable.w) x = usable.x + usable.w - width;
    if (y + height > usable.y + usable.h) y = usable.y + usable.h - height;
    if (x < usable.x) x = usable.x;
    if (y < usable.y) y = usable.y;
    return hostos::Rect{x, y, width, height};
}
// What the rail has at a window point: a shortcut's index (among the shown ones), the
// grip (kRailGripHit), empty rail (kRailBodyHit) or nothing (-1).
int rail_at(float wx, float wy)
{
    hostos::Rect r = rail_rect();
    if (wx < r.x || wx >= r.x + r.w || wy < r.y || wy >= r.y + r.h) return -1;
    if (wx >= r.x + r.w - 24 * rail_ui() && wy >= r.y + r.h - 24 * rail_ui()) return kRailResizeHit;
    if (wy < r.y + rail_grip()) return kRailGripHit;
    double tile = rail_tile_height(), gap = 4 * rail_ui();
    int row = (int)((wy - (r.y + rail_grip() + 4)) / (tile + gap));
    int index = rail_scroll + row;
    if (row < 0 || index >= (int)rail_visible().size()) return kRailBodyHit;
    return index;
}
// Dispatch the game's group commands directly. This keeps C10 distinct from a
// keyboard digit and avoids modifier/key-release timing and user key bindings.
extern "C" __attribute__((weak)) int ra2_native_control_group(int, int) { return 0; }
void rail_group_release(int index, Uint64 held_ms)
{
    std::vector<int> const &shown = rail_visible();
    if (index < 0 || index >= (int)shown.size()) return;
    int group = command_rail::group_number(rail.items[shown[index]].id);
    if (!group) return;
    bool hold = command_rail::group_action(held_ms) == command_rail::GroupAction::hold;
    int handled = ra2_native_control_group(group, hold ? 1 : 0);
    fprintf(stderr, "host: C%d %s %s\n", group, hold ? "hold" : "tap",
            handled ? "sent" : "ignored");
}
void rail_bookmark_release(int index, Uint64 held_ms)
{
    std::vector<int> const &shown = rail_visible();
    if (index < 0 || index >= (int)shown.size()) return;
    int bm = command_rail::bookmark_number(rail.items[shown[index]].id);
    if (!bm) return;
    bool hold = command_rail::group_action(held_ms) == command_rail::GroupAction::hold;
    char cmd[16];
    snprintf(cmd, sizeof cmd, hold ? "SetView%d" : "View%d", bm);
    queue_command(cmd);
    fprintf(stderr, "host: BM%d %s -> %s\n", bm, hold ? "hold" : "tap", cmd);
}
void rail_tapped(int index)
{
    std::vector<int> const &shown = rail_visible();
    if (index < 0 || index >= (int)shown.size()) return;
    char const *id = rail.items[shown[index]].id;
    command_rail::Shortcut const *s = command_rail::find(id);
    fprintf(stderr, "host: rail %s tapped\n", id);
    if (!strcmp(id, "fire")) press_toggle(kFireToggle);
    else if (!strcmp(id, "move")) press_toggle(1);
    else if (!strcmp(id, "add")) press_toggle(kAddToggle);
    else if (!strcmp(id, "amove")) press_toggle(kAttackMove);
    else if (!strcmp(id, "deploy")) press_key(SDLK_D, SDL_SCANCODE_D, "D (Deploy)");
    else if (!strcmp(id, "guard")) press_toggle(kGuardItem);
    else if (!strcmp(id, "keys")) press_toggle(kKeysToggle);
    else if (!strcmp(id, "esc")) press_toggle(kEscItem);
    else if (s && s->kind == command_rail::Kind::Command && s->command) queue_command(s->command);
}
void draw_rail(float density)
{
    hostos::Rect r = rail_rect();
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    SDL_FRect box = {(float)(r.x * density), (float)(r.y * density), (float)(r.w * density), (float)(r.h * density)};
    SDL_SetRenderDrawColor(renderer, 16, 21, 18, (Uint8)rail.opacity);   // the player's opacity
    SDL_RenderFillRect(renderer, &box);
    SDL_SetRenderDrawColor(renderer, 0x38, 0x48, 0x3F, (Uint8)rail.opacity);
    SDL_RenderRect(renderer, &box);
// The top grip moves the rail and toggles collapse on tap.
    {
        float scale = density;
        SDL_SetRenderScale(renderer, scale, scale);
        SDL_RenderDebugText(renderer, (float)((r.x + 6) * density / scale), (float)((r.y + 5) * density / scale),
                            rail.collapsed ? "RAIL +" : "RAIL -");
        SDL_SetRenderScale(renderer, 1, 1);
    }
    unsigned char cr = (rail.color >> 16) & 0xFF, cg = (rail.color >> 8) & 0xFF, cb = rail.color & 0xFF;
    // Bottom-right resize handle, including while collapsed. The 18-point touch target
    // stays large enough at the minimum rail scale.
    SDL_SetRenderDrawColor(renderer, cr, cg, cb, (Uint8)rail.opacity);
    for (int line = 0; line < 3; ++line) {
        float inset = (float)(5 + line * 4);
        SDL_RenderLine(renderer, (float)((r.x + r.w - inset) * density), (float)((r.y + r.h - 2) * density),
                       (float)((r.x + r.w - 2) * density), (float)((r.y + r.h - inset) * density));
    }
    if (rail.collapsed) { SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE); return; }
    std::vector<int> const &shown = rail_visible();
    double tile = rail_tile_height(), gap = 4 * rail_ui();
    for (int row = 0; row < rail_rows(); ++row) {
        int index = rail_scroll + row;
        if (index >= (int)shown.size()) break;
        command_rail::Shortcut const *s = command_rail::find(rail.items[shown[index]].id);
        if (!s) continue;
        double ty = r.y + rail_grip() + 4 + row * (tile + gap);
        SDL_FRect t = {(float)((r.x + 4) * density), (float)(ty * density),
                       (float)((r.w - 8) * density), (float)(tile * density)};
        bool on = false;
        for (int i = 0; i < kToggleCount; ++i)
            if (!strcmp(toggles[i].label, s->label)) on = toggles[i].on;
        if (on) {
            SDL_SetRenderDrawColor(renderer, cr, cg, cb, (Uint8)rail.opacity);
            SDL_RenderFillRect(renderer, &t);
        } else {
            SDL_SetRenderDrawColor(renderer, cr, cg, cb, (Uint8)rail.opacity);
            SDL_RenderRect(renderer, &t);
        }
        // The label follows the tile: zoom and the rail's own footprint scale.
        float text_scale = density * (0.75f + 0.25f * rail.zoom / 100.0f) * (float)rail_scale() * (float)rail_ui();
        SDL_SetRenderScale(renderer, text_scale, text_scale);
        SDL_RenderDebugText(renderer, (float)((r.x + 8) * density / text_scale),
                            (float)((ty + tile / 2 - 4) * density / text_scale), s->label);
        SDL_SetRenderScale(renderer, 1, 1);
    }
    // A small scrollbar when the shortcuts do not all fit: the thumb shows where the
    // view is in the list (the body drag scrolls it).
    int total = (int)shown.size(), rows = rail_rows();
    if (total > rows) {
        double track_y = r.y + rail_grip() + 4;
        double track_h = rows * (tile + gap) - gap;
        double thumb_h = track_h * rows / total;
        if (thumb_h < 12) thumb_h = 12;
        int max_scroll = total - rows;
        double thumb_y = track_y + (track_h - thumb_h) * (max_scroll > 0 ? (double)rail_scroll / max_scroll : 0);
        SDL_SetRenderDrawColor(renderer, 0x38, 0x48, 0x3F, (Uint8)(rail.opacity * 3 / 4));
        SDL_FRect track = {(float)((r.x + r.w - 3) * density), (float)(track_y * density),
                           (float)(2 * density), (float)(track_h * density)};
        SDL_RenderFillRect(renderer, &track);
        SDL_SetRenderDrawColor(renderer, cr, cg, cb, (Uint8)rail.opacity);
        SDL_FRect thumb = {(float)((r.x + r.w - 4) * density), (float)(thumb_y * density),
                           (float)(4 * density), (float)(thumb_h * density)};
        SDL_RenderFillRect(renderer, &thumb);
    }
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
}
// The toggles' places in window points (the Mac's drawn controls, tests): a column at the
// usable part's left edge in play; the floating Skip button at its top right, Keys at its top
// left (keys_rect; never shown with the toolbar).
// The Keys controls are not shown with touch_auto (lane L13: no on-screen keyboard to raise).
bool keys_hidden(int i) { return touch_auto && (i == kKeysToggle || i == kKeysButton); }
hostos::Rect toggle_rect(int i)
{
    const double k = units_per_point();
    double size = 44 * k, gap = 6 * k, edge = 6 * k;
    if (i == kKeysButton) return keys_rect();
    if (i < 0) return hostos::Rect{usable.x + usable.w - edge - 2 * size, usable.y + edge, 2 * size, size};
    int slot = touch_auto && i > kKeysToggle ? i - 1 : i;     // no gap where Keys is not shown
    return hostos::Rect{usable.x + edge, usable.y + edge + slot * (size + gap), size, size};
}
// The drawn controls shown now: the toggles (play), or one floating button (-2, -3).
int shown_buttons(int *first)
{
    if (controls == Controls::play) return *first = 0, 0;   // in play the rail draws the shortcuts
    if (controls == Controls::menu) return *first = kKeysButton, keys_hidden(kKeysButton) ? 0 : 1;
    if (controls == Controls::movie) return *first = kSkipButton, 1;
    return *first = 0, 0;
}
// The drawn control under a window point (an item, kSkipButton, kKeysButton), or -1.
int toggle_at(float wx, float wy)
{
    if (!touch_ui || system_toolbar) return -1;
    int first = 0, count = shown_buttons(&first);
    for (int k = 0; k < count; ++k) {
        int i = first + k;
        if (keys_hidden(i)) continue;
        hostos::Rect r = toggle_rect(i);
        if (wx >= r.x && wx < r.x + r.w && wy >= r.y && wy < r.y + r.h) return i;
    }
    return -1;
}

void *create_window(const char *title, int width, int height)
{
    if (!renderer) {
        // Resizable, HiDPI (the renderer draws in device pixels; the picture
        // keeps its aspect, letterboxed).
        SDL_SetHint(SDL_HINT_VIDEO_MAC_FULLSCREEN_SPACES, "0");
        // The click that brings the window to the front also reaches the game, as on Windows
        // (WM_MOUSEACTIVATE answered MA_ACTIVATE): a click on the lobby's name field with
        // another app in front was lost (Scout1223).
        SDL_SetHint(SDL_HINT_MOUSE_FOCUS_CLICKTHROUGH, "1");
        // A window the app made already (iOS: the import's; ra2_sdl_host_use_window) is the game's.
        if (window) SDL_SetWindowTitle(window, title);
        else window = SDL_CreateWindow(title, width, height, SDL_WINDOW_HIGH_PIXEL_DENSITY | SDL_WINDOW_RESIZABLE);
#ifdef __ANDROID__
        const char *forced_drv = getenv("RA2_NATIVE_RENDERER");
        if (!forced_drv || !*forced_drv) forced_drv = getenv("SDL_RENDER_DRIVER");
        if (window) {
            if (forced_drv && *forced_drv) {
                renderer = SDL_CreateRenderer(window, forced_drv);
            } else {
                // Prefer OpenGL ES 2 on Android so Mali-G52 / Vulkan 1.0-1.1 drivers never hit
                // Vulkan swapchain/pipeline failures; fall back to SDL's default if unavailable.
                renderer = SDL_CreateRenderer(window, "opengles2");
                if (!renderer) {
                    fprintf(stderr, "host: opengles2 renderer unavailable (%s), falling back to default\n",
                            SDL_GetError());
                    renderer = SDL_CreateRenderer(window, nullptr);
                }
            }
            if (renderer)
                fprintf(stderr, "host: renderer=%s\n", SDL_GetRendererName(renderer));
            else
                fprintf(stderr, "host: SDL_CreateRenderer failed: %s\n", SDL_GetError());
        }
#else
        renderer = window ? SDL_CreateRenderer(window, nullptr) : nullptr;
#endif
        if (renderer) {
            ra2_enhancements_start();     // the saved enhancement settings (off by default)
            hostos::loading_progress(15, "Starting game engine\xe2\x80\xa6");
        }
        if (window) {
            SDL_SetWindowMinimumSize(window, 320, 240);
            fit_window(width, height);
            if (renderer && ra2port::mod_dir() && *ra2port::mod_dir()) {
                void present_now(const void *pixels, int width, int height, int pitch);
                present_now(nullptr, 0, 0, 0);
            }
            // RA2_NATIVE_WINDOW_SIZE=<w>x<h> (tests): the window at that size in points afterwards,
            // as a player's resize would leave it (widescreen's ctest).
            if (const char *v = getenv("RA2_NATIVE_WINDOW_SIZE")) {
                int ww = 0, wh = 0;
                if (sscanf(v, "%dx%d", &ww, &wh) == 2 && ww > 0 && wh > 0) {
                    SDL_SetWindowSize(window, ww, wh);
                    window_resized_ms = SDL_GetTicks();
                }
            }
            if (want_fullscreen) set_fullscreen(true);
            // Ask for the focus at once: a Windows program's first window is
            // active (user32 sends the game WM_ACTIVATEAPP when it is shown),
            // and the game's start-up waits while it is not (Scout1209).
            SDL_RaiseWindow(window);
        }
        if (!deferred_lock) deferred_lock = SDL_CreateMutex();
        // The game picture fills the usable part of the window, aspect kept (update_layout);
        // mouse positions convert to the game's pixels through it.
        pic_w = width;
        pic_h = height;
        layout_dirty = true;
        // Text input (WM_CHAR) from a keyboard; not where it would raise the on-screen
        // keyboard over the game (iOS, Scout1247).
        if (!SDL_HasScreenKeyboardSupport()) SDL_StartTextInput(window);
        // Linux (lane L13): a touch screen present now is said; the touch controls wait for its
        // first touch (touch_at_first_touch). One plugged in later is found by that touch too.
        if (touch_at_first_touch && !touch_ui) {
            int devices = 0;
            SDL_TouchID *ids = SDL_GetTouchDevices(&devices);
            for (int d = 0; d < devices; ++d)
                if (SDL_GetTouchDeviceType(ids[d]) == SDL_TOUCH_DEVICE_DIRECT) {
                    const char *name = SDL_GetTouchDeviceName(ids[d]);
                    fprintf(stderr, "host: touch screen %s: the touch controls come on at its first touch\n", name ? name : "(no name)");
                }
            SDL_free(ids);
        }
    }
    return window;
}

// Cmd+Q, the app menu's Quit, the window's close button (README "Mac app").
// Not WM_CLOSE: the original ignores the close command (Windows_Procedure
// 0x007375A0 answers WM_SYSCOMMAND SC_CLOSE with 0) and a WM_CLOSE reaching
// DefWindowProc destroys the main window under the running game, which then
// waits for ever. The host ends the game itself: after a game has run, the app
// asks first; the settings are saved (ra2_native_save_settings, RA2.INI) and
// the process ends. Without the exit-time destructors: the game's threads (the
// mouse timer, audio) still run and used a destroyed mutex under exit(0)
// ("mutex lock failed", an abort); Windows' ExitProcess stops them first.
void quit()
{
    fprintf(stderr, "host: quit requested\n");
    // Scripted runs (--input-script) quit without asking.
    const char *scripted = getenv("RA2_NATIVE_INPUT_SCRIPT");
    if (app_mode && ra2port_last_frame() > 0 && !(scripted && *scripted)) {
        bool was_fullscreen = is_fullscreen();
        if (was_fullscreen) set_fullscreen(false);
        const SDL_MessageBoxButtonData buttons[] = {
            {SDL_MESSAGEBOX_BUTTON_RETURNKEY_DEFAULT, 0, "Quit"},
            {SDL_MESSAGEBOX_BUTTON_ESCAPEKEY_DEFAULT, 1, "Cancel"},
        };
        const SDL_MessageBoxData box = {SDL_MESSAGEBOX_WARNING, window, "RA2",
                                        "Quit the game?\n\nA game in progress is not saved.", 2, buttons, nullptr};
        int pressed = 0;
        if (SDL_ShowMessageBox(&box, &pressed) && pressed != 0) {
            fprintf(stderr, "host: quit cancelled\n");
            if (was_fullscreen) set_fullscreen(true);
            return;
        }
    }
    ra2_native_save_settings();
    if (before_exit) before_exit();
    fprintf(stderr, "host: quitting\n");
    ra2port_coverage_dump();     // port/src/run_progress.cpp: a coverage build's dump (_exit skips it)
    fflush(nullptr);
    _exit(0);
}

void play_timed();
void present_now(const void *pixels, int width, int height, int pitch);
void forget_present_period();
// A present asked for off the main thread (the game's mouse timer thread:
// WWMouseClass::Low_Hide_Mouse unlocks the primary surface) is deferred to the
// main thread: SDL's renderer (Metal) is not thread-safe, and two threads
// encoding at once aborted with "commit command buffer with uncommitted
// encoder" (Scout1125, M15). The surface's pixels stay put, so the main thread
// presents them as they are then, at its next present or event pump.
void present_deferred()
{
    // USER32 holds presents while the game redraws its menu after a focus change (until
    // the dialogs have repainted).
    if (ra2port_presents_held && ra2port_presents_held()) return;
    if (!deferred_pending.exchange(false)) return;
    // A start-up load presents without pumping events (Yuri's Revenge's loading screen after its
    // intro): the touch controls follow the picture shown (lane Y14).
    show_controls();
    Deferred d;
    SDL_LockMutex(deferred_lock);
    d = deferred;
    SDL_UnlockMutex(deferred_lock);
    present_now(d.pixels, d.width, d.height, d.pitch);
}
// A trackpad's tap (tap to click) sends the button down and up together, in
// one event pump: the game then read the press from its queue while
// WWKeyboardClass::Down (0x00532890, GetAsyncKeyState) already reported the
// button up, and the click was lost: no unit could be selected, moved or
// deployed with taps (user report 2026-11-09, trackpad). A mouse's click, or a
// trackpad's physical one, holds the button for several frames. A release that
// comes before the game has run two frames with the button down (or within
// 50 ms where no frames run, the menus) is held back until then (Scout1209).
struct HeldButton { int down_frame = 0; Uint64 down_ms = 0; bool release_pending = false; float x = 0, y = 0; };
HeldButton held[2];   // left, right
bool button_down[2];  // the game was told the button is down (and not yet up)
void press_button(int b, float x, float y)
{
    button_down[b] = true;
    ra2port::set_key_state(b ? 0x02 : 0x01, true);
    ra2port::post_message(ra2port::main_window(), b ? 0x0204 : 0x0201, 0, mouse_lparam(x, y));   // WM_RBUTTONDOWN / WM_LBUTTONDOWN
}
void release_button(int b)
{
    held[b].release_pending = false;
    button_down[b] = false;
    ra2port::set_key_state(b ? 0x02 : 0x01, false);
    ra2port::post_message(ra2port::main_window(), b ? 0x0205 : 0x0202, 0, mouse_lparam(held[b].x, held[b].y));   // WM_RBUTTONUP / WM_LBUTTONUP
}
// The game has seen the button held: two game frames ran since the press, or
// none ran for 50 ms (the menus read the queue only).
bool seen_held(int b)
{
    int frames = ra2port_last_frame() - held[b].down_frame;
    return frames >= 2 || (frames == 0 && SDL_GetTicks() - held[b].down_ms >= 50);
}
void release_held_buttons()
{
    for (int b = 0; b < 2; ++b)
        if (held[b].release_pending && seen_held(b)) release_button(b);
}

// RA2_NATIVE_NSEVENT_KEYS="<ms>:<text>[;<ms>:<text>...]" (test scaffolding, Scout1223): at that
// many milliseconds after start the host posts key-down and key-up events for each character
// ('<' is Backspace, '|' Return; a text "@X,Y" is a left click at game pixel X, Y) into the
// application's own event queue (hostos::post_system_keys/_click: AppKit events on the Mac), so
// they take the real keyboard's path (NSApplication sendEvent, SDL's key handling and text input)
// without the Accessibility permission that posting system keyboard events needs.
void post_nsevent_keys()
{
    struct Group { Uint64 ms; std::string text; };
    static std::vector<Group> groups;
    static bool parsed = false;
    if (!parsed) {
        parsed = true;
        const char *env = getenv("RA2_NATIVE_NSEVENT_KEYS");
        for (const char *p = env; p && *p;) {
            char *end = nullptr;
            Uint64 ms = strtoull(p, &end, 10);
            if (!end || *end != ':') break;
            const char *t = end + 1, *stop = strchr(t, ';');
            groups.push_back({ms, std::string(t, stop ? (size_t)(stop - t) : strlen(t))});
            p = stop ? stop + 1 : nullptr;
        }
    }
    if (groups.empty() || !window || SDL_GetTicks() < groups.front().ms) return;
    std::string text = groups.front().text;
    groups.erase(groups.begin());
    void *native = SDL_GetPointerProperty(SDL_GetWindowProperties(window), SDL_PROP_WINDOW_COCOA_WINDOW_POINTER, nullptr);
    if (!native) return;
    if (text[0] == '@') {
        // "@X,Y": a left click at game pixel X, Y.
        float gx = 0, gy = 0, wx = 0, wy = 0;
        if (sscanf(text.c_str() + 1, "%f,%f", &gx, &gy) != 2 || !renderer) return;
        game_to_window(gx, gy, &wx, &wy);
        SDL_WarpMouseInWindow(window, wx, wy);   // AppKit reads the pointer's own position for the click
        if (hostos::post_system_click(native, wx, wy))
            fprintf(stderr, "nsevent-keys: clicked %g,%g (window %g,%g)\n", gx, gy, wx, wy);
        return;
    }
    if (hostos::post_system_keys(native, text.c_str())) fprintf(stderr, "nsevent-keys: posted \"%s\"\n", text.c_str());
}

void mouse_move(float x, float y)
{
    pointer_x = x;
    pointer_y = y;
    // MK_LBUTTON / MK_RBUTTON as Windows sends them. A control that follows a drag reads the button from
    // these flags rather than from the capture alone, and one of the game's own does: its trackbar
    // subclass (OwnerDraw::Trackbar_Proc, ownrdraw.cpp) falls through from WM_MOUSEMOVE into its
    // WM_LBUTTONUP case when MK_LBUTTON is clear, which drops the capture and ends the drag. With a bare
    // 0 every slider drag died at the first motion, so a slider could only be jumped to by clicking it --
    // on every platform, since this host is shared. The flags are the same ones press_button feeds
    // set_key_state, so the game's GetKeyState and its message flags now agree.
    WPARAM keys = (button_down[0] ? 0x0001 : 0) | (button_down[1] ? 0x0002 : 0);
    ra2port::post_message(ra2port::main_window(), 0x0200, keys, mouse_lparam(x, y));
}
// The pointer left the window, or the window was minimised (lane P48, codex1's Windows recheck: "the map goes black
// after a window size change"). The game reads its cursor where the last motion put it, and a pointer that leaves
// the window sends no more motion: leaving across the title bar to the window's controls (maximise, restore,
// minimise) or the taskbar, its last point lay on the picture's edge (the window's edge row, or clamp_to_picture's
// hold), and ScrollClass::Scroll_Edge (scroll.cpp: x <= 0, y <= 0, the last column or row) scrolled the map on every
// frame until the pointer came back: into the unrevealed corner of the map, black, the sidebar untouched, and a save
// made then kept that view. The original never met it: its full-screen window held the mouse (ClipCursor) and
// windowed mode was a debug option. Now the cursor is held one pixel inside the edges while the pointer is
// away; its next motion in the window puts it back. In full screen the pointer cannot leave (the display's edges
// still scroll), so a deliberate edge scroll is only lost by a pointer pushed past a window's edge.
void hold_cursor_off_edges(const char *why)
{
    if ((touch_ui && !touch_auto) || tex_w < 3 || tex_h < 3 || !ra2port::main_window()) return;
    float x = SDL_clamp(pointer_x, 1.0f, (float)(tex_w - 2)), y = SDL_clamp(pointer_y, 1.0f, (float)(tex_h - 2));
    if (x == pointer_x && y == pointer_y) return;
    fprintf(stderr, "host: %s: the game's cursor held off the edge (%.0f,%.0f to %.0f,%.0f)\n", why, pointer_x, pointer_y, x, y);
    mouse_move(x, y);
}
void mouse_button(int b, bool down, float x, float y)
{
    if (down) {
        if (held[b].release_pending) release_button(b);   // a second tap before the first was seen
        held[b].down_frame = ra2port_last_frame();
        held[b].down_ms = SDL_GetTicks();
        press_button(b, x, y);
    } else if (!seen_held(b)) {
        // Released before the game saw the button held: kept down until it has.
        held[b].release_pending = true;
        held[b].x = x;
        held[b].y = y;
    } else {
        held[b].x = x;
        held[b].y = y;
        release_button(b);
    }
}

// The background time of a network game (lane C22). RA2_NATIVE_TEST_BACKGROUND_SECONDS=<n> (tests):
// a background with n seconds of it, counted by the host's clock, where the system has none (the
// Mac, scripted `background` lines).
const double test_background_seconds = getenv("RA2_NATIVE_TEST_BACKGROUND_SECONDS") ? atof(getenv("RA2_NATIVE_TEST_BACKGROUND_SECONDS")) : -1;
Uint64 background_since_ms = 0;
bool background_asked = false;    // the system gave background time (or the test's)
bool background_time_begin()
{
    background_since_ms = SDL_GetTicks();
    if (test_background_seconds >= 0) return true;
    return hostos::background_task_begin("RA2 network game");
}
double background_time_left()
{
    if (test_background_seconds >= 0) return test_background_seconds - (SDL_GetTicks() - background_since_ms) / 1000.0;
    return hostos::background_time_remaining();
}
bool background_time_up()
{
    if (test_background_seconds >= 0) return background_time_left() <= 0;
    return hostos::background_task_expired();
}
void update_pause();
// Each pass of the host's event pump: a network game running on in the background leaves the
// session when its background time is nearly up (or was never given, or has run out), runs on
// kLeaveRunMs for the EXIT to be sent, then holds as any background does.
void background_tick()
{
    if (!background_runs) return;
    Uint64 now = SDL_GetTicks();
    if (!background_leaving) {
        double left = background_time_left();
        bool in_game = ra2_native_network_game() && ra2_enh_game_in_play();
        if (!(background_time_up() || (left >= 0 && left < kLeaveSeconds) || !background_asked)) return;
        background_leaving = true;
        background_leave_ms = now;
        if (in_game && ra2_native_leave_network_game()) {
            fprintf(stderr, "host: background time nearly up (%.1f s left): left the network game, holding in %llu ms\n", left,
                    (unsigned long long)kLeaveRunMs);
            return;
        }
        fprintf(stderr, "host: background time nearly up (%.1f s left): holding\n", left);
    } else if (now - background_leave_ms < kLeaveRunMs && ra2_native_network_game()) {
        return;
    }
    background_runs = false;
    update_pause();
}

// The host pause's reasons combined (Scout1248): the background (iOS), the focus lost
// (settled), folded, an audio interruption.
void update_pause()
{
    bool want = (in_background && !background_runs) || focus_paused || folded || audio_interrupted;
    if (want != ra2port::pause_requested())
        fprintf(stderr, "host: pause %s (background %d focus %d folded %d audio %d)\n", want ? "on" : "off",
                in_background && !background_runs, focus_paused, folded, audio_interrupted);
    ra2port::request_pause(want);
    // Held in the background: the background time asked for a network game goes back (lane C22).
    if (want && in_background) hostos::background_task_end();
}

// Touch gestures out (touch.hpp): the same mouse, pan and wheel paths as the mouse's.
extern "C" int ra2port_menu_shown(void);   // port/src/user32.cpp: a menu dialog is up
void touch_pan(float dx, float dy, float x, float y)
{
    // Over a menu (no game frames run, so the frame's pan never comes) a swipe turns the
    // wheel of the list under the finger, as a trackpad's two fingers do: 40 pixels a
    // line, the list following the finger (Scout1295: Customize Battle's map list could
    // not show the maps past its first page on a touch screen).
    if (ra2port_menu_shown()) {
        static float menu_wheel = 0;
        static Uint64 menu_last_ms = 0;
        Uint64 now = SDL_GetTicks();
        if (now - menu_last_ms > 250) menu_wheel = 0;
        menu_last_ms = now;
        pointer_x = x;
        pointer_y = y;
        menu_wheel += dy;
        HWND w = ra2port::main_window();
        for (; menu_wheel >= 40 || menu_wheel <= -40; menu_wheel += menu_wheel > 0 ? -40 : 40) {
            int delta = menu_wheel > 0 ? -120 : 120;
            ra2port::post_message(w, 0x020A, (WPARAM)((delta & 0xFFFF) << 16), mouse_lparam(x, y));
        }
        return;
    }
    if (pan_last_ms && SDL_GetTicks() - pan_last_ms > 250) pan_dx = pan_dy = pan_wheel = 0;
    pointer_x = x;
    pointer_y = y;
    pan_dx += dx;
    pan_dy += dy;
    pan_last_ms = SDL_GetTicks();
}
void touch_wheel(int notches, float x, float y)
{
    int delta = notches * 120;
    ra2port::post_message(ra2port::main_window(), 0x020A, (WPARAM)((delta & 0xFFFF) << 16), mouse_lparam(x, y));
}
// A touch drag after its press (the selection box): the moves wait until the game has
// seen the button held (seen_held), as a mouse's press lasts frames before it moves;
// the game took a press and an immediate move as a click where the finger lifted.
bool touch_move_waiting = false;
float touch_move_x = 0, touch_move_y = 0;
void touch_moves_due();
// A touch presses where the pointer was not a moment before (a mouse is already there when
// it clicks). The game reads the pointer twice: the press message's own position
// (ScrollClass::Message_Handler 0x0066A400: the right press point, the left band start) and,
// every frame while the button is held, WWMouseClass's position (Scroll_AI 0x0066A290),
// which only the mouse thread updates from the cursor, every 16 ms (Mouse_Thread 0x00771900,
// Process_Mouse 0x00773400). A press read before that thread had seen the move met the
// pointer's old position in Scroll_AI: a right press became a coast-scroll drag
// (Scroll_Coast 0x0066A7A0 allows GetSystemMetrics(SM_CXDRAG) * 2 pixels, none here), so its
// release did not deselect (lane C8, user report: a two-finger tap did not deselect); a left
// press became a selection band (Mouse_Left_Held, more than 4 pixels), so the release
// selected instead of ordering, and with Shift held (attack-move's Ctrl+Shift) nothing was
// ordered (user report: A-Move did nothing). A press after a move therefore waits
// kPointerSeenMs, and the gesture's later moves and buttons wait behind it in order.
constexpr Uint64 kPointerSeenMs = 40;   // two and a half mouse-thread periods
struct TouchOut { bool button; int b; bool down; float x, y; };
std::vector<TouchOut> touch_queue;
Uint64 pointer_moved_ms = 0;            // when a touch last moved the pointer (0: not since)
float pointer_posted_x = -1, pointer_posted_y = -1;
bool press_waits(TouchOut const &o)
{
    return o.button && o.down && pointer_moved_ms && SDL_GetTicks() - pointer_moved_ms < kPointerSeenMs;
}
void touch_button_now(int b, bool down, float x, float y);
void touch_move_now(float x, float y);
void touch_queue_due()
{
    size_t n = 0;
    for (; n < touch_queue.size() && !press_waits(touch_queue[n]); ++n) {
        TouchOut o = touch_queue[n];
        if (o.button) touch_button_now(o.b, o.down, o.x, o.y);
        else touch_move_now(o.x, o.y);
    }
    touch_queue.erase(touch_queue.begin(), touch_queue.begin() + n);
}
void touch_button(int b, bool down, float x, float y)
{
    TouchOut o = {true, b, down, x, y};
    if (touch_queue.empty() && !press_waits(o)) { touch_button_now(b, down, x, y); return; }
    if (touch_queue.empty()) fprintf(stderr, "touch: %s press waits for the pointer\n", b ? "right" : "left");
    touch_queue.push_back(o);
}
void touch_move(float x, float y)
{
    if (touch_queue.empty()) { touch_move_now(x, y); return; }
    touch_queue.push_back({false, 0, false, x, y});
}
// The left button's last press came from a touch (a tap or the selection box), not a mouse (lane
// C18): link/native_modern_controls.cpp asks it (ra2_host_touch_click) for the touch-only rule
// that a tap on a unit of another player-controlled house selects it.
bool left_press_touch = false;
// A click on the map, by a finger or the Apple Pencil, ends the one-shot modes (release_modes).
void release_modes_after_click(float x)
{
    if (controls != Controls::play || x >= pic_w - 168) return;
    if (!oneshot_orders) return;
    if (toggles[kAttackMove].on || toggles[kFireToggle].on || toggles[kMoveToggle].on) mode_release_ms = SDL_GetTicks() + kModeReleaseMs;
}
// The Apple Pencil's cursor stays a pixel inside the picture: its hover over a letterbox bar or
// the screen's rim, or its last point as it left hover range, would rest on the edge row that
// ScrollClass::Scroll_Edge scrolls from, and the map would scroll on its own. Fingers pan instead.
void hold_pen_off_edges(float &x, float &y)
{
    if (tex_w < 3 || tex_h < 3) return;
    x = SDL_clamp(x, 1.0f, (float)(tex_w - 2));
    y = SDL_clamp(y, 1.0f, (float)(tex_h - 2));
}
void touch_button_now(int b, bool down, float x, float y)
{
    if (b == 0 && down) left_press_touch = true;
    if (b == 0 && !down && left_press_touch) release_modes_after_click(x);
    if (!down && touch_move_waiting) {          // the drag's last move before its release
        touch_move_waiting = false;
        pointer_posted_x = touch_move_x;
        pointer_posted_y = touch_move_y;
        mouse_move(touch_move_x, touch_move_y);
    }
    fprintf(stderr, "touch: %s %s at %.0f,%.0f\n", b ? "right" : "left", down ? "down" : "up", x, y);
    mouse_button(b, down, x, y);
}
void touch_pan_logged(float dx, float dy, float x, float y)
{
    static Uint64 last = 0;
    if (SDL_GetTicks() - last > 500) fprintf(stderr, "touch: pan from %.0f,%.0f\n", x, y);
    last = SDL_GetTicks();
    touch_pan(dx, dy, x, y);
}
void touch_wheel_logged(int notches, float x, float y)
{
    fprintf(stderr, "touch: wheel %+d at %.0f,%.0f\n", notches, x, y);
    touch_wheel(notches, x, y);
}
bool left_down_unseen()
{
    return button_down[0] && !seen_held(0);
}
void touch_move_now(float x, float y)
{
    if (left_down_unseen()) {
        touch_move_waiting = true;
        touch_move_x = x;
        touch_move_y = y;
        return;
    }
    touch_move_waiting = false;
    if (x != pointer_posted_x || y != pointer_posted_y) pointer_moved_ms = SDL_GetTicks();
    pointer_posted_x = x;
    pointer_posted_y = y;
    mouse_move(x, y);
}
void touch_moves_due()
{
    if (touch_move_waiting && !left_down_unseen()) touch_move_now(touch_move_x, touch_move_y);
    touch_queue_due();
}
bool zoom_at(double factor, float wx, float wy);
void touch_zoom(float scale, float wx, float wy) { zoom_at(scale, wx, wy); }
// The command-bar team button (1-3) under a game pixel, else 0 (lane Y15: a hold there sets the
// team): each game answers from its TabClass buttons (native/link/app_hooks.cpp,
// native/yr/glue/yr_app_hooks.cpp); the weak default has no bar.
extern "C" __attribute__((weak)) int ra2_native_team_button_at(int, int) { return 0; }
int touch_team_button(float x, float y)
{
    if (ra2port_menu_shown() || !ra2_enh_game_in_play()) return 0;
    return ra2_native_team_button_at((int)x, (int)y);
}
// The command bar's tap zones (lane P108; the player's Duo: the bar's icons are ~30-40 game pixels apart
// in a bar 32 rows tall, and taps missed them): a tap that lands on none of the bar's buttons but within
// half a button's height of them (above, into the map, and to either side), or anywhere below them in
// the bar, is moved to the middle of the nearest button, at most one button's height away. Above the
// buttons only when the click there would take no unit, infantry, aircraft or building (they come first). Measured in
// window points, so map zoom (the bar keeps the base scale while the view is zoomed), the render scale
// and Game interface size leave the zones the size of the buttons as shown. The buttons and the object
// test are the game's (ra2_native_command_bar_buttons, ra2_native_object_at: ra2/glue/tab_native.inc,
// zoom_native.inc; yr/glue/yr_app_hooks.cpp); the weak defaults have no bar. Touch only: the mouse's
// clicks are the original's. Not an Enhancements row: it changes where a touch lands, not what the
// game does with a click (the original had no touch input to keep).
extern "C" __attribute__((weak)) int ra2_native_command_bar_buttons(int *, int) { return 0; }
extern "C" __attribute__((weak)) int ra2_native_object_at(int, int) { return 0; }
bool touch_snap(float *x, float *y)
{
    if (ra2port_menu_shown() || !ra2_enh_game_in_play() || *x >= pic_w - kSidebarWidth) return false;
    constexpr int kMaxButtons = 16;
    int r[4 * kMaxButtons];
    int n = ra2_native_command_bar_buttons(r, kMaxButtons);
    if (n <= 0) return false;
    float tx = 0, ty = 0;
    game_to_window(*x, *y, &tx, &ty);
    struct Box { float x0, y0, x1, y1; } box[kMaxButtons];
    float size = 0, top = 1e9f, bottom = -1e9f, left = 1e9f, right = -1e9f;
    for (int i = 0; i < n; ++i) {
        const int *b = r + 4 * i;
        if (b[2] <= 1 || b[3] <= 1) { box[i] = {0, 0, -1, -1}; continue; }
        float ax = 0, ay = 0, bx = 0, by = 0;
        game_to_window((float)b[0], (float)b[1], &ax, &ay);
        game_to_window((float)(b[0] + b[2] - 1), (float)(b[1] + b[3] - 1), &bx, &by);
        float px = (bx - ax) / (b[2] - 1), py = (by - ay) / (b[3] - 1);   // window points per game pixel
        box[i] = {ax, ay, ax + b[2] * px, ay + b[3] * py};
        if (tx >= box[i].x0 && tx < box[i].x1 && ty >= box[i].y0 && ty < box[i].y1) return false;   // on a button: the game's
        size = SDL_max(size, box[i].y1 - box[i].y0);
        top = SDL_min(top, box[i].y0);
        bottom = SDL_max(bottom, box[i].y1);
        left = SDL_min(left, box[i].x0);
        right = SDL_max(right, box[i].x1);
    }
    if (size <= 0) return false;
    static int logged[4] = {-1, -1, -1, -1};
    if (logged[0] != n || logged[1] != r[0] || logged[2] != r[4 * (n - 1)] || logged[3] != (int)size) {
        logged[0] = n, logged[1] = r[0], logged[2] = r[4 * (n - 1)], logged[3] = (int)size;
        char list[512];
        int used = 0;
        for (int i = 0; i < n && used < (int)sizeof list - 40; ++i)
            used += snprintf(list + used, sizeof list - used, " %d,%d %dx%d", r[4 * i], r[4 * i + 1], r[4 * i + 2], r[4 * i + 3]);
        fprintf(stderr, "touch: command bar buttons (game pixels):%s; zones from %.1f points (the button height)\n", list, size);
    }
    float margin = size / 2;
    if (tx < left - margin || tx > right + margin || ty < top - margin) return false;
    int best = -1;
    float best_d = 0;
    for (int i = 0; i < n; ++i) {
        if (box[i].x1 <= box[i].x0) continue;
        float dx = SDL_max(SDL_max(box[i].x0 - tx, tx - box[i].x1), 0.0f);
        float dy = SDL_max(SDL_max(box[i].y0 - ty, ty - box[i].y1), 0.0f);
        if (ty > bottom) dy = 0;   // below the buttons, still the bar: only across counts
        float d = sqrtf(dx * dx + dy * dy);
        if (best < 0 || d < best_d) { best = i; best_d = d; }
    }
    if (best < 0 || best_d > size) return false;
    if (int kind = ty < top ? ra2_native_object_at((int)*x, (int)*y) : 0) {
        fprintf(stderr, "touch: tap at %.0f,%.0f near the command bar is on an object (RTTI %d): not snapped\n", *x, *y, kind - 1);
        return false;
    }
    const int *b = r + 4 * best;
    *x = (float)(b[0] + b[2] / 2);
    *y = (float)(b[1] + b[3] / 2);
    return true;
}
const touch::Output touch_out = {touch_move, touch_button, touch_pan_logged, touch_wheel_logged, touch_zoom,
                                 touch_team_button, touch_snap};

// Apple Pencil Pro squeezes (hostos::pencil_squeeze_watch; user request). A squeeze let go with the tip
// off the screen is a right click where the pencil hovers. With the tip on the screen while squeezed the
// pencil's drag scrolls as a finger's swipe does (the map, the sidebar's list, a menu's list), and a
// squeezed tap with no drag is a right click there. Unsqueezed, the pencil stays the mouse: a tap is the
// left click, a drag the selection box.
bool squeeze_held = false, squeeze_used = false;
bool pen_scroll = false, pen_scroll_moved = false;
float pen_x0 = 0, pen_y0 = 0, pen_last_x = 0, pen_last_y = 0, pen_wheel_rest = 0;
float pen_hover_x = -1, pen_hover_y = -1;   // the pencil's last point (game pixels; -1: none yet)
void pen_right_click(float x, float y)
{
    hold_pen_off_edges(x, y);
    fprintf(stderr, "pencil: right click at %.0f,%.0f\n", x, y);
    touch_move(x, y);
    touch_button(1, true, x, y);
    touch_button(1, false, x, y);
}
void pencil_squeezed(int phase, bool hovering, double wx, double wy)
{
    if (phase == 0) {
        squeeze_held = true;
        squeeze_used = pen_scroll;
        fprintf(stderr, "pencil: squeeze\n");
        return;
    }
    if (phase == 1) return;
    bool was = squeeze_held;
    squeeze_held = false;
    if (phase != 2 || !was || squeeze_used || pen_scroll) return;
    float x = pen_hover_x, y = pen_hover_y;
    if (hovering) window_to_game((float)wx, (float)wy, &x, &y);
    if (x < 0) return;
    pen_right_click(x, y);
}
// The squeezed pencil's drag: past the touch slop it pans the map or turns a list's wheel (touch.cpp's swipe).
void pen_scroll_move(float x, float y)
{
    if (!pen_scroll_moved) {
        if (hypotf(x - pen_x0, y - pen_y0) <= 10.0f) return;
        pen_scroll_moved = true;
        fprintf(stderr, "pencil: squeezed drag from %.0f,%.0f: scroll\n", pen_x0, pen_y0);
    }
    float dx = x - pen_last_x, dy = y - pen_last_y;
    pen_last_x = x;
    pen_last_y = y;
    if (!ra2port_menu_shown() && pen_x0 >= pic_w - 168) {
        // The sidebar's list: the pen down pulls it down (earlier items), as touch.cpp's wheel state.
        pen_wheel_rest += dy;
        int notches = 0;
        while (pen_wheel_rest >= 40.0f) { ++notches; pen_wheel_rest -= 40.0f; }
        while (pen_wheel_rest <= -40.0f) { --notches; pen_wheel_rest += 40.0f; }
        if (notches) touch_wheel_logged(notches, pen_x0, pen_y0);
    } else {
        touch_pan_logged(-dx, -dy, x, y);
    }
}
// The pencil's mouse events (SDL_PEN_MOUSEID) while squeezed or scrolling: true when taken here.
bool pen_scroll_event(Uint32 type, int button, float x, float y)
{
    if (type == SDL_EVENT_MOUSE_MOTION) {
        if (pen_scroll) pen_scroll_move(x, y);
        else { pen_hover_x = x; pen_hover_y = y; }
        return pen_scroll;
    }
    if (button != SDL_BUTTON_LEFT) return pen_scroll;
    if (type == SDL_EVENT_MOUSE_BUTTON_DOWN && squeeze_held && !pen_scroll) {
        pen_scroll = true;
        pen_scroll_moved = false;
        squeeze_used = true;
        pen_x0 = pen_last_x = x;
        pen_y0 = pen_last_y = y;
        pen_wheel_rest = 0;
        return true;
    }
    if (type == SDL_EVENT_MOUSE_BUTTON_UP && pen_scroll) {
        pen_scroll = false;
        if (!pen_scroll_moved) pen_right_click(pen_x0, pen_y0);
        return true;
    }
    return pen_scroll;
}
// An input script's point (test scaffolding): "@team=N" is the middle of command-bar team button N
// (found through the same hook; lane Y15), anything else the port's and the game's resolvers.
int script_resolve_point(const char *spec, int *x, int *y)
{
    if (strncmp(spec, "team=", 5)) return ra2port_resolve_point(spec, x, y);
    int team = atoi(spec + 5), n = 0;
    long sx = 0, sy = 0;
    for (int py = 0; py < 2048; py += 2)
        for (int px = 0; px < 4096; px += 2)
            if (ra2_native_team_button_at(px, py) == team) { sx += px; sy += py; ++n; }
    if (!n) return 0;
    *x = (int)(sx / n);
    *y = (int)(sy / n);
    return 1;
}

void redraw();
// The glass toolbar shows the toggles' states and the scale (Scout1249).
void sync_toolbar()
{
    if (!system_toolbar) return;
    for (int i = 0; i < kToggleCount; ++i)
        hostos::toolbar_set(i, toggles[i].on || (i == kKeysToggle && text_input_on), nullptr);
    hostos::keys_button_set(toggles[kKeysToggle].on || text_input_on);
}
void press_toggle(int i);
// The toolbar's game commands by unique name (ra2_native_command: ra2/glue/mainloop_native.inc,
// yr/glue/yr_app_hooks.cpp; the weak default has none), run by the next frame() on the game's
// thread, as a hotkey's command runs from the game loop.
extern "C" __attribute__((weak)) int ra2_native_command(const char *) { return 0; }
std::vector<const char *> pending_commands;
void queue_command(const char *name)
{
    fprintf(stderr, "host: command %s queued\n", name);
    pending_commands.push_back(name);
}
// The one-shot modes off (Select; Fire, Move and A-Move with One-shot orders on; never Add):
// kModeReleaseMs after the touch's left release on the map, so the game has taken the click with
// its modifiers still held.
void release_modes();
// A floating button or a toolbar item, as its button sends it. A hidden control cannot be
// touched: the input script's and RA2_NATIVE_TOOLBAR_TAPS' taps on one do nothing.
void toolbar_tapped(int i)
{
    if (i == kSkipButton || i == kKeysButton) {
        bool shown = controls == (i == kSkipButton ? Controls::movie : Controls::menu) && !keys_hidden(i);
        if (!shown) {
            fprintf(stderr, "host: %s button tapped while hidden: nothing\n", i == kSkipButton ? "skip" : "keys");
            return;
        }
        fprintf(stderr, "host: %s button tapped\n", i == kSkipButton ? "skip" : "keys");
        if (i == kSkipButton) press_escape();
        else press_toggle(kKeysToggle);
        return;
    }
    if (controls != Controls::play || keys_hidden(i)) {
        fprintf(stderr, "host: toolbar item %d tapped while hidden: nothing\n", i);
        return;
    }
    press_toggle(i);
}
void keys_button_tapped() { toolbar_tapped(kKeysButton); }
// Escape as the keyboard sends it (lane I: the toolbar's Esc and the Skip button over a
// cutscene, which BinkClass::Play 0x00430430 ends on key 0x81B): a key press and release
// through SDL's own key events, read at the next event pump like a real key.
void press_key(SDL_Keycode key, SDL_Scancode code, const char *name)
{
    fprintf(stderr, "host: %s pressed (touch control)\n", name);
    SDL_Event e;
    SDL_zero(e);
    e.type = SDL_EVENT_KEY_DOWN;
    e.key.key = key;
    e.key.scancode = code;
    e.key.down = true;
    SDL_PushEvent(&e);
    e.type = SDL_EVENT_KEY_UP;
    e.key.down = false;
    SDL_PushEvent(&e);
}
void press_escape() { press_key(SDLK_ESCAPE, SDL_SCANCODE_ESCAPE, "Escape"); }
// A modifier held for a toggle: down while any toggle that holds it is on.
void hold_modifier(int vk, bool on)
{
    HWND w = ra2port::main_window();
    ra2port::set_key_state(vk, on);
    ra2port::post_message(w, on ? 0x0100 : 0x0101, (WPARAM)vk, (LPARAM)(on ? 1 : (1 | (3u << 30))));
}
// Fire, Move or Add on or off: its modifier held while on.
void set_modifier_toggle(int i, bool on)
{
    Toggle &t = toggles[i];
    if (t.on == on) return;
    t.on = on;
    hold_modifier(t.vk, on);
    fprintf(stderr, "host: toggle %s %s\n", t.label, on ? "on" : "off");
}
// Attack-move on or off: Ctrl and Shift held together while on, so every left click is an
// attack-move, until A-Move is tapped again or another mode is picked (lane C10: a toggle like
// Fire, Move and Add; it was armed for one tap, which lane I's 250 ms expiry after the release
// ended). With Enhancements > One-shot orders on, one touch on the map turns it off (release_modes). Fire, Move, Add and A-Move are one either-or group: the other three are turned off
// first, so the modifiers held are A-Move's alone.
void set_attack_move(bool on)
{
    if (toggles[kAttackMove].on == on) return;
    if (on)
        for (int i = kFireToggle; i <= kAddToggle; ++i) set_modifier_toggle(i, false);
    toggles[kAttackMove].on = on;
    hold_modifier(0x11, on);
    hold_modifier(0x10, on);
    fprintf(stderr, "host: attack-move %s\n",
            !on ? "off" : oneshot_orders ? "on (for one tap: One-shot orders)" : "on (every tap until A-Move is tapped again)");
    sync_toolbar();
    redraw();
}
void press_toggle(int i)
{
    Toggle &t = toggles[i];
    if (i == kEscItem) {
        press_escape();
    } else if (i == kGuardItem) {
        press_key(SDLK_G, SDL_SCANCODE_G, "G (Guard)");
    } else if (i == kStopItem) {
        queue_command("StopObject");
    } else if (i == kScatterItem) {
        queue_command("ScatterObject");
    } else if (i == kBaseItem) {
        queue_command("CenterBase");
    } else if (i == kAttackMove) {
        set_attack_move(!t.on);
        return;
    } else if (i == kKeysToggle) {
        // A toggle of the keyboard as shown (lane C13): up (asked for, or raised by an edit
        // control's focus) it goes away and stays away while that focus lasts; down it comes up.
        bool shown = t.on || text_input_on;
        t.on = !shown;
        keys_dismissed = shown;
        fprintf(stderr, "host: toggle %s %s\n", t.label, t.on ? "on" : "off");
    } else if (t.vk) {
        // Fire, Move or Add. The four modes (with A-Move) are one either-or group (lane C10,
        // user): picking one turns the others off first, so only its own modifier is held;
        // tapping the lit one turns it off.
        bool on = !t.on;
        if (on) {
            set_attack_move(false);
            for (int j = kFireToggle; j <= kAddToggle; ++j)
                if (j != i) set_modifier_toggle(j, false);
        }
        set_modifier_toggle(i, on);
    } else {
        t.on = !t.on;
        fprintf(stderr, "host: toggle %s %s\n", t.label, t.on ? "on" : "off");
    }
    sync_toolbar();
    redraw();
}
void release_modes()
{
    fprintf(stderr, "host: one-shot modes off after their tap\n");
    if (oneshot_orders) {
        set_attack_move(false);
        for (int j = kFireToggle; j < kAddToggle; ++j) set_modifier_toggle(j, false);   // Fire, Move (Add stays on)
    }
    sync_toolbar();
    redraw();
}
// A screen change (lane C13): the keyboard asked for with Keys is put away, and a dismissal
// ends (an edit control focused on the new screen may raise it again).
void keys_screen_changed()
{
    keys_dismissed = false;
    if (toggles[kKeysToggle].on) {
        toggles[kKeysToggle].on = false;
        fprintf(stderr, "host: toggle %s off\n", toggles[kKeysToggle].label);
        sync_toolbar();
    }
}
// The main menu shown, no movie and no dialog over it: the app's idle step there (main_menu_idle).
void main_menu_watch()
{
    if (main_menu_idle && !ra2port::movie_playing() && ra2port_menu_shown() && ra2port::main_menu_shown()) main_menu_idle();
}
// The touch controls follow the game (lane C10): the toolbar in play, the Keys button in the
// menus, the Skip button during a cutscene (Controls).
void show_controls()
{
    main_menu_watch();
    if (!touch_ui) return;
    Controls want = ra2port::movie_playing() ? Controls::movie
                    : ra2port_menu_shown()   ? Controls::menu
                    : ra2_enh_game_in_play() ? Controls::play
                                             : Controls::none;
    if (want == controls) return;
    // Leaving play: the modes' Ctrl, Alt and Shift must not stay held in a menu or a movie
    // (a held Shift or Ctrl changes what a click does there), and the toolbar showing them is
    // hidden; they start off when play resumes.
    if (controls == Controls::play) {
        set_attack_move(false);
        for (int i = kFireToggle; i <= kAddToggle; ++i) set_modifier_toggle(i, false);
    }
    // Entering play re-reads the rail settings (the launcher may have edited them).
    if (want == Controls::play) { rail_loaded = false; rail_scroll = 0; rail_scroll_rest = 0; }
    // The keyboard asked for (Keys) belongs to the screen it was asked on.
    keys_screen_changed();
    controls = want;
    static const char *const names[] = {"none", "play", "menu", "movie"};
    fprintf(stderr, "host: touch controls: %s (toolbar %s, keys button %s, skip button %s)\n", names[(int)want],
            want == Controls::play ? "shown" : "hidden", want == Controls::menu && !keys_hidden(kKeysButton) ? "shown" : "hidden",
            want == Controls::movie ? "shown" : "hidden");
    if (system_toolbar) {
        hostos::toolbar_show(want == Controls::play);
        hostos::keys_button_show(want == Controls::menu);
        hostos::skip_button_show(want == Controls::movie);
        sync_toolbar();
        // In play the system's edge gestures wait for a second swipe (lane C22, the user's LAN
        // game: a pan near the bottom edge opened the app switcher and the game went to the
        // background): SDL's view controller then defers every edge
        // (preferredScreenEdgesDeferringSystemGestures) and dims the home indicator. Elsewhere
        // SDL's default.
        SDL_SetHint(SDL_HINT_IOS_HIDE_HOME_INDICATOR, want == Controls::play ? "2" : "");
        fprintf(stderr, "host: system edge gestures %s\n", want == Controls::play ? "deferred (play)" : "as the system has them");
    }
    redraw();
}

// SDL's finger events: direct touches only (a Mac trackpad's touches are its mouse and
// wheel). Window-normalised coordinates to points, then to game pixels; scripted fingers
// (input script tdown/tmove/tup) are in game pixels already.
bool unreported_finger = false;   // a finger reached the game during a lifecycle pause (resume_unreported_foreground)
// Scripted fingers held down (input script tdown/tup): no SDL touch device lists them, so
// forget_lost_fingers leaves them alone (Scout1281: on iOS a scripted hold or long swipe was
// forgotten after 250 ms).
uint64_t scripted_down[10];
int scripted_count = 0;
// Touch screen fingers as their events were read (lane L13, Linux). X11 hands a touch to the window
// as XI2 touch events and also, while the mouse is grabbed (full screen), as the core pointer events
// the X server emulates from it, which carry no XIPointerEmulated flag for SDL to drop them by
// (SDL_x11xinput2.c XI_Motion): a mouse event read while a finger is down, or just after the last
// lifts, is that finger's already (touch.cpp has it) and must not reach the game as a second press
// or a pointer jump. Counted in the queue's order, not from SDL's finger lists, which are already
// empty when a quick tap's emulated press is read. iOS and Wayland send none
// (SDL_HINT_TOUCH_MOUSE_EVENTS is off).
int direct_fingers = 0;
Uint64 direct_event_ns = 0, direct_lift_ns = 0;     // the last direct finger event, the last lift (event timestamps)
constexpr Uint64 kTouchMouseNs = 100 * 1000000ull;  // emulated pointer events after the lift
void count_direct_finger(SDL_TouchFingerEvent const &f, Uint32 type)
{
    direct_event_ns = f.timestamp;
    if (type == SDL_EVENT_FINGER_DOWN) ++direct_fingers;
    else if ((type == SDL_EVENT_FINGER_UP || type == SDL_EVENT_FINGER_CANCELED) && direct_fingers > 0 && !--direct_fingers)
        direct_lift_ns = f.timestamp;
}
bool direct_finger_listed()
{
    int devices = 0;
    SDL_TouchID *ids = SDL_GetTouchDevices(&devices);
    bool down = false;
    for (int d = 0; d < devices && !down; ++d) {
        if (SDL_GetTouchDeviceType(ids[d]) != SDL_TOUCH_DEVICE_DIRECT) continue;
        int count = 0;
        SDL_Finger **fingers = SDL_GetTouchFingers(ids[d], &count);
        SDL_free(fingers);
        down = count > 0;
    }
    SDL_free(ids);
    return down;
}
// The left and right buttons whose press was a finger's: their release is too.
bool button_was_touch[2] = {false, false};
// A real (not scripted) mouse event to drop as a touch's own (Linux with the touch controls on).
bool mouse_from_touch(SDL_Event const &e)
{
#if defined(__linux__)
    if (!touch_ui) return false;
    if (e.type == SDL_EVENT_MOUSE_BUTTON_UP) {
        int b = e.button.button == SDL_BUTTON_RIGHT ? 1 : 0;
        bool was = button_was_touch[b];
        button_was_touch[b] = false;
        return was;
    }
    Uint64 t = e.common.timestamp;
    // A lift never read (the window lost the touch): no finger is listed and none moved for a second.
    if (direct_fingers > 0 && t > direct_event_ns + 1000000000ull && !direct_finger_listed()) direct_fingers = 0;
    bool touching = direct_fingers > 0 || (direct_lift_ns && t >= direct_lift_ns && t - direct_lift_ns < kTouchMouseNs);
    if (!touching) return false;
    if (e.type == SDL_EVENT_MOUSE_BUTTON_DOWN) {
        button_was_touch[e.button.button == SDL_BUTTON_RIGHT ? 1 : 0] = true;
        fprintf(stderr, "touch: a mouse press with a finger on the screen: the finger's (dropped)\n");
    }
    return true;
#else
    (void)e;
    return false;
#endif
}
bool perf_overlay_enabled = false;
bool perf_overlay_visible = true;
perf_stats::SampleRing perf_ring;
Uint64 perf_last_ns = 0;
Uint64 perf_log_last_ms = 0;
Uint64 perf_rss_last_ms = 0;
long perf_rss_mb = 0;
Uint64 perf_three_finger_ms = 0;

void finger_event(SDL_TouchFingerEvent const &f, Uint32 type)
{
    bool scripted = f.touchID == script_touch;
    if (scripted && type == SDL_EVENT_FINGER_DOWN && scripted_count < 10) scripted_down[scripted_count++] = f.fingerID;
    if (scripted && (type == SDL_EVENT_FINGER_UP || type == SDL_EVENT_FINGER_CANCELED))
        for (int i = 0; i < scripted_count; ++i)
            if (scripted_down[i] == f.fingerID) { scripted_down[i] = scripted_down[--scripted_count]; break; }
    bool direct = !scripted && SDL_GetTouchDeviceType(f.touchID) == SDL_TOUCH_DEVICE_DIRECT;
    // Linux (lane L13): the first touch turns the touch controls on (touch_at_first_touch), and is
    // itself the touch controls' first. A scripted finger stands in for a touch screen (tests; Xvfb
    // has none).
    if (!touch_ui && touch_at_first_touch && type == SDL_EVENT_FINGER_DOWN && (direct || scripted)) {
        touch_ui = touch_auto = true;
        const char *name = direct ? SDL_GetTouchDeviceName(f.touchID) : nullptr;
        fprintf(stderr, "host: touch controls on: a touch from %s%s%s (the mouse stays the pointer)\n",
                direct ? "the touch screen" : "the input script", name ? " " : "", name ? name : "");
        layout_dirty = true;
    }
    if (!scripted && (!touch_ui || !direct)) return;
    if (direct) count_direct_finger(f, type);
    if (perf_overlay_enabled && direct && type == SDL_EVENT_FINGER_DOWN && direct_fingers == 3) {
        Uint64 now_ms = SDL_GetTicks();
        if (now_ms - perf_three_finger_ms >= 400) {
            perf_three_finger_ms = now_ms;
            perf_overlay_visible = !perf_overlay_visible;
            fprintf(stderr, "host: perf overlay %s\n", perf_overlay_visible ? "shown" : "hidden");
        }
    }
    float gx = f.x, gy = f.y;
    if (!scripted && type == SDL_EVENT_FINGER_DOWN && (in_background || (pause_on_focus_loss && !window_focused)))
        unreported_finger = true;     // resume_unreported_foreground
    if (!scripted) {
        int ww = 0, wh = 0;
        SDL_GetWindowSize(window, &ww, &wh);
        float wx = f.x * ww, wy = f.y * wh;
        if (type == SDL_EVENT_FINGER_DOWN) {
            int t = toggle_at(wx, wy);
            if (t != -1) {
                toggle_finger = f.fingerID;
                toolbar_tapped(t);
                return;
            }
            // A finger on the glass toolbar is its button's (the button's own action presses
            // the item). Should UIKit also hand it to SDL's view, it must not become a tap
            // as well: a tap there would be a click on the map under the toolbar, with A-Move's
            // Ctrl+Shift held, an attack-move there (lane C8).
            if (system_toolbar && hostos::toolbar_hit(wx, wy)) {
                fprintf(stderr, "touch: finger on the toolbar: not the game's\n");
                toggle_finger = f.fingerID;
                return;
            }
        }
        if (toggle_finger && f.fingerID == toggle_finger) {
            if (type == SDL_EVENT_FINGER_UP || type == SDL_EVENT_FINGER_CANCELED) toggle_finger = 0;
            return;
        }
        // The command rail: top grip moves/collapses, bottom-right grip resizes,
        // body scrolls, and tile taps dispatch commands.
        if (controls == Controls::play) {
            if (type == SDL_EVENT_FINGER_DOWN && rail_grab == RailGrab::none) {
                int hit = rail_at(wx, wy);
                if (hit != -1) {
                    rail_grab = hit == kRailGripHit ? RailGrab::grip
                               : hit == kRailResizeHit ? RailGrab::resize : RailGrab::body;
                    rail_finger = f.fingerID;
                    rail_tile = hit >= 0 ? hit : -1;
                    rail_down_x = wx;
                    rail_down_y = rail_last_y = wy;
                    rail_down_ms = SDL_GetTicks();
                    hostos::Rect r = rail_rect();
                    rail_origin_x = r.x;
                    rail_origin_y = r.y;
                    rail_origin_scale = rail.scale;
                    rail_moved = false;
                    return;
                }
            }
            if (rail_grab != RailGrab::none && f.fingerID == rail_finger) {
                if (type == SDL_EVENT_FINGER_MOTION) {
                    float dy = wy - rail_last_y;
                    rail_last_y = wy;
                    if (fabs(wx - rail_down_x) > 8 || fabs(wy - rail_down_y) > 8) rail_moved = true;
                    if (rail_grab == RailGrab::grip) {
                        rail.x = (int)(rail_origin_x + (wx - rail_down_x));
                        rail.y = (int)(rail_origin_y + (wy - rail_down_y));
                    } else if (rail_grab == RailGrab::resize) {
                        rail.scale = command_rail::resized_scale(rail_origin_scale,
                                (int)(wx - rail_down_x), (int)(wy - rail_down_y));
                    } else {
                        // The list follows the finger: dragging up shows the later
                        // shortcuts (the old direction was inverted).
                        rail_scroll_rest -= dy;
                        double step = rail_tile_height() + 4;
                        while (rail_scroll_rest >= step) { ++rail_scroll; rail_scroll_rest -= step; }
                        while (rail_scroll_rest <= -step) { --rail_scroll; rail_scroll_rest += step; }
                        int max_scroll = (int)rail_visible().size() - rail_rows();
                        if (max_scroll < 0) max_scroll = 0;
                        if (rail_scroll > max_scroll) rail_scroll = max_scroll;
                        if (rail_scroll < 0) rail_scroll = 0;
                    }
                } else if (type == SDL_EVENT_FINGER_UP || type == SDL_EVENT_FINGER_CANCELED) {
                    if (rail_grab == RailGrab::grip) {
                        if (!rail_moved && type == SDL_EVENT_FINGER_UP) {
                            rail.collapsed = !rail.collapsed;
                            if (rail.collapsed) {
                                // A hidden tile's modifier is released (PLAN1 U4).
                                set_attack_move(false);
                                for (int i = kFireToggle; i <= kAddToggle; ++i) set_modifier_toggle(i, false);
                            }
                        }
                        // Store the place the rail is really shown at (the drawn rect clamps it).
                        hostos::Rect placed = rail_rect();
                        rail.x = (int)placed.x;
                        rail.y = (int)placed.y;
                        rail_save();
                    } else if (rail_grab == RailGrab::resize) {
                        hostos::Rect placed = rail_rect();
                        rail.x = (int)placed.x;
                        rail.y = (int)placed.y;
                        rail_save();
                    } else if (!rail_moved && rail_tile >= 0 && type == SDL_EVENT_FINGER_UP) {
                        std::vector<int> const &shown = rail_visible();
                        if (rail_tile < (int)shown.size() &&
                            command_rail::group_number(rail.items[shown[rail_tile]].id)) {
                            rail_group_release(rail_tile, SDL_GetTicks() - rail_down_ms);
                        } else if (rail_tile < (int)shown.size() &&
                            command_rail::bookmark_number(rail.items[shown[rail_tile]].id)) {
                            rail_bookmark_release(rail_tile, SDL_GetTicks() - rail_down_ms);
                        } else {
                            rail_tapped(rail_tile);
                        }
                    }
                    rail_grab = RailGrab::none;
                }
                return;
            }
        }
        window_to_game(wx, wy, &gx, &gy);
    }
    // A tap on the focused edit control brings back a keyboard put away while it kept the
    // focus (Return, or Keys; lane C14), as tapping an iOS text field does.
    if (type == SDL_EVENT_FINGER_DOWN && keys_dismissed && text_field_focused() && ra2port_focus_at((int)gx, (int)gy)) {
        keys_dismissed = false;
        fprintf(stderr, "host: tap on the edit control: keyboard back\n");
    }
    touch::set_screen(pic_w, pic_h, ra2port_menu_shown() ? 0 : pic_w - 168);
    // Pinch zoom (lane C16): in play with Zoom gestures on; the finger's window point beside its pixel.
    touch::set_pinch(ra2_enh_zoom_gestures() && !ra2port_menu_shown() && !ra2port::movie_playing() && ra2_enh_game_in_play());
    {
        // Scripted fingers (game pixels) take the picture's own mapping, which the zoom leaves alone.
        float pwx = (float)(picture.x + gx * picture.w / (pic_w > 0 ? pic_w : 1));
        float pwy = (float)(picture.y + gy * picture.h / (pic_h > 0 ? pic_h : 1));
        if (!scripted) {
            int ww = 0, wh = 0;
            SDL_GetWindowSize(window, &ww, &wh);
            pwx = f.x * ww;
            pwy = f.y * wh;
        }
        touch::set_window_point(pwx, pwy);
    }
    // When the finger moved, not when the game read the queue (Scout1274): taps queued during
    // one long frame (menus pump seldom) were otherwise read at one time, and two separate
    // quick taps became a two-finger tap. SDL's event timestamps share SDL_GetTicks' clock
    // (nanoseconds); scripted fingers carry none.
    Uint64 now = SDL_GetTicks();
    if (f.timestamp && f.timestamp / 1000000 <= now) {
        Uint64 lag = now - f.timestamp / 1000000;
        // Drop stale touches queued during a long loading frame so they cannot
        // fire phantom clicks once gameplay or a menu appears; let lifts for an
        // already-tracked finger pass through so it never gets stuck.
        if (!scripted && lag > 1500) {
            bool tracked = false;
            if (type != SDL_EVENT_FINGER_DOWN) {
                uint64_t held[10];
                int n = touch::finger_list(held, 10);
                for (int i = 0; i < n; ++i) {
                    if (held[i] == (uint64_t)f.fingerID) { tracked = true; break; }
                }
            }
            if (!tracked) {
                if (type != SDL_EVENT_FINGER_MOTION) {
                    fprintf(stderr, "touch: dropped stale %s (%llu ms late)\n",
                            type == SDL_EVENT_FINGER_DOWN ? "down" : type == SDL_EVENT_FINGER_UP ? "lift" : "cancel",
                            (unsigned long long)lag);
                }
                return;
            }
        }
        // A touch read late (a long frame: loading, the first frame of a game) is logged
        // with its lag, so a gesture decided on these times can be checked (Scout1281).
        if (type != SDL_EVENT_FINGER_MOTION && lag > 150)
            fprintf(stderr, "touch: %s read %llu ms late\n", type == SDL_EVENT_FINGER_DOWN ? "down" : "lift",
                    (unsigned long long)lag);
        now = f.timestamp / 1000000;
    }
    if (type != SDL_EVENT_FINGER_MOTION)
        fprintf(stderr, "touch: %s %llx at %.0f,%.0f (%llu ms)\n", type == SDL_EVENT_FINGER_DOWN ? "down" : type == SDL_EVENT_FINGER_UP ? "lift" : "cancel",
                (unsigned long long)f.fingerID, gx, gy, (unsigned long long)now);
    if (type == SDL_EVENT_FINGER_DOWN) touch::finger_down(f.fingerID, gx, gy, now, touch_out);
    else if (type == SDL_EVENT_FINGER_MOTION) touch::finger_move(f.fingerID, gx, gy, now, touch_out);
    else touch::finger_up(f.fingerID, gx, gy, now, touch_out);
}

// A lifecycle pause whose end SDL never reported (Scout1274; user report: on the iPhone
// Duo the game froze after the glass toolbar was closed). SDL turns the scene's resign
// active into WILL_ENTER_BACKGROUND and a keyboard focus loss, and only its become active
// into the foreground and the focus back. The Duo's logs show "host: background" and
// "focus lost: pause" with touches still reaching the game afterwards and no foreground:
// the pause held for good. When the app has been active again for half a second, or a
// finger reaches the game view (only an active app gets those), the host ends both
// itself, as a foreground would (the game then hears WM_ACTIVATEAPP once more).
// A finger whose lift never reached the gestures (Scout1274; user report: on the Duo the
// taps stopped working for good while the game ran on): touch.cpp then waited for it, a
// two-finger gesture never ended and every later touch was ignored. After the queue is
// drained SDL's own finger lists are current; a finger the gestures hold that no touch
// device has listed for 250 ms is forgotten. iOS only (system_toolbar): scripted fingers
// on the Mac are in no SDL list.
void forget_lost_fingers()
{
    static uint64_t missing_id = 0;
    static Uint64 missing_since = 0;
    if (!system_toolbar || !touch::active()) { missing_since = 0; return; }
    uint64_t held[10];
    int n = touch::finger_list(held, 10);
    int devices = 0;
    SDL_TouchID *ids = SDL_GetTouchDevices(&devices);
    uint64_t lost = 0;
    bool found_lost = false;
    for (int i = 0; i < n && !found_lost; ++i) {
        bool listed = false;
        for (int k = 0; k < scripted_count && !listed; ++k) listed = scripted_down[k] == held[i];
        for (int d = 0; d < devices && !listed; ++d) {
            int count = 0;
            SDL_Finger **fingers = SDL_GetTouchFingers(ids[d], &count);
            for (int k = 0; k < count && !listed; ++k) listed = fingers[k]->id == (SDL_FingerID)held[i];
            SDL_free(fingers);
        }
        if (!listed) { lost = held[i]; found_lost = true; }
    }
    SDL_free(ids);
    Uint64 now = SDL_GetTicks();
    if (!found_lost) { missing_since = 0; return; }
    if (!missing_since || missing_id != lost) { missing_id = lost; missing_since = now; return; }
    if (now - missing_since < 250) return;
    touch::forget_finger(lost, now, touch_out);
    missing_since = 0;
}

void resume_unreported_foreground()
{
    static Uint64 active_since = 0;
    bool stuck = in_background || (pause_on_focus_loss && !window_focused);
    if (!stuck || !touch_ui) { active_since = 0; unreported_finger = false; return; }
    Uint64 now = SDL_GetTicks();
    bool active = hostos::app_active();
    if (!active) active_since = 0;
    else if (!active_since) active_since = now;
    if (!unreported_finger && !(active_since && now - active_since >= 500)) return;
    fprintf(stderr, "host: active again with no foreground from SDL (%s): resume\n", unreported_finger ? "a touch" : "app active");
    unreported_finger = false;
    active_since = 0;
    if (in_background) {
        in_background = false;
        picture_upload_all = hd_upload_all = true;
        layout_dirty = true;
        update_pause();
    }
    if (!window_focused) {
        window_focused = true;
        window_focus_ms = now - kFocusSettleMs;
    }
}

void pump_events()
{
    post_nsevent_keys();
    release_held_buttons();
    play_timed();
    if (SDL_IsMainThread()) present_deferred();
    HWND w = ra2port::main_window();
    // The touch controls follow the game: play, menus, cutscenes (lane C10).
    show_controls();
    // A touch screen has no pointer until the first touch, and the game's cursor starts
    // at the screen's top left corner, where a game edge-scrolls the map away (lane I:
    // a checkpoint resumed without a touch showed a black map). The touch app starts
    // with the pointer in the middle of the picture.
    static bool pointer_placed = false;
    if (touch_ui && !touch_auto && w && !pointer_placed) {     // touch_auto: the mouse placed it (lane L13)
        pointer_placed = true;
        pointer_x = pic_w / 2.0f;
        pointer_y = pic_h / 2.0f;
        ra2port::post_message(w, 0x0200, 0, mouse_lparam(pointer_x, pointer_y));   // WM_MOUSEMOVE
    }
    SDL_Event e;
    while (SDL_PollEvent(&e)) {
        // Window coordinates to the game's: the presented surface letterboxed
        // into the window (scripted events are in game pixels already).
        bool scripted = (e.type == SDL_EVENT_MOUSE_MOTION && e.motion.which == script_mouse) ||
                        (e.type == SDL_EVENT_MOUSE_WHEEL && e.wheel.which == script_mouse) ||
                        ((e.type == SDL_EVENT_MOUSE_BUTTON_DOWN || e.type == SDL_EVENT_MOUSE_BUTTON_UP) &&
                         e.button.which == script_mouse);
        // RA2_NATIVE_SCRIPT_ONLY=1 (lane P21, the step server's runs; test scaffolding): only scripted input reaches the
        // game, so a player's mouse over the window cannot change a recorded run.
        static const bool script_only = getenv("RA2_NATIVE_SCRIPT_ONLY") && *getenv("RA2_NATIVE_SCRIPT_ONLY") == '1';
        if (script_only && !scripted) {
            bool input = false, ours = false;
            switch (e.type) {
            case SDL_EVENT_MOUSE_MOTION: case SDL_EVENT_MOUSE_BUTTON_DOWN: case SDL_EVENT_MOUSE_BUTTON_UP: case SDL_EVENT_MOUSE_WHEEL:
                input = true;
                break;
            case SDL_EVENT_KEY_DOWN: case SDL_EVENT_KEY_UP:
                input = true;
                ours = e.key.which == script_keyboard;
                break;
            case SDL_EVENT_FINGER_DOWN: case SDL_EVENT_FINGER_UP: case SDL_EVENT_FINGER_MOTION:
                input = true;
                ours = e.tfinger.touchID == script_touch;
                break;
            case SDL_EVENT_TEXT_INPUT:
                input = true;
                break;
            case SDL_EVENT_WINDOW_MOUSE_LEAVE:      // the pointer's own (lane P48): only a scripted "leave" counts
                input = true;
                ours = e.window.data1 == kScriptedFocus;
                break;
            default:
                break;
            }
            if (input && !ours) continue;
        }
        if (renderer && !scripted) convert_event(e);
        switch (e.type) {
        case SDL_EVENT_QUIT:
            quit();
            break;
        case SDL_EVENT_RENDER_TARGETS_RESET: case SDL_EVENT_RENDER_DEVICE_RESET:
            // SDL reset the renderer's device -- its own description of the second is "the device has
            // been reset and all textures need to be recreated" -- which happens around a fullscreen
            // transition or a mode change on some drivers (Scout1250, the user: entering fullscreen or
            // changing resolution crashed). The port kept its textures, so `present_now`'s
            // `SDL_UpdateTexture` next reached the driver with a stale handle and died inside SDL.
            fprintf(stderr, "host: SDL renderer reset (%s)\n",
                    e.type == SDL_EVENT_RENDER_DEVICE_RESET ? "device" : "targets");
            drop_picture_textures();
            layout_dirty = true;
            redraw();
            break;
        case SDL_EVENT_WINDOW_DISPLAY_CHANGED:          // the window moved to another display
        case SDL_EVENT_DISPLAY_CURRENT_MODE_CHANGED:    // the display's mode (refresh rate) changed
            forget_present_period();
            break;
        case SDL_EVENT_WINDOW_ENTER_FULLSCREEN: case SDL_EVENT_WINDOW_LEAVE_FULLSCREEN:
            fullscreen_latched = e.type == SDL_EVENT_WINDOW_ENTER_FULLSCREEN;
            drop_picture_textures();
            apply_mouse_grab();
            layout_dirty = true;
            redraw();
            break;
        case SDL_EVENT_KEY_DOWN: case SDL_EVENT_KEY_UP: {
            // Command-key shortcuts are the Mac's, never the game's: Cmd+Return
            // and Cmd+F toggle fullscreen (Alt+Return too, as Windows ports do);
            // Cmd+Q reaches SDL_EVENT_QUIT through the app menu.
            bool down_key = e.type == SDL_EVENT_KEY_DOWN;
            if (e.key.mod & SDL_KMOD_GUI) {
                if (down_key && !e.key.repeat && (e.key.key == SDLK_RETURN || e.key.key == SDLK_KP_ENTER || e.key.key == SDLK_F))
                    set_fullscreen(!is_fullscreen());
                break;
            }
            if (down_key && !e.key.repeat && (e.key.mod & SDL_KMOD_ALT) && e.key.key == SDLK_RETURN) {
                set_fullscreen(!is_fullscreen());
                break;
            }
            int vk = virtual_key(e.key.key);
            if (!vk) break;
            bool down = e.type == SDL_EVENT_KEY_DOWN;
            // Return on a keyboard raised by an edit control's focus puts it away, as iOS text
            // fields do (lane C14); the key still goes to the game. A keyboard asked for with
            // Keys stays (the player types commands). Tapping the field brings it back.
            if (down && vk == 0x0D && text_input_on && !toggles[kKeysToggle].on && !keys_dismissed) {
                keys_dismissed = true;
                fprintf(stderr, "host: Return puts the keyboard away\n");
            }
            ra2port::set_key_state(vk, down);
            LPARAM lp = (LPARAM)(1 | ((int)e.key.scancode << 16) | (down ? 0 : (3u << 30)));
            ra2port::post_message(w, down ? 0x0100 : 0x0101, (WPARAM)vk, lp);   // WM_KEYDOWN/UP
            // TranslateMessage's WM_CHAR for the control keys SDL's text input does not
            // type: Backspace, Tab, Return and Escape (VK codes equal to their characters);
            // the lobby's name field never deleted a character (user report, Scout1209 r17).
            if (down && (vk == 0x08 || vk == 0x09 || vk == 0x0D || vk == 0x1B))
                ra2port::post_message(w, 0x0102, (WPARAM)vk, lp);                 // WM_CHAR
            break;
        }
        case SDL_EVENT_TEXT_INPUT:
            for (const unsigned char *c = (const unsigned char *)e.text.text; *c; ++c)
                if (*c < 0x80) ra2port::post_message(w, 0x0102, *c, 1);   // WM_CHAR (ASCII)
            break;
        case SDL_EVENT_MOUSE_MOTION:
            if (e.motion.which == SDL_TOUCH_MOUSEID) break;     // touches have their own gestures (touch.cpp)
            if (!scripted && mouse_from_touch(e)) break;
            if (ra2_enh_controls_mode() < 2) {
                static bool pc_sys_cursor_hidden = false;
                if (!pc_sys_cursor_hidden) {
                    SDL_HideCursor();
                    pc_sys_cursor_hidden = true;
                }
            }
            clamp_to_picture(e.motion.x, e.motion.y);
            if (e.motion.which == SDL_PEN_MOUSEID) {
                hold_pen_off_edges(e.motion.x, e.motion.y);
                if (pen_scroll_event(e.type, 0, e.motion.x, e.motion.y)) break;
            }
            mouse_move(e.motion.x, e.motion.y);
            break;
        case SDL_EVENT_MOUSE_BUTTON_DOWN: case SDL_EVENT_MOUSE_BUTTON_UP: {
            if (e.button.which == SDL_TOUCH_MOUSEID) break;
            if (!scripted && mouse_from_touch(e)) break;
            clamp_to_picture(e.button.x, e.button.y);
            if (e.button.button != SDL_BUTTON_LEFT && e.button.button != SDL_BUTTON_RIGHT) break;
            if (e.button.which == SDL_PEN_MOUSEID) {
                hold_pen_off_edges(e.button.x, e.button.y);
                if (pen_scroll_event(e.type, e.button.button, e.button.x, e.button.y)) break;
                if (e.type == SDL_EVENT_MOUSE_BUTTON_UP) release_modes_after_click(e.button.x);
            }
            if (e.button.button == SDL_BUTTON_LEFT && e.type == SDL_EVENT_MOUSE_BUTTON_DOWN) left_press_touch = false;
            mouse_button(e.button.button == SDL_BUTTON_RIGHT ? 1 : 0, e.type == SDL_EVENT_MOUSE_BUTTON_DOWN, e.button.x, e.button.y);
            break;
        }
        case SDL_EVENT_FINGER_DOWN: case SDL_EVENT_FINGER_MOTION: case SDL_EVENT_FINGER_UP: case SDL_EVENT_FINGER_CANCELED:
            finger_event(e.tfinger, e.type);
            break;
        case SDL_EVENT_WINDOW_MOUSE_LEAVE:
            hold_cursor_off_edges("the pointer left the window");
            break;
        case SDL_EVENT_WINDOW_MINIMIZED:
            hold_cursor_off_edges("the window was minimised");
            break;
        case SDL_EVENT_WINDOW_RESIZED: case SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED: case SDL_EVENT_WINDOW_SAFE_AREA_CHANGED:
        case SDL_EVENT_DISPLAY_ORIENTATION:
            if (e.type == SDL_EVENT_WINDOW_PIXEL_SIZE_CHANGED) apply_mouse_grab();
            layout_dirty = true;
            window_resized_ms = SDL_GetTicks();
            if (drawable_waiting) redraw();     // the picture held while the drawable had no size (lane P32)
            break;
        case SDL_EVENT_PINCH_UPDATE: {
            // A trackpad pinch zooms the map about the pointer (Zoom gestures, lane C16).
            float mx = 0, my = 0;
            SDL_GetMouseState(&mx, &my);
            zoom_at(e.pinch.scale, mx, my);
            break;
        }
        case SDL_EVENT_MOUSE_WHEEL: {
            // A trackpad (fractional, two-axis deltas) over the tactical view
            // pans the map: collected here, handed to the game at the next frame
            // (frame below). SDL's precise deltas are a tenth of the pixels the
            // fingers moved; natural scrolling is already in their sign.
            float wx = e.wheel.mouse_x, wy = e.wheel.mouse_y;
            clamp_to_picture(wx, wy);
            bool precise = e.wheel.x != (float)(int)e.wheel.x || e.wheel.y != (float)(int)e.wheel.y ||
                           (e.wheel.x != 0 && e.wheel.y != 0);
            bool over_sidebar = tex_w > 0 && wx >= tex_w - 168;
            if (!precise && !over_sidebar && e.wheel.y != 0) {
                // A mouse wheel over the map zooms it about the pointer (Zoom gestures, lane C16):
                // 10% a notch, up zooms in.
                float gy = e.wheel.direction == SDL_MOUSEWHEEL_FLIPPED ? -e.wheel.y : e.wheel.y;
                float ww = 0, wh = 0;
                game_to_window(wx, wy, &ww, &wh);
                if (zoom_at(pow(1.1, gy), ww, wh)) break;
            }
            if (precise && !over_sidebar) {
                // A new gesture (or one that ended in the menus, where no frame
                // runs) starts from nothing.
                if (pan_last_ms && SDL_GetTicks() - pan_last_ms > 250) pan_dx = pan_dy = pan_wheel = 0;
                pointer_x = wx;
                pointer_y = wy;
                // The map follows the fingers: zoomed, each game pixel is map_zoom times larger.
                pan_dx += e.wheel.x * 10.0f * render_scale / (float)map_zoom;
                pan_dy -= e.wheel.y * 10.0f * render_scale / (float)map_zoom;
                pan_last_ms = SDL_GetTicks();
                break;
            }
            // WM_MOUSEWHEEL: Windows_Procedure 0x007375A0 scrolls the sidebar
            // (wheel delta in the high word, 120 per notch; the cursor's screen point).
            if (precise && e.wheel.integer_y == 0) break;     // a trackpad over the sidebar: whole notches only
            int delta = (int)((precise ? (float)e.wheel.integer_y : e.wheel.y) * 120.0f);
            if (e.wheel.direction == SDL_MOUSEWHEEL_FLIPPED) delta = -delta;
            if (delta == 0) break;
            ra2port::post_message(w, 0x020A, (WPARAM)((delta & 0xFFFF) << 16), mouse_lparam(wx, wy));
            break;
        }
        // WM_ACTIVATEAPP on changes only. USER32 activates the game when its first window
        // is shown, as Windows does; macOS then reports the focus once more when the app
        // becomes active, and that second activation made the game redraw the main menu,
        // whose buttons vanished and slid in again (user report, Scout1209 r13).
        // Each WM_ACTIVATEAPP makes the game redraw its menu background over the dialogs
        // (Windows_Procedure 0x007375A0 sets 0x008523DC), which USER32 repaints afterwards.
        // macOS reports short focus bounces (a click on another app's window that returns,
        // Cmd+Tab passing over the game, a focus report while the app activates): told of
        // each one the game redrew the menu without its buttons, and a loss right after a
        // gain left them missing while the window was in the background (user report,
        // Scout1223). The game hears of a focus change once it has held for 150 ms.
        case SDL_EVENT_WINDOW_FOCUS_GAINED:
        case SDL_EVENT_WINDOW_FOCUS_LOST:
            if (ignore_system_focus && e.window.data1 != kScriptedFocus) break;
            window_focused = e.type == SDL_EVENT_WINDOW_FOCUS_GAINED;
            window_focus_ms = SDL_GetTicks();
            break;
        }
    }
    resume_unreported_foreground();
    background_tick();
    if (window_focused != game_active && SDL_GetTicks() - window_focus_ms >= kFocusSettleMs) {
        game_active = window_focused;
        ra2port::post_message(w, 0x001C, game_active ? 1 : 0, 0);   // WM_ACTIVATEAPP
        // The host pause (Scout1247): the game stops where it is while another app is in
        // front, its clocks with it (a mission's timers and the movies do not run on), once
        // it has read the WM_ACTIVATEAPP above (the pause takes hold at the next empty
        // queue read). Not in a network game, which the other players' games pace.
        if (pause_on_focus_loss) {
            bool pause = !game_active && !ra2_native_network_game();
            if (pause != focus_paused) fprintf(stderr, "host: focus %s: %s\n", game_active ? "back" : "lost", pause ? "pause" : "resume");
            focus_paused = pause;
            update_pause();
        }
    }
    // Touch: a finger held still becomes a hold; the on-screen keyboard follows an edit
    // control's focus or the KEYS toggle; the layout follows rotation, folding and the
    // safe area (Scout1248).
    touch::tick(SDL_GetTicks(), touch_out);
    forget_lost_fingers();
    touch_moves_due();
    static const bool keep_cursor = getenv("RA2_NATIVE_TOUCH_CURSOR") != nullptr;
    static bool cursor_hidden_by_touch = false;
    const bool pc_controls = ra2_enh_controls_mode() < 2; // 0 Classic, 1 Modern
    if (touch_ui && !touch_auto && !keep_cursor && !pc_controls) {
        if (ra2_native_hide_game_cursor()) cursor_hidden_by_touch = true;
    } else if (pc_controls && cursor_hidden_by_touch) {
        if (ra2_native_show_game_cursor()) cursor_hidden_by_touch = false;
    }
    if (render_scale > 1) {
        // A render scale above 1 (lane C16): the layout of a dialog in play follows the dialog on top.
        // (its handle, rectangle and visible controls: the menu's screens change them).
        static int shown[7] = {0, 0, 0, 0, 0, 0, 0};
        int d[7] = {0, 0, 0, 0, 0, 0, 0};
        if (!ra2port_top_dialog_rect(d)) d[2] = d[3] = 0;
        int c[64][4];
        d[4] = (int)(ra2port_top_dialog() & 0x7FFFFFFF);
        d[5] = ra2port_top_dialog_controls(c, 64);
        d[6] = ra2_enh_dialog_screen();
        if (memcmp(d, shown, sizeof d) != 0) {
            memcpy(shown, d, sizeof d);
            layout_dirty = true;
        }
    }
    if (touch_ui) {
        // Another dialog on top is another screen (lane C13): the keyboard asked for goes away.
        uintptr_t top = ra2port_top_dialog();
        if (top != top_dialog) {
            top_dialog = top;
            keys_screen_changed();
        }
    }
    if (SDL_HasScreenKeyboardSupport() && window) {
        // A text field with the focus (a Win32 edit control: save descriptions; a Westwood
        // NewEdit: player names) or the game's own edit line (chat and beacon text in network
        // games); lane C14 added the last two.
        bool edit = text_field_focused() || ra2_native_message_edit_open();
        // The keyboard's own hide key stops SDL's text input behind the host's back
        // (SDL_uikitviewcontroller.m keyboardWillHide): taken as a dismissal, as Return is, so a tap
        // on the field (or Keys) brings it back; the host had still thought it shown and never asked
        // again while that focus lasted (lane P17, C14-kbd).
        if (text_input_on && !SDL_TextInputActive(window)) {
            text_input_on = false;
            keys_dismissed = true;
            toggles[kKeysToggle].on = false;
            fprintf(stderr, "host: on-screen keyboard put away by its hide key\n");
            sync_toolbar();
        }
        if (!edit && keys_dismissed && !toggles[kKeysToggle].on) keys_dismissed = false;   // the focus left the edit control
        bool want = toggles[kKeysToggle].on || (edit && !keys_dismissed);
        if (want != text_input_on) {
            text_input_on = want;
            if (want) SDL_StartTextInput(window); else SDL_StopTextInput(window);
            fprintf(stderr, "host: on-screen keyboard %s\n", want ? "shown" : "hidden");
            sync_toolbar();
        }
    }
    if (layout_dirty) {
        bool was = folded;
        update_layout();
        if (was != folded) update_pause();
        redraw();
    }
}

// Presents are coalesced to the message pump (user report 2026-11-09, M20:
// the sidebar flickered while a building was produced). The game draws on the
// DirectDraw primary in steps: it hides the mouse (the mouse thread erases the
// cursor and unlocks the primary), redraws the sidebar or the tactical view,
// then shows the mouse again. On Windows the primary is the screen and those
// steps last microseconds; presenting each one held an intermediate state
// (the cursor erased, a cameo half drawn) on screen until the next present,
// every frame. Each primary update now records the frame; the main thread
// presents it at its next event pump (once per Main_Loop frame, as the game
// reads input) or at once when nothing was presented for 100 ms (loading
// screens and other loops that draw without pumping).
void present(const void *pixels, int width, int height, int pitch, int bits)
{
    if (!renderer || bits != 16) return;
    if (!deferred_lock) return;
    SDL_LockMutex(deferred_lock);
    deferred = Deferred{pixels, width, height, pitch};
    SDL_UnlockMutex(deferred_lock);
    deferred_pending = true;
    if (SDL_IsMainThread() && SDL_GetTicks() - last_present_ms >= 100) present_deferred();
}

long sample_rss_mb()
{
#if defined(__linux__) || defined(__ANDROID__)
    FILE *f = fopen("/proc/self/statm", "r");
    if (!f) return 0;
    long size_pages = 0, resident_pages = 0;
    int got = fscanf(f, "%ld %ld", &size_pages, &resident_pages);
    fclose(f);
    if (got == 2) return perf_stats::rss_mb(resident_pages, sysconf(_SC_PAGESIZE));
#endif
    return 0;
}

// Opt-in device benchmark. Measure every present interval after gameplay warm-up,
// including stalls. Never infer run-wide lows from overlapping HUD windows.
void benchmark_sample(Uint64 now)
{
    static const char *duration = getenv("RA2_NATIVE_BENCH_SECONDS");
    static const int seconds = duration ? atoi(duration) : 0;
    if (seconds <= 0 || seconds > 3600) return;
    static const char *delay = getenv("RA2_NATIVE_BENCH_WARMUP");
    static const int warmup = delay ? atoi(delay) : 0;
    static const bool menu = getenv("RA2_NATIVE_BENCH_MENU") != nullptr;
    static bool done = false;
    static Uint64 ready = 0, start = 0, last = 0;
    static int width = 0, height = 0;
    static std::vector<float> samples;
    if (done) return;
    if ((!menu && !ra2_enh_game_in_play()) || (start && (width != pic_w || height != pic_h))) {
        if (start) {
            fprintf(stderr, "bench: INVALID scene or resolution changed\n");
            done = true;
        }
        ready = 0;
        return;
    }
    if (!ready) ready = now;
    if (warmup > 0 && now - ready < Uint64(warmup) * 1000000000ULL) return;
    if (!start) {
        width = pic_w;
        height = pic_h;
        start = last = now;
        ra2perf::enable(true);
        fprintf(stderr, "bench: STARTED resolution=%dx%d\n", width, height);
        return;
    }
    samples.push_back(float((now - last) / 1e6));
    last = now;
    if (now - start < Uint64(seconds) * 1000000000ULL) return;
    done = true;
    std::sort(samples.begin(), samples.end());
    size_t n = samples.size(), slow = (n + 99) / 100;
    double total = 0;
    for (size_t i = n - slow; i < n; ++i) total += samples[i];
    ra2perf::report();
#if defined(RA2_NATIVE_PGO_GENERATE)
    const char *profile_path = getenv("RA2_NATIVE_PGO_FILE");
    if (profile_path && profile_path[0]) {
        int configured = __llvm_profile_set_filename(profile_path);
        int written = configured == 0 ? __llvm_profile_write_file() : configured;
        fprintf(stderr, "pgo: profile_write=%d path=%s\n", written, profile_path);
    } else {
        fprintf(stderr, "pgo: profile_write=skipped (RA2_NATIVE_PGO_FILE is unset)\n");
    }
#endif
    fprintf(stderr, "bench: DONE fps=%.3f low1=%.3f p95_ms=%.3f worst_ms=%.3f frames=%zu resolution=%dx%d\n",
            n * 1e9 / (now - start), total ? slow * 1000.0 / total : 0.0,
            samples[(95 * n - 1) / 100], samples.back(), n, width, height);
    std::vector<float>().swap(samples);
}

void record_perf_sample()
{
    if (!perf_overlay_enabled) {
        perf_last_ns = 0;
        return;
    }
    Uint64 now_ns = SDL_GetTicksNS();
    benchmark_sample(now_ns);
    if (perf_last_ns != 0 && now_ns > perf_last_ns) {
        float dt_ms = (float)((double)(now_ns - perf_last_ns) / 1e6);
        if (dt_ms > 0.1f && dt_ms < 2000.0f) perf_ring.add(dt_ms);
    }
    perf_last_ns = now_ns;
    Uint64 now_ms = SDL_GetTicks();
    if (perf_rss_last_ms == 0 || now_ms - perf_rss_last_ms >= 1000) {
        perf_rss_last_ms = now_ms;
        perf_rss_mb = sample_rss_mb();
    }
    if (perf_log_last_ms == 0 || now_ms - perf_log_last_ms >= 5000) {
        if (perf_log_last_ms) ra2perf::report();
        perf_log_last_ms = now_ms;
        fprintf(stderr, "perf: fps=%.1f low1=%.1f frame_ms=%.2f worst_ms=%.2f resolution=%dx%d rss_mb=%ld samples=%d\n",
                perf_ring.average_fps(), perf_ring.low_fps(0.01),
                perf_ring.average_fps() > 0.1 ? 1000.0 / perf_ring.average_fps() : 0.0,
                perf_ring.worst_frame_ms(), pic_w, pic_h, perf_rss_mb, perf_ring.count);
    }
}

void draw_perf_overlay(float density)
{
    if (!perf_overlay_enabled || !perf_overlay_visible || !renderer) return;
    char text[128];
    if (perf_ring.count > 0) {
        double avg_fps = perf_ring.average_fps();
        double low_fps = perf_ring.low_fps(0.01);
        double frame_ms = avg_fps > 0.1 ? 1000.0 / avg_fps : 0.0;
        if (perf_rss_mb > 0)
            snprintf(text, sizeof text, "FPS %.1f (1%% %.1f) | %.1fms | %dx%d | %ldMB",
                     avg_fps, low_fps, frame_ms, pic_w, pic_h, perf_rss_mb);
        else
            snprintf(text, sizeof text, "FPS %.1f (1%% %.1f) | %.1fms | %dx%d",
                     avg_fps, low_fps, frame_ms, pic_w, pic_h);
    } else if (perf_rss_mb > 0) {
        snprintf(text, sizeof text, "FPS -- | %dx%d | %ldMB", pic_w, pic_h, perf_rss_mb);
    } else {
        snprintf(text, sizeof text, "FPS -- | %dx%d", pic_w, pic_h);
    }
    const float upp = (float)units_per_point();
    const float text_scale = density * upp * 1.0f;
    const float tw = 8.0f * (float)strlen(text);
    const float pad_x = 8.0f * upp;
    const float pad_y = 4.0f * upp;
    const float pill_w = tw * upp + pad_x * 2.0f;
    const float pill_h = 8.0f * upp + pad_y * 2.0f;
    const float px = (float)(usable.x + (usable.w - pill_w) * 0.5);
    const float py = (float)(usable.y + 4.0 * upp);
    SDL_FRect pill = {px * density, py * density, pill_w * density, pill_h * density};
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    SDL_SetRenderDrawColor(renderer, 10, 14, 20, 185);
    SDL_RenderFillRect(renderer, &pill);
    SDL_SetRenderDrawColor(renderer, 120, 210, 140, 200);
    SDL_RenderRect(renderer, &pill);
    SDL_SetRenderScale(renderer, text_scale, text_scale);
    SDL_SetRenderDrawColor(renderer, 225, 250, 230, 255);
    SDL_RenderDebugText(renderer, (pill.x + pad_x * density) / text_scale,
                        (pill.y + pad_y * density) / text_scale, text);
    SDL_SetRenderScale(renderer, 1, 1);
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
}

// The touch controls over the picture (Scout1248): the toggles, and while the device
// is folded a note in place of the game.
void draw_overlay(float density)
{
    if (folded) {
        SDL_SetRenderDrawColor(renderer, 0, 0, 0, 255);
        SDL_RenderClear(renderer);
        SDL_SetRenderScale(renderer, 2 * density, 2 * density);
        SDL_SetRenderDrawColor(renderer, 255, 255, 0, 255);
        SDL_RenderDebugText(renderer, (float)(usable.x / 2 + 8), (float)(usable.y / 2 + usable.h / 4), "Open the phone to play.");
        SDL_SetRenderScale(renderer, 1, 1);
        return;
    }
    draw_perf_overlay(density);
    if (controls == Controls::play) draw_rail(density);
    if (!touch_ui || system_toolbar) return;
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    int first = 0, count = shown_buttons(&first);
    for (int k = 0; k < count; ++k) {
        int i = first + k;
        if (keys_hidden(i)) continue;
        hostos::Rect r = toggle_rect(i);
        SDL_FRect box = {(float)(r.x * density), (float)(r.y * density), (float)(r.w * density), (float)(r.h * density)};
        bool on = i >= 0 ? toggles[i].on : i == kKeysButton && (toggles[kKeysToggle].on || text_input_on);
        if (on) SDL_SetRenderDrawColor(renderer, 200, 30, 20, 210);
        else SDL_SetRenderDrawColor(renderer, 0, 0, 0, 150);
        SDL_RenderFillRect(renderer, &box);
        SDL_SetRenderDrawColor(renderer, 230, 200, 60, 230);
        SDL_RenderRect(renderer, &box);
        char label[8];
        snprintf(label, sizeof label, "%s", i == kSkipButton ? "SKIP" : i == kKeysButton ? "KEYS" : toggles[i].label);
        float tw = 8.0f * (float)strlen(label);
        // 1.25 times the debug font, narrower for a label wider than its button (A-MOVE: 60 points in 44).
        const float upp = (float)units_per_point();
        float text_scale = density * std::min(1.25f * upp, ((float)r.w - 6 * upp) / tw);
        SDL_SetRenderScale(renderer, text_scale, text_scale);
        SDL_RenderDebugText(renderer, (box.x + box.w / 2) / text_scale - tw / 2, (box.y + box.h / 2) / text_scale - 4, label);
        SDL_SetRenderScale(renderer, 1, 1);
    }
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
}

// Menu fill (Enhancements row "Menu fill", lane C12 from the C11 prototype; off by default and
// in the ORIGINAL preset): in the menus the 800x600 panel is centred in a larger picture and
// the rest is black (the game's own bands above 800x600, then the window's letterbox, on a
// wider or a taller screen). Blurred backdrop draws the panel scaled up uniformly to cover the
// whole window, both ways (its overflow cut), blurred (halved four times through small
// textures with linear filtering, then enlarged) and darkened, and the panel over it at the
// picture's scale. Not in play (dialogs in play included), not during a movie: those draw as
// before. RA2_NATIVE_MENU_FILL=backdrop|off overrides the setting (tests). Returns whether it
// drew the picture itself.
SDL_Texture *menu_blur[5] = {nullptr, nullptr, nullptr, nullptr, nullptr};
// Wide bands (user report 2026-12-19 from a Xiaomi Mi 9, about 2.2:1: the in-game menu's right band showed the
// sidebar enlarged and blurred beside the real one, read as a duplicate). The backdrop is the whole panel enlarged
// to cover the window, so the wider the bands, the more of the panel's own shapes they show. It is kept where the
// bands are thin; past kBlurBandShare (a band's width, or height, as a share of the window's: a 16:10 window with a
// 4:3 panel the height of the window has 8%, 16:9 12.5%, the Mi 9 19%, 21:9 21%) the bands are filled from the
// panel's edges instead: the panel reduced to 25x19 (its blur chain's fifth step) and drawn outward with its edge
// texels clamped, so each band continues the colour of the panel's edge next to it with no shapes, darkened, and
// darker still toward the window's edge.
constexpr double kBlurBandShare = 0.10;
// In play (the in-game menu and the other in-play dialogs in a box), the bands show the battlefield behind the
// dialog, darkened and softened: the picture as it was before the dialog opened (the texture still holds the
// last game frame when the first picture with a dialog arrives, present_now), copied once at half size.
SDL_Texture *battle_back = nullptr;
int battle_w = 0, battle_h = 0;
bool battle_ok = false;
void snapshot_battlefield()
{
    battle_ok = false;
    if (!texture || !renderer || pic_w <= 0 || pic_h <= 0) return;
    // The map alone (the tactical area: no sidebar, no command bar), so the bands do not show a second sidebar.
    int full[4] = {0, 0, pic_w - kSidebarWidth, pic_h};
    if (!ra2_enh_tactical_rect(full) || full[2] <= 0 || full[3] <= 0) {
        full[0] = full[1] = 0;
        full[2] = SDL_max(1, pic_w - kSidebarWidth);
        full[3] = pic_h;
    }
    // Softened: reduced to an eighth in three halvings (linear), enlarged when drawn.
    static SDL_Texture *steps[2] = {nullptr, nullptr};
    static int step_w[2] = {0, 0}, step_h[2] = {0, 0};
    int w = SDL_max(1, full[2] / 8), h = SDL_max(1, full[3] / 8);
    for (int i = 0; i < 2; ++i) {
        int sw = SDL_max(1, full[2] >> (i + 1)), sh = SDL_max(1, full[3] >> (i + 1));
        if (steps[i] && (step_w[i] != sw || step_h[i] != sh)) {
            SDL_DestroyTexture(steps[i]);
            steps[i] = nullptr;
        }
        if (!steps[i]) {
            steps[i] = SDL_CreateTexture(renderer, SDL_PIXELFORMAT_RGBA8888, SDL_TEXTUREACCESS_TARGET, sw, sh);
            if (!steps[i]) return;
            SDL_SetTextureScaleMode(steps[i], SDL_SCALEMODE_LINEAR);
            step_w[i] = sw;
            step_h[i] = sh;
        }
    }
    if (battle_back && (battle_w != w || battle_h != h)) {
        SDL_DestroyTexture(battle_back);
        battle_back = nullptr;
    }
    if (!battle_back) {
        battle_back = SDL_CreateTexture(renderer, SDL_PIXELFORMAT_RGBA8888, SDL_TEXTUREACCESS_TARGET, w, h);
        if (!battle_back) return;
        SDL_SetTextureScaleMode(battle_back, SDL_SCALEMODE_LINEAR);
        battle_w = w;
        battle_h = h;
    }
    SDL_Texture *old = SDL_GetRenderTarget(renderer);
    SDL_ScaleMode mode_before = SDL_SCALEMODE_NEAREST;
    SDL_GetTextureScaleMode(texture, &mode_before);
    SDL_SetTextureScaleMode(texture, SDL_SCALEMODE_LINEAR);
    SDL_SetRenderTarget(renderer, steps[0]);
    SDL_FRect src = {(float)full[0], (float)full[1], (float)full[2], (float)full[3]};
    SDL_RenderTexture(renderer, texture, &src, nullptr);
    SDL_SetRenderTarget(renderer, steps[1]);
    SDL_RenderTexture(renderer, steps[0], nullptr, nullptr);
    SDL_SetRenderTarget(renderer, battle_back);
    SDL_RenderTexture(renderer, steps[1], nullptr, nullptr);
    SDL_SetRenderTarget(renderer, old);
    SDL_SetTextureScaleMode(texture, mode_before);
    battle_ok = true;
}
// The panel (game pixels): the menus' and the loading screen's 800x600 at the screen's centre, or the in-play dialogs'
// box at its top left (lane P100).
bool menu_fill_active(double panel[4])
{
    if (!menu_fill_on || !texture) return false;
    int bw = 0, bh = 0;
    if (dialog_box_shown(&bw, &bh)) {
        panel[0] = panel[1] = 0;
        panel[2] = bw;
        panel[3] = bh;
        return true;
    }
    if (!menu_like()) return false;
    panel[0] = (pic_w - 800) / 2;
    panel[1] = (pic_h - 600) / 2;
    panel[2] = 800;
    panel[3] = 600;
    return pic_w >= 800 && pic_h >= 600;
}
bool fill_menu_bands(float density)
{
    double p[4];
    if (!menu_fill_active(p)) return false;
    double scale = picture.w / pic_w;
    double gx0 = p[0], gy0 = p[1], gw = p[2], gh = p[3];                // the panel in game pixels
    double wx0 = picture.x + gx0 * scale, wy0 = picture.y + gy0 * scale; // ... and in window points
    double pw = gw * scale, ph = gh * scale;
    int ww = 0, wh = 0;
    SDL_GetWindowSize(window, &ww, &wh);
    if (ww <= 0 || wh <= 0) return false;
    SDL_FRect whole = {0, 0, (float)(ww * density), (float)(wh * density)};
    SDL_FRect src = {(float)gx0, (float)gy0, (float)gw, (float)gh};
    SDL_FRect panel = {(float)(wx0 * density), (float)(wy0 * density), (float)(pw * density), (float)(ph * density)};
    int bw = 0, bh = 0;
    if (battle_ok && battle_back && dialog_box_shown(&bw, &bh)) {
        // The battlefield behind the in-play dialog: the last game frame covering the window, darkened.
        double cover = SDL_max(ww / (double)battle_w, wh / (double)battle_h);
        double cw = battle_w * cover, ch = battle_h * cover;
        SDL_FRect back = {(float)((ww - cw) / 2 * density), (float)((wh - ch) / 2 * density), (float)(cw * density),
                          (float)(ch * density)};
        SDL_RenderTexture(renderer, battle_back, nullptr, &back);
        SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
        SDL_SetRenderDrawColor(renderer, 0, 0, 0, 200);
        SDL_RenderFillRect(renderer, &whole);
        SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
        SDL_RenderTexture(renderer, texture, &src, &panel);
        return true;
    }
    double band = SDL_max(SDL_max(wx0, ww - wx0 - pw) / ww, SDL_max(wy0, wh - wy0 - ph) / wh);
    bool edge = band > kBlurBandShare;
    static const int sizes[5][2] = {{400, 300}, {200, 150}, {100, 75}, {50, 38}, {25, 19}};
    int steps = edge ? 5 : 4;
    for (int i = 0; i < steps; ++i) {
        if (!menu_blur[i]) {
            menu_blur[i] = SDL_CreateTexture(renderer, SDL_PIXELFORMAT_RGBA8888, SDL_TEXTUREACCESS_TARGET, sizes[i][0], sizes[i][1]);
            if (menu_blur[i]) SDL_SetTextureScaleMode(menu_blur[i], SDL_SCALEMODE_LINEAR);
        }
        if (!menu_blur[i]) return false;
    }
    SDL_Texture *old = SDL_GetRenderTarget(renderer);
    SDL_ScaleMode mode_before = SDL_SCALEMODE_NEAREST;
    SDL_GetTextureScaleMode(texture, &mode_before);
    SDL_SetTextureScaleMode(texture, SDL_SCALEMODE_LINEAR);
    for (int i = 0; i < steps; ++i) {
        SDL_SetRenderTarget(renderer, menu_blur[i]);
        SDL_FRect to = {0, 0, (float)sizes[i][0], (float)sizes[i][1]};
        if (i == 0) {
            SDL_RenderTexture(renderer, texture, &src, &to);
        } else {
            SDL_RenderTexture(renderer, menu_blur[i - 1], nullptr, &to);
        }
    }
    SDL_SetRenderTarget(renderer, old);
    SDL_SetTextureScaleMode(texture, mode_before);
    if (edge) {
        // A 4x4 grid of vertices (the window's edges and the panel's), the reduced panel mapped onto the panel's
        // rectangle and clamped outside it; the colour darkens the fill, more at the window's edges.
        float xs[4] = {0, panel.x, panel.x + panel.w, whole.w}, ys[4] = {0, panel.y, panel.y + panel.h, whole.h};
        const float inner = 0.42f, outer = 0.18f;
        SDL_Vertex v[16];
        for (int j = 0; j < 4; ++j)
            for (int i = 0; i < 4; ++i) {
                bool out_x = (i == 0 && panel.x > 0.5f) || (i == 3 && panel.x + panel.w < whole.w - 0.5f);
                bool out_y = (j == 0 && panel.y > 0.5f) || (j == 3 && panel.y + panel.h < whole.h - 0.5f);
                float c = inner * (out_x ? outer / inner : 1.0f) * (out_y ? outer / inner : 1.0f);
                if (out_x && out_y) c = outer * 0.7f;
                SDL_Vertex &e = v[j * 4 + i];
                e.position = {xs[i], ys[j]};
                e.color = {c, c, c, 1.0f};
                e.tex_coord = {(xs[i] - panel.x) / panel.w, (ys[j] - panel.y) / panel.h};
            }
        int idx[54], n = 0;
        for (int j = 0; j < 3; ++j)
            for (int i = 0; i < 3; ++i) {
                int a = j * 4 + i, b = a + 1, c = a + 4, d = a + 5;
                int quad[6] = {a, b, c, b, d, c};
                for (int k = 0; k < 6; ++k) idx[n++] = quad[k];
            }
        SDL_SetRenderTextureAddressMode(renderer, SDL_TEXTURE_ADDRESS_CLAMP, SDL_TEXTURE_ADDRESS_CLAMP);
        SDL_RenderGeometry(renderer, menu_blur[4], v, 16, idx, n);
        SDL_SetRenderTextureAddressMode(renderer, SDL_TEXTURE_ADDRESS_AUTO, SDL_TEXTURE_ADDRESS_AUTO);
        SDL_RenderTexture(renderer, texture, &src, &panel);
        return true;
    }
    // Cover the whole window at the panel's aspect (4:3), centred: uniform scale, the overflow cut.
    double cover = SDL_max(ww / gw, wh / gh);
    double cw = gw * cover, ch = gh * cover;
    SDL_FRect back = {(float)((ww - cw) / 2 * density), (float)((wh - ch) / 2 * density), (float)(cw * density),
                      (float)(ch * density)};
    SDL_RenderTexture(renderer, menu_blur[3], nullptr, &back);
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    SDL_SetRenderDrawColor(renderer, 0, 0, 0, 150);
    SDL_RenderFillRect(renderer, &whole);
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
    SDL_RenderTexture(renderer, texture, &src, &panel);
    return true;
}

// HD vehicles (lane C16; link/native_hd_vehicles.cpp): the screen's 2x unit pixels that still show
// in the picture, laid over it at the picture's scale (the regions' too, so with Map zoom the units
// are sharper, not only larger). hd_argb is the overlay at N times the picture's size (N the HD
// scale, 2 or 3, ra2_hd_scale), transparent but where a unit's Nx pixels show; each new picture clears
// the box it wrote last and writes the new.
extern "C" __attribute__((weak)) int ra2_hd_overlay(const void *, int, int, int, uint32_t *, int (*)[4], int, int *count)
{
    *count = 0;
    return 0;
}
extern "C" __attribute__((weak)) int ra2_hd_scale(void) { return 2; }
SDL_Texture *hd_texture = nullptr;
std::vector<uint32_t> hd_argb;
int hd_w = 0, hd_h = 0, hd_scale = 2;   // hd_scale: the overlay texture's, taken before each overlay
constexpr int kHdAreas = 64;
int hd_areas[kHdAreas][4], hd_area_count = 0;   // the areas written last (1x pixels: x, y, w, h)
bool hd_shown = false;
std::vector<uint32_t> hd_last;   // the overlay as its texture holds it
// A mode change drops any present not yet made (Scout1250): `Deferred` holds the game surface's
// pixels by pointer, and the mode change frees the surface those pixels belonged to, so presenting
// it afterwards memcpys from freed memory. Both the textures and the pending present go here, so the
// next blit -- with pixels this mode's surface owns -- is the one presented.
extern "C" void ra2_sdl_host_mode_changed(void)
{
    deferred_pending = false;
    drop_picture_textures();
    layout_dirty = true;
}

// Drop both textures so the next present makes them again (SDL_EVENT_RENDER_DEVICE_RESET's "all
// textures need to be recreated"). The sizes go to zero as well, so present_now's own size check
// rebuilds the picture texture even when the picture's size is unchanged -- a reset does not
// change the size, so that check alone would keep the stale one.
void drop_picture_textures()
{
    if (texture) SDL_DestroyTexture(texture);
    texture = nullptr;
    tex_w = tex_h = 0;
    if (hd_texture) SDL_DestroyTexture(hd_texture);
    hd_texture = nullptr;
    hd_w = hd_h = 0;
    hd_area_count = 0;
    hd_shown = false;
    picture_upload_all = hd_upload_all = true;   // new textures: the next picture and overlay go up whole
    hd_last.clear();
}
// Returns whether the overlay shown changed (its areas or their pixels).
bool hd_update(const void *pixels, int width, int height, int pitch)
{
    if (!pixels) return false;      // the last picture again: the overlay stays as it is
    int N = ra2_hd_scale();
    if (hd_w != width || hd_h != height || hd_scale != N) {
        if (hd_texture) SDL_DestroyTexture(hd_texture);
        hd_texture = nullptr;
        hd_argb.assign((size_t)width * height * N * N, 0);
        hd_w = width;
        hd_h = height;
        hd_scale = N;
        hd_area_count = 0;
        hd_shown = false;
    }
    int W = width * N;
    int old_areas[kHdAreas][4], old_count = hd_area_count;
    memcpy(old_areas, hd_areas, sizeof hd_areas);
    for (int k = 0; k < old_count; ++k)
        for (int y = old_areas[k][1] * N; y < (old_areas[k][1] + old_areas[k][3]) * N; ++y)
            memset(&hd_argb[(size_t)y * W + old_areas[k][0] * N], 0, (size_t)old_areas[k][2] * N * sizeof(uint32_t));
    bool any = ra2_hd_overlay(pixels, pitch, width, height, hd_argb.data(), hd_areas, kHdAreas, &hd_area_count) != 0;
    if (!any && !hd_shown) return false;
    if (!hd_texture) {
        hd_texture = SDL_CreateTexture(renderer, SDL_PIXELFORMAT_ARGB8888, SDL_TEXTUREACCESS_STREAMING, W, height * N);
        hd_upload_all = true;
        if (!hd_texture) return true;
        SDL_SetTextureBlendMode(hd_texture, SDL_BLENDMODE_BLEND);
    }
    SDL_SetTextureScaleMode(hd_texture, picture_scale_mode);
    // Nothing goes up when the overlay is as it was (the same areas, the same pixels in them: hd_last
    // holds what the texture has), as it is in most pictures where the units stand still.
    if (hd_last.size() != hd_argb.size()) {
        hd_last.assign(hd_argb.size(), 0);
        hd_upload_all = true;
    }
    bool changed = hd_upload_all || hd_shown != any || old_count != hd_area_count ||
                   memcmp(old_areas, hd_areas, sizeof(int) * 4 * hd_area_count) != 0;
    for (int k = 0; k < hd_area_count && !changed; ++k)
        for (int y = hd_areas[k][1] * N; y < (hd_areas[k][1] + hd_areas[k][3]) * N && !changed; ++y) {
            size_t i = (size_t)y * W + hd_areas[k][0] * N;
            changed = memcmp(&hd_argb[i], &hd_last[i], (size_t)hd_areas[k][2] * N * sizeof(uint32_t)) != 0;
        }
    hd_shown = any;
    if (!changed) return false;
    // The areas cleared and the areas written go up (the whole texture after a reset).
    auto upload = [&](const int *a) {
        SDL_Rect r = {a[0] * N, a[1] * N, a[2] * N, a[3] * N};
        if (r.w <= 0 || r.h <= 0) return;
        SDL_UpdateTexture(hd_texture, &r, &hd_argb[(size_t)r.y * W + r.x], W * sizeof(uint32_t));
        for (int y = r.y; y < r.y + r.h; ++y)
            memcpy(&hd_last[(size_t)y * W + r.x], &hd_argb[(size_t)y * W + r.x], (size_t)r.w * sizeof(uint32_t));
    };
    if (hd_upload_all) {
        int all[4] = {0, 0, width, height};
        upload(all);
        hd_upload_all = false;
        return true;
    }
    for (int k = 0; k < old_count; ++k) upload(old_areas[k]);
    for (int k = 0; k < hd_area_count; ++k) upload(hd_areas[k]);
    return true;
}

bool presents_frozen = false;   // the combined app's swap (lane Y5): the last frame stays
// A mod's splash picture , drawn over the game's start-up frames while they are still black
// (the game reads its archives and rules meanwhile) and never again after its first picture: Splash=<file> in the
// mod's mod.ini, else splash.png, else Resources/splashScreen.png (a CnCNet client's).
// A PNG, centred in the game picture's place, at most 60% of its width and 40% of its height. Drawn with the game's
// frames, so it takes their layout (drawn at the window's making it showed in a quarter of an iPad's screen).
std::string mod_splash_path()
{
    const char *dir = ra2port::mod_dir();
    if (!dir || !*dir) return std::string();
    std::string root = dir;
    std::vector<std::string> names;
    if (FILE *f = fopen((root + "/mod.ini").c_str(), "r")) {
        char line[512];
        while (fgets(line, sizeof line, f)) {
            char *p = line;
            while (*p == ' ' || *p == '\t') ++p;
            if (strncasecmp(p, "Splash", 6) != 0) continue;
            p += 6;
            while (*p == ' ' || *p == '\t') ++p;
            if (*p != '=') continue;
            ++p;
            while (*p == ' ' || *p == '\t') ++p;
            size_t n = strcspn(p, ";\r\n");
            while (n > 0 && (p[n - 1] == ' ' || p[n - 1] == '\t')) --n;
            std::string name(p, n);
            for (char &c : name) if (c == '\\') c = '/';
            if (!name.empty() && name.find("..") == std::string::npos) names.push_back(name);
        }
        fclose(f);
    }
    names.push_back("splash.png");
    names.push_back("Resources/splashScreen.png");
    for (const std::string &name : names) {
        std::string path = root + "/" + name;
        if (access(path.c_str(), R_OK) == 0) return path;
    }
    return std::string();
}

int splash_state = 0;     // 0: not looked for, 1: shown while the frames are black, 2: done
SDL_Texture *splash_texture = nullptr;
int splash_w = 0, splash_h = 0;

// Whether the splash goes over this frame (it ends for good at the game's first frame with anything in it).
bool splash_wanted(const void *pixels, int width, int height, int pitch)
{
    if (splash_state == 2) return false;
    if (splash_state == 0) {
        splash_state = 2;
        std::string path = mod_splash_path();
        if (path.empty()) return false;
        SDL_Surface *picture = SDL_LoadPNG(path.c_str());
        if (!picture) {
            fprintf(stderr, "host: mod splash %s not read: %s\n", path.c_str(), SDL_GetError());
            return false;
        }
        splash_texture = SDL_CreateTextureFromSurface(renderer, picture);
        splash_w = picture->w;
        splash_h = picture->h;
        SDL_DestroySurface(picture);
        if (!splash_texture) return false;
        SDL_SetTextureScaleMode(splash_texture, SDL_SCALEMODE_LINEAR);
        splash_state = 1;
        fprintf(stderr, "host: mod splash %s (%dx%d)\n", path.c_str(), splash_w, splash_h);
    }
    const unsigned char *row = (const unsigned char *)pixels;
    bool blank = row != nullptr;
    for (int y = 0; blank && y < height; ++y, row += pitch)
        for (int x = 0; x < width * 2; ++x)
            if (row[x]) { blank = false; break; }
    if (!blank) {
        SDL_DestroyTexture(splash_texture);
        splash_texture = nullptr;
        splash_state = 2;
        fprintf(stderr, "host: mod splash ends (the game's first picture)\n");
    }
    return blank;
}

void draw_splash(const SDL_FRect &area)
{
    if (!splash_texture || area.w <= 0 || area.h <= 0) return;
    float scale = area.w * 0.6f / splash_w;
    if (splash_h * scale > area.h * 0.4f) scale = area.h * 0.4f / splash_h;
    SDL_FRect at = {area.x + (area.w - splash_w * scale) / 2, area.y + (area.h - splash_h * scale) / 2,
                    splash_w * scale, splash_h * scale};
    SDL_RenderTexture(renderer, splash_texture, nullptr, &at);
}

int mod_menu_bg_state = 0;  // 0: not loaded, 1: ready, 2: absent/failed
std::string mod_menu_bg_for;
SDL_Texture *mod_menu_bg_texture = nullptr;
int mod_menu_bg_w = 0, mod_menu_bg_h = 0;

int mod_lobby_bg_state = 0;  // 0: not loaded, 1: ready, 2: absent/failed
std::string mod_lobby_bg_for;
SDL_Texture *mod_lobby_bg_texture = nullptr;
int mod_lobby_bg_w = 0, mod_lobby_bg_h = 0;

int mod_menu_logo_state = 0;  // 0: not loaded, 1: ready, 2: absent/failed
std::string mod_menu_logo_for;
SDL_Texture *mod_menu_logo_texture = nullptr;
int mod_menu_logo_w = 0, mod_menu_logo_h = 0;

int mod_loading_bg_state = 0;  // 0: not loaded, 1: ready, 2: absent/failed
std::string mod_loading_bg_for;
SDL_Texture *mod_loading_bg_texture = nullptr;
int mod_loading_bg_w = 0, mod_loading_bg_h = 0;

struct ModMenuButtonTex {
    SDL_Texture *tex = nullptr;
    int w = 0, h = 0;
};
int mod_menu_btns_state = 0;  // 0: not loaded, 1: ready, 2: absent
std::string mod_menu_btns_for;
ModMenuButtonTex mod_menu_btn_tex[ra2port::mod_menu::BTN_COUNT][2];
unsigned char mod_menu_accent[3] = {220, 190, 96};
unsigned char mod_menu_bg_rgb[3] = {14, 18, 22};
unsigned char mod_menu_panel_rgb[3] = {140, 155, 165};
unsigned char mod_menu_window_rgb[3] = {220, 190, 96};
unsigned char mod_menu_label_rgb[3] = {245, 245, 235};

void ensure_mod_menu_buttons(const char *dir)
{
    if (!dir || !*dir) return;
    if (mod_menu_btns_state != 0 && mod_menu_btns_for == dir) return;
    for (int i = 0; i < ra2port::mod_menu::BTN_COUNT; ++i) {
        for (int s = 0; s < 2; ++s) {
            if (mod_menu_btn_tex[i][s].tex) {
                SDL_DestroyTexture(mod_menu_btn_tex[i][s].tex);
                mod_menu_btn_tex[i][s].tex = nullptr;
            }
            mod_menu_btn_tex[i][s].w = 0;
            mod_menu_btn_tex[i][s].h = 0;
        }
    }
    mod_menu_btns_for = dir;
    mod_menu_btns_state = 2;
    mod_menu_accent[0] = 220;
    mod_menu_accent[1] = 190;
    mod_menu_accent[2] = 96;
    ra2port_mod_menu_accent_rgb(&mod_menu_accent[0], &mod_menu_accent[1], &mod_menu_accent[2]);
    ra2port_mod_menu_palette(mod_menu_bg_rgb, mod_menu_panel_rgb, mod_menu_window_rgb, mod_menu_label_rgb);

    int loaded = 0;
    for (int i = 0; i < ra2port::mod_menu::BTN_COUNT; ++i) {
        for (int s = 0; s < 2; ++s) {
            const char *path = ra2port_mod_menu_button_path(i, s);
            if (!path || !*path) continue;
            SDL_Surface *surf = SDL_LoadPNG(path);
            if (!surf) continue;
            SDL_Texture *t = SDL_CreateTextureFromSurface(renderer, surf);
            int w = surf->w, h = surf->h;
            SDL_DestroySurface(surf);
            if (!t || w <= 0 || h <= 0) {
                if (t) SDL_DestroyTexture(t);
                continue;
            }
            SDL_SetTextureScaleMode(t, SDL_SCALEMODE_LINEAR);
            SDL_SetTextureBlendMode(t, SDL_BLENDMODE_BLEND);
            mod_menu_btn_tex[i][s].tex = t;
            mod_menu_btn_tex[i][s].w = w;
            mod_menu_btn_tex[i][s].h = h;
            if (s == 0) ++loaded;
        }
    }
    if (loaded > 0) {
        mod_menu_btns_state = 1;
        fprintf(stderr, "host: mod menu button textures ready (%d buttons)\n", loaded);
    }
}

bool draw_mod_menu_sidebar(SDL_Texture *game_tex, SDL_Texture *game_hd, bool use_hd, const SDL_FRect &dst)
{
    const char *dir = ra2port::mod_dir();
    if (!dir || !*dir) return false;
    ensure_mod_menu_buttons(dir);

    int ids[24] = {};
    int rects[24][4] = {};
    int states[24] = {};
    int is_main = 0;
    int count = ra2port_menu_sidebar_buttons(ids, rects, states, 24, &is_main);
    if (count <= 0) return false;

    // Sleek dark translucent glass sidebar panel styled from the mod's own DTACnCNetClient/
    // GlobalThemeSettings palette while keeping every supported button hitbox exact.
    float sx = dst.w / 800.0f;
    float sy = dst.h / 600.0f;
    SDL_FRect panel = {dst.x + 632.0f * sx, dst.y, 168.0f * sx, dst.h};
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    SDL_SetRenderDrawColor(renderer, mod_menu_bg_rgb[0], mod_menu_bg_rgb[1], mod_menu_bg_rgb[2], 195);
    SDL_RenderFillRect(renderer, &panel);

    SDL_FRect edge = {panel.x, panel.y, SDL_max(2.0f, 2.0f * sx), panel.h};
    SDL_SetRenderDrawColor(renderer, mod_menu_window_rgb[0], mod_menu_window_rgb[1], mod_menu_window_rgb[2], 185);
    SDL_RenderFillRect(renderer, &edge);

    for (int i = 0; i < count; ++i) {
        // Leave out unsupported online/LAN main menu controls cleanly.
        if (ra2port::mod_menu::is_unsupported_main_menu_button(ids[i], is_main != 0)) continue;
        SDL_FRect b_dst = {dst.x + rects[i][0] * sx, dst.y + rects[i][1] * sy,
                           rects[i][2] * sx, rects[i][3] * sy};
        int kind = ra2port::mod_menu::map_yr_button_to_menu_kind(ids[i], is_main != 0);
        bool active = (states[i] & 3) != 0;
        if (mod_menu_btns_state == 1 && kind >= 0 && mod_menu_btn_tex[kind][0].tex) {
            const ModMenuButtonTex &bt = (active && mod_menu_btn_tex[kind][1].tex)
                ? mod_menu_btn_tex[kind][1] : mod_menu_btn_tex[kind][0];
            SDL_SetRenderDrawColor(renderer, 0, 0, 0, active ? 148 : 92);
            SDL_RenderFillRect(renderer, &b_dst);
            if (active) {
                SDL_SetRenderDrawColor(renderer, mod_menu_window_rgb[0], mod_menu_window_rgb[1], mod_menu_window_rgb[2], 220);
            } else {
                SDL_SetRenderDrawColor(renderer, mod_menu_panel_rgb[0], mod_menu_panel_rgb[1], mod_menu_panel_rgb[2], 95);
            }
            SDL_RenderRect(renderer, &b_dst);
            float pad_x = b_dst.w * 0.05f;
            float pad_y = b_dst.h * 0.06f;
            float avail_w = SDL_max(1.0f, b_dst.w - 2.0f * pad_x);
            float avail_h = SDL_max(1.0f, b_dst.h - 2.0f * pad_y);
            float fit = SDL_min(avail_w / (float)bt.w, avail_h / (float)bt.h);
            float tw = bt.w * fit;
            float th = bt.h * fit;
            SDL_FRect tex_dst = {b_dst.x + (b_dst.w - tw) * 0.5f,
                                 b_dst.y + (b_dst.h - th) * 0.5f, tw, th};
            SDL_RenderTexture(renderer, bt.tex, nullptr, &tex_dst);
        } else {
            // Supported native buttons without a mod PNG (e.g. Single Player, Play Red Alert 2):
            // composite their exact native button rectangle with subtle neutral tint + mod border.
            SDL_FRect src = {(float)rects[i][0], (float)rects[i][1],
                             (float)rects[i][2], (float)rects[i][3]};
            SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
            Uint8 tint_r = active ? 235 : 195;
            Uint8 tint_g = active ? 235 : 200;
            Uint8 tint_b = active ? 245 : 212;
            SDL_SetTextureColorMod(game_tex, tint_r, tint_g, tint_b);
            SDL_RenderTexture(renderer, game_tex, &src, &b_dst);
            SDL_SetTextureColorMod(game_tex, 255, 255, 255);
            if (use_hd && game_hd) SDL_RenderTexture(renderer, game_hd, &src, &b_dst);
            SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
            SDL_SetRenderDrawColor(renderer, mod_menu_bg_rgb[0], mod_menu_bg_rgb[1], mod_menu_bg_rgb[2], active ? 26 : 64);
            SDL_RenderFillRect(renderer, &b_dst);
            SDL_SetRenderDrawColor(renderer,
                                   active ? mod_menu_window_rgb[0] : mod_menu_panel_rgb[0],
                                   active ? mod_menu_window_rgb[1] : mod_menu_panel_rgb[1],
                                   active ? mod_menu_window_rgb[2] : mod_menu_panel_rgb[2],
                                   active ? 225 : 120);
            SDL_RenderRect(renderer, &b_dst);
        }
    }
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
    return true;
}

void draw_mod_submenu_layout(SDL_Texture *game_tex, SDL_Texture *game_hd, bool use_hd, const SDL_FRect &dst)
{
    const char *dir = ra2port::mod_dir();
    if (!dir || !*dir) {
        SDL_RenderTexture(renderer, game_tex, nullptr, &dst);
        if (use_hd && game_hd) SDL_RenderTexture(renderer, game_hd, nullptr, &dst);
        return;
    }
    ensure_mod_menu_buttons(dir);

    float sx = dst.w / 800.0f;
    float sy = dst.h / 600.0f;

    // 1. Left content card (0..632, 0..600): Skirmish map/player/options pane, Campaign, Load, Options.
    SDL_FRect left_src = {0.0f, 0.0f, 632.0f, 600.0f};
    SDL_FRect left_dst = {dst.x, dst.y, 632.0f * sx, dst.h};
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    SDL_SetRenderDrawColor(renderer, mod_menu_bg_rgb[0], mod_menu_bg_rgb[1], mod_menu_bg_rgb[2], 190);
    SDL_RenderFillRect(renderer, &left_dst);
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
    SDL_RenderTexture(renderer, game_tex, &left_src, &left_dst);
    if (use_hd && game_hd) SDL_RenderTexture(renderer, game_hd, &left_src, &left_dst);

    // 2. Right action sidebar (632..800, 0..600): replace stock Yuri crimson metallic slab with
    //    a sleek mod-themed dark-glass panel and draw each visible right-column button cleanly.
    SDL_FRect right_dst = {dst.x + 632.0f * sx, dst.y, 168.0f * sx, dst.h};
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    SDL_SetRenderDrawColor(renderer, mod_menu_bg_rgb[0], mod_menu_bg_rgb[1], mod_menu_bg_rgb[2], 208);
    SDL_RenderFillRect(renderer, &right_dst);

    SDL_FRect divider = {right_dst.x, right_dst.y, SDL_max(2.0f, 2.0f * sx), right_dst.h};
    SDL_SetRenderDrawColor(renderer, mod_menu_window_rgb[0], mod_menu_window_rgb[1], mod_menu_window_rgb[2], 190);
    SDL_RenderFillRect(renderer, &divider);

    int ids[48] = {};
    int rects[48][4] = {};
    int states[48] = {};
    int is_main = 0;
    int count = ra2port_menu_sidebar_buttons(ids, rects, states, 48, &is_main);
    int right_buttons_drawn = 0;
    for (int i = 0; i < count; ++i) {
        if (rects[i][0] < 590 || rects[i][2] < 40 || rects[i][3] < 14) continue;
        // Clamp source/dest cleanly inside 800x600.
        int rx = rects[i][0], ry = rects[i][1], rw = rects[i][2], rh = rects[i][3];
        if (rx < 0 || ry < 0 || rx + rw > 800 || ry + rh > 600) continue;
        SDL_FRect b_dst = {dst.x + rx * sx, dst.y + ry * sy, rw * sx, rh * sy};
        bool active = (states[i] & 3) != 0;
        int kind = ra2port::mod_menu::map_yr_button_to_menu_kind(ids[i], false);
        if (mod_menu_btns_state == 1 && kind >= 0 && mod_menu_btn_tex[kind][0].tex) {
            const ModMenuButtonTex &bt = (active && mod_menu_btn_tex[kind][1].tex)
                ? mod_menu_btn_tex[kind][1] : mod_menu_btn_tex[kind][0];
            SDL_SetRenderDrawColor(renderer, 0, 0, 0, active ? 152 : 96);
            SDL_RenderFillRect(renderer, &b_dst);
            SDL_SetRenderDrawColor(renderer,
                                   active ? mod_menu_window_rgb[0] : mod_menu_panel_rgb[0],
                                   active ? mod_menu_window_rgb[1] : mod_menu_panel_rgb[1],
                                   active ? mod_menu_window_rgb[2] : mod_menu_panel_rgb[2],
                                   active ? 225 : 110);
            SDL_RenderRect(renderer, &b_dst);
            float pad_x = b_dst.w * 0.05f;
            float pad_y = b_dst.h * 0.06f;
            float avail_w = SDL_max(1.0f, b_dst.w - 2.0f * pad_x);
            float avail_h = SDL_max(1.0f, b_dst.h - 2.0f * pad_y);
            float fit = SDL_min(avail_w / (float)bt.w, avail_h / (float)bt.h);
            float tw = bt.w * fit;
            float th = bt.h * fit;
            SDL_FRect tex_dst = {b_dst.x + (b_dst.w - tw) * 0.5f,
                                 b_dst.y + (b_dst.h - th) * 0.5f, tw, th};
            SDL_RenderTexture(renderer, bt.tex, nullptr, &tex_dst);
        } else {
            // Submenu action buttons (Start Game, Choose Map, Game Options, OK, Cancel, etc.):
            // preserve exact native label & hitbox with cohesive neutral tint + mod-palette border.
            SDL_FRect b_src = {(float)rx, (float)ry, (float)rw, (float)rh};
            SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
            Uint8 tint_r = active ? 235 : 196;
            Uint8 tint_g = active ? 235 : 202;
            Uint8 tint_b = active ? 245 : 214;
            SDL_SetTextureColorMod(game_tex, tint_r, tint_g, tint_b);
            SDL_RenderTexture(renderer, game_tex, &b_src, &b_dst);
            SDL_SetTextureColorMod(game_tex, 255, 255, 255);
            if (use_hd && game_hd) SDL_RenderTexture(renderer, game_hd, &b_src, &b_dst);
            SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
            SDL_SetRenderDrawColor(renderer, mod_menu_bg_rgb[0], mod_menu_bg_rgb[1], mod_menu_bg_rgb[2], active ? 28 : 66);
            SDL_RenderFillRect(renderer, &b_dst);
            SDL_SetRenderDrawColor(renderer,
                                   active ? mod_menu_window_rgb[0] : mod_menu_panel_rgb[0],
                                   active ? mod_menu_window_rgb[1] : mod_menu_panel_rgb[1],
                                   active ? mod_menu_window_rgb[2] : mod_menu_panel_rgb[2],
                                   active ? 225 : 120);
            SDL_RenderRect(renderer, &b_dst);
        }
        ++right_buttons_drawn;
    }

    // If a dialog has no visible right-column controls, keep the right strip content intact
    // (e.g. a full-width centered dialog or loading screen) so nothing is ever hidden.
    if (right_buttons_drawn == 0) {
        SDL_FRect right_src = {632.0f, 0.0f, 168.0f, 600.0f};
        SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
        SDL_RenderTexture(renderer, game_tex, &right_src, &right_dst);
        if (use_hd && game_hd) SDL_RenderTexture(renderer, game_hd, &right_src, &right_dst);
    }

    // 3. Outer crisp mod-palette window frame around the 800x600 dialog card.
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    SDL_FRect outer = {dst.x - 2.0f, dst.y - 2.0f, dst.w + 4.0f, dst.h + 4.0f};
    SDL_SetRenderDrawColor(renderer, 0, 0, 0, 185);
    SDL_RenderRect(renderer, &outer);
    SDL_SetRenderDrawColor(renderer, mod_menu_window_rgb[0], mod_menu_window_rgb[1], mod_menu_window_rgb[2], 185);
    SDL_RenderRect(renderer, &dst);
    SDL_FRect inner = {dst.x + 1.0f, dst.y + 1.0f, SDL_max(1.0f, dst.w - 2.0f), SDL_max(1.0f, dst.h - 2.0f)};
    SDL_SetRenderDrawColor(renderer, mod_menu_panel_rgb[0], mod_menu_panel_rgb[1], mod_menu_panel_rgb[2], 110);
    SDL_RenderRect(renderer, &inner);
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
}

bool mod_boot_loading()
{
    return !ra2port_menu_shown() && !ra2_enh_loading_shown() && !ra2port::movie_playing() &&
           !ra2_enh_game_in_play();
}

bool mod_menu_sidebar_only()
{
    static bool last_sidebar_only = false;
    if (!ra2port_menu_shown() || ra2_enh_loading_shown() || ra2port::movie_playing() || ra2_enh_game_in_play() ||
        pic_w != 800 || pic_h != 600) {
        last_sidebar_only = false;
        return false;
    }
    int ids[4] = {};
    int rects[4][4] = {};
    int states[4] = {};
    int is_main = 0;
    int n = ra2port_menu_sidebar_buttons(ids, rects, states, 4, &is_main);
    if (n == 0) {
        return last_sidebar_only;
    }
    last_sidebar_only = (ra2port_menu_is_sidebar_only() != 0);
    return last_sidebar_only;
}

void ensure_mod_menu_logo(const char *dir)
{
    if (!dir || !*dir) return;
    if (mod_menu_logo_state != 0 && mod_menu_logo_for == dir) return;
    if (mod_menu_logo_texture) {
        SDL_DestroyTexture(mod_menu_logo_texture);
        mod_menu_logo_texture = nullptr;
    }
    mod_menu_logo_for = dir;
    mod_menu_logo_state = 2;
    std::string path = mod_splash_path();
    if (path.empty()) return;
    SDL_Surface *surf = SDL_LoadPNG(path.c_str());
    if (!surf) {
        fprintf(stderr, "host: mod menu logo %s not read: %s\n", path.c_str(), SDL_GetError());
        return;
    }
    mod_menu_logo_texture = SDL_CreateTextureFromSurface(renderer, surf);
    mod_menu_logo_w = surf->w;
    mod_menu_logo_h = surf->h;
    SDL_DestroySurface(surf);
    if (!mod_menu_logo_texture || mod_menu_logo_w <= 0 || mod_menu_logo_h <= 0) return;
    SDL_SetTextureScaleMode(mod_menu_logo_texture, SDL_SCALEMODE_LINEAR);
    mod_menu_logo_state = 1;
    fprintf(stderr, "host: mod menu logo ready %s (%dx%d)\n", path.c_str(), mod_menu_logo_w, mod_menu_logo_h);
}

bool draw_mod_loading_bg(float density)
{
    const char *dir = ra2port::mod_dir();
    if (!dir || !*dir) return false;
    if (mod_loading_bg_state == 0 || mod_loading_bg_for != dir) {
        if (mod_loading_bg_texture) {
            SDL_DestroyTexture(mod_loading_bg_texture);
            mod_loading_bg_texture = nullptr;
        }
        mod_loading_bg_for = dir;
        mod_loading_bg_state = 2;
        const char *path = ra2port_mod_loading_bg_path();
        if (!path || !*path) return false;
        SDL_Surface *surf = SDL_LoadPNG(path);
        if (!surf) {
            fprintf(stderr, "host: mod loading bg %s not read: %s\n", path, SDL_GetError());
            return false;
        }
        mod_loading_bg_texture = SDL_CreateTextureFromSurface(renderer, surf);
        mod_loading_bg_w = surf->w;
        mod_loading_bg_h = surf->h;
        SDL_DestroySurface(surf);
        if (!mod_loading_bg_texture || mod_loading_bg_w <= 0 || mod_loading_bg_h <= 0) return false;
        SDL_SetTextureScaleMode(mod_loading_bg_texture, SDL_SCALEMODE_LINEAR);
        mod_loading_bg_state = 1;
        fprintf(stderr, "host: mod loading bg ready %s (%dx%d)\n", path, mod_loading_bg_w, mod_loading_bg_h);
    }
    if (mod_loading_bg_state != 1 || !mod_loading_bg_texture) return false;
    int ww = 0, wh = 0;
    SDL_GetWindowSize(window, &ww, &wh);
    if (ww <= 0 || wh <= 0) return false;
    double cover = SDL_max(ww / (double)mod_loading_bg_w, wh / (double)mod_loading_bg_h);
    double cw = mod_loading_bg_w * cover, ch = mod_loading_bg_h * cover;
    SDL_FRect back = {(float)((ww - cw) / 2 * density), (float)((wh - ch) / 2 * density),
                      (float)(cw * density), (float)(ch * density)};
    SDL_RenderTexture(renderer, mod_loading_bg_texture, nullptr, &back);
    return true;
}

bool draw_mod_lobby_bg(float density)
{
    if (!ra2port_menu_shown() || ra2_enh_loading_shown() ||
        ra2port::movie_playing() || ra2_enh_game_in_play())
        return false;
    const char *dir = ra2port::mod_dir();
    if (!dir || !*dir) return false;
    if (mod_lobby_bg_state == 0 || mod_lobby_bg_for != dir) {
        if (mod_lobby_bg_texture) {
            SDL_DestroyTexture(mod_lobby_bg_texture);
            mod_lobby_bg_texture = nullptr;
        }
        mod_lobby_bg_for = dir;
        mod_lobby_bg_state = 2;
        const char *path = ra2port_mod_lobby_bg_path();
        if (!path || !*path) return false;
        SDL_Surface *surf = SDL_LoadPNG(path);
        if (!surf) {
            fprintf(stderr, "host: mod lobby bg %s not read: %s\n", path, SDL_GetError());
            return false;
        }
        mod_lobby_bg_texture = SDL_CreateTextureFromSurface(renderer, surf);
        mod_lobby_bg_w = surf->w;
        mod_lobby_bg_h = surf->h;
        SDL_DestroySurface(surf);
        if (!mod_lobby_bg_texture || mod_lobby_bg_w <= 0 || mod_lobby_bg_h <= 0) return false;
        SDL_SetTextureScaleMode(mod_lobby_bg_texture, SDL_SCALEMODE_LINEAR);
        mod_lobby_bg_state = 1;
        fprintf(stderr, "host: mod lobby bg ready %s (%dx%d)\n", path, mod_lobby_bg_w, mod_lobby_bg_h);
    }
    if (mod_lobby_bg_state != 1 || !mod_lobby_bg_texture) return false;
    int ww = 0, wh = 0;
    SDL_GetWindowSize(window, &ww, &wh);
    if (ww <= 0 || wh <= 0) return false;
    double cover = SDL_max(ww / (double)mod_lobby_bg_w, wh / (double)mod_lobby_bg_h);
    double cw = mod_lobby_bg_w * cover, ch = mod_lobby_bg_h * cover;
    SDL_FRect back = {(float)((ww - cw) / 2 * density), (float)((wh - ch) / 2 * density),
                      (float)(cw * density), (float)(ch * density)};
    SDL_RenderTexture(renderer, mod_lobby_bg_texture, nullptr, &back);
    SDL_FRect whole = {0, 0, (float)(ww * density), (float)(wh * density)};
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
    SDL_SetRenderDrawColor(renderer, 0, 0, 0, 72);
    SDL_RenderFillRect(renderer, &whole);
    SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
    return true;
}

bool draw_mod_menu_bg(float density, bool dim)
{
    if ((!ra2port_menu_shown() && !ra2_enh_loading_shown() && !mod_boot_loading()) ||
        ra2port::movie_playing() || ra2_enh_game_in_play())
        return false;
    const char *dir = ra2port::mod_dir();
    if (!dir || !*dir) return false;
    if (mod_menu_bg_state == 0 || mod_menu_bg_for != dir) {
        if (mod_menu_bg_texture) {
            SDL_DestroyTexture(mod_menu_bg_texture);
            mod_menu_bg_texture = nullptr;
        }
        mod_menu_bg_for = dir;
        mod_menu_bg_state = 2;
        const char *path = ra2port_mod_menu_bg_path();
        if (!path || !*path) return false;
        SDL_Surface *surf = SDL_LoadPNG(path);
        if (!surf) {
            fprintf(stderr, "host: mod menu bg %s not read: %s\n", path, SDL_GetError());
            return false;
        }
        mod_menu_bg_texture = SDL_CreateTextureFromSurface(renderer, surf);
        mod_menu_bg_w = surf->w;
        mod_menu_bg_h = surf->h;
        SDL_DestroySurface(surf);
        if (!mod_menu_bg_texture || mod_menu_bg_w <= 0 || mod_menu_bg_h <= 0) return false;
        SDL_SetTextureScaleMode(mod_menu_bg_texture, SDL_SCALEMODE_LINEAR);
        mod_menu_bg_state = 1;
        fprintf(stderr, "host: mod menu bg ready %s (%dx%d)\n", path, mod_menu_bg_w, mod_menu_bg_h);
    }
    if (mod_menu_bg_state != 1 || !mod_menu_bg_texture) return false;
    ensure_mod_menu_logo(dir);
    int ww = 0, wh = 0;
    SDL_GetWindowSize(window, &ww, &wh);
    if (ww <= 0 || wh <= 0) return false;
    double cover = SDL_max(ww / (double)mod_menu_bg_w, wh / (double)mod_menu_bg_h);
    double cw = mod_menu_bg_w * cover, ch = mod_menu_bg_h * cover;
    SDL_FRect back = {(float)((ww - cw) / 2 * density), (float)((wh - ch) / 2 * density),
                      (float)(cw * density), (float)(ch * density)};
    SDL_RenderTexture(renderer, mod_menu_bg_texture, nullptr, &back);
    if (dim) {
        SDL_FRect whole = {0, 0, (float)(ww * density), (float)(wh * density)};
        SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
        SDL_SetRenderDrawColor(renderer, 0, 0, 0, 88);
        SDL_RenderFillRect(renderer, &whole);
        SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
    }
    return true;
}
// The display refresh period the present throttle reads (see present_now). Kept until the
// window's display or that display's current mode changes (pump_events resets it on
// SDL_EVENT_WINDOW_DISPLAY_CHANGED and SDL_EVENT_DISPLAY_CURRENT_MODE_CHANGED), so a move
// to a display with another refresh rate does not leave a stale period behind.
Uint64 present_period_ns = 0;
SDL_DisplayID present_period_display = 0;
// The game's Main_Loop frame number (frame() below), so present_now can tell the extra presents
// within one game frame (the cursor redraw) from the next frame's own picture.
int present_loop_frame = 0;
void forget_present_period()
{
    present_period_ns = 0;
    present_period_display = 0;
}
void present_now(const void *pixels, int width, int height, int pitch)
{
    if (in_background || !renderer) return;     // iOS: no drawing in the background
    if (presents_frozen) return;
    // One present a display refresh at most, with vsync on (Scout1249, the user's judder: "it
    // only stutters when I move the mouse in the game window"). The game draws its own cursor,
    // and as the pointer moves it redraws it and unlocks the primary, which reaches the host as
    // another blit wanting a present. With vsync on every present waits for the next vblank, so
    // presents asked for faster than the display can show take their slot from the game's own
    // frame. Measured on the user's machine, wiggling the mouse in play: 60 presents a second
    // and 14.7 game frames a second -- four presents for every frame, the animation stopping
    // while the pointer moved, and the same run with the mouse still gave 60.7 frames. The
    // surface holds the newest picture, so a present that arrives early loses nothing by
    // waiting: the next one shows the cursor where it is by then.
    // Only with vsync on: with it off the renderer does not wait for the display, so presents
    // are not limited to the refresh rate and the host keeps presenting as it did before.
    // Only a new picture from the game (pixels) is throttled: a re-present of the picture
    // already in the texture (pixels == nullptr: redraw after a layout change, the step
    // server's screenshot) draws nothing new and must not be held back, or a screenshot
    // taken right after a frame would wait for the next present that never comes.
    // Only extra presents within the same game frame are held back: a game frame's own picture
    // goes out even when it arrives a little before one display period has passed, and vsync
    // makes it wait for the next vblank. Deferring that frame instead let the loop fall back
    // to its own 62.5 fps timer and miss refreshes with the mouse still (Mike's measurement on
    // the Mac, 60 Hz: 62.5 game frames a second, about 57 presents, before this).
    if (pixels && picture_vsync) {
        static Uint64 last_drawn_ns = 0;
        static int last_drawn_frame = -1;
        SDL_DisplayID id = window ? SDL_GetDisplayForWindow(window) : SDL_GetPrimaryDisplay();
        if (!present_period_ns || id != present_period_display) {
            double hz = 60.0;
            const SDL_DisplayMode *mode = id ? SDL_GetCurrentDisplayMode(id) : nullptr;
            if (mode && mode->refresh_rate_numerator > 0 && mode->refresh_rate_denominator > 0)
                hz = (double)mode->refresh_rate_numerator / (double)mode->refresh_rate_denominator;
            else if (mode && mode->refresh_rate > 1.0f)
                hz = (double)mode->refresh_rate;
            if (hz < 1.0) hz = 60.0;
            present_period_ns = (Uint64)(1e9 / hz);
            present_period_display = id;
        }
        Uint64 now_ns = SDL_GetTicksNS();
        if (last_drawn_ns && present_loop_frame == last_drawn_frame && now_ns - last_drawn_ns < present_period_ns) {
            // Too soon for the display to show another in this game frame: keep the request
            // for a later pump.
            deferred_pending = true;
            return;
        }
        last_drawn_ns = now_ns;
        last_drawn_frame = present_loop_frame;
    } else if (pixels && !picture_vsync && present_loop_frame > 0) {
        static Uint64 last_unpaced_ns = 0;
        static int last_unpaced_frame = -1;
        Uint64 now_ns = SDL_GetTicksNS();
        if (last_unpaced_ns && present_loop_frame == last_unpaced_frame && now_ns - last_unpaced_ns < 4000000ull) {
            deferred_pending = true;
            return;
        }
        last_unpaced_ns = now_ns;
        last_unpaced_frame = present_loop_frame;
    }
    last_present_ms = SDL_GetTicks();
    // RA2_NATIVE_PRESENT_COUNT=1 (diagnostics, Scout1249): presents a second against the game's
    // own frames a second. One line per 5 s.
    {
        static const bool count = getenv("RA2_NATIVE_PRESENT_COUNT") != nullptr;
        if (count) {
            static Uint64 since = 0; static unsigned n = 0;
            Uint64 now = SDL_GetTicks();
            if (!since) since = now;
            ++n;
            if (now - since >= 5000) {
                fprintf(stderr, "presents: %.1f a second\n", n * 1000.0 / (double)(now - since));
                fflush(stderr);
                since = now; n = 0;
            }
        }
    }
    if (!texture || tex_w != width || tex_h != height) {
        battle_ok = false;
        if (texture) SDL_DestroyTexture(texture);
        // The game's resolution (its DirectDraw display mode): the window
        // takes that size (in points; fullscreen keeps the display) and the
        // mouse maps onto those pixels.
        pic_w = width;
        pic_h = height;
        // A mode the player chose (start-up, Options): its height is the lines widescreen keeps.
        // At Zoom gestures' render scale the picture is the mode made twice as tall above the command bar: the lines
        // are the mode's own (lane P102: kept scaled, they asked for a twice-as-large mode, which was scaled again).
        if (!widescreen_own_change) {
            int scale = ra2_enh_render_scale();
            widescreen_lines = scale > 1 && height > 32 ? (height - 32) / scale + 32 : height;
        }
        widescreen_own_change = false;
        fit_window(width, height);
        update_layout();
        SDL_PixelFormat format = picture_texture_format();
        texture = SDL_CreateTexture(renderer, format, SDL_TEXTUREACCESS_STREAMING, width, height);
        texture_wide = format != SDL_PIXELFORMAT_RGB565;
        picture_upload_all = true;
        if (texture) SDL_SetTextureBlendMode(texture, SDL_BLENDMODE_NONE);     // opaque, as the RGB565 texture was
        // Sharp pixels at any scale (Retina 2x, fullscreen's fractional fit), unless the
        // Picture scaling enhancement chose another mode.
        if (texture) SDL_SetTextureScaleMode(texture, picture_scale_mode);
        tex_w = width;
        tex_h = height;
    }
    // The split layout follows the game: the window is refitted when the sidebar surface's
    // height changes for this picture (a game starting), the layout when a dialog in play
    // opens or closes.
    {
        double ratio = 1.0;
        bool possible = ra2_enh_sidebar_split(pic_h, &ratio);
        if (possible != split_fitted) {
            fit_window(pic_w, pic_h);
            layout_dirty = true;
        }
        if (split_wanted(&ratio) != split_on) layout_dirty = true;
        // The menus' scale (lane Y11b) follows the game: a menu shown or gone, a game starting.
        static int menu_state = -1;
        int box_w = 0, box_h = 0;
        int menu_now = (menu_like() ? 1 : 0) | (ra2port_menu_shown() ? 2 : 0);
        if (dialog_box_shown(&box_w, &box_h)) menu_now |= 4 | box_w << 3 | box_h << 15;
        // The battlefield behind the in-play dialogs (Menu fill): a menu opening in play, before this picture replaces
        // the last game frame in the texture.
        if (!ra2_enh_game_in_play()) battle_ok = false;
        else if (menu_fill_on && (menu_now & 2) && menu_state >= 0 && !(menu_state & 2)) snapshot_battlefield();
        if (menu_now != menu_state) {
            menu_state = menu_now;
            layout_dirty = true;
        }
        // The zoom layout follows the game too: a game starting or loading, a dialog, a movie.
        double show[4];
        int full[4];
        bool zoom = !ra2port_menu_shown() && !ra2port::movie_playing() && ra2_enh_map_shown(pic_w, pic_h, show, full);
        if (zoom != zoom_on || (zoom && ra2_enh_map_generation() != zoom_generation)) layout_dirty = true;
        // The window's size and usable area as they are now, twice a second: a size read while the window was still
        // changing (an iPad starting fullscreen read 1560x354 points, the picture drawn in a corner until the app
        // went to the background and back) sends no resize event to correct it.
        static Uint64 size_checked_ms = 0;
        Uint64 now_ms = SDL_GetTicks();
        if (!layout_dirty && window && now_ms - size_checked_ms >= 500) {
            size_checked_ms = now_ms;
            hostos::Rect now;
            void *native = nullptr;
            read_usable(&now, &native);
            if (fabs(now.x - usable.x) > 0.5 || fabs(now.y - usable.y) > 0.5 || fabs(now.w - usable.w) > 0.5 || fabs(now.h - usable.h) > 0.5) {
                fprintf(stderr, "host: window now %.0fx%.0f points (the layout had %.0fx%.0f): laid out again\n", now.w, now.h, usable.w, usable.h);
                layout_dirty = true;
            }
        }
    }
    if (layout_dirty) update_layout();
    {
        ra2perf::Scope upload(ra2perf::Upload);
        if (pixels && texture) upload_picture(pixels, width, height, pitch);
        hd_update(pixels, width, height, pitch);
    }
    // No drawing while the window's drawable has no size (lane P32: a renderer made on the window
    // the combined app keeps, after a swap, before the window has its size back, or with no screen
    // to draw on): Metal's next drawable for a zero-height layer aborts the process ("texture
    // height zero"). The picture is kept in the texture and drawn when the size comes back (the
    // window's pixel-size event, pump_events).
    {
        int ow = 0, oh = 0;
        if (!SDL_GetCurrentRenderOutputSize(renderer, &ow, &oh) || ow <= 0 || oh <= 0) {
            if (!drawable_waiting) fprintf(stderr, "host: the window's drawable is %dx%d: drawing waits for its size\n", ow, oh);
            drawable_waiting = true;
            return;
        }
        if (drawable_waiting) fprintf(stderr, "host: the window's drawable is %dx%d again: drawing resumes\n", ow, oh);
        drawable_waiting = false;
    }
    float density = pixel_density();
    bool splash = splash_wanted(pixels, width, height, pitch);
    // The picture (with_hd: and the HD vehicles' overlay; RA2_NATIVE_HD_COMPARE dumps it both ways).
    auto draw_picture = [&](bool with_hd) {
        bool hd_was = hd_shown;
        if (!with_hd) hd_shown = false;
        SDL_SetRenderDrawColor(renderer, 0, 0, 0, 255);
        SDL_RenderClear(renderer);
        SDL_FRect dst = {(float)(picture.x * density), (float)(picture.y * density), (float)(picture.w * density), (float)(picture.h * density)};
        // Scale movies (enhancement): while a full movie plays, draw its rectangle from the picture as
        // large as the picture holds, keeping its shape. Done here, at composite time, and not in the
        // game's surface: the game draws a movie over its own 640x480 rectangle and assumes only that
        // much of the picture changed, so enlarging it in place left the next screen half scaled (the
        // Movies & Credits backdrop stretched with its buttons at the old size).
        int mvx = 0, mvy = 0, mvw = 0, mvh = 0;
        if (texture && ra2port::movie_scale() && ra2port::movie_rect(&mvx, &mvy, &mvw, &mvh) &&
            mvw > 0 && mvh > 0 && mvw <= width && mvh <= height) {
            double fit = (double)picture.w / mvw < (double)picture.h / mvh ? (double)picture.w / mvw : (double)picture.h / mvh;
            if (fit > 1.0) {
                SDL_FRect src = {(float)mvx, (float)mvy, (float)mvw, (float)mvh};
                float w = (float)(mvw * fit), h = (float)(mvh * fit);
                SDL_FRect to = {(float)(picture.x * density) + (float)((picture.w - w) / 2) * density,
                                (float)(picture.y * density) + (float)((picture.h - h) / 2) * density,
                                w * density, h * density};
                SDL_RenderTexture(renderer, texture, &src, &to);
                draw_overlay(density);
                hd_shown = hd_was;
                return;
            }
        }
        int box_w = 0, box_h = 0;
        bool boot_drew = false;
        if (mod_boot_loading() && ra2port::mod_dir() && *ra2port::mod_dir()) {
            const char *mdir = ra2port::mod_dir();
            if (draw_mod_loading_bg(density)) {
                ensure_mod_menu_logo(mdir);
                if (mod_menu_logo_state == 1 && mod_menu_logo_texture && mod_menu_logo_w > 0 && mod_menu_logo_h > 0) {
                    int ww = 0, wh = 0;
                    SDL_GetWindowSize(window, &ww, &wh);
                    double max_w = ww * density * 0.64;
                    double max_h = wh * density * 0.34;
                    if (max_w > 1.0 && max_h > 1.0) {
                        double scale = SDL_min(max_w / mod_menu_logo_w, max_h / mod_menu_logo_h);
                        double lw = mod_menu_logo_w * scale;
                        double lh = mod_menu_logo_h * scale;
                        SDL_FRect logo_dst = {(float)((ww * density - lw) * 0.5),
                                              (float)((wh * density - lh) * 0.5),
                                              (float)lw, (float)lh};
                        SDL_RenderTexture(renderer, mod_menu_logo_texture, nullptr, &logo_dst);
                    }
                }
                boot_drew = true;
            } else if (draw_mod_menu_bg(density, false)) {
                boot_drew = true;
            } else {
                ensure_mod_menu_logo(mdir);
                if (mod_menu_logo_state == 1 && mod_menu_logo_texture && mod_menu_logo_w > 0 && mod_menu_logo_h > 0) {
                    int ww = 0, wh = 0;
                    SDL_GetWindowSize(window, &ww, &wh);
                    SDL_SetRenderDrawColor(renderer, 0, 0, 0, 255);
                    SDL_RenderClear(renderer);
                    double max_w = ww * density * 0.72;
                    double max_h = wh * density * 0.42;
                    if (max_w > 1.0 && max_h > 1.0) {
                        double scale = SDL_min(max_w / mod_menu_logo_w, max_h / mod_menu_logo_h);
                        double lw = mod_menu_logo_w * scale;
                        double lh = mod_menu_logo_h * scale;
                        SDL_FRect logo_dst = {(float)((ww * density - lw) * 0.5),
                                              (float)((wh * density - lh) * 0.5),
                                              (float)lw, (float)lh};
                        SDL_RenderTexture(renderer, mod_menu_logo_texture, nullptr, &logo_dst);
                    }
                    boot_drew = true;
                }
            }
        }
        if (boot_drew) {
            // Full-screen mod boot/loading art rendered cleanly (no stock splash/logo overlay).
        } else if (texture && !regions.empty() && dialog_box_shown(&box_w, &box_h) && fill_menu_bands(density)) {
            // The in-play dialogs' box with Menu fill's Blurred backdrop (lane P100): drawn with its bands.
            const char *mdir = ra2port::mod_dir();
            if (mdir && *mdir) {
                ensure_mod_menu_buttons(mdir);
                const Region &r = regions.front();
                SDL_FRect box_dst = {(float)(r.dx * density), (float)(r.dy * density),
                                     (float)(r.dw * density), (float)(r.dh * density)};
                SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
                SDL_SetRenderDrawColor(renderer, mod_menu_window_rgb[0], mod_menu_window_rgb[1], mod_menu_window_rgb[2], 175);
                SDL_RenderRect(renderer, &box_dst);
                SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
            }
        } else if (texture && !regions.empty()) {
            // Split or zoomed: each region of the picture at its own scale (the map view larger
            // with the zoom, the sidebar column's rows that its surface holds filling the height).
            for (const Region &r : regions) {
                SDL_FRect src = {(float)r.sx, (float)r.sy, (float)r.sw, (float)r.sh};
                SDL_FRect to = {(float)(r.dx * density), (float)(r.dy * density), (float)(r.dw * density), (float)(r.dh * density)};
                SDL_RenderTexture(renderer, texture, &src, &to);
                if (hd_shown && hd_texture) {
                    float N = (float)hd_scale;
                    SDL_FRect src2 = {src.x * N, src.y * N, src.w * N, src.h * N};
                    SDL_RenderTexture(renderer, hd_texture, &src2, &to);
                }
            }
        } else if (texture && [&]() {
                bool so = mod_menu_sidebar_only();
                if (so) {
                    if (!draw_mod_menu_bg(density, false)) return false;
                    if (!draw_mod_menu_sidebar(texture, hd_texture, hd_shown, dst)) {
                        SDL_FRect src = {628.0f, 0.0f, 172.0f, 600.0f};
                        SDL_FRect dst_strip = {dst.x + dst.w * (628.0f / 800.0f), dst.y, dst.w * (172.0f / 800.0f), dst.h};
                        SDL_RenderTexture(renderer, texture, &src, &dst_strip);
                        if (hd_shown && hd_texture) SDL_RenderTexture(renderer, hd_texture, &src, &dst_strip);
                        const char *mdir = ra2port::mod_dir();
                        if (mdir && *mdir) {
                            ensure_mod_menu_buttons(mdir);
                            SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_BLEND);
                            SDL_FRect edge = {dst_strip.x, dst_strip.y, SDL_max(2.0f, 2.0f * (dst.w / 800.0f)), dst_strip.h};
                            SDL_SetRenderDrawColor(renderer, mod_menu_window_rgb[0], mod_menu_window_rgb[1], mod_menu_window_rgb[2], 175);
                            SDL_RenderFillRect(renderer, &edge);
                            SDL_SetRenderDrawBlendMode(renderer, SDL_BLENDMODE_NONE);
                        }
                    }
                } else {
                    static const bool direct_skirmish_boot =
                        (getenv("RA2_NATIVE_SKIRMISH_LAUNCH") && *getenv("RA2_NATIVE_SKIRMISH_LAUNCH")) ||
                        (getenv("RA2_NATIVE_MOD_SHELL") && getenv("RA2_NATIVE_MOD_SHELL")[0] == '1');
                    if (ra2_enh_loading_shown()) {
                        if (!draw_mod_loading_bg(density) && !direct_skirmish_boot &&
                            !draw_mod_menu_bg(density, true)) return false;
                    } else {
                        if (!draw_mod_lobby_bg(density) && !draw_mod_menu_bg(density, true)) return false;
                    }
                    if (pic_w == 800 && pic_h == 600 && ra2port_menu_shown() &&
                        !ra2_enh_loading_shown() && !ra2port::movie_playing() && !ra2_enh_game_in_play()) {
                        draw_mod_submenu_layout(texture, hd_texture, hd_shown, dst);
                    } else {
                        SDL_RenderTexture(renderer, texture, nullptr, &dst);
                        if (hd_shown && hd_texture) SDL_RenderTexture(renderer, hd_texture, nullptr, &dst);
                    }
                }
                return true;
            }()) {
        } else if (texture && !fill_menu_bands(density)) {
            SDL_RenderTexture(renderer, texture, nullptr, &dst);
            if (hd_shown && hd_texture) SDL_RenderTexture(renderer, hd_texture, nullptr, &dst);
        }
        if (splash && !boot_drew) draw_splash(dst);
        draw_overlay(density);
        hd_shown = hd_was;
    };
    draw_picture(true);
    // RA2_NATIVE_WINDOW_DUMP=<file> (test runs): every 2 s, the whole window
    // as drawn (device pixels: the scaling, letterbox and fullscreen) to
    // <file>.<n>.bmp; RA2_NATIVE_WINDOW_DUMP_MS=<ms> sets another period (0: every present).
    static const char *window_dump = getenv("RA2_NATIVE_WINDOW_DUMP");
    static const char *window_dump_period = getenv("RA2_NATIVE_WINDOW_DUMP_MS");
    static Uint64 window_dump_ms = 0;
    static int window_dump_count = 0;
    if (!window_dump_to.empty()) {     // the step server's screenshot (lane P21): this picture to that file
        if (SDL_Surface *shot = SDL_RenderReadPixels(renderer, nullptr)) {
            SDL_SaveBMP(shot, window_dump_to.c_str());
            SDL_DestroySurface(shot);
        }
        window_dump_to.clear();
    }
    if (window_dump && *window_dump && (window_dump_count == 0 || window_dump_now ||
            SDL_GetTicks() - window_dump_ms >= (Uint64)(window_dump_period ? atoi(window_dump_period) : 2000))) {
        window_dump_ms = SDL_GetTicks();
        // RA2_NATIVE_WINDOW_DUMP_LOG=1 (test runs, lane N21): every picture's number logged, so a test
        // can place each in the run's log.
        static const bool window_dump_log = getenv("RA2_NATIVE_WINDOW_DUMP_LOG") != nullptr;
        if (window_dump_now || window_dump_log) fprintf(stderr, "host: window dump %d\n", window_dump_count);
        window_dump_now = false;
        if (SDL_Surface *shot = SDL_RenderReadPixels(renderer, nullptr)) {
            char name[1024];
            snprintf(name, sizeof name, "%s.%d.bmp", window_dump, window_dump_count++);
            SDL_SaveBMP(shot, name);
            SDL_DestroySurface(shot);
            // RA2_NATIVE_HD_COMPARE=1 (HD vehicles, lane C16): the same picture without the 2x overlay
            // beside it, <file>.<n>.1x.bmp, for before/after comparisons of one frame.
            static const bool hd_compare = getenv("RA2_NATIVE_HD_COMPARE") != nullptr;
            if (hd_compare && hd_shown) {
                draw_picture(false);
                if (SDL_Surface *plain = SDL_RenderReadPixels(renderer, nullptr)) {
                    snprintf(name, sizeof name, "%s.%d.1x.bmp", window_dump, window_dump_count - 1);
                    SDL_SaveBMP(plain, name);
                    SDL_DestroySurface(plain);
                }
                draw_picture(true);
            }
        }
    }
    { ra2perf::Scope present(ra2perf::Present); SDL_RenderPresent(renderer); }
    if (pixels) record_perf_sample();
    {
        static bool s_loading_done = false;
        static bool s_loading_85 = false;
        static bool s_loading_direct = false;
        static bool s_loading_init = false;
        if (!s_loading_init) {
            s_loading_init = true;
            const char *sk = getenv("RA2_NATIVE_SKIRMISH_LAUNCH");
            const char *cp = getenv("RA2_NATIVE_CAMPAIGN_LAUNCH");
            s_loading_direct = (sk && *sk) || (cp && *cp);
        }
        if (ra2_enh_loading_shown()) {
            s_loading_done = false;
            if (!s_loading_85) {
                s_loading_85 = true;
                hostos::loading_progress(85, "Preparing battlefield\xe2\x80\xa6");
            }
        } else if (!s_loading_done && pixels && !ra2port::movie_playing()) {
            bool ready = (controls == Controls::play) ||
                         (controls == Controls::menu && !s_loading_direct);
            if (ready) {
                s_loading_done = true;
                s_loading_85 = false;
                s_loading_direct = false;
                hostos::loading_progress(100, "Ready");
            }
        }
    }
}

extern "C" void ra2_host_loading_progress(int percent, const char *stage)
{
    hostos::loading_progress(percent, stage);
}

// The last picture again (a toggle changed, the layout moved, folded).
void redraw()
{
    if (SDL_IsMainThread() && texture) present_now(nullptr, tex_w, tex_h, 0);
}
}
// The step server's screenshot (lane P21, ra2/glue/stepserver_native.inc; test scaffolding): the last picture drawn,
// as the window shows it, to a BMP file. 1 when written from this (the main) thread.
extern "C" int ra2port_screenshot(const char *path)
{
    if (!SDL_IsMainThread() || !texture || !renderer) return 0;
    window_dump_to = path;
    present_now(nullptr, tex_w, tex_h, 0);
    return window_dump_to.empty() ? 1 : 0;
}
namespace {

void set_relative_cursor(bool show)
{
    if (show) SDL_ShowCursor(); else SDL_HideCursor();
}

// Audio: an SDL3 playback stream (stereo, signed 16-bit) that asks the port's
// DirectSound mixer for every block the device consumes.
void (*audio_mix)(short *out, int frames) = nullptr;
SDL_AudioStream *audio_stream = nullptr;
void SDLCALL audio_callback(void *, SDL_AudioStream *stream, int additional, int)
{
    short block[2048 * 2];
    while (additional > 0) {
        int frames = additional / 4;
        if (frames > 2048) frames = 2048;
        if (frames <= 0) break;
        audio_mix(block, frames);
        SDL_PutAudioStreamData(stream, block, frames * 4);
        additional -= frames * 4;
    }
}
bool open_audio(int rate, void (*mix)(short *out, int frames))
{
    // One line on stderr either way (user report 2026-11-09, M20: no sound in
    // play): the SDL driver and device, or why none opened.
    if (!SDL_WasInit(SDL_INIT_AUDIO) && !SDL_InitSubSystem(SDL_INIT_AUDIO)) {
        fprintf(stderr, "audio: SDL audio init failed: %s\n", SDL_GetError());
        return false;
    }
    audio_mix = mix;
    SDL_AudioSpec spec = {SDL_AUDIO_S16, 2, rate};
    SDL_AudioStream *stream = SDL_OpenAudioDeviceStream(SDL_AUDIO_DEVICE_DEFAULT_PLAYBACK, &spec, audio_callback, nullptr);
    if (!stream) {
        fprintf(stderr, "audio: no playback device (driver %s): %s\n", SDL_GetCurrentAudioDriver() ? SDL_GetCurrentAudioDriver() : "none", SDL_GetError());
        return false;
    }
    SDL_ResumeAudioStreamDevice(stream);
    audio_stream = stream;
    const char *device = SDL_GetAudioDeviceName(SDL_GetAudioStreamDevice(stream));
    fprintf(stderr, "audio: playing on \"%s\" (driver %s, %d Hz stereo)\n", device ? device : "default", SDL_GetCurrentAudioDriver(), rate);
    return true;
}

// Scripted input (--input-script=<file>, RA2_NATIVE_INPUT_SCRIPT; test runs):
// one event per line, "<frame> <action> <args>", run when that Main_Loop
// frame begins, through the same SDL event path as a player's input. A point
// P is "X Y" in game pixels or "@ID[:n][+dx,dy]": the screen pixel of the
// human player's n-th object of type ID (default the first), moved by dx, dy
// cells (the skirmish harness answers, link/harness_input.cpp).
//   move P | ldown P | lup P | rdown P | rup P
//   click P        move, then left down and up on the next two frames
//   rclick P       the same with the right button
//   drag P0 P1     move, left down, move, left up on four frames
//   key NAME       key down and up (SDL key names: A, Return, Escape, F1...)
//   keydown NAME | keyup NAME
// '#' starts a comment. A first field "t<ms>" instead of a frame plays the
// event that many milliseconds after the window opened (menus and dialogs,
// where no Main_Loop frame runs; Scout1119, M14); the order of the lines is
// kept within each kind. "d<k>+<ms>" plays it that many milliseconds after
// the k-th dialog was shown (counting every dialog the game shows); "s<k>+<ms>"
// that many milliseconds after the menu had settled once the k-th was shown (no
// work, input or repaint for 250 ms: its slide-in done; USER32 exposure_check, C5).
// Timed lines play in the order written.
struct Scripted { int frame; SDL_Event event; std::string spec; int ms = -1; int dialog = 0; };   // dialog < 0: "s<k>"
extern "C" long long ra2port_dialog_shown_ms(int k);
extern "C" long long ra2port_dialog_settled_ms(int k);
extern "C" long long ra2port_now_ms(void);
std::vector<Scripted> script;
size_t script_next = 0;
std::vector<Scripted> *script_out = &script;   // where parsed lines go (the file's script, or the step server's live lines)

int script_ms = -1;     // the line being read is timed ("t<ms>"): its events' offset
int script_dialog = 0;  // ... after the k-th dialog was shown ("d<k>+<ms>"), or settled (-k, "s<k>+<ms>")
Uint64 script_start = 0;
void script_parse_line(char *line);
void script_sort(std::vector<Scripted> &list, size_t from);
void script_mouse_event(int frame, Uint32 type, float x, float y, std::string const &spec, Uint8 button)
{
    Scripted s = {frame, {}, spec};
    if (script_ms >= 0) { s.ms = script_ms + (frame - 1000000) * 60; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
    s.event.type = type;
    if (type == SDL_EVENT_MOUSE_MOTION) {
        s.event.motion.which = script_mouse;
        s.event.motion.x = x;
        s.event.motion.y = y;
    } else {
        s.event.button.which = script_mouse;
        s.event.button.button = button;
        s.event.button.down = type == SDL_EVENT_MOUSE_BUTTON_DOWN;
        s.event.button.clicks = 1;
        s.event.button.x = x;
        s.event.button.y = y;
    }
    script_out->push_back(s);
}

void script_key_event(int frame, bool down, const char *name)
{
    // "cmd+NAME", "alt+NAME": the key with that modifier (fullscreen and quit
    // shortcuts in test runs).
    SDL_Keymod mod = SDL_KMOD_NONE;
    for (;;) {
        if (!strncasecmp(name, "cmd+", 4)) { mod |= SDL_KMOD_LGUI; name += 4; }
        else if (!strncasecmp(name, "alt+", 4)) { mod |= SDL_KMOD_LALT; name += 4; }
        else break;
    }
    // '_' stands for a space in SDL key names ("Left_Ctrl"; M25: Ctrl+number groups).
    std::string spaced(name);
    for (char &c : spaced) if (c == '_') c = ' ';
    SDL_Keycode key = SDL_GetKeyFromName(spaced.c_str());
    if (key == SDLK_UNKNOWN) {
        fprintf(stderr, "input-script: unknown key %s\n", name);
        return;
    }
    Scripted s = {frame, {}, std::string()};
    if (script_ms >= 0) { s.ms = script_ms + (frame - 1000000) * 60; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
    s.event.type = down ? SDL_EVENT_KEY_DOWN : SDL_EVENT_KEY_UP;
    s.event.key.key = key;
    s.event.key.scancode = SDL_GetScancodeFromKey(key, nullptr);
    s.event.key.down = down;
    s.event.key.mod = mod;
    s.event.key.which = script_keyboard;
    script_out->push_back(s);
}

// A point at tokens[i]: "@spec" (one token) or "X Y" (two).
struct Point { float x = 0, y = 0; std::string spec; bool ok = false; };
Point script_point(std::vector<std::string> const &tokens, size_t &i)
{
    Point p;
    if (i < tokens.size() && tokens[i][0] == '@') {
        p.spec = tokens[i++].substr(1);
        p.ok = true;
    } else if (i + 1 < tokens.size()) {
        char *end1 = nullptr, *end2 = nullptr;
        p.x = strtof(tokens[i].c_str(), &end1);
        p.y = strtof(tokens[i + 1].c_str(), &end2);
        p.ok = *end1 == 0 && *end2 == 0;
        i += 2;
    }
    return p;
}

void load_script()
{
    static bool loaded = false;
    if (loaded) return;
    loaded = true;
    const char *path = getenv("RA2_NATIVE_INPUT_SCRIPT");
    if (!path || !*path) return;
    FILE *f = fopen(path, "r");
    if (!f) {
        fprintf(stderr, "input-script: cannot open %s\n", path);
        return;
    }
    char line[256];
    while (fgets(line, sizeof line, f)) script_parse_line(line);
    fclose(f);
    script_sort(script, 0);
    script_ms = -1;
    fprintf(stderr, "input-script: %zu events from %s\n", script.size(), path);
}

// One script line (load_script's, and the step server's live lines: ra2port_script_add).
void script_parse_line(char *line)
{
    {
        if (char *hash = strchr(line, '#')) *hash = 0;
        std::vector<std::string> tokens;
        for (char *t = strtok(line, " \t\r\n"); t; t = strtok(nullptr, " \t\r\n")) tokens.push_back(t);
        if (tokens.size() < 2) return;
        // Timed lines keep the frame arithmetic below (click: +1, +2) as 60 ms steps.
        script_ms = tokens[0][0] == 't' ? atoi(tokens[0].c_str() + 1) : -1;
        script_dialog = 0;
        if (tokens[0][0] == 'd' || tokens[0][0] == 's') {   // d<k>+<ms> / s<k>+<ms>: shown / settled
            script_dialog = atoi(tokens[0].c_str() + 1) * (tokens[0][0] == 's' ? -1 : 1);
            const char *plus = strchr(tokens[0].c_str(), '+');
            script_ms = plus ? atoi(plus + 1) : 0;
        }
        int frame = script_ms >= 0 ? 1000000 : atoi(tokens[0].c_str());
        std::string const action = tokens[1];
        size_t i = 2;
        bool ok = true;
        if (action == "blur" || action == "focus") {
            // blur / focus: the window loses or regains the focus (another app
            // in front; test scaffolding, Scout1209).
            Scripted s = {frame, {}, std::string()};
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            s.event.type = action == "blur" ? SDL_EVENT_WINDOW_FOCUS_LOST : SDL_EVENT_WINDOW_FOCUS_GAINED;
            script_out->push_back(s);
            return;
        }
        if (action == "leave") {
            // leave: the pointer leaves the window (SDL's mouse-leave; lane P48's tests: across the title bar to the
            // window's controls).
            Scripted s = {frame, {}, std::string()};
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            s.event.type = SDL_EVENT_WINDOW_MOUSE_LEAVE;
            script_out->push_back(s);
            return;
        }
        if (action == "resign" || action == "background" || action == "foreground") {
            // resign / background / foreground: the iOS lifecycle as SDL reports it (the scene
            // resigns active, enters the background, becomes active again; test scaffolding,
            // lane C22: a network game's background on the Mac, with RA2_NATIVE_TEST_BACKGROUND_SECONDS).
            Scripted s = {frame, {}, std::string()};
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            s.event.type = action == "resign" ? SDL_EVENT_WILL_ENTER_BACKGROUND
                           : action == "background" ? SDL_EVENT_DID_ENTER_BACKGROUND : SDL_EVENT_DID_ENTER_FOREGROUND;
            script_out->push_back(s);
            return;
        }
        if (action == "toolbar") {
            // toolbar ITEM: the touch controls' item as its button sends it (toolbar_tapped;
            // 3 is A-Move, -2 the Skip button, -3 the Keys button; lane C8's tests, as
            // RA2_NATIVE_TOOLBAR_TAPS on iOS). A hidden control's tap does nothing.
            Scripted s = {frame, {}, std::string()};
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            s.event.type = kScriptedToolbar;
            s.event.user.code = tokens.size() >= 3 ? atoi(tokens[2].c_str()) : -1;
            ok = (s.event.user.code >= 0 && s.event.user.code < kToggleCount) || s.event.user.code == kSkipButton
                 || s.event.user.code == kKeysButton;
            if (ok) script_out->push_back(s);
            if (!ok) fprintf(stderr, "input-script: cannot read line %d %s\n", frame, action.c_str());
            return;
        }
        if (action == "dump") {
            // dump: the last picture drawn again and written to RA2_NATIVE_WINDOW_DUMP whatever its
            // period (lane C16's tests: a dialog idle in its own loop presents nothing new; timed
            // "tMS dump" lines play there too).
            Scripted s = {frame, {}, std::string()};
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            s.event.type = kScriptedDump;
            script_out->push_back(s);
            return;
        }
        if (action == "exitgame") {
            // exitgame: the game ends as the main menu's Exit Game and its question's OK end it
            // (ra2port::request_game_exit, the toggle's path without the toggle): WinMain returns
            // (lane P106's tests: the combined app back to its launcher).
            Scripted s = {frame, {}, std::string()};
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            s.event.type = kScriptedExitGame;
            script_out->push_back(s);
            return;
        }
        if (action == "window" || action == "minimize" || action == "restore" || action == "maximize") {
            // window W H / minimize / restore / maximize: the window's size changed as the player's
            // window controls change it, through SDL (lane P48's tests: the map after a resize).
            Scripted s = {frame, {}, action};   // the action in spec (window.data1/2 hold the size)
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            s.event.type = kScriptedWindow;
            if (action == "window") {
                ok = tokens.size() >= 4;
                s.event.window.data1 = ok ? atoi(tokens[2].c_str()) : 0;
                s.event.window.data2 = ok ? atoi(tokens[3].c_str()) : 0;
                ok = ok && s.event.window.data1 > 0 && s.event.window.data2 > 0;
            }
            if (ok) script_out->push_back(s);
            else fprintf(stderr, "input-script: cannot read line %d %s\n", frame, action.c_str());
            return;
        }
        if (action == "mapcheck") {
            // mapcheck: the window mapping checked both ways over the tactical area (lane C16's tests).
            Scripted s = {frame, {}, std::string()};
            s.event.type = kScriptedMapCheck;
            script_out->push_back(s);
            return;
        }
        if (action == "zoom") {
            // zoom FACTOR X Y: the zoom gestures' step (the wheel's, a pinch's) by FACTOR about the
            // game pixel X, Y (lane C16's tests).
            Scripted s = {frame, {}, std::string()};
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            s.event.type = kScriptedZoom;
            ok = tokens.size() >= 4;
            if (ok) {
                s.event.wheel.y = strtof(tokens[2].c_str(), nullptr);
                size_t at = 3;
                Point anchor = script_point(tokens, at);     // "X Y" or "@ID..." (resolved when played)
                ok = anchor.ok;
                s.spec = anchor.spec;
                s.event.wheel.mouse_x = anchor.x;
                s.event.wheel.mouse_y = anchor.y;
                if (ok) script_out->push_back(s);
            }
            if (!ok) fprintf(stderr, "input-script: cannot read line %d %s\n", frame, action.c_str());
            return;
        }
        if (action == "quit" || action == "wheel") {
            // quit: what Cmd+Q sends (SDL_EVENT_QUIT). wheel DX DY [X Y]: a
            // trackpad scroll of that many SDL units at the game pixel X, Y.
            Scripted s = {frame, {}, std::string()};
            if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
            if (action == "quit") s.event.type = SDL_EVENT_QUIT;
            else if (tokens.size() >= 4) {
                s.event.type = SDL_EVENT_MOUSE_WHEEL;
                s.event.wheel.which = script_mouse;
                s.event.wheel.x = strtof(tokens[2].c_str(), nullptr);
                s.event.wheel.y = strtof(tokens[3].c_str(), nullptr);
                s.event.wheel.mouse_x = tokens.size() >= 6 ? strtof(tokens[4].c_str(), nullptr) : 300.0f;
                s.event.wheel.mouse_y = tokens.size() >= 6 ? strtof(tokens[5].c_str(), nullptr) : 300.0f;
            } else ok = false;
            if (ok) script_out->push_back(s);
        } else if (action == "tdown" || action == "tmove" || action == "tup") {
            // tdown|tmove|tup X Y [finger]: a touch at game pixel X, Y (finger 1 by default;
            // the touch gestures' tests, Scout1248).
            Point a = script_point(tokens, i);
            ok = a.ok;
            if (ok) {
                Scripted s = {frame, {}, a.spec};   // @ID points resolve when played (Scout1295)
                if (script_ms >= 0) { s.ms = script_ms; s.frame = 0x7FFFFFFF; s.dialog = script_dialog; }
                s.event.type = action == "tdown" ? SDL_EVENT_FINGER_DOWN : action == "tmove" ? SDL_EVENT_FINGER_MOTION : SDL_EVENT_FINGER_UP;
                s.event.tfinger.touchID = script_touch;
                s.event.tfinger.fingerID = i < tokens.size() ? (SDL_FingerID)atoi(tokens[i].c_str()) : 1;
                s.event.tfinger.x = a.x;
                s.event.tfinger.y = a.y;
                script_out->push_back(s);
            }
        } else if (action == "key" || action == "keydown" || action == "keyup") {
            if (tokens.size() < 3) ok = false;
            else {
                if (action != "keyup") script_key_event(frame, true, tokens[2].c_str());
                if (action != "keydown") script_key_event(action == "key" ? frame + 1 : frame, false, tokens[2].c_str());
            }
        } else if (action == "drag") {
            Point a = script_point(tokens, i), b = script_point(tokens, i);
            ok = a.ok && b.ok;
            if (ok) {
                script_mouse_event(frame, SDL_EVENT_MOUSE_MOTION, a.x, a.y, a.spec, 0);
                script_mouse_event(frame + 1, SDL_EVENT_MOUSE_BUTTON_DOWN, a.x, a.y, a.spec, SDL_BUTTON_LEFT);
                script_mouse_event(frame + 2, SDL_EVENT_MOUSE_MOTION, b.x, b.y, b.spec, 0);
                script_mouse_event(frame + 3, SDL_EVENT_MOUSE_BUTTON_UP, b.x, b.y, b.spec, SDL_BUTTON_LEFT);
            }
        } else {
            Point a = script_point(tokens, i);
            ok = a.ok;
            if (!ok) {
            } else if (action == "move") script_mouse_event(frame, SDL_EVENT_MOUSE_MOTION, a.x, a.y, a.spec, 0);
            else if (action == "ldown") script_mouse_event(frame, SDL_EVENT_MOUSE_BUTTON_DOWN, a.x, a.y, a.spec, SDL_BUTTON_LEFT);
            else if (action == "lup") script_mouse_event(frame, SDL_EVENT_MOUSE_BUTTON_UP, a.x, a.y, a.spec, SDL_BUTTON_LEFT);
            else if (action == "rdown") script_mouse_event(frame, SDL_EVENT_MOUSE_BUTTON_DOWN, a.x, a.y, a.spec, SDL_BUTTON_RIGHT);
            else if (action == "rup") script_mouse_event(frame, SDL_EVENT_MOUSE_BUTTON_UP, a.x, a.y, a.spec, SDL_BUTTON_RIGHT);
            else if (action == "click" || action == "rclick") {
                Uint8 button = action == "rclick" ? SDL_BUTTON_RIGHT : SDL_BUTTON_LEFT;
                script_mouse_event(frame, SDL_EVENT_MOUSE_MOTION, a.x, a.y, a.spec, 0);
                script_mouse_event(frame + 1, SDL_EVENT_MOUSE_BUTTON_DOWN, a.x, a.y, a.spec, button);
                script_mouse_event(frame + 2, SDL_EVENT_MOUSE_BUTTON_UP, a.x, a.y, a.spec, button);
            } else ok = false;
        }
        if (!ok) fprintf(stderr, "input-script: cannot read line %d %s\n", frame, action.c_str());
    }
}

// Stable by frame from index `from`: the order within a frame is the script's.
void script_sort(std::vector<Scripted> &list, size_t from)
{
    for (size_t i = from + 1; i < list.size(); ++i) {
        for (size_t k = i; k > from && list[k - 1].frame > list[k].frame; --k) {
            Scripted t = list[k - 1];
            list[k - 1] = list[k];
            list[k] = t;
        }
    }
}

// The step server's live input (lane P21, ra2/glue/stepserver_native.inc; test scaffolding): one script line
// without its frame field, played from loop frame `frame` through the same SDL event path as the file's
// lines (frame-keyed actions only: no t/d/s timing). Returns the events queued.
std::vector<Scripted> live_script;
size_t live_next = 0;
}
extern "C" int ra2port_script_add(int frame, const char *text)
{
    char line[320];
    snprintf(line, sizeof line, "%d %s", frame, text);
    size_t before = live_script.size();
    script_out = &live_script;
    script_ms = -1;
    script_dialog = 0;
    script_parse_line(line);
    script_out = &script;
    script_sort(live_script, live_next);
    return (int)(live_script.size() - before);
}
namespace {

void play(Scripted &s, int number);
std::vector<size_t> timed;      // indices of timed events, in order
size_t timed_next = 0;
void frame(int number)
{
    present_loop_frame = number;
    release_held_buttons();
    // Every 30 s of play, the frame rate and (iOS) memory and thermal state in the log
    // (Scout1248).
    {
        static Uint64 since = 0;
        static int frames = 0;
        Uint64 now = SDL_GetTicks();
        if (!since) since = now;
        ++frames;
        if (now - since >= 30000) {
            std::string device = hostos::device_report();
            fprintf(stderr, "host: stats: %.1f frames/s%s%s\n", frames * 1000.0 / (double)(now - since), device.empty() ? "" : ", ", device.c_str());
            since = now;
            frames = 0;
        }
    }
    // Periodic checkpoints while a game runs (Scout1248): the game side saves at the end
    // of this Main_Loop pass.
    if (checkpoints && checkpoint_period_ms) {
        Uint64 now = SDL_GetTicks();
        if (!last_checkpoint_ms) last_checkpoint_ms = now;
        else if (now - last_checkpoint_ms >= checkpoint_period_ms) {
            last_checkpoint_ms = now;
            ra2port::request_checkpoint();
        }
    }
    // The toolbar's queued game commands, and the one-shot modes' release.
    if (!pending_commands.empty()) {
        std::vector<const char *> run;
        run.swap(pending_commands);
        for (const char *name : run)
            fprintf(stderr, "host: command %s %s\n", name, ra2_native_command(name) ? "run" : "not in this build");
    }
    if (mode_release_ms && SDL_GetTicks() >= mode_release_ms) {
        mode_release_ms = 0;
        release_modes();
    }
    // Trackpad panning collected since the last frame (pump_events).
    int dx = (int)pan_dx, dy = (int)pan_dy;
    if (pan_last_ms && SDL_GetTicks() - pan_last_ms > 250) {
        pan_dx = pan_dy = pan_wheel = 0;    // the remainder of a finished gesture
        pan_last_ms = 0;
    } else if (dx || dy) {
        pan_dx -= dx;
        pan_dy -= dy;
        if (!ra2_native_scroll_map((int)pointer_x, (int)pointer_y, dx, dy)) {
            // No map pan in this build: 40 pixels of vertical motion make one
            // wheel notch (the sidebar scroll), fingers up scrolling it up.
            pan_wheel -= dy;
            HWND w = ra2port::main_window();
            for (; pan_wheel >= 40 || pan_wheel <= -40; pan_wheel += pan_wheel > 0 ? -40 : 40) {
                int delta = pan_wheel > 0 ? 120 : -120;
                ra2port::post_message(w, 0x020A, (WPARAM)((delta & 0xFFFF) << 16), mouse_lparam(pointer_x, pointer_y));
            }
        }
    }
    load_script();
    while (script_next < script.size() && script[script_next].frame <= number) {
        play(script[script_next++], number);
    }
    bool played = false;
    while (live_next < live_script.size() && live_script[live_next].frame <= number) {
        if (getenv("RA2_NATIVE_STEP_TRACE")) fprintf(stderr, "step-input: frame %d plays event %u (for %d) %s\n", number, live_script[live_next].event.type, live_script[live_next].frame, live_script[live_next].spec.c_str());
        play(live_script[live_next++], number);
        played = true;
    }
    // RA2_NATIVE_SCRIPT_ONLY=1 (lane P21, the step server's runs): the events played now reach the game's queue now, not at
    // the next PeekMessage pump (at most one a millisecond, user32.cpp): an uncapped loop runs frames faster than that, so
    // the frame a click landed in depended on the machine's speed and a recorded run did not replay the same.
    if (played || (script_next > 0 && script[script_next - 1].frame == number)) {
        static const bool script_only = getenv("RA2_NATIVE_SCRIPT_ONLY") && *getenv("RA2_NATIVE_SCRIPT_ONLY") == '1';
        if (script_only) pump_events();
    }
}
// Timed events (pump_events: menus and dialogs as well as the game).
void play_timed()
{
    load_script();
    if (!script_start) {
        script_start = SDL_GetTicks();
        for (size_t i = 0; i < script.size(); ++i) if (script[i].ms >= 0) timed.push_back(i);
    }
    // Timed events play in script order, each when due.
    Uint64 now = SDL_GetTicks() - script_start;
    while (timed_next < timed.size()) {
        Scripted &s = script[timed[timed_next]];
        if (s.dialog) {
            long long shown = s.dialog > 0 ? ra2port_dialog_shown_ms(s.dialog) : ra2port_dialog_settled_ms(-s.dialog);
            if (shown < 0 || ra2port_now_ms() - shown < s.ms) break;
        } else if ((Uint64)s.ms > now) {
            break;
        }
        fprintf(stderr, "input-script: t%llu event %u (steady %lld ms)\n", (unsigned long long)now, s.event.type, ra2port_now_ms());
        play(script[timed[timed_next++]], -1);
    }
}
void play(Scripted &s, int number)
{
    Uint32 id = window ? SDL_GetWindowID(window) : 0;
    {
        SDL_Event e = s.event;
        if (e.type == kScriptedToolbar) {
            fprintf(stderr, "input-script: frame %d: toolbar item %d\n", number, (int)e.user.code);
            toolbar_tapped((int)e.user.code);
            return;
        }
        if (e.type == kScriptedExitGame) {
            fprintf(stderr, "input-script: frame %d: exit game\n", number);
            ra2port::request_game_exit();
            return;
        }
        if (e.type == kScriptedDump) {
            window_dump_now = true;
            redraw();
            return;
        }
        if (e.type == kScriptedWindow) {
            if (!window) return;
            int w = e.window.data1, h = e.window.data2;
            if (s.spec == "window") {
                if (SDL_GetWindowFlags(window) & SDL_WINDOW_MAXIMIZED) SDL_RestoreWindow(window);
                SDL_SetWindowSize(window, w, h);
            } else if (s.spec == "minimize") SDL_MinimizeWindow(window);
            else if (s.spec == "restore") SDL_RestoreWindow(window);
            else SDL_MaximizeWindow(window);
            SDL_SyncWindow(window);
            int ww = 0, wh = 0;
            SDL_GetWindowSize(window, &ww, &wh);
            fprintf(stderr, "input-script: frame %d: %s %dx%d: window now %dx%d points\n", number, s.spec.c_str(), w, h, ww, wh);
            return;
        }
        if (e.type == kScriptedMapCheck) {
            // Every 7th game pixel of the tactical area to the window and back: the largest error and
            // the pixels that would come back as another (the click lands where it is shown).
            int full[4];
            if (!ra2_enh_tactical_rect(full)) { fprintf(stderr, "input-script: frame %d: mapcheck: no game\n", number); return; }
            // Zoomed, the pixels shown: the part of the view standing for the tactical area.
            int x0 = full[0], y0 = full[1], x1 = full[0] + full[2], y1 = full[1] + full[3];
            if (zoom_on) {
                x0 = (int)ceil(zoom_show[0]);
                y0 = (int)ceil(zoom_show[1]);
                x1 = (int)(zoom_show[0] + zoom_show[2]);
                y1 = (int)(zoom_show[1] + zoom_show[3]);
            }
            double worst = 0;
            int other = 0, checked = 0;
            for (int y = y0; y < y1; y += 7)
                for (int x = x0; x < x1; x += 7) {
                    float wx = 0, wy = 0, bx = 0, by = 0;
                    game_to_window((float)x, (float)y, &wx, &wy);
                    window_to_game(wx, wy, &bx, &by);
                    double err = SDL_max(fabs(bx - x), fabs(by - y));
                    if (err > worst) worst = err;
                    if ((int)bx != x || (int)by != y) ++other;
                    ++checked;
                }
            fprintf(stderr, "host: mapcheck at map zoom %.3f: %d pixels, largest error %.5f, %d come back as another\n", map_zoom,
                    checked, worst, other);
            return;
        }
        if (e.type == kScriptedZoom) {
            if (!s.spec.empty()) {
                int px = 0, py = 0;
                if (!script_resolve_point(s.spec.c_str(), &px, &py)) {
                    fprintf(stderr, "input-script: frame %d: no point for @%s\n", number, s.spec.c_str());
                    return;
                }
                e.wheel.mouse_x = (float)px;
                e.wheel.mouse_y = (float)py;
            }
            float wx = 0, wy = 0;
            game_to_window(e.wheel.mouse_x, e.wheel.mouse_y, &wx, &wy);
            bool took = zoom_at(e.wheel.y, wx, wy);
            fprintf(stderr, "input-script: frame %d: zoom %.3f at %.0f,%.0f%s\n", number, e.wheel.y, e.wheel.mouse_x,
                    e.wheel.mouse_y, took ? "" : " (not over the map in play, or Zoom gestures off)");
            return;
        }
        if (e.type == SDL_EVENT_KEY_DOWN || e.type == SDL_EVENT_KEY_UP) {
            e.key.windowID = id;
        } else if (e.type == SDL_EVENT_WINDOW_FOCUS_LOST || e.type == SDL_EVENT_WINDOW_FOCUS_GAINED
                   || e.type == SDL_EVENT_WINDOW_MOUSE_LEAVE) {
            e.window.windowID = id;
            e.window.data1 = kScriptedFocus;
        } else if (e.type == SDL_EVENT_QUIT || e.type == SDL_EVENT_WILL_ENTER_BACKGROUND || e.type == SDL_EVENT_DID_ENTER_BACKGROUND
                   || e.type == SDL_EVENT_DID_ENTER_FOREGROUND) {
        } else if (e.type == SDL_EVENT_FINGER_DOWN || e.type == SDL_EVENT_FINGER_MOTION || e.type == SDL_EVENT_FINGER_UP) {
            e.tfinger.windowID = id;
            int px = 0, py = 0;
            if (!s.spec.empty()) {
                // @SPEC/dx,dy: dx, dy game pixels from the point, as for the mouse (lane P108: a tap
                // just off a command-bar button). @shown:SPEC[/dx,dy]: the point as the screen shows
                // it at the base scale (the command bar's), taken through the window to the game pixel
                // a finger there gives: with the map zoomed, a point above the bar is in the zoomed view.
                std::string spec = s.spec;
                bool shown = spec.compare(0, 6, "shown:") == 0;
                if (shown) spec.erase(0, 6);
                int ox = 0, oy = 0;
                size_t slash = spec.find('/');
                if (slash != std::string::npos) {
                    sscanf(spec.c_str() + slash + 1, "%d,%d", &ox, &oy);
                    spec.resize(slash);
                }
                if (!script_resolve_point(spec.c_str(), &px, &py)) {
                    fprintf(stderr, "input-script: frame %d: no point for @%s\n", number, s.spec.c_str());
                    return;
                }
                e.tfinger.x = (float)(px + ox);
                e.tfinger.y = (float)(py + oy);
                if (shown && pic_h > 0) {
                    double scale = picture.h / pic_h;
                    float gx = 0, gy = 0;
                    window_to_game((float)(picture.x + e.tfinger.x * scale), (float)(picture.y + e.tfinger.y * scale), &gx, &gy);
                    fprintf(stderr, "input-script: frame %d: @%s shown at %.0f,%.0f is game pixel %.0f,%.0f\n", number,
                            s.spec.c_str(), e.tfinger.x, e.tfinger.y, gx, gy);
                    e.tfinger.x = gx;
                    e.tfinger.y = gy;
                }
            }
        } else if (e.type == SDL_EVENT_MOUSE_WHEEL) {
            e.wheel.windowID = id;
        } else {
            float x = e.type == SDL_EVENT_MOUSE_MOTION ? e.motion.x : e.button.x;
            float y = e.type == SDL_EVENT_MOUSE_MOTION ? e.motion.y : e.button.y;
            if (!s.spec.empty()) {
                // @SPEC/dx,dy: dx, dy game pixels from the point (test scaffolding:
                // a click that moves a little, as a trackpad's does; Scout1209).
                std::string spec = s.spec;
                int ox = 0, oy = 0;
                size_t slash = spec.find('/');
                if (slash != std::string::npos) {
                    sscanf(spec.c_str() + slash + 1, "%d,%d", &ox, &oy);
                    spec.resize(slash);
                }
                int px = 0, py = 0;
                if (!script_resolve_point(spec.c_str(), &px, &py)) {
                    fprintf(stderr, "input-script: frame %d: no point for @%s\n", number, s.spec.c_str());
                    return;
                }
                x = (float)(px + ox);
                y = (float)(py + oy);
            }
            // RA2_NATIVE_SCRIPT_AS_USER=1 (test scaffolding, M27): the event as a player's mouse
            // makes it, in window coordinates (converted back by the pump like a real event).
            static bool as_user = getenv("RA2_NATIVE_SCRIPT_AS_USER") != nullptr;
            if (as_user && renderer) {
                float wx = x, wy = y;
                game_to_window(x, y, &wx, &wy);
                x = wx;
                y = wy;
                if (e.type == SDL_EVENT_MOUSE_MOTION) e.motion.which = 0; else e.button.which = 0;
            }
            if (e.type == SDL_EVENT_MOUSE_MOTION) { e.motion.windowID = id; e.motion.x = x; e.motion.y = y; }
            else { e.button.windowID = id; e.button.x = x; e.button.y = y; }
        }
        SDL_PushEvent(&e);
        // As a player's keyboard: a printable key also types its character (SDL text input).
        static bool as_user_keys = getenv("RA2_NATIVE_SCRIPT_AS_USER") != nullptr;
        if (as_user_keys && e.type == SDL_EVENT_KEY_DOWN && e.key.key >= 0x20 && e.key.key < 0x7F) {
            static char text[2];
            text[0] = (char)e.key.key;
            text[1] = 0;
            SDL_Event t = {};
            t.type = SDL_EVENT_TEXT_INPUT;
            t.text.windowID = id;
            t.text.text = text;
            SDL_PushEvent(&t);
        }
    }
}

// Host::wait: the main thread is about to sleep; show the frame it left in the
// primary (presents from other threads stay deferred to the main thread).
void wait_begins()
{
    if (SDL_IsMainThread()) present_deferred();
}

// Host::keep_alive: SDL_PumpEvents moves the system's events into SDL's queue
// (the window answers, no spinning cursor) without translating them: the game
// reads them at its next PeekMessage, in order, as Windows queued input while
// the original was busy.
void keep_alive()
{
    if (SDL_IsMainThread()) SDL_PumpEvents();
}

// Host::held: the port's pause hold began or ended (Scout1247). The audio device stops
// with it (the mixer's play cursors stand still, as the game's clocks do) and starts again.
// Resume at start (lane I): the system may end the app while it is in the background.
// When going to the background saved a checkpoint (a game was running), a marker file
// says so; coming back removes it. The next start finds it only when the app was ended
// in the background (main.cpp offers the checkpoint then).
uint64_t checkpoint_before_background = 0;
std::string resume_marker() { return hostos::settings_dir() + "/resume.pending"; }
void game_held(bool on)
{
    if (audio_stream) {
        if (on) SDL_PauseAudioStreamDevice(audio_stream);
        else SDL_ResumeAudioStreamDevice(audio_stream);
    }
    fprintf(stderr, "host: game %s\n", on ? "held (paused)" : "running again");
    if (on && in_background && checkpoints && ra2port::last_checkpoint_saved_ns() != checkpoint_before_background) {
        if (FILE *f = fopen(resume_marker().c_str(), "w")) {
            fputs("CHECKPT.SAV\n", f);
            fclose(f);
            fprintf(stderr, "host: resume marker written (checkpoint saved on the way to the background)\n");
        }
    }
}

// The game's own icon on its window (lane C15d: the class icon from the user's game.exe,
// read at run time): the title bar and the taskbar on Windows. The Mac and iOS apps keep
// their bundle icons (an SDL window icon would replace the Dock's). Linux (lane L7) has no
// bundle and no icon in the repo, so its window takes game.exe's icon as Windows does.
void set_window_icon(void *host_window, const uint32_t *argb, int width, int height)
{
#if defined(_WIN32) || defined(__linux__)
    SDL_Window *w = (SDL_Window *)host_window;
    SDL_Surface *icon = SDL_CreateSurfaceFrom(width, height, SDL_PIXELFORMAT_ARGB8888, (void *)argb, width * 4);
    if (w && icon) {
        if (!SDL_SetWindowIcon(w, icon)) fprintf(stderr, "host: window icon: %s\n", SDL_GetError());
        else fprintf(stderr, "host: window icon %dx%d from game.exe\n", width, height);
    }
    SDL_DestroySurface(icon);
#else
    (void)host_window;
    (void)argb;
    (void)width;
    (void)height;
#endif
}

const ra2port::Host sdl_host = {create_window, pump_events, present, set_relative_cursor, open_audio, frame, wait_begins, keep_alive, game_held,
                                set_window_icon};

// Lifecycle (Scout1248): SDL calls this as each event is queued, so going to the
// background takes effect before the game reads its queue again: a checkpoint is asked
// for, the pause is requested and nothing more is drawn.
bool SDLCALL lifecycle_watch(void *, SDL_Event *e)
{
    switch (e->type) {
    case SDL_EVENT_RENDER_TARGETS_RESET: case SDL_EVENT_RENDER_DEVICE_RESET:
        picture_upload_all = hd_upload_all = true;     // the textures' pixels may be gone: the next picture goes up whole
        break;
    case SDL_EVENT_WILL_ENTER_BACKGROUND: case SDL_EVENT_DID_ENTER_BACKGROUND:
        // A network game (lane C22): the resign active (WILL_ENTER_BACKGROUND, from the scene's
        // sceneWillResignActive) leaves it running; the real background (DID_ENTER_BACKGROUND)
        // runs it on the system's background time (background_tick).
        if (!in_background && ra2_native_network_game()) {
            if (e->type == SDL_EVENT_WILL_ENTER_BACKGROUND) {
                if (!net_inactive) fprintf(stderr, "host: inactive (network game: the game runs on)\n");
                net_inactive = true;
                break;
            }
            in_background = true;
            background_runs = true;
            background_leaving = false;
            bool asked = background_asked = background_time_begin();
            double left = background_time_left();
            fprintf(stderr, "host: background (network game: the game runs on; background time %s%s)\n",
                    asked ? "asked" : "not available", left >= 0 ? (" " + std::to_string((int)left) + " s").c_str() : "");
            update_pause();
            break;
        }
        if (!in_background) {
            fprintf(stderr, "host: background\n");
            in_background = true;
            checkpoint_before_background = ra2port::last_checkpoint_saved_ns();
            if (checkpoints) ra2port::request_checkpoint();
            update_pause();
        }
        break;
    case SDL_EVENT_WILL_ENTER_FOREGROUND: case SDL_EVENT_DID_ENTER_FOREGROUND:
        if (net_inactive && !in_background) fprintf(stderr, "host: active again (network game)\n");
        net_inactive = false;
        if (in_background) {
            fprintf(stderr, "host: foreground%s\n", background_runs ? " (network game ran on)" : "");
            in_background = false;
            picture_upload_all = hd_upload_all = true;
            background_runs = false;
            background_leaving = false;
            hostos::background_task_end();
            if (checkpoints && remove(resume_marker().c_str()) == 0) fprintf(stderr, "host: resume marker removed (back in the foreground)\n");
            layout_dirty = true;
            update_pause();
        }
        break;
    default:
        break;
    }
    return true;
}
void audio_interruption(bool on)
{
    fprintf(stderr, "host: audio interruption %s\n", on ? "began" : "ended");
    audio_interrupted = on;
    update_pause();
}
}  // namespace

// The enhancements' display settings (platform/sdl/enhancements.cpp applies them).
// Picture scaling: 0 sharp (SDL_SCALEMODE_PIXELART, the original look), 1 nearest, 2 smooth.
void ra2_host_set_picture_scaling(int mode)
{
    picture_scale_mode = mode == 1 ? SDL_SCALEMODE_NEAREST : mode == 2 ? SDL_SCALEMODE_LINEAR : SDL_SCALEMODE_PIXELART;
    if (texture) SDL_SetTextureScaleMode(texture, picture_scale_mode);
    redraw();
}
void ra2_host_set_vsync(bool on)
{
    if (picture_vsync == on) return;
    picture_vsync = on;
    if (renderer) SDL_SetRenderVSync(renderer, on ? 1 : 0);
}
// Scale movies (enhancement): the host enlarges a playing movie at composite time (draw_picture),
// from the rectangle BinkCopyToBuffer recorded (ra2port::movie_rect), instead of drawing it at
// its own 640x480. The flag lives in the port (ra2port::set_movie_scale, read by the host each
// frame), so setting it here costs nothing per frame. RA2_NATIVE_MOVIE_SCALE=1|0 overrides it for
// a test run.
void ra2_host_set_movie_scale(bool on)
{
    if (const char *env = getenv("RA2_NATIVE_MOVIE_SCALE")) on = *env && *env != '0';
    ra2port::set_movie_scale(on);
}
// Enhancements > Pause when unfocused (enhancements.cpp apply): on, the game is told of a focus
// loss and stops where it is, as the original does; off, it is told nothing and keeps playing,
// and the host does not pause on the loss either. See ignore_system_focus. The environment
// variables keep the last word when named (RA2_NATIVE_IGNORE_FOCUS, RA2_NATIVE_FOCUS_PAUSE).
void ra2_host_set_focus_pause(bool on)
{
    if (!ignore_focus_forced) ignore_system_focus = !on;
    if (!pause_focus_forced) pause_on_focus_loss = app_mode && on;
    fprintf(stderr, "host: focus pause %s: focus reports %s%s, host pause %s\n",
            on ? "on" : "off", ignore_system_focus ? "ignored" : "passed on",
            ignore_focus_forced ? " (RA2_NATIVE_IGNORE_FOCUS)" : "", pause_on_focus_loss ? "on" : "off");
}

void ra2_host_set_perf_log(bool on)
{
    ra2perf::enable(on);
    perf_overlay_enabled = on;
    if (on) {
        perf_overlay_visible = true;
        perf_ring = {};
        perf_last_ns = 0;
        perf_log_last_ms = 0;
    }
}
// Menu fill: 0 off (the original look), 1 blurred backdrop, 2 scale to fit (lane Y11b); RA2_NATIVE_MENU_FILL=backdrop|fit|off
// overrides it (tests, the C11 prototype's variable).
void ra2_host_set_menu_fill(int mode)
{
    if (const char *env = getenv("RA2_NATIVE_MENU_FILL")) {
        if (!strcmp(env, "backdrop")) mode = 1;
        else if (!strcmp(env, "fit")) mode = 2;
        else if (!strcmp(env, "off")) mode = 0;
    }
    bool on = mode == 1, fit = mode == 2;
    if (on != menu_fill_on || fit != menu_scale_fit)
        fprintf(stderr, "host: menu fill %s\n", on ? "blurred backdrop" : fit ? "scale to fit" : "off");
    menu_fill_on = on;
    menu_scale_fit = fit;
    layout_dirty = true;
    redraw();
}
void ra2_host_set_fullscreen(bool on) { set_fullscreen(on); }
bool ra2_host_is_fullscreen() { return is_fullscreen(); }
// A touch host (iOS): fullscreen is decided by the display (the Fullscreen row shows Automatic).
// Not a Linux desktop whose touch screen turned the touch controls on (touch_auto, lane L13): the
// mouse and keyboard are still there, and the page keeps their rows and words.
bool ra2_host_touch() { return (touch_ui && !touch_auto) || SDL_HasScreenKeyboardSupport(); }
// The touch controls are on (a touch host, or a Linux desktop's touch screen turned them on): the page's touch
// settings rows (One-shot orders, Long press time) are shown.
bool ra2_host_touch_controls() { return touch_ui || SDL_HasScreenKeyboardSupport(); }
// Enhancements > Long press time (enhancements.cpp apply): the touch gestures' hold (touch.cpp).
void ra2_host_set_touch_hold(int ms) { touch::set_hold_ms(ms); }
void ra2_host_set_touch_slop(int pixels) { touch::set_slop(pixels); }
void ra2_host_set_touch_pan_speed(int percent) { touch::set_pan_speed(percent); }
void ra2_host_set_touch_twofinger(bool on) { touch::set_two_finger_tap(on); }
// Enhancements > One-shot orders (enhancements.cpp apply): Fire, Move and A-Move off after one touch
// on the map (release_modes); Add stays on either way.
void ra2_host_set_touch_oneshot(bool on)
{
    if (on != oneshot_orders) fprintf(stderr, "touch: one-shot orders %s\n", on ? "on" : "off");
    oneshot_orders = on;
}

void ra2_install_sdl_host()
{
    ra2port::set_host(&sdl_host);
    if (const char *v = getenv("RA2_NATIVE_FOCUS_PAUSE")) { pause_on_focus_loss = *v == '1'; pause_focus_forced = true; }
    if (const char *v = getenv("RA2_NATIVE_IGNORE_FOCUS")) { ignore_system_focus = *v == '1'; ignore_focus_forced = true; }
    // Touches make their own gestures (touch.cpp), never SDL's mouse.
    SDL_SetHint(SDL_HINT_TOUCH_MOUSE_EVENTS, "0");
    // An Apple Pencil is a mouse (its hover moves the cursor, its tip is the left button), never a
    // finger as well: SDL sent each tip both ways, and the gesture's tap clicked a second time
    // after the mouse's click (user report: the pencil clicked by itself).
    SDL_SetHint(SDL_HINT_PEN_TOUCH_EVENTS, "0");
    touch_ui = SDL_HasScreenKeyboardSupport();
    if (const char *v = getenv("RA2_NATIVE_TOUCH_UI")) touch_ui = *v == '1', touch_at_first_touch = false;
    if (touch_ui) touch_at_first_touch = false;
    if (const char *v = getenv("RA2_NATIVE_CHECKPOINT_SECONDS")) {
        checkpoint_period_ms = (Uint64)atoi(v) * 1000u;
        checkpoints = true;
    }
    SDL_AddEventWatch(lifecycle_watch, nullptr);
    hostos::watch_audio_interruptions(audio_interruption);
}
// Mac app (main.cpp): start in fullscreen; what to save before a quit ends the
// process.
void ra2_sdl_host_options(bool app, bool fullscreen, void (*on_quit)())
{
    app_mode = app;
    // Widescreen (lane Y8): the Mac app's game mode follows its window (iOS picks it from the
    // screen at start: app_mode.hpp game_resolution).
#if defined(__APPLE__)
    widescreen = app && !SDL_HasScreenKeyboardSupport();     // the Mac app (Windows keeps its modes)
#endif
    want_fullscreen = fullscreen;
    before_exit = on_quit;
    pause_on_focus_loss = app;
}
// The app's step at the main menu (main.cpp: a restart waiting for it, tests).
void ra2_sdl_host_main_menu_handler(void (*idle)())
{
    main_menu_idle = idle;
}
// The touch app (iOS, main.cpp; Scout1248): checkpoints when it goes to the background and
// every `checkpoint_seconds` of play.
void ra2_sdl_host_touch_options(int checkpoint_seconds)
{
    checkpoints = true;
    if (!getenv("RA2_NATIVE_CHECKPOINT_SECONDS")) checkpoint_period_ms = (Uint64)checkpoint_seconds * 1000u;
}
// The app's own window becomes the game's (iOS: made before the game starts, for
// the import; Scout1247).
void ra2_sdl_host_use_window(SDL_Window *made) { window = made; }
// The combined app (lane Y5; engine_api.h): the game toggle freezes the picture while the game
// ends itself; when it has, the window stays for the other engine and what this engine made
// with SDL goes (the renderer with its textures, the audio stream, the event watch), since the
// next engine's host makes its own and this one's code must no longer be called.
void ra2_sdl_host_freeze(bool on) { presents_frozen = on; }
void *ra2_sdl_host_window() { return window; }
void ra2_sdl_host_release()
{
    SDL_RemoveEventWatch(lifecycle_watch, nullptr);
    if (audio_stream) SDL_DestroyAudioStream(audio_stream);
    audio_stream = nullptr;
    if (window) SDL_StopTextInput(window);
    // The touch controls over the window (iOS: the toolbar, Keys and Skip) go with the game: the next
    // engine shows its own, and the launcher (lane P106: back to it after Exit Game) has none.
    hostos::toolbar_show(false);
    hostos::keys_button_show(false);
    hostos::skip_button_show(false);
    // The touches' own gestures (ra2_install_sdl_host) were this game's: SDL's mouse from touches is
    // back on for whatever the window shows next (the launcher takes fingers itself either way).
    SDL_ResetHint(SDL_HINT_TOUCH_MOUSE_EVENTS);
    if (renderer) SDL_DestroyRenderer(renderer);   // its textures with it
    renderer = nullptr;
    texture = nullptr;
    fprintf(stderr, "host: released for the next engine (window kept)\n");
}
// The window's fullscreen state at exit (remembered in the settings).
// The latched state, not a live query (Scout1250): at the quit the window is gone or already
// restored to windowed, and the live answer then is false whatever the player had. The latch is
// kept current by set_fullscreen and by the window's own enter/leave events, which is every way
// the state changes; the window's live flag is folded in while it exists, so a fullscreen the
// host never saw (a window manager's) still counts.
bool ra2_sdl_host_fullscreen() { return fullscreen_latched || is_fullscreen(); }

// Lane C18: the left button's last press was a touch's (link/native_modern_controls.cpp).
extern "C" int ra2_host_touch_click(void) { return left_press_touch ? 1 : 0; }

// Widescreen (lane Y8, user report 2026-11-16; link/native_widescreen.cpp asks at the shell's idle
// step): the game mode for the window's aspect, when it differs from the current one (cur_w x
// cur_h) and the window has settled (no resize for 300 ms). The lines are the player's (the
// height of the mode the player last chose: start-up, Options); the width that many lines times
// the window's aspect, a multiple of 8, with the sidebar column's extra width given back when the
// Game interface size shows it larger (as the iOS app's start does); a window squarer than 4:3
// keeps 800 wide and grows taller (app_mode.hpp game_resolution's rule). Off unless the Mac app
// (or RA2_NATIVE_WIDESCREEN=1, tests); never in play.
void widescreen_mode(int lines, double aspect, int &tw, int &th)
{
    th = lines;
    int sidebar = ra2_enh_sidebar_rows_for(th);
    double ratio = sidebar > 0 && sidebar < th ? (double)th / sidebar : 1.0;
    // (w - 168) + 168 * ratio == lines * aspect: the map at one scale, the sidebar column at ratio.
    tw = ((int)((th * aspect - kSidebarWidth * (ratio - 1)) / 8 + 0.5)) * 8;
    if (tw < 800) {
        tw = 800;
        th = ((int)((800 + kSidebarWidth * (ratio - 1)) / aspect + 0.5)) & ~1;
        if (th < lines) th = lines;
    }
}
// Set Game Resolution's modes on a widescreen host (lane P99, user report 2026-12-03: only 4:3 modes
// were listed, and a 4:3 pick was widened again to the window's aspect during the mode's trial,
// leaving the Options screen laid out for the old mode): the usual line counts, each at the width
// widescreen_mode gives it for the window's aspect, so the mode the player picks is the one the
// window keeps (no second change). Line counts above the display's own pixel rows are left out (as
// DirectDraw lists only the modes the display has). The port lists them in place of its fixed
// modes (port/src/ddraw_dsound.cpp EnumDisplayModes); updated at every shell idle step (below).
extern "C" void ra2port_set_display_modes(const int *pairs, int count);   // port/src/ddraw_dsound.cpp
void update_widescreen_modes()
{
    int ww = 0, wh = 0;
    SDL_GetWindowSize(window, &ww, &wh);
    if (ww <= 0 || wh <= 0) return;
    int rows = 0;
    if (SDL_DisplayID display = SDL_GetDisplayForWindow(window)) {
        if (const SDL_DisplayMode *mode = SDL_GetDesktopDisplayMode(display))
            rows = (int)(mode->h * (mode->pixel_density > 0 ? mode->pixel_density : 1.0f) + 0.5f);
    }
    static const int kLines[] = {480, 600, 720, 768, 900, 1024, 1080, 1200, 1440};
    int pairs[2 * (sizeof kLines / sizeof kLines[0])];
    int count = 0;
    double aspect = (double)ww / wh;
    for (int lines : kLines) {
        if (rows > 0 && lines > rows && lines > 600) continue;
        int tw = 0, th = 0;
        widescreen_mode(lines, aspect, tw, th);
        pairs[2 * count] = tw;
        pairs[2 * count + 1] = th;
        ++count;
    }
    static int last[2 * (sizeof kLines / sizeof kLines[0])], last_count = -1;
    if (count == last_count && !memcmp(pairs, last, sizeof(int) * 2 * count)) return;
    memcpy(last, pairs, sizeof(int) * 2 * count);
    last_count = count;
    ra2port_set_display_modes(pairs, count);
}
// (The game side asks nothing while a mode's trial is under way: ra2/glue/ownrdraw_native.inc, lane P99.)
extern "C" int ra2_host_widescreen_target(int cur_w, int cur_h, int *w, int *h)
{
    if (!widescreen_on() || !window) return 0;
    update_widescreen_modes();
    if (ra2_enh_game_in_play() || ra2port::movie_playing()) return 0;
    if (SDL_GetTicks() - window_resized_ms < 300 || cur_w <= 0 || cur_h <= 0) return 0;
    int ww = 0, wh = 0;
    SDL_GetWindowSize(window, &ww, &wh);
    if (ww <= 0 || wh <= 0) return 0;
    int lines = widescreen_lines > 0 ? widescreen_lines : cur_h;
    double aspect = (double)ww / wh;
    int tw, th;
    widescreen_mode(lines, aspect, tw, th);
    if (tw == cur_w && th == cur_h) return 0;
    // A 4:3 window (within a pixel) keeps the player's mode: the original's frames.
    if (fabs(aspect - (double)cur_w / cur_h) * cur_h < 1.0 && cur_h == lines) return 0;
    *w = tw;
    *h = th;
    widescreen_own_change = true;
    fprintf(stderr, "host: widescreen: window %dx%d points, %d lines: %dx%d\n", ww, wh, lines, tw, th);
    return 1;
}

// The step server's transport (lane P21, ra2/glue/stepserver_native.inc; test scaffolding): a Unix socket the game
// serves commands on while it is paused, one client at a time (ra2/tools/ra2_step.py). Each reply line ends in '\n';
// the game side ends each reply with a line ".". POSIX only: elsewhere no server (the replay needs none).
#ifndef _WIN32
#include <sys/socket.h>
#include <sys/un.h>
#include <errno.h>
namespace {
int step_listener = -1;
int step_client = -1;
std::string step_pending;
}
extern "C" int ra2port_step_listen(const char *path)
{
    struct sockaddr_un address = {};
    address.sun_family = AF_UNIX;
    if (strlen(path) >= sizeof address.sun_path) return 0;
    strcpy(address.sun_path, path);
    unlink(path);
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) return 0;
    if (bind(fd, (struct sockaddr *)&address, sizeof address) != 0 || listen(fd, 4) != 0) {
        close(fd);
        return 0;
    }
    step_listener = fd;
    return 1;
}
// Without a connected client: wait for the next one (connected_only 0), or answer -2 at once (1: the game is over and runs
// on to its score screen once the last client's commands are answered).
extern "C" int ra2port_step_getline_ex(char *buffer, int size, int connected_only);
extern "C" int ra2port_step_getline(char *buffer, int size) { return ra2port_step_getline_ex(buffer, size, 0); }
extern "C" int ra2port_step_getline_ex(char *buffer, int size, int connected_only)
{
    if (step_listener < 0) return -1;
    for (;;) {
        size_t newline = step_pending.find('\n');
        if (newline != std::string::npos) {
            std::string line = step_pending.substr(0, newline);
            step_pending.erase(0, newline + 1);
            if (!line.empty() && line.back() == '\r') line.pop_back();
            snprintf(buffer, (size_t)size, "%s", line.c_str());
            return (int)strlen(buffer);
        }
        if (step_client < 0) {
            if (connected_only) return -2;
            step_client = accept(step_listener, nullptr, nullptr);
            if (step_client < 0 && errno == EINTR) continue;   // a signal (a debugger attaching) is not the end of serving
            if (step_client < 0) return -1;
#ifdef SO_NOSIGPIPE
            int one = 1;     // a client gone before its reply must not end the game (SIGPIPE)
            setsockopt(step_client, SOL_SOCKET, SO_NOSIGPIPE, &one, sizeof one);
#endif
            step_pending.clear();
        }
        char chunk[512];
        ssize_t got = read(step_client, chunk, sizeof chunk);
        if (got < 0 && errno == EINTR) continue;
        if (got <= 0) {
            close(step_client);
            step_client = -1;
            continue;
        }
        step_pending.append(chunk, (size_t)got);
    }
}
extern "C" void ra2port_step_reply(const char *text)
{
    if (step_client < 0) return;
    std::string out(text);
    if (out.empty() || out.back() != '\n') out += '\n';
    for (size_t sent = 0; sent < out.size();) {
        ssize_t n = write(step_client, out.data() + sent, out.size() - sent);
        if (n <= 0) return;
        sent += (size_t)n;
    }
}
#else
extern "C" int ra2port_step_listen(const char *) { return 0; }
extern "C" int ra2port_step_getline(char *, int) { return -1; }
extern "C" int ra2port_step_getline_ex(char *, int, int) { return -1; }
extern "C" void ra2port_step_reply(const char *) {}
#endif
extern "C" void ra2port_exit_now(int code)
{
    fflush(stdout);
    fflush(stderr);
    _exit(code);
}
// Host-path file access for the step server (lane P21): the game units' fopen resolves names against the game and
// write folders (port/src/crt.cpp ra2_fopen); the step server's record, replay and planning files are the host's
// paths as given.
extern "C" int ra2port_host_write_file(const char *path, const void *data, int size, int append)
{
    FILE *f = fopen(path, append ? "ab" : "wb");
    if (!f) return 0;
    size_t wrote = fwrite(data, 1, (size_t)size, f);
    fclose(f);
    return wrote == (size_t)size;
}
extern "C" char *ra2port_host_read_file(const char *path, int *size)
{
    FILE *f = fopen(path, "rb");
    if (!f) return nullptr;
    std::string all;
    char chunk[4096];
    size_t n;
    while ((n = fread(chunk, 1, sizeof chunk, f)) > 0) all.append(chunk, n);
    fclose(f);
    char *out = (char *)malloc(all.size() + 1);
    memcpy(out, all.data(), all.size());
    out[all.size()] = 0;
    if (size) *size = (int)all.size();
    return out;
}
