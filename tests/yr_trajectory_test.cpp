// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for yr/glue/yr_trajectory.hpp (the trajectory shapes).
// CI compiles it with g++.
#include "../yr/glue/yr_trajectory.hpp"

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

using namespace yr_ext;

double peak_of(Trajectory const &trajectory)
{
    double best = 0, best_at = 0;
    for (int i = 0; i <= 1000; ++i) {
        double t = i / 1000.0;
        double z = trajectory_at(trajectory, t, 0, 0, 100, 0).z;
        if (z > best) { best = z; best_at = t; }
    }
    return best_at;
}

}  // namespace

int main()
{
    Trajectory straight;
    straight.kind = Trajectory::Kind::Straight;
    Point3 middle = trajectory_at(straight, 0.5, 10, 20, 110, 220);
    CHECK(middle.x == 60 && middle.y == 120 && middle.z == 0);

    Trajectory parabola;
    parabola.kind = Trajectory::Kind::Parabola;
    parabola.height = 50;
    CHECK(trajectory_at(parabola, 0, 0, 0, 100, 0).z == 0);
    CHECK(trajectory_at(parabola, 1, 0, 0, 100, 0).z == 0);
    CHECK(std::fabs(trajectory_at(parabola, 0.5, 0, 0, 100, 0).z - 50) < 1e-9);
    CHECK(std::fabs(peak_of(parabola) - 0.5) < 0.01);

    Trajectory bombard;
    bombard.kind = Trajectory::Kind::Bombard;
    bombard.height = 50;
    CHECK(std::fabs(trajectory_at(bombard, 0, 0, 0, 100, 0).z) < 1e-9);
    CHECK(std::fabs(trajectory_at(bombard, 1, 0, 0, 100, 0).z) < 1e-9);
    // Its peak comes later than the parabola's (the shell climbs first).
    CHECK(peak_of(bombard) > peak_of(parabola) + 0.05);

    // t outside [0, 1] is clamped: the ends are the ends.
    CHECK(trajectory_at(parabola, -3, 0, 0, 100, 0).x == 0);
    CHECK(trajectory_at(parabola, 7, 0, 0, 100, 0).x == 100);

    if (failures) {
        std::fprintf(stderr, "trajectory: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("trajectory: all checks passed\n");
    return 0;
}
