// SPDX-License-Identifier: GPL-3.0-or-later
// Shields (from Phobos): a techno's extra hit points that absorb damage before
// its own, then come back. The model only; the engine intercepts damage and draws
// the pips later. Pure C++ (no game headers), host-tested by tests/yr_shield_test.cpp.
#pragma once

#include <string>

namespace yr_ext {

// One shield type ([ShieldTypes] in Phobos).
struct ShieldType {
    std::string name;
    int strength = 0;       // hit points
    double armor = 1.0;     // multiplies the incoming damage (the caller resolves the verses; < 1 is tougher)
    int respawn = 0;        // frames from a break to full again; 0: never
    bool self_heal = false;
};

// One techno's shield: the type, the points left and the respawn timer.
class Shield {
public:
    ShieldType const *type = nullptr;
    int current = 0;
    int cooldown = 0;

    void set(ShieldType const *shield_type)
    {
        type = shield_type;
        current = shield_type ? shield_type->strength : 0;
        cooldown = 0;
    }
    // Takes a hit: the shield loses points (scaled by its armor) and returns the
    // part of the damage that passes through to the techno when it breaks.
    int absorb(int damage)
    {
        if (!type || current <= 0 || damage <= 0) return damage;
        double scale = type->armor > 0 ? type->armor : 1.0;
        int effective = (int)(damage * scale + 0.5);
        if (effective < current) {
            current -= effective;
            return 0;
        }
        int leftover = effective - current;
        current = 0;
        cooldown = type->respawn;
        return (int)(leftover / scale + 0.5);
    }
    // One game frame: a broken shield comes back after its respawn; a self-healing
    // one gains a point.
    void update()
    {
        if (!type) return;
        if (current <= 0) {
            if (cooldown > 0 && --cooldown == 0) current = type->strength;
        } else if (type->self_heal && current < type->strength) {
            ++current;
        }
    }
    bool active() const { return type && current > 0; }
};

}  // namespace yr_ext
