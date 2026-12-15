// SPDX-License-Identifier: GPL-3.0-or-later
// Touch gestures to the game's mouse (touch.hpp). The gesture model is
// RA2AndroidPort-private's TouchGestures (its touch_gestures.cpp/hpp, GPL-3.0-or-later,
// same owner), adapted to this host's Output callbacks: the recogniser is pure C++,
// no SDL, so it is unit-tested on a host (tests/touch_gestures_test.cpp).
//
//   tap                         left click (at the lift point)
//   one-finger drag             pan (the map follows the finger); over the sidebar a
//                               wheel scroll instead
//   hold 250 ms, then drag      band box (left button held from the down point)
//   hold 450 ms, then lift      right click (never a deselect)
//   two-finger drag             pan (taking over a band releases its button first)
//   two-finger pinch            zoom (when the host turns pinch on)
//   two-finger tap             right click (both fingers down together, short, no travel)
//   three-finger tap            ignored by the port (the host toggles its perf overlay)
//
// A second tap after the first finger lifted starts a new gesture: it is never
// merged into a two-finger tap (the reference's rule; the old layer waited 100 ms and
// a quick second tap on a menu button became a right click - the menu then went to
// the previous button).
#include "touch.hpp"

#include <math.h>
#include <stdio.h>

namespace touch {
namespace {

Config cfg;                           // the Enhancements Controls settings (set_config)
constexpr float kWheelStep = 40.0f;    // finger movement per wheel notch over the sidebar
constexpr float kEdge = 10.0f;         // how far a touch keeps the pointer off the picture's edge
uint64_t current_generation = 0;       // the top dialog's generation (set_generation)
uint64_t gesture_generation = 0;       // ...when the gesture began
uint64_t generation_ms = 0;            // ...when it changed
uint64_t last_event_ms = 0;            // the time of the touch event being handled
constexpr uint64_t kDialogGuardMs = 350;   // a new menu settles this long before it takes taps
bool menu_mode = false;               // a menu (not the battlefield) is shown: holds stay taps
// Two fingers further apart than this are not one two-finger tap (a palm or a second hand
// would otherwise fire a right click): pinch and pan still work.
constexpr float kTwoFingerMaxPx = 350.0f;
// A two-finger tap's travel allowance: real fingers wobble more than the one-finger
// slop (10), and a tap that panned the map by 20 pixels is still meant as a tap. The
// device log showed 1 of 12 two-finger taps recognized with the slop alone.
constexpr float kTwoFingerTapSlopPx = 15.0f;
// The least distance between two fingers a pinch is read from (the IronHarbor reference's
// 16): closer, a few pixels of movement would be a huge ratio.
constexpr double kMinPinchSpan = 16.0;
void (*haptic)(int milliseconds) = nullptr;   // set_haptic: the host's feedback, if any

enum class State { Idle, Pending, Armed, Panning, Held, BandDrag, WaitUp, TwoFinger };

State st = State::Idle;
int64_t id0 = -1, id1 = -1;
float x0 = 0, y0 = 0, cx = 0, cy = 0;   // first finger: start / current
float px = 0, py = 0;                   // one-finger pan: the last emitted point
float x1 = 0, y1 = 0;                   // second finger current
uint64_t t0 = 0;
float mid_x = 0, mid_y = 0;             // two-finger centroid (last emitted)
float mid0_x = 0, mid0_y = 0;           // ...and where the two-finger gesture began
float travel = 0;                      // two-finger centroid travel
double span0 = 0;
// The two-finger gesture's decided mode (PLAN1 ZOOM-02): a pan or a pinch, once chosen.
enum class TwoMode { Pending, Pan, Pinch };
TwoMode two_mode = TwoMode::Pending;
bool moved0 = false, moved1 = false;
uint64_t t2 = 0;
bool three = false;
bool two_tap_candidate = false;
bool pan_region_drag = false;
int up_left = 0;
bool team_done = false;                // the hold on a team button already acted
bool suppress_click = false;           // the re-anchored survivor of a two-finger gesture
uint64_t last_menu_click_ms = 0;       // the last left click a menu took (click-through guard)
float last_menu_click_x = 0, last_menu_click_y = 0;

int screen_w = 800, screen_h = 600, sidebar_x = 0;
bool pinch_on = false;
float next_wx = 0, next_wy = 0;         // the finger's window point (set_window_point)
float w1x = 0, w1y = 0, w2x = 0, w2y = 0;
float wheel_rest = 0;

// A delayed left click after a team button's right click (the game takes a click in
// the same frame as the right click as part of it).
constexpr uint64_t kTeamClickMs = 150;
uint64_t team_click_ms = 0;
float team_x = 0, team_y = 0;

constexpr int kMaxFingers = 10;
uint64_t finger_ids[kMaxFingers];
int fingers = 0;

bool add_finger(int64_t id)
{
    for (int i = 0; i < fingers; ++i)
        if (finger_ids[i] == (uint64_t)id) return false;
    if (fingers < kMaxFingers) finger_ids[fingers++] = (uint64_t)id;
    return true;
}
bool remove_finger(int64_t id)
{
    for (int i = 0; i < fingers; ++i)
        if (finger_ids[i] == (uint64_t)id) { finger_ids[i] = finger_ids[--fingers]; return true; }
    return false;
}

float clampf(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }
void edge(float &x, float &y)
{
    // At the very edge the game scrolls the map by itself; a touch stays off it unless the
    // player turned edge scrolling off (then the pointer may go anywhere).
    float margin = cfg.edge_scroll ? kEdge : 0.0f;
    x = clampf(x, margin, (float)screen_w - 1 - margin);
    y = clampf(y, margin, (float)screen_h - 1 - margin);
}
bool over_sidebar(float x) { return sidebar_x > 0 && x >= (float)sidebar_x; }

void click(Output const &out, int button, float x, float y)
{
    edge(x, y);
    out.move(x, y);
    out.button(button, true, x, y);
    out.button(button, false, x, y);
}

void emit_click(Output const &out, float x, float y, int button)
{
    if (gesture_generation != current_generation) {
        // The dialog changed since the finger went down: this click belongs to the old
        // screen and would press whatever button is now under it.
        fprintf(stderr, "touch: click dropped (the dialog changed since the touch began)\n");
        return;
    }
    if (generation_ms && last_event_ms >= generation_ms && last_event_ms - generation_ms < kDialogGuardMs) {
        // The new menu has just appeared: the tap that opened it (or one queued with it)
        // must not press a button of the new one. After the guard, rapid taps work.
        fprintf(stderr, "touch: click dropped (%llu ms after the menu changed)\n",
                (unsigned long long)(last_event_ms - generation_ms));
        return;
    }
    // Spam tapping in a menu: a tap at the same spot a moment after a click may land on a
    // button of the screen that click opened, at the same place (the generation guard
    // above only covers the first 350 ms). A tap elsewhere is untouched.
    if (menu_mode && button == 0 && last_menu_click_ms
        && last_event_ms - last_menu_click_ms < 300
        && fabsf(x - last_menu_click_x) <= 8 && fabsf(y - last_menu_click_y) <= 8) {
        fprintf(stderr, "touch: click dropped (the same spot %llu ms after the last menu click)\n",
                (unsigned long long)(last_event_ms - last_menu_click_ms));
        return;
    }
    edge(x, y);
    out.move(x, y);
    out.button(button, true, x, y);
    out.button(button, false, x, y);
    if (menu_mode && button == 0) {
        last_menu_click_ms = last_event_ms;
        last_menu_click_x = x;
        last_menu_click_y = y;
    }
}

// The map follows the finger(s): the view moves the other way (out.pan). A pan that
// started over the sidebar is a wheel scroll instead (the sidebar's list).
void emit_pan(Output const &out, float dx, float dy, float x, float y)
{
    if (dx == 0 && dy == 0) return;
    if (over_sidebar(x0)) {
        wheel_rest += dy;
        int notches = 0;
        while (wheel_rest >= kWheelStep) { ++notches; wheel_rest -= kWheelStep; }
        while (wheel_rest <= -kWheelStep) { --notches; wheel_rest += kWheelStep; }
        if (notches) {
            float wx = x0, wy = y0;
            edge(wx, wy);
            out.wheel(notches, wx, wy);
        }
        return;
    }
    float ex = x, ey = y;
    edge(ex, ey);
    float speed = cfg.pan_speed / 100.0f;
    out.pan(-dx * speed, -dy * speed, ex, ey);
}

void start_two(int64_t id, float x, float y, uint64_t t)
{
    two_tap_candidate = st != State::Panning && hypot((double)(cx - x), (double)(cy - y)) <= kTwoFingerMaxPx;
    st = State::TwoFinger;
    id1 = id;
    x1 = x;
    y1 = y;
    w2x = next_wx;
    w2y = next_wy;
    mid_x = (cx + x1) / 2;
    mid_y = (cy + y1) / 2;
    mid0_x = mid_x;
    mid0_y = mid_y;
    travel = 0;
    span0 = hypot((double)(cx - x1), (double)(cy - y1));
    two_mode = TwoMode::Pending;
    moved0 = moved1 = false;
    t2 = t;
    three = false;
}

void tick_state(uint64_t now)
{
    if (menu_mode) return;   // the menus: a slow tap is still a tap
    // Two separate thresholds (PLAN1 U2): at selection_hold_ms a drag becomes the
    // band box; at hold_ms a stationary release becomes the right click.
    if ((st == State::Pending || st == State::Armed) && now - t0 >= (uint64_t)cfg.hold_ms) {
        st = State::Held;
        if (haptic) haptic(20);   // the hold fired
        return;
    }
    if (st == State::Pending && now - t0 >= (uint64_t)cfg.selection_hold_ms) {
        st = State::Armed;
        if (haptic) haptic(10);
    }
}

}  // namespace

void set_screen(int width, int height, int sidebar)
{
    screen_w = width > 2 * (int)kEdge ? width : 800;
    screen_h = height > 2 * (int)kEdge ? height : 600;
    sidebar_x = sidebar;
}
void set_pinch(bool on) { pinch_on = on; }
void set_window_point(float wx, float wy) { next_wx = wx; next_wy = wy; }
void set_config(Config const &config) { cfg = config; }
void set_haptic(void (*fn)(int)) { haptic = fn; }
void set_menu(bool on) { menu_mode = on; }
void set_generation(uint64_t generation, uint64_t now_ms)
{
    current_generation = generation;
    generation_ms = now_ms;
}
void reset(Output const &out)
{
    // A dialog opened or closed: no gesture may continue into the other screen.
    if (st == State::BandDrag) {
        float ex = cx, ey = cy;
        edge(ex, ey);
        out.button(0, false, ex, ey);
    }
    st = State::Idle;
}

bool active() { return fingers > 0; }

int finger_list(uint64_t *ids, int max)
{
    int n = fingers < max ? fingers : max;
    for (int i = 0; i < n; ++i) ids[i] = finger_ids[i];
    return n;
}

void forget_finger(uint64_t id, uint64_t ms, Output const &out)
{
    // SDL no longer lists it: as if it lifted where it is, without the tap or hold it
    // would have made.
    fprintf(stderr, "touch: finger %llx has no lift from SDL: forgotten\n", (unsigned long long)id);
    finger_cancel(id, id == (uint64_t)id0 ? cx : x1, id == (uint64_t)id0 ? cy : y1, ms, out);
    remove_finger((int64_t)id);
}

void finger_down(uint64_t id, float x, float y, uint64_t t, Output const &out)
{
    last_event_ms = t;
    tick_state(t);   // event timestamps decide holds even while the event queue stays busy
    // An id the gestures still hold (a lift was lost): the old touch is cancelled first.
    for (int i = 0; i < fingers; ++i)
        if (finger_ids[i] == id) {
            fprintf(stderr, "touch: finger %llx down again with no lift: the old touch is cancelled\n",
                    (unsigned long long)id);
            finger_cancel((int64_t)id, x, y, t, out);
            remove_finger((int64_t)id);
            break;
        }
    add_finger((int64_t)id);
    switch (st) {
    case State::Idle: {
        st = State::Pending;
        up_left = 0;
        three = false;
        team_done = false;
        suppress_click = false;
        id0 = (int64_t)id;
        x0 = cx = px = x;
        y0 = cy = py = y;
        w1x = next_wx;
        w1y = next_wy;
        pan_region_drag = false;
        t0 = t;
        wheel_rest = 0;
        gesture_generation = current_generation;
        // The pointer follows the touch at once (hover, tooltips, menu highlights);
        // the button decision still waits until the gesture is unambiguous.
        float ex = x, ey = y;
        edge(ex, ey);
        out.move(ex, ey);
        return;
    }
    case State::BandDrag:
        // A second finger takes over for a two-finger pan: the band's left button is
        // released first (the reference's rule).
        {
            float ex = cx, ey = cy;
            edge(ex, ey);
            out.button(0, false, ex, ey);
        }
        start_two((int64_t)id, x, y, t);
        return;
    case State::Pending:
    case State::Armed:
    case State::Held:
    case State::Panning:
        // A second finger while the first is still down: a two-finger gesture (a
        // one-finger pan simply continues as a two-finger pan).
        start_two((int64_t)id, x, y, t);
        return;
    case State::TwoFinger:
        three = true;
        return;
    default:
        return;   // extra fingers during a band box / hold are ignored
    }
}

void finger_move(uint64_t id, float x, float y, uint64_t t, Output const &out)
{
    last_event_ms = t;
    tick_state(t);
    if (id == (uint64_t)id0) { w1x = next_wx; w1y = next_wy; }
    else if (id == (uint64_t)id1 && st == State::TwoFinger) { w2x = next_wx; w2y = next_wy; }
    if (st == State::TwoFinger) {
        if (id == (uint64_t)id0) { cx = x; cy = y; moved0 = true; }
        else if (id == (uint64_t)id1) { x1 = x; y1 = y; moved1 = true; }
        else return;
        const float mx = (cx + x1) / 2, my = (cy + y1) / 2;
        const float dx = mx - mid_x, dy = my - mid_y;
        const double span = hypot((double)(cx - x1), (double)(cy - y1));
        // An explicit mode with hysteresis (PLAN1 ZOOM-02): the event that first crosses
        // the pinch threshold neither pans nor zooms (no replay of the accumulated span);
        // every later pinch step is the ratio since the last one, anchored at the fingers'
        // current middle. Once panning, only a clear span change switches to pinch.
        // A span below the reference's minimum spread (IronHarbor: 16) is not a pinch yet:
        // the baseline follows the fingers until they are apart enough.
        if (two_mode != TwoMode::Pinch && pinch_on && !three && span > 0) {
            if (span0 < kMinPinchSpan) {
                span0 = span;
                mid_x = mx;
                mid_y = my;
                return;
            }
            if (fabs(span - span0) > (two_mode == TwoMode::Pan ? 2 * cfg.slop : cfg.slop)) {
                two_mode = TwoMode::Pinch;
                span0 = span;
                two_tap_candidate = false;
                mid_x = mx;
                mid_y = my;
                return;
            }
        }
        if (two_mode == TwoMode::Pinch) {
            double ratio = span0 > 0 ? span / span0 : 1.0;
            // A jump no two fingers make in one event (a replaced finger, a dropped touch
            // stream) or a span back under the minimum: rebase, never a sudden zoom ratio.
            if (span < kMinPinchSpan || span0 < kMinPinchSpan || ratio < 0.25 || ratio > 4.0) {
                span0 = span;
                mid_x = mx;
                mid_y = my;
                return;
            }
            if (span != span0) {
                out.zoom((float)ratio, (w1x + w2x) / 2, (w1y + w2y) / 2);
                span0 = span;
            }
            mid_x = mx;
            mid_y = my;
            return;
        }
        if (two_mode == TwoMode::Pending && (fabs(dx) > cfg.slop || fabs(dy) > cfg.slop)) two_mode = TwoMode::Pan;
        moved0 = moved1 = false;
        if (dx != 0 || dy != 0) {
            emit_pan(out, dx, dy, mx, my);
            travel += fabs(dx) + fabs(dy);
            mid_x = mx;
            mid_y = my;
        }
        return;
    }
    if (id != (uint64_t)id0) return;
    cx = x;
    cy = y;
    const bool beyond = fabs(x - x0) > cfg.slop || fabs(y - y0) > cfg.slop;
    if (st == State::Pending && !beyond) {
        // The pointer follows the finger inside the threshold (the reference's rule): the
        // dead zone otherwise freezes the visible pointer for up to slop pixels.
        float ex = x, ey = y;
        edge(ex, ey);
        out.move(ex, ey);
        return;
    }
    if (st == State::Armed && beyond) {
        // Held still past the selection threshold, then dragged: the band box starts at
        // the original down point (PLAN1 U2).
        st = State::BandDrag;
        edge(x0, y0);
        out.move(x0, y0);
        out.button(0, true, x0, y0);
        out.move(x, y);
        return;
    }
    if (st == State::Pending && beyond) {
        // One finger pans the map (the user's model: pan with one finger, pinch to zoom);
        // over the sidebar it scrolls the list. The select box starts from a hold (below).
        st = State::Panning;
        emit_pan(out, x - px, y - py, x, y);
        px = x;
        py = y;
        return;
    }
    if (st == State::Panning) {
        emit_pan(out, x - px, y - py, x, y);
        px = x;
        py = y;
        return;
    }
    if (st == State::Held && beyond && !team_done) {
        st = State::BandDrag;
        edge(x0, y0);
        out.move(x0, y0);
        out.button(0, true, x0, y0);
    }
    if (st == State::BandDrag) {
        float ex = x, ey = y;
        edge(ex, ey);
        out.move(ex, ey);
    }
}

void finger_cancel(uint64_t id, float x, float y, uint64_t t, Output const &out)
{
    last_event_ms = t;
    (void)x; (void)y; (void)t; (void)out;
    remove_finger((int64_t)id);
    switch (st) {
    case State::Pending:
    case State::Armed:
    case State::Panning:
    case State::Held:
        if ((int64_t)id == id0) st = State::Idle;
        return;
    case State::WaitUp:
        if (up_left > 0) {
            if (--up_left == 0) st = State::Idle;
            return;
        }
        if ((int64_t)id == id0) st = State::Idle;
        return;
    case State::BandDrag: {
        if ((int64_t)id != id0) return;
        float ex = cx, ey = cy;
        edge(ex, ey);
        out.button(0, false, ex, ey);
        st = State::Idle;
        return;
    }
    case State::TwoFinger:
        if (three) { three = false; st = State::WaitUp; up_left = 2; return; }
        if ((int64_t)id != id0 && (int64_t)id != id1) return;
        st = State::WaitUp;   // wait for the other finger, no click
        id0 = (int64_t)id == id0 ? id1 : id0;
        return;
    default:
        return;
    }
}

void finger_up(uint64_t id, float x, float y, uint64_t t, Output const &out)
{
    last_event_ms = t;
    tick_state(t);
    remove_finger((int64_t)id);
    switch (st) {
    case State::Pending:
    case State::Armed:
        if ((int64_t)id != id0) return;
        if (suppress_click) {
            // The survivor of a two-finger gesture: its lift is not a tap.
            suppress_click = false;
            st = State::Idle;
            return;
        }
        emit_click(out, x, y, 0);   // tap: left click at the lift point (the reference's rule)
        st = State::Idle;
        return;
    case State::Panning:
        if ((int64_t)id == id0) st = State::Idle;
        return;
    case State::WaitUp:
        if (up_left > 0) {
            if (--up_left == 0) st = State::Idle;
            return;
        }
        if ((int64_t)id == id0) st = State::Idle;
        return;
    case State::Held:
        if ((int64_t)id != id0) return;
        if (!team_done) {
            // A hold that never dragged is a right click (a hold that dragged became the band).
            fprintf(stderr, "touch: hold released: right click\n");
            emit_click(out, x0, y0, 1);
        }
        st = State::Idle;
        return;
    case State::BandDrag:
        if ((int64_t)id != id0) return;
        edge(x, y);
        out.move(x, y);
        out.button(0, false, x, y);
        st = State::Idle;
        return;
    case State::TwoFinger: {
        if (three) {
            // The first lift of a three-finger gesture decides it; the other two are swallowed.
            three = false;
            st = State::WaitUp;
            up_left = 2;
            return;
        }
        if ((int64_t)id != id0 && (int64_t)id != id1) return;
        // Two-finger tap (short, no travel): right click at the first finger. Not in a
        // menu: there the second finger is never a click (the reference's rule).
        // The tap's movement is the midpoint's net displacement, not its path: a wobble
        // cancels out, a pan does not (the device log: 1 of 12 taps with the path measure).
        double net = hypot((double)(mid_x - mid0_x), (double)(mid_y - mid0_y));
        if (!menu_mode && two_tap_candidate && net <= kTwoFingerTapSlopPx && t - t2 <= (uint64_t)cfg.two_finger_tap_ms) {
            if (cfg.two_finger_tap_clicks) {
                fprintf(stderr, "touch: two-finger tap: right click\n");
                if (haptic) haptic(10);
                emit_click(out, x0, y0, 1);
            } else {
                fprintf(stderr, "touch: two-finger tap (no action: the setting)\n");
            }
        }
        // The survivor is re-anchored as a fresh one-finger touch (its lift is not a
        // tap), as the reference does, instead of swallowing both lifts.
        if ((int64_t)id == id0) {
            id0 = id1;
            x0 = cx = x1;
            y0 = cy = y1;
        }
        id1 = -1;
        px = x0;
        py = y0;
        t0 = t;
        suppress_click = true;
        st = State::Pending;
        return;
    }
    default:
        return;
    }
}

void tick(uint64_t ms, Output const &out)
{
    if (team_click_ms && ms - team_click_ms >= kTeamClickMs) {
        team_click_ms = 0;
        click(out, 0, team_x, team_y);
    }
    tick_state(ms);
    if (st != State::Held || team_done) return;
    if (int team = out.team_button ? out.team_button(x0, y0) : 0) {
        // Held on a command-bar team button: right click (disband) then click (assign) so
        // the team becomes the selection; see the earlier layer's note.
        fprintf(stderr, "touch: hold on team button %d: right click, then click (set the team)\n", team);
        click(out, 1, x0, y0);
        team_click_ms = ms ? ms : 1;
        team_x = x0;
        team_y = y0;
        team_done = true;
    }
}

}  // namespace touch
