// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for yr/glue/yr_ext_map.hpp (the pointer-keyed extension
// side table). CI compiles it with g++.
#include "../yr/glue/yr_ext_map.hpp"

#include <cstdio>
#include <map>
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

using namespace yr_ext;

struct Techno { int id = 0; };
struct ExtData { int value = 0; };

}  // namespace

int main()
{
    ExtMap<Techno *, ExtData> map;
    Techno a, b, c;
    a.id = 1; b.id = 2; c.id = 3;
    CHECK(map.find(&a) == nullptr);
    map.find_or_make(&a).value = 10;
    map.find_or_make(&b).value = 20;
    CHECK(map.size() == 2);
    CHECK(map.find(&a) && map.find(&a)->value == 10);
    CHECK(map.find(&c) == nullptr);
    // The same key never makes a second entry.
    CHECK(map.find_or_make(&a).value == 10);
    CHECK(map.size() == 2);
    // Erase with a tombstone keeps the other keys findable.
    CHECK(map.erase(&b));
    CHECK(map.find(&b) == nullptr);
    CHECK(map.find(&a)->value == 10);
    CHECK(!map.erase(&b));
    // Re-adding after an erase works.
    map.find_or_make(&b).value = 30;
    CHECK(map.find(&b)->value == 30);
    CHECK(map.size() == 2);
    // Growth keeps every entry (the heap objects are freed at the end).
    std::map<void *, int> expected;
    std::vector<Techno *> heap;
    for (int i = 0; i < 500; ++i) {
        Techno *t = new Techno();
        t->id = i;
        map.find_or_make(t).value = i;
        expected[t] = i;
        heap.push_back(t);
    }
    bool all = true;
    for (auto const &pair : expected)
        if (!map.find((Techno *)pair.first) || map.find((Techno *)pair.first)->value != pair.second) all = false;
    CHECK(all);
    CHECK(map.size() == 502);
    // Each entry once.
    int seen = 0;
    map.each([&](Techno *, ExtData const &) { ++seen; });
    CHECK(seen == 502);
    map.clear();
    CHECK(map.empty());
    for (Techno *t : heap) delete t;
    if (failures) {
        std::fprintf(stderr, "ext map: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("ext map: all checks passed\n");
    return 0;
}

