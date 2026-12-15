// SPDX-License-Identifier: GPL-3.0-or-later
// The zoom steps a frame applies, in order (PLAN1 ZOOM-01). Every sample keeps its own
// midpoint anchor, so several samples with a moving midpoint compose exactly as applying
// each one in turn about its own anchor - never a factor product re-anchored to the newest.
// Pure C++ (no game types), shared by ra2/glue/zoom_native.inc and yr/glue/yr_map_zoom.cpp,
// and unit-tested on a host by tests/zoom_steps_test.cpp.
#pragma once

namespace ra2port {

struct ZoomStep { double factor, ax, ay; };

class ZoomSteps {
public:
    static constexpr int kMax = 32;
    void clear() { count_ = 0; }
    int count() const { return count_; }
    bool empty() const { return count_ == 0; }
    ZoomStep const &at(int i) const { return steps_[i]; }
    // Queues one sample. A pathological burst (more than kMax before a frame) merges into
    // the last step: bounded loss, still one frame's worth of zoom.
    void add(double factor, double ax, double ay)
    {
        if (count_ < kMax) {
            steps_[count_++] = ZoomStep{factor, ax, ay};
            return;
        }
        steps_[kMax - 1].factor *= factor;
        steps_[kMax - 1].ax = ax;
        steps_[kMax - 1].ay = ay;
    }

private:
    ZoomStep steps_[kMax];
    int count_ = 0;
};

}  // namespace ra2port
