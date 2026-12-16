// SPDX-License-Identifier: GPL-3.0-or-later
// The extension side table: per-object data keyed by the game object's pointer,
// for the Ares/Phobos-style extensions (docs/MOD-PORT-ROADMAP.md). New members on
// the engine's saved classes would break the original-layout check and the save
// format, so extension state lives here instead.
// Pure C++ (no game headers), host-tested by tests/yr_ext_map_test.cpp.
#pragma once

#include <cstddef>
#include <cstdint>
#include <utility>
#include <vector>

namespace yr_ext {

// An open-addressing pointer-keyed table: find, insert, erase with tombstones (so
// probe chains stay valid), and iterate. No allocation per lookup after growth.
template <typename Key, typename Value>
class ExtMap {
public:
    Value *find(Key key)
    {
        if (slots_.empty()) return nullptr;
        for (size_t at = probe(key);; at = (at + 1) % slots_.size()) {
            Slot &slot = slots_[at];
            if (slot.state == State::empty) return nullptr;
            if (slot.state == State::used && slot.key == key) return &slot.value;
        }
    }
    // The value of the key, made first if absent.
    Value &find_or_make(Key key)
    {
        if (slots_.empty() || (used_ + 1) * 4 >= slots_.size() * 3) grow();
        for (size_t at = probe(key);; at = (at + 1) % slots_.size()) {
            Slot &slot = slots_[at];
            if (slot.state != State::used) {
                slot.state = State::used;
                slot.key = key;
                slot.value = Value();
                ++used_;
                return slot.value;
            }
            if (slot.key == key) return slot.value;
        }
    }
    // Erases the key; the slot becomes a tombstone that keeps the chain probeable.
    bool erase(Key key)
    {
        if (slots_.empty()) return false;
        for (size_t at = probe(key);; at = (at + 1) % slots_.size()) {
            Slot &slot = slots_[at];
            if (slot.state == State::empty) return false;
            if (slot.state == State::used && slot.key == key) {
                slot.state = State::gone;
                slot.key = Key();
                slot.value = Value();
                --used_;
                ++gone_;
                return true;
            }
        }
    }
    void clear()
    {
        slots_.clear();
        used_ = gone_ = 0;
    }
    size_t size() const { return used_; }
    bool empty() const { return used_ == 0; }
    // Every live entry (the save writers use it).
    template <typename F>
    void each(F f) const
    {
        for (Slot const &slot : slots_)
            if (slot.state == State::used) f(slot.key, slot.value);
    }

private:
    enum class State : uint8_t { empty, used, gone };
    struct Slot {
        State state = State::empty;
        Key key = Key();
        Value value = Value();
    };
    size_t probe(Key key) const { return hash(key) & (slots_.size() - 1); }
    static uint64_t hash(Key key)
    {
        uint64_t h = (uint64_t)(uintptr_t)key;
        h ^= h >> 33;
        h *= 0xff51afd7ed558ccdULL;
        h ^= h >> 33;
        return h;
    }
    void grow()
    {
        std::vector<Slot> old;
        old.swap(slots_);
        size_t capacity = old.empty() ? 64 : old.size() * 2;
        slots_.resize(capacity);
        used_ = gone_ = 0;
        for (Slot &slot : old)
            if (slot.state == State::used) {
                for (size_t at = probe(slot.key);; at = (at + 1) % slots_.size()) {
                    Slot &target = slots_[at];
                    if (target.state != State::used) {
                        target.state = State::used;
                        target.key = slot.key;
                        target.value = std::move(slot.value);
                        ++used_;
                        break;
                    }
                }
            }
    }
    std::vector<Slot> slots_;
    size_t used_ = 0, gone_ = 0;
};

}  // namespace yr_ext
