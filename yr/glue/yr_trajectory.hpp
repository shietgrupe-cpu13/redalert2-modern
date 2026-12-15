// SPDX-License-Identifier: GPL-3.0-or-later
// Projectile trajectories (from Phobos's Trajectory system): the path a shell flies
// between its launch and its target, as a function of the fraction of the flight.
// The model only; the engine moves the bullet along it later. Pure math (no game
// headers), host-tested by tests/yr_trajectory_test.cpp.
#pragma once

#include <cmath>

namespace yr_ext {

// The trajectory's shape: straight, a symmetric parabola, or a bombard arc whose
// peak comes later and whose fall is steeper (a shell lobbed onto its target).
struct Trajectory {
    enum class Kind { Straight, Parabola, Bombard };
    Kind kind = Kind::Straight;
    double height = 0;   // the arc's extra height in game pixels
};

struct Point3 {
    double x, y, z;
};

// Where the projectile is at t in [0, 1] of the flight from (x0, y0) to (x1, y1).
// t outside the range is clamped: a flight never runs backwards.
inline Point3 trajectory_at(Trajectory const &trajectory, double t, double x0, double y0, double x1, double y1)
{
    if (t < 0) t = 0;
    if (t > 1) t = 1;
    double x = x0 + (x1 - x0) * t;
    double y = y0 + (y1 - y0) * t;
    double z = 0;
    switch (trajectory.kind) {
    case Trajectory::Kind::Straight:
        z = 0;
        break;
    case Trajectory::Kind::Parabola:
        z = trajectory.height * 4 * t * (1 - t);   // a symmetric arc, the peak in the middle
        break;
    case Trajectory::Kind::Bombard: {
        // The peak at t where t^1.5 = 0.5 (about 0.63), then the steep fall to the target.
        double k = 1.5;
        z = trajectory.height * std::sin(3.141592653589793 * std::pow(t, k));
        break;
    }
    }
    return Point3{x, y, z};
}

}  // namespace yr_ext
