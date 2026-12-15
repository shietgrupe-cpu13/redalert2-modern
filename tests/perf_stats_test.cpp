// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for platform/sdl/perf_stats.hpp (the overlay's percentile ring and
// the page-size-aware RSS). CI compiles it with g++ and runs it.
#include "../platform/sdl/perf_stats.hpp"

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

}  // namespace

int main()
{
    using perf_stats::SampleRing;

    // An empty ring answers 0, not a read of unset samples.
    SampleRing empty;
    CHECK(empty.percentile(0.50) == 0);
    CHECK(empty.count == 0);

    // The nearest-rank percentile of 1..100.
    SampleRing ring;
    for (int i = 1; i <= 100; ++i) ring.add((float)i);
    CHECK(ring.count == 100);
    CHECK(ring.percentile(0.50) == 51);
    CHECK(ring.percentile(0.95) == 96);
    CHECK(ring.percentile(0.99) == 100);
    CHECK(ring.percentile(1.0) == 100);   // clamped to the last

    // The ring keeps the newest 240: the oldest are overwritten, not the count grown.
    SampleRing wrapped;
    for (int i = 0; i < perf_stats::kSamples; ++i) wrapped.add(1);
    for (int i = 0; i < 10; ++i) wrapped.add(2);
    CHECK(wrapped.count == perf_stats::kSamples);
    CHECK(wrapped.percentile(0.01) == 1);
    CHECK(wrapped.percentile(0.99) == 2);

    // Unsorted input: the percentile sorts its own copy and leaves the ring unchanged.
    SampleRing mixed;
    mixed.add(30);
    mixed.add(10);
    mixed.add(20);
    CHECK(mixed.percentile(0.50) == 20);
    CHECK(mixed.values[0] == 30 && mixed.values[1] == 10 && mixed.values[2] == 20);

    // RSS from the real page size: 1 GiB is 1 GiB on 4 KB and 16 KB pages alike.
    CHECK(perf_stats::rss_mb(0, 4096) == 0);
    CHECK(perf_stats::rss_mb(100, 0) == 0);
    CHECK(perf_stats::rss_mb(262144, 4096) == 1024);
    CHECK(perf_stats::rss_mb(65536, 16384) == 1024);

    if (failures) {
        std::fprintf(stderr, "perf stats: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("perf stats: all checks passed\n");
    return 0;
}
