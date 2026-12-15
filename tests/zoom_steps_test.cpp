// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for port/include/ra2port/zoom_steps.hpp: the ordered zoom samples
// (PLAN1 ZOOM-01). CI compiles it with g++ and runs it.
#include "../port/include/ra2port/zoom_steps.hpp"

#include <cstdio>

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
    steps.add(0.9, 300, 400);
    steps.add(1.5, 500, 600);
    CHECK(steps.count() == 3);
    CHECK(steps.at(0).factor == 1.2 && steps.at(0).ax == 100 && steps.at(0).ay == 200);
    CHECK(steps.at(1).factor == 0.9 && steps.at(1).ax == 300 && steps.at(1).ay == 400);
    CHECK(steps.at(2).factor == 1.5 && steps.at(2).ax == 500 && steps.at(2).ay == 600);
    steps.clear();
    CHECK(steps.empty());

    // Bounded: a burst past the cap merges into the last sample (its factor, the newest anchor).
    ZoomSteps burst;
    for (int i = 0; i < ZoomSteps::kMax; ++i) burst.add(1.0, i, i);
    burst.add(2.0, 1000, 1000);
    burst.add(3.0, 2000, 2000);
    CHECK(burst.count() == ZoomSteps::kMax);
    CHECK(burst.at(ZoomSteps::kMax - 1).factor == 6.0);
    CHECK(burst.at(ZoomSteps::kMax - 1).ax == 2000);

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

    if (failures) {
        std::fprintf(stderr, "zoom steps: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("zoom steps: all checks passed\n");
    return 0;
}
