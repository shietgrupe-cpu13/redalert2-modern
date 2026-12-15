// SPDX-License-Identifier: GPL-3.0-or-later
// INI section inheritance (an Ares/Phobos feature, opt-in there): a section may say
// $Inherits=<parent> and then reads the parent's keys it does not set itself, the
// chain continuing through the parent's own $Inherits. This is the pure view over
// any IniSource; a cycle is cut. Host-tested by tests/yr_ini_inherit_test.cpp.
#pragma once

#include <string>
#include <vector>

#include "yr_ext.hpp"

namespace yr_ext {

class IniView : public IniSource {
public:
    explicit IniView(IniSource const &base) : base_(base) {}
    // The first non-empty value along the section's inheritance chain.
    std::string read(std::string const &section, std::string const &key) const override
    {
        for (std::string const &at : chain(section)) {
            std::string value = base_.read(at, key);
            if (!value.empty()) return value;
        }
        return std::string();
    }
    // The chain's keys, the section's own first, each once, in file order.
    std::vector<std::string> entries(std::string const &section) const override
    {
        std::vector<std::string> all;
        for (std::string const &at : chain(section))
            for (std::string const &key : base_.entries(at)) {
                if (key == "$Inherits") continue;
                bool seen = false;
                for (std::string const &had : all) if (had == key) seen = true;
                if (!seen) all.push_back(key);
            }
        return all;
    }
    // The chain from the section outwards, a repeated section cut (a cycle ends there).
    std::vector<std::string> chain(std::string const &section) const
    {
        std::vector<std::string> list;
        std::string at = section;
        while (!at.empty()) {
            bool seen = false;
            for (std::string const &had : list) if (had == at) seen = true;
            if (seen) break;
            list.push_back(at);
            at = base_.read(at, "$Inherits");
        }
        return list;
    }

private:
    IniSource const &base_;
};

}  // namespace yr_ext
