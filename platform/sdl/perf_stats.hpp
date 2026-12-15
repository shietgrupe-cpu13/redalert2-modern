// SPDX-License-Identifier: GPL-3.0-or-later
// The performance overlay's arithmetic (PLAN1 U5): a bounded rolling buffer of per-frame
// milliseconds with its percentile, and the resident set in MB from the real page size.
// Pure C++ (no SDL) so it is unit-tested on a host, like touch.cpp and command_rail.cpp.
#pragma once

#include <string.h>

namespace perf_stats {

constexpr int kSamples = 240;

// A fixed ring of samples: no heap, the oldest value overwritten first.
struct SampleRing {
    float values[kSamples];
    int count = 0, at = 0;
    void add(float v)
    {
        values[at] = v;
        at = (at + 1) % kSamples;
        if (count < kSamples) ++count;
    }
    // The nearest-rank percentile (0-1) of the samples kept; 0 when empty.
    double percentile(double fraction) const
    {
        if (count <= 0) return 0;
        float sorted[kSamples];
        memcpy(sorted, values, sizeof(float) * count);
        for (int i = 1; i < count; ++i) {   // insertion sort: 240 values, no heap
            float v = sorted[i];
            int j = i - 1;
            while (j >= 0 && sorted[j] > v) { sorted[j + 1] = sorted[j]; --j; }
            sorted[j + 1] = v;
        }
        int index = (int)(count * fraction);
        if (index >= count) index = count - 1;
        return sorted[index];
    }
};

// Resident MB from /proc/self/statm's resident pages and the system page size: 4 KB and
// the 16 KB page Android devices agree (the old code assumed 4 KB).
inline long rss_mb(long resident_pages, long page_bytes)
{
    if (resident_pages <= 0 || page_bytes <= 0) return 0;
    return resident_pages * page_bytes / (1024 * 1024);
}

}  // namespace perf_stats
