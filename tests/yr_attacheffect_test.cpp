// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for yr/glue/yr_attacheffect.hpp (the AttachEffect model).
// CI compiles it with g++.
#include "../yr/glue/yr_attacheffect.hpp"

#include <cmath>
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

AttachEffectType make_type(char const *name, int duration, int max_stack, int group,
                           double firepower = 1.0, double armor = 1.0, double speed = 1.0)
{
    AttachEffectType type;
    type.name = name;
    type.duration = duration;
    type.max_stack = max_stack;
    type.group = group;
    type.firepower = firepower;
    type.armor = armor;
    type.speed = speed;
    return type;
}

// Stacking is capped; a further attach refreshes but does not add.
void test_stacking()
{
    AttachEffectType buff = make_type("Buff", 100, 2, -1, 1.5);
    AttachEffectList list;
    list.attach(&buff);
    list.attach(&buff);
    CHECK(list.count() == 2);
    CHECK(std::fabs(list.firepower() - 2.25) < 1e-9);
    list.attach(&buff);                 // the third: refresh only
    CHECK(list.count() == 2);
}

// A grouped type replaces the older effects of its group.
void test_group_replaces()
{
    AttachEffectType a = make_type("A", 100, 1, 0, 2.0);
    AttachEffectType b = make_type("B", 100, 1, 0, 3.0);
    AttachEffectType other = make_type("Other", 100, 1, 1, 5.0);
    AttachEffectList list;
    list.attach(&a);
    list.attach(&other);
    CHECK(list.count() == 2);
    list.attach(&b);
    CHECK(list.count() == 2);          // A gone, B in
    CHECK(list.at(0).type == &other);
    CHECK(list.at(1).type == &b);
    CHECK(std::fabs(list.firepower() - 15.0) < 1e-9);
}

// Durations fall each frame; the expired go; an unlimited one stays.
void test_update_expires()
{
    AttachEffectType short_buff = make_type("Short", 2, 1, -1, 2.0);
    AttachEffectType forever = make_type("Forever", -1, 1, -1, 3.0);
    AttachEffectList list;
    list.attach(&short_buff);
    list.attach(&forever);
    list.update();
    CHECK(list.count() == 2);
    list.update();
    CHECK(list.count() == 1);
    CHECK(list.at(0).type == &forever);
    CHECK(std::fabs(list.firepower() - 3.0) < 1e-9);
    for (int i = 0; i < 100; ++i) list.update();
    CHECK(list.count() == 1);          // no limit: never expires
    list.clear();
    CHECK(list.count() == 0);
}

// Each multiplier is its own product.
void test_multipliers()
{
    AttachEffectType a = make_type("A", 10, 1, -1, 1.5, 0.5, 2.0);
    AttachEffectType b = make_type("B", 10, 1, -1, 2.0, 2.0, 0.5);
    AttachEffectList list;
    list.attach(&a);
    list.attach(&b);
    CHECK(std::fabs(list.firepower() - 3.0) < 1e-9);
    CHECK(std::fabs(list.armor() - 1.0) < 1e-9);
    CHECK(std::fabs(list.speed() - 1.0) < 1e-9);
}

}  // namespace

int main()
{
    test_stacking();
    test_group_replaces();
    test_update_expires();
    test_multipliers();
    if (failures) {
        std::fprintf(stderr, "attach effect: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("attach effect: all checks passed\n");
    return 0;
}
