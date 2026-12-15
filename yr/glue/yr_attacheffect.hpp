// SPDX-License-Identifier: GPL-3.0-or-later
// AttachEffect (from Ares and Phobos): a timed effect a techno carries, with stat
// multipliers, stacking and groups. This is the model only (the types, the list and
// the effective multipliers); the engine applies it on update and damage later.
// Pure C++ (no game headers), host-tested by tests/yr_attacheffect_test.cpp.
#pragma once

#include <algorithm>
#include <string>
#include <vector>

namespace yr_ext {

// One AttachEffect type ([AttachEffectTypes] in Phobos): its duration and limits
// and what it multiplies while attached.
struct AttachEffectType {
    std::string name;
    int duration = 0;          // frames; negative: until removed
    int max_stack = 1;         // how many of this type may be attached at once
    int group = -1;            // same non-negative group: the newest replaces the older ones
    double firepower = 1.0;
    double armor = 1.0;
    double speed = 1.0;
};

// One attached effect: its type and the frames left (negative: no limit).
struct AttachedEffect {
    AttachEffectType const *type = nullptr;
    int remaining = 0;
};

// The effects on one techno.
class AttachEffectList {
public:
    // Attaches the type for duration frames (0: the type's own). Stacking is capped
    // by max_stack (a further one refreshes the oldest's duration), and a grouped
    // type removes the older effects of its group first.
    void attach(AttachEffectType const *type, int duration = 0)
    {
        if (!type) return;
        if (duration <= 0) duration = type->duration;
        int same = 0;
        for (AttachedEffect const &e : effects_) if (e.type == type) ++same;
        if (same >= (type->max_stack > 0 ? type->max_stack : 1)) {
            for (AttachedEffect &e : effects_)
                if (e.type == type) {
                    if (e.remaining >= 0 && duration > e.remaining) e.remaining = duration;
                    break;
                }
            return;
        }
        if (type->group >= 0) {
            effects_.erase(std::remove_if(effects_.begin(), effects_.end(),
                                          [&](AttachedEffect const &e) { return e.type->group == type->group; }),
                           effects_.end());
        }
        effects_.push_back(AttachedEffect{type, duration});
    }
    // One game frame: the durations fall, the expired go.
    void update()
    {
        for (AttachedEffect &e : effects_)
            if (e.remaining > 0) --e.remaining;
        effects_.erase(std::remove_if(effects_.begin(), effects_.end(),
                                      [](AttachedEffect const &e) { return e.remaining == 0; }),
                       effects_.end());
    }
    void clear() { effects_.clear(); }
    int count() const { return (int)effects_.size(); }
    AttachedEffect const &at(int i) const { return effects_[i]; }
    // The product of the active types' multipliers (each attached entry counts).
    double firepower() const { return product([](AttachEffectType const &t) { return t.firepower; }); }
    double armor() const { return product([](AttachEffectType const &t) { return t.armor; }); }
    double speed() const { return product([](AttachEffectType const &t) { return t.speed; }); }

private:
    template <typename F>
    double product(F field) const
    {
        double value = 1.0;
        for (AttachedEffect const &e : effects_) value *= field(*e.type);
        return value;
    }
    std::vector<AttachedEffect> effects_;
};

}  // namespace yr_ext
