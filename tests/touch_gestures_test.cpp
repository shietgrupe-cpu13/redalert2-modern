// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for platform/sdl/touch.cpp (the gesture recogniser adapted
// from RA2AndroidPort-private's TouchGestures). Compiled with platform/sdl/touch.cpp
// and run by CI (no SDL needed).
#include "../platform/sdl/touch.hpp"

#include <cmath>
#include <cstdio>
#include <string>
#include <vector>

namespace {

struct Event {
    std::string kind;
    int button = 0;
    bool down = false;
    float x = 0, y = 0, dx = 0, dy = 0, scale = 0;
    int notches = 0;
};

std::vector<Event> events;

void on_move(float x, float y) { events.push_back({"move", 0, false, x, y}); }
void on_button(int button, bool down, float x, float y) { events.push_back({"button", button, down, x, y}); }
void on_pan(float dx, float dy, float x, float y) { events.push_back({"pan", 0, false, x, y, dx, dy}); }
void on_wheel(int notches, float x, float y) { Event e; e.kind = "wheel"; e.notches = notches; e.x = x; e.y = y; events.push_back(e); }
void on_zoom(float scale, float wx, float wy) { Event e; e.kind = "zoom"; e.scale = scale; e.x = wx; e.y = wy; events.push_back(e); }
int on_team_button(float, float) { return 0; }

const touch::Output out = {on_move, on_button, on_pan, on_wheel, on_zoom, on_team_button};

int failures = 0;
#define CHECK(condition)                                                                 \
    do {                                                                                 \
        if (!(condition)) {                                                              \
            std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #condition);     \
            ++failures;                                                                  \
        }                                                                                \
    } while (0)

int count(const char *kind, int button = -1, bool down = false)
{
    int n = 0;
    for (const Event &e : events)
        if (e.kind == kind && (button < 0 || (e.button == button && e.down == down))) ++n;
    return n;
}
void reset()
{
    touch::reset(out);
    events.clear();
    touch::set_screen(1336, 600, 1168);
    touch::set_pinch(false);
    touch::set_config(touch::Config{});
    touch::set_generation(0);
    touch::set_menu(false);
}

// One tap, then a second quick tap: two left clicks, never a right click (the old
// layer waited 100 ms and merged the second tap into a two-finger tap).
void test_two_quick_taps_are_two_left_clicks()
{
    reset();
    touch::finger_down(1, 100, 100, 0, out);
    touch::finger_up(1, 100, 100, 60, out);
    touch::finger_down(2, 120, 100, 120, out);
    touch::finger_up(2, 120, 100, 180, out);
    CHECK(count("button", 0, true) == 2);
    CHECK(count("button", 1) == 0);
}

// Two fingers down together, short and still: one right click.
void test_two_finger_tap()
{
    reset();
    touch::finger_down(1, 200, 200, 0, out);
    touch::finger_down(2, 260, 200, 30, out);
    touch::finger_up(1, 200, 200, 70, out);
    touch::finger_up(2, 260, 200, 90, out);
    CHECK(count("button", 1, true) == 1);
    CHECK(count("button", 0) == 0);
}

// A two-finger tap's wobble is still a tap: real fingers move more than the one-finger
// slop (the device log had 1 of 12 two-finger taps recognized with the slop alone).
void test_two_finger_tap_wobble()
{
    reset();
    touch::finger_down(1, 200, 200, 0, out);
    touch::finger_down(2, 300, 200, 20, out);
    touch::finger_move(1, 210, 205, 60, out);    // a 10 px wobble each
    touch::finger_move(2, 310, 205, 80, out);
    touch::finger_up(1, 210, 205, 120, out);
    touch::finger_up(2, 310, 205, 140, out);
    CHECK(count("button", 1, true) == 1);
}

// A one-finger drag pans the view opposite the finger (the user's model).
void test_drag_pans()
{
    reset();
    touch::finger_down(1, 300, 300, 0, out);
    touch::finger_move(1, 340, 300, 30, out);
    touch::finger_move(1, 380, 320, 60, out);
    touch::finger_up(1, 380, 320, 90, out);
    CHECK(count("pan") >= 2);
    CHECK(count("button") == 0);
    bool all_negative_x = true;
    for (const Event &e : events)
        if (e.kind == "pan" && e.dx > 0) all_negative_x = false;
    CHECK(all_negative_x);
}

// The pointer follows the finger inside the drag threshold too (no dead zone).
void test_pointer_follows_finger()
{
    reset();
    touch::finger_down(1, 300, 300, 0, out);
    touch::finger_move(1, 304, 302, 20, out);   // inside the slop
    CHECK(count("move") >= 2);                   // the down and the move
    CHECK(count("button") == 0);
    touch::finger_up(1, 304, 302, 40, out);
}

// Two fingers drag: a pan of the view opposite the fingers.
void test_two_finger_pan()
{
    reset();
    touch::finger_down(1, 300, 300, 0, out);
    touch::finger_down(2, 400, 300, 10, out);
    touch::finger_move(1, 340, 300, 30, out);
    touch::finger_move(2, 440, 300, 40, out);
    touch::finger_up(1, 340, 300, 60, out);
    touch::finger_up(2, 440, 300, 70, out);
    CHECK(count("pan") >= 1);
    bool all_negative_x = true;
    for (const Event &e : events)
        if (e.kind == "pan" && e.dx > 0) all_negative_x = false;
    CHECK(all_negative_x);
}

// Hold then lift: right click, and a hold never deselects (no left click).
void test_hold_release_is_right_click()
{
    reset();
    touch::finger_down(1, 400, 300, 0, out);
    touch::tick(500, out);
    touch::finger_up(1, 400, 300, 520, out);
    CHECK(count("button", 1, true) == 1);
    CHECK(count("button", 0) == 0);
}

// Hold then drag: band box, left pressed at the hold point and released at the lift; no
// right click (the hold became the band).
void test_hold_drag_band_box()
{
    reset();
    touch::finger_down(1, 500, 300, 0, out);
    touch::tick(500, out);
    touch::finger_move(1, 560, 340, 550, out);
    touch::finger_up(1, 560, 340, 600, out);
    CHECK(count("button", 0, true) == 1);
    CHECK(count("button", 0, false) == 1);
    CHECK(count("button", 1) == 0);
}

// An early drag pans (the band needs the hold).
void test_early_drag_pans()
{
    reset();
    touch::finger_down(1, 500, 300, 0, out);
    touch::finger_move(1, 560, 300, 100, out);
    touch::finger_up(1, 560, 300, 140, out);
    CHECK(count("button", 0, true) == 0);
    CHECK(count("pan") >= 1);
}

// A pinch zooms only when the host allows it (Zoom gestures).
void test_pinch()
{
    reset();
    touch::set_pinch(true);
    touch::finger_down(1, 600, 300, 0, out);
    touch::finger_down(2, 700, 300, 20, out);
    touch::finger_move(1, 580, 300, 40, out);
    touch::finger_move(2, 720, 300, 60, out);
    touch::finger_up(1, 580, 300, 90, out);
    touch::finger_up(2, 720, 300, 100, out);
    CHECK(count("zoom") >= 1);
    CHECK(count("button") == 0);
}

// The pinch threshold crossing does not pan, and a centroid move while pinching is not a
// pan (PLAN1 ZOOM-02).
void test_pinch_is_not_pan()
{
    reset();
    touch::set_pinch(true);
    touch::finger_down(1, 600, 300, 0, out);
    touch::finger_down(2, 700, 300, 10, out);
    touch::finger_move(1, 560, 300, 20, out);   // span 100 -> 140: the crossing
    CHECK(count("pan") == 0);
    CHECK(count("zoom") == 0);                  // no jump on the crossing event
    touch::finger_move(1, 540, 300, 30, out);   // 140 -> 160: the ratio
    CHECK(count("zoom") >= 1);
    int pans = count("pan");
    touch::finger_move(1, 540, 320, 40, out);   // the centroid moves, the span hardly
    touch::finger_move(2, 700, 340, 50, out);
    CHECK(count("pan") == pans);
    touch::finger_up(1, 540, 320, 60, out);
    touch::finger_up(2, 700, 340, 70, out);
}

// A second finger on a band box takes over (PLAN1 U3/ZOOM-02: add/remove re-anchor): the
// band's button is released exactly once and the pair pans; no click follows.
void test_second_finger_takes_over_band()
{
    reset();
    touch::finger_down(1, 400, 300, 0, out);
    touch::tick(260, out);
    touch::finger_move(1, 460, 300, 260, out);   // armed, then dragged: the band starts
    CHECK(count("button", 0, true) == 1);
    touch::finger_down(2, 500, 320, 300, out);   // the takeover
    CHECK(count("button", 0, false) == 1);       // released once
    touch::finger_move(1, 520, 300, 340, out);   // both fingers move together: a pan
    touch::finger_move(2, 560, 320, 350, out);
    CHECK(count("pan") >= 1);
    touch::finger_up(1, 520, 300, 400, out);
    touch::finger_up(2, 560, 320, 410, out);
    CHECK(count("button", 0, false) == 1);       // no second release
    CHECK(count("button", 0, true) == 1);        // and no click
    CHECK(count("button", 1) == 0);
}

// The survivor of a two-finger gesture is re-anchored: its lift is not a tap (PLAN1 U3).
void test_survivor_lift_is_not_a_tap()
{
    reset();
    touch::finger_down(1, 300, 300, 0, out);
    touch::finger_down(2, 400, 300, 10, out);
    touch::finger_move(1, 400, 300, 30, out);    // a 50 px centroid pan, not a two-finger tap
    touch::finger_up(1, 400, 300, 60, out);
    int pans = count("pan");
    touch::finger_move(2, 480, 320, 80, out);    // the survivor: a fresh one-finger drag
    CHECK(count("pan") > pans);
    touch::finger_up(2, 480, 320, 90, out);
    CHECK(count("button", 0, true) == 0);
    CHECK(count("button", 1, true) == 0);
}

// A pinch that starts nearly closed does not slam the zoom: under the minimum spread the
// baseline follows the fingers, and every emitted ratio is one two fingers can make; a
// replaced finger's jump rebases instead of zooming (PLAN1 ZOOM-02).
void test_pinch_min_span_and_rebase()
{
    reset();
    touch::set_pinch(true);
    touch::finger_down(1, 400, 300, 0, out);
    touch::finger_down(2, 403, 300, 10, out);    // 3 px apart
    touch::finger_move(2, 410, 300, 20, out);    // 10 px: still under 16
    CHECK(count("zoom") == 0);
    for (int i = 0; i < 12; ++i) touch::finger_move(2, 410 + 4 * i, 300, 30 + 10 * i, out);
    CHECK(count("zoom") > 0);
    for (Event const &e : events)
        if (e.kind == "zoom") CHECK(e.scale >= 0.25f && e.scale <= 4.0f);
    int before = count("zoom");
    touch::finger_move(1, 100, 300, 200, out);   // one end 300 px away at once: rebase
    CHECK(count("zoom") == before);
    touch::finger_up(1, 100, 300, 210, out);
    touch::finger_up(2, 458, 300, 220, out);
}

// A cancelled touch makes no click.
void test_cancel_makes_no_click()
{
    reset();
    touch::finger_down(1, 250, 250, 0, out);
    touch::finger_cancel(1, 250, 250, 40, out);
    touch::finger_up(1, 250, 250, 60, out);
    CHECK(count("button") == 0);
}

// A swipe over the sidebar is a wheel scroll, not a map pan.
void test_sidebar_swipe_wheels()
{
    reset();
    touch::finger_down(1, 1250, 300, 0, out);
    touch::finger_move(1, 1250, 360, 30, out);
    touch::finger_move(1, 1250, 430, 60, out);
    touch::finger_up(1, 1250, 430, 90, out);
    CHECK(count("wheel") >= 1);
    CHECK(count("pan") == 0);
}

// A tap that began in one dialog and ended after another opened makes no click
// (no click-through between menus).
void test_dialog_scoped_tap()
{
    reset();
    touch::set_generation(7);
    touch::finger_down(1, 300, 300, 0, out);
    touch::set_generation(8);   // the first tap opened a new menu
    touch::finger_up(1, 300, 300, 60, out);
    CHECK(count("button") == 0);
    // A tap begun in the new dialog does click.
    touch::finger_down(2, 300, 300, 100, out);
    touch::finger_up(2, 300, 300, 160, out);
    CHECK(count("button", 0, true) == 1);
}

// In a menu, a tap at the same spot right after a click is dropped (it may be a button of
// the screen the click opened); a tap elsewhere still clicks.
void test_menu_click_through()
{
    reset();
    touch::set_menu(true);
    touch::finger_down(1, 300, 300, 0, out);
    touch::finger_up(1, 300, 300, 60, out);
    CHECK(count("button", 0, true) == 1);
    touch::finger_down(2, 302, 301, 120, out);
    touch::finger_up(2, 302, 301, 180, out);
    CHECK(count("button", 0, true) == 1);   // dropped: the same spot 120 ms later
    touch::finger_down(3, 500, 400, 400, out);
    touch::finger_up(3, 500, 400, 460, out);
    CHECK(count("button", 0, true) == 2);   // elsewhere, later: clicks
}

// The selection arm is 250 ms (PLAN1 U2): a drag just before it pans; from it the band box
// starts at the down point.
void test_selection_arm_boundary()
{
    for (int ms : {249, 250, 251}) {
        reset();
        touch::finger_down(1, 400, 300, 0, out);
        touch::tick((uint64_t)ms, out);
        touch::finger_move(1, 460, 300, (uint64_t)ms, out);
        touch::finger_up(1, 460, 300, (uint64_t)ms, out);
        bool band = count("button", 0, true) > 0;
        CHECK(band == (ms >= 250));
    }
}

// The right click is 450 ms: a stationary release before it is a tap, from it a right click.
void test_right_click_boundary()
{
    for (int ms : {449, 450, 451}) {
        reset();
        touch::finger_down(1, 400, 300, 0, out);
        touch::finger_up(1, 400, 300, (uint64_t)ms, out);
        CHECK(count("button", 1, true) == (ms >= 450 ? 1 : 0));
        CHECK(count("button", 0, true) == (ms < 450 ? 1 : 0));
    }
}

// The hold time is the setting's: 400 ms is a hold at 350, a tap at 600.
void test_hold_time_setting()
{
    reset();
    touch::Config quick;
    quick.hold_ms = 350;
    touch::set_config(quick);
    touch::finger_down(1, 400, 300, 0, out);
    touch::finger_up(1, 400, 300, 400, out);
    CHECK(count("button", 1, true) == 1);

    reset();
    touch::Config slow;
    slow.hold_ms = 600;
    touch::set_config(slow);
    touch::finger_down(1, 400, 300, 0, out);
    touch::finger_up(1, 400, 300, 400, out);
    CHECK(count("button", 1) == 0);
    CHECK(count("button", 0, true) == 1);
}

// Camera sensitivity scales the pan (two fingers).
void test_pan_speed_setting()
{
    reset();
    touch::Config half;
    half.pan_speed = 50;
    touch::set_config(half);
    touch::finger_down(1, 300, 300, 0, out);
    touch::finger_down(2, 320, 300, 10, out);
    touch::finger_move(1, 340, 300, 30, out);
    touch::finger_up(1, 340, 300, 60, out);
    touch::finger_up(2, 320, 300, 70, out);
    bool found = false;
    for (const Event &e : events)
        if (e.kind == "pan") { found = true; CHECK(std::fabs(e.dx) == 10.0f); }
    CHECK(found);
}

// A new menu settles briefly: a tap right after the change is dropped, a later one clicks.
void test_new_dialog_guard()
{
    reset();
    touch::set_generation(1, 1000);
    touch::finger_down(1, 300, 300, 1050, out);
    touch::finger_up(1, 300, 300, 1100, out);
    CHECK(count("button") == 0);
    touch::finger_down(2, 300, 300, 1400, out);
    touch::finger_up(2, 300, 300, 1460, out);
    CHECK(count("button", 0, true) == 1);
}

// In a menu a slow tap is still a tap: no right click from the hold.
void test_menu_hold_is_tap()
{
    reset();
    touch::set_menu(true);
    touch::finger_down(1, 400, 300, 0, out);
    touch::tick(600, out);
    touch::finger_up(1, 400, 300, 650, out);
    CHECK(count("button", 0, true) == 1);
    CHECK(count("button", 1) == 0);

    // On the battlefield the same input is a hold-release right click.
    reset();
    touch::finger_down(1, 400, 300, 0, out);
    touch::tick(600, out);
    touch::finger_up(1, 400, 300, 650, out);
    CHECK(count("button", 1, true) == 1);
}

// A reset during a band box releases the left button.
void test_reset_releases_band()
{
    reset();
    touch::finger_down(1, 500, 300, 0, out);
    touch::tick(500, out);
    touch::finger_move(1, 560, 340, 550, out);   // the hold, then the band
    CHECK(count("button", 0, true) == 1);
    touch::reset(out);
    CHECK(count("button", 0, false) == 1);
}

}  // namespace

int main()
{
    test_two_quick_taps_are_two_left_clicks();
    test_dialog_scoped_tap();
    test_menu_click_through();
    test_hold_time_setting();
    test_selection_arm_boundary();
    test_right_click_boundary();
    test_pan_speed_setting();
    test_new_dialog_guard();
    test_menu_hold_is_tap();
    test_reset_releases_band();
    test_two_finger_tap();
    test_two_finger_tap_wobble();
    test_drag_pans();
    test_pointer_follows_finger();
    test_two_finger_pan();
    test_hold_release_is_right_click();
    test_hold_drag_band_box();
    test_early_drag_pans();
    test_pinch();
    test_pinch_is_not_pan();
    test_second_finger_takes_over_band();
    test_survivor_lift_is_not_a_tap();
    test_pinch_min_span_and_rebase();
    test_cancel_makes_no_click();
    test_sidebar_swipe_wheels();
    if (failures) {
        std::fprintf(stderr, "%d touch gesture check(s) failed\n", failures);
        return 1;
    }
    std::printf("touch gestures: all checks passed\n");
    return 0;
}

