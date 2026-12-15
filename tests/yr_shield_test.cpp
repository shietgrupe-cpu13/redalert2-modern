// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for yr/glue/yr_shield.hpp (the shield model). CI runs it.
#include "../yr/glue/yr_shield.hpp"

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

ShieldType make_type(int strength, double armor, int respawn, bool heal = false)
{
    ShieldType type;
    type.name = "Test";
    type.strength = strength;
    type.armor = armor;
    type.respawn = respawn;
    type.self_heal = heal;
    return type;
}

// A hit that does not break the shield passes nothing through.
void test_absorb() {
    ShieldType type = make_type(100, 1.0, 0);
    Shield shield;
    shield.set(&type);
    CHECK(shield.current == 100);
    CHECK(shield.absorb(30) == 0);
    CHECK(shield.current == 70);
    CHECK(shield.absorb(70) == 0);
    CHECK(shield.current == 0 && !shield.active());
}

// A hit that breaks it passes the rest, and the respawn timer starts.
void test_break_and_respawn()
{
    ShieldType type = make_type(50, 1.0, 3);
    Shield shield;
    shield.set(&type);
    CHECK(shield.absorb(80) == 30);
    CHECK(shield.current == 0 && shield.cooldown == 3);
    shield.update();
    shield.update();
    CHECK(shield.current == 0);
    shield.update();
    CHECK(shield.current == 50 && shield.active());
}

// Armor scales the damage both going in and coming out.
void test_armor()
{
    ShieldType tough = make_type(100, 0.5, 0);
    Shield shield;
    shield.set(&tough);
    CHECK(shield.absorb(40) == 0);
    CHECK(shield.current == 80);      // 40 * 0.5 taken
    CHECK(shield.absorb(200) == 40);   // 200 * 0.5 = 100 taken, 80 absorbed, 20 left over / 0.5
    CHECK(shield.current == 0);
}

// A self-healing shield gains a point a frame.
void test_self_heal()
{
    ShieldType type = make_type(10, 1.0, 0, true);
    Shield shield;
    shield.set(&type);
    shield.absorb(4);
    CHECK(shield.current == 6);
    shield.update();
    CHECK(shield.current == 7);
}

// No type: the damage is the techno's.
void test_none()
{
    Shield shield;
    CHECK(shield.absorb(25) == 25);
    shield.update();
    CHECK(shield.current == 0);
}

}  // namespace

int main()
{
    test_absorb();
    test_break_and_respawn();
    test_armor();
    test_self_heal();
    test_none();
    if (failures) {
        std::fprintf(stderr, "shield: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("shield: all checks passed\n");
    return 0;
}
