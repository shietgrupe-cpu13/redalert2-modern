// SPDX-License-Identifier: GPL-3.0-or-later
// Touch gestures to the game's mouse (Scout1248, iOS brief step 3). The host
// feeds finger events in game pixels with their time; the gestures come out as
// the mouse and wheel input the game already takes:
//   tap                         left click
//   swipe over the map          map pan (ra2_native_scroll_map)
//   swipe over the sidebar      mouse wheel (the sidebar scroll)
//   hold ~400 ms, then drag     left button held: a selection box (the hold's time: set_hold_ms)
//   hold ~400 ms on the map, release without moving   right click
//   hold ~400 ms on the sidebar (a cameo)              right click at once
//   hold ~400 ms on a command-bar team button          right click, then left click: the team
//                               becomes the selection (the bar's right click disbands the team and
//                               its click on an empty team assigns the selection; lane Y15)
//   tap or team-button hold just off a command-bar button   moved onto that button (lane P108)
//   two-finger tap              right click (forgiving: a one-finger tap's click waits
//                               100 ms for a second finger; Scout1274)
// No SDL here: platform/sdl/host.cpp converts SDL's finger events.
#pragma once
#include <stdint.h>

namespace touch {

struct Output {
    void (*move)(float x, float y);                        // the pointer moves (no button change)
    void (*button)(int button, bool down, float x, float y);   // 0 left, 1 right
    void (*pan)(float dx, float dy, float x, float y);    // view moves by dx, dy game pixels
    void (*wheel)(int notches, float x, float y);         // + up, - down (120 each)
    void (*zoom)(float scale, float wx, float wy);        // a pinch's step about its middle (window points; lane C16)
    int (*team_button)(float x, float y);                 // the command-bar team button (1-3) there, else 0 (lane Y15)
    // A tap's point (the click and the team-button hold) moved onto the command-bar button it was
    // meant for; false: left as it is (lane P108; the host's touch_snap).
    bool (*snap)(float *x, float *y);
};

// Pinch zoom (lane C16): two fingers whose span changes become a pinch while this is on (the
// host's Zoom gestures, in play): it zooms only, never pans or clicks. Each finger's window point
// (points) is given beside its game pixel so the span does not follow the zoom it makes.
void set_pinch(bool on);
// Two-finger tap is a right click. Turning it off sends a one-finger tap immediately
// instead of holding it for the two-finger recognition window.
void set_two_finger_tap(bool on);
// The hold's time (Enhancements > Long press time; 400 ms by default): a finger held still this
// long is a hold (the selection box after a drag, a right click when released, a cameo's right click).
void set_hold_ms(int ms);
// Movement threshold in game pixels (launcher: 6, 10 or 16).
void set_slop(int pixels);
// Scale for map panning (launcher: 50, 100, 150 or 200 percent).
void set_pan_speed(int percent);
void set_window_point(float wx, float wy);

// A menu is shown (the top dialog is a game menu, not the battlefield): a held finger stays
// a tap there, and taps are guarded against clicking through a menu transition (below).
void set_menu(bool on);
// The top menu screen changed: a tap that began in the previous one makes no click, and a
// double tap at the same spot just after the change does not press a button of the new screen.
// now_ms is the host's clock when the screen changed.
void set_generation(uint64_t generation, uint64_t now_ms = 0);
// A menu transition cancels the gesture in progress (a band box is released).
void reset(Output const &out);

// A queued pointer event's menu binding: the menu generation and the control under the finger
// when it was made. A press may be delivered only while both still hold; releases always may.
struct MenuBinding {
    bool menu = false;
    uint64_t generation = 0;
    int control = 0;
};
inline bool press_may_deliver(MenuBinding const &made, bool button, bool down,
                              uint64_t generation, int control)
{
    if (!made.menu || !button || !down) return true;
    return made.generation == generation && made.control == control;
}

// The game picture's size in game pixels and the sidebar's left edge (no sidebar: <= 0).
void set_screen(int width, int height, int sidebar_x);
void finger_down(uint64_t id, float x, float y, uint64_t ms, Output const &out);
void finger_move(uint64_t id, float x, float y, uint64_t ms, Output const &out);
void finger_up(uint64_t id, float x, float y, uint64_t ms, Output const &out);
// Called often (every event pump): a finger held still long enough becomes a hold.
void tick(uint64_t ms, Output const &out);
// Fingers are down (the host keeps the pointer where the gesture left it).
bool active();
// The fingers the gestures hold as down (ids), and dropping one whose lift never came
// (the host compares them with SDL's own list; Scout1274).
int finger_list(uint64_t *ids, int max);
void forget_finger(uint64_t id, uint64_t ms, Output const &out);

}  // namespace touch
