// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for port/include/ra2port/zoom_steps.hpp: the ordered zoom samples
// (PLAN1 ZOOM-01). CI compiles it with g++ and runs it.
#include "../port/include/ra2port/zoom_steps.hpp"

#include <cmath>
#include <cstdio>
#include <vector>

namespace {

int failures = 0;
#define CHECK(condition)                                                                 \
    do {                                                                                 \
        if (!(condition)) {                                                              \
            std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #condition);     \
            ++failures;                                                                  \
        }                                                                                \
    } while (0)

// A toy camera: screen = world * zoom + origin. A zoom step keeps the world point under
// its own anchor fixed - the invariant the queue exists to preserve per sample.
struct Camera { double zoom = 1, origin = 0; };
double world(Camera const &c, double screen) { return (screen - c.origin) / c.zoom; }
void apply(Camera &c, double factor, double anchor)
{
    double w = world(c, anchor);
    c.zoom *= factor;
    c.origin = anchor - w * c.zoom;
}
// The old coalescing: the factors multiplied, all anchored at the newest midpoint.
Camera coalesced(Camera c, double f1, double a1, double f2, double a2)
{
    (void)a1;
    double w = world(c, a2);
    c.zoom *= f1 * f2;
    c.origin = a2 - w * c.zoom;
    return c;
}

}  // namespace

int main()
{
    using ra2port::ZoomSteps;

    // The samples keep their order and each its own anchor.
    ZoomSteps steps;
    CHECK(steps.empty());
    steps.add(1.2, 100, 200);
    steps.add(1.1, 300, 400);
    steps.add(1.5, 500, 600);
    CHECK(steps.count() == 3);
    CHECK(steps.at(0).factor == 1.2 && steps.at(0).ax == 100 && steps.at(0).ay == 200);
    CHECK(steps.at(1).factor == 1.1 && steps.at(1).ax == 300 && steps.at(1).ay == 400);
    CHECK(steps.at(2).factor == 1.5 && steps.at(2).ax == 500 && steps.at(2).ay == 600);
    // The frame takes from the front, in order; what it does not take stays with its anchor.
    CHECK(steps.front().ax == 100 && steps.front().ay == 200);
    steps.pop();
    CHECK(steps.front().ax == 300);
    steps.set_front_factor(0.5);
    CHECK(steps.front().factor == 0.5 && steps.at(0).factor == 0.5);
    steps.clear();
    CHECK(steps.empty());

    // Bounded: a fast burst keeps only the newest kKeep samples, so the zoom stays
    // under the fingers instead of working through a backlog.
    ZoomSteps burst;
    for (int i = 0; i < ZoomSteps::kMax; ++i) burst.add(1.0, i, i);
    CHECK(burst.count() == ZoomSteps::kKeep);
    CHECK(burst.at(ZoomSteps::kKeep - 1).ax == ZoomSteps::kMax - 1);
    burst.add(2.0, 1000, 1000);
    burst.add(3.0, 2000, 2000);
    CHECK(burst.count() == ZoomSteps::kKeep);
    CHECK(burst.at(ZoomSteps::kKeep - 1).factor == 3.0);
    CHECK(burst.at(ZoomSteps::kKeep - 1).ax == 2000);

    // A reversal drops the other direction's waiting samples: the zoom answers the
    // fingers, it does not finish the old motion first.
    ZoomSteps turn;
    turn.add(1.5, 10, 0);
    turn.add(1.5, 20, 0);
    turn.add(0.9, 30, 0);
    CHECK(turn.count() == 1);
    CHECK(turn.front().factor == 0.9 && turn.front().ax == 30);
    turn.add(1.2, 40, 0);
    CHECK(turn.count() == 1 && turn.front().factor == 1.2);

    // Sequential application about each own anchor is not the coalesced product at the
    // newest anchor: the queue must keep every sample (this is the ZOOM-01 regression).
    Camera start;
    ZoomSteps two;
    two.add(2.0, 100, 0);
    two.add(1.5, 300, 0);
    Camera inOrder = start;
    for (int i = 0; i < two.count(); ++i) apply(inOrder, two.at(i).factor, two.at(i).ax);
    Camera oneShot = coalesced(start, 2.0, 100, 1.5, 300);
    CHECK(inOrder.zoom == 3.0);
    CHECK(oneShot.zoom == 3.0);
    CHECK(inOrder.origin != oneShot.origin);   // -300 vs -600: anchors are not interchangeable
    // The first anchor's world point survives into the second step only in order.
    CHECK(world(inOrder, 100) == (100.0 + 300.0) / 3.0);
    CHECK(world(oneShot, 100) == (100.0 + 600.0) / 3.0);

    // Zooming in under the frame limit: 1.5 x 1.5 is taken 1.08 a frame, in order,
    // and still reaches the full 2.25 (a jump is spread, not lost).
    {
        ZoomSteps q;
        q.add(1.5, 10, 0);
        q.add(1.5, 30, 0);
        double zoom = 1.0;
        std::vector<double> anchors;
        int frames = 0;
        while (!q.empty() && frames < 40) {
            ra2port::take_limited(q, 1.08, [&](double f, double ax, double) {
                zoom *= f;
                anchors.push_back(ax);
                return true;
            });
            ++frames;
        }
        CHECK(frames > 1);                      // spread over frames, not one jump
        CHECK(std::fabs(zoom - 2.25) < 1e-6);    // the whole queued zoom arrived
        CHECK(anchors[0] == 10 && anchors[0] != anchors[anchors.size() - 1]);   // each own anchor
    }
    // Zooming out: the same, the other way (0.7 x 0.7 taken at most 1/1.08 a frame).
    {
        ZoomSteps q;
        q.add(0.7, 10, 0);
        q.add(0.7, 20, 0);
        double zoom = 1.0;
        int frames = 0;
        while (!q.empty() && frames < 40) {
            ra2port::take_limited(q, 1.08, [&](double f, double, double) {
                zoom *= f;
                return true;
            });
            ++frames;
        }
        CHECK(frames > 1);
        CHECK(std::fabs(zoom - 0.49) < 1e-6);
    }
    // Alternating directions across frames: no single applied piece may exceed the limit
    // (the 1.08 / 0.95 hole that made a 13.7% step after a zoom-out).
    {
        ZoomSteps q;
        q.add(0.95, 10, 0);
        double biggest = 0;
        auto take = [&] {
            ra2port::take_limited(q, 1.08, [&](double f, double, double) {
                if (f > biggest) biggest = f;
                if (1.0 / f > biggest) biggest = 1.0 / f;
                return true;
            });
        };
        take();                 // part of the zoom-out
        q.add(1.4, 20, 0);       // the reversal clears what was left of it
        while (!q.empty()) take();
        CHECK(biggest <= 1.08 + 1e-9);
    }
    // A sample that cannot move the camera (at a zoom limit) is dropped, not retried.
    {
        ZoomSteps q;
        q.add(1.5, 10, 0);
        int calls = 0;
        ra2port::take_limited(q, 1.08, [&](double, double, double) { ++calls; return false; });
        CHECK(calls == 1);
        CHECK(q.empty());
    }

    if (failures) {
        std::fprintf(stderr, "zoom steps: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("zoom steps: all checks passed\n");
    return 0;
}
