// SPDX-License-Identifier: GPL-3.0-or-later
// The zoom steps a frame applies, in order (PLAN1 ZOOM-01). Every sample keeps its own
// midpoint anchor, so several samples with a moving midpoint compose exactly as applying
// each one in turn about its own anchor - never a factor product re-anchored to the newest.
// The frame takes them under a slew limit (take): a big jump (finger re-lands, an event
// gap) is spread over the next frames instead of snapping the camera; the remainder stays
// at the front with its anchor. Pure C++ (no game types), shared by
// ra2/glue/zoom_native.inc and yr/glue/yr_map_zoom.cpp, unit-tested by
// tests/zoom_steps_test.cpp.
#pragma once

namespace ra2port {

struct ZoomStep { double factor, ax, ay; };

class ZoomSteps {
public:
    static constexpr int kMax = 32;
    void clear() { head_ = 0; count_ = 0; }
    int count() const { return count_; }
    bool empty() const { return count_ == 0; }
    ZoomStep const &at(int i) const { return steps_[(head_ + i) % kMax]; }
    ZoomStep const &front() const { return steps_[head_]; }
    void pop()
    {
        head_ = (head_ + 1) % kMax;
        --count_;
    }
    void set_front_factor(double factor) { steps_[head_].factor = factor; }
    // Queues one sample. A pathological burst (more than kMax before a frame) merges into
    // the last step: bounded loss, still one frame's worth of zoom.
    void add(double factor, double ax, double ay)
    {
        if (count_ < kMax) {
            steps_[(head_ + count_) % kMax] = ZoomStep{factor, ax, ay};
            ++count_;
            return;
        }
        ZoomStep &last = steps_[(head_ + kMax - 1) % kMax];
        last.factor *= factor;
        last.ax = ax;
        last.ay = ay;
    }

private:
    ZoomStep steps_[kMax];
    int head_ = 0;
    int count_ = 0;
};

// Takes the queued samples under a slew limit: one frame applies at most max_step (e.g.
// 1.08) of zoom, each sample still applied about its own anchor in order, so a jump from a
// finger re-land or an event gap is spread over the next frames. apply(factor, ax, ay)
// applies one sample and returns whether the zoom moved; a sample cut by the limit keeps
// the rest at the front with its anchor, and one that cannot move the camera (already at a
// zoom limit) is dropped.
template <typename Apply>
void take_limited(ZoomSteps &steps, double max_step, Apply apply)
{
    double taken = 1.0;
    while (!steps.empty()) {
        ZoomStep step = steps.front();
        // Every applied piece is at most max_step - not only the frame's net: after a
        // small zoom-out a step of 1.08 / 0.95 was 13.7%, felt as a jump.
        bool split = false;
        if (step.factor > max_step) {
            step.factor = max_step;
            split = true;
        } else if (step.factor < 1.0 / max_step) {
            step.factor = 1.0 / max_step;
            split = true;
        }
        if (!apply(step.factor, step.ax, step.ay)) {
            steps.pop();
            continue;
        }
        if (split) {
            steps.set_front_factor(steps.front().factor / step.factor);
            break;
        }
        steps.pop();
        taken *= step.factor;
        if (taken >= max_step || taken <= 1.0 / max_step) break;
    }
}

}  // namespace ra2port
