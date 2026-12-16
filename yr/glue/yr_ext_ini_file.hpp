// SPDX-License-Identifier: GPL-3.0-or-later
// A plain INI file as the extension layer's IniSource: the overlay file the
// RA2_NATIVE_EXT_INI environment variable names is read into one of these, and
// the engine adapter asks it before the rules INI. Sections and keys are
// case-insensitive as in the engine's INIClass; names keep their spelling.
// Pure C (stdio only, no game headers), host-tested by tests/yr_ext_registry_test.cpp.
#pragma once

#include <cctype>
#include <cstdio>
#include <map>
#include <string>
#include <vector>

#include "yr_ext.hpp"

namespace yr_ext {

class IniFile : public IniSource {
public:
    // Reads the file; false (and an empty file) when it cannot be opened.
    bool load(std::string const &path)
    {
        sections_.clear();
        FILE *file = std::fopen(path.c_str(), "rb");
        if (!file) return false;
        char line[1024];
        Section *current = nullptr;
        while (std::fgets(line, sizeof line, file)) {
            std::string text = trim(line);
            if (text.empty() || text[0] == ';' || text[0] == '#') continue;
            if (text.front() == '[' && text.back() == ']') {
                current = &sections_[lower(trim(text.substr(1, text.size() - 2)))];
                continue;
            }
            size_t equals = text.find('=');
            if (equals == std::string::npos || !current) continue;
            std::string value = trim(text.substr(equals + 1));
            size_t comment = value.find(';');   // as INIClass::Strip_Comments
            if (comment != std::string::npos) value = trim(value.substr(0, comment));
            current->put(trim(text.substr(0, equals)), value);
        }
        std::fclose(file);
        return true;
    }
    std::string read(std::string const &section, std::string const &key) const override
    {
        auto at = sections_.find(lower(section));
        if (at == sections_.end()) return std::string();
        auto value = at->second.values.find(lower(key));
        return value == at->second.values.end() ? std::string() : value->second;
    }
    std::vector<std::string> entries(std::string const &section) const override
    {
        auto at = sections_.find(lower(section));
        return at == sections_.end() ? std::vector<std::string>{} : at->second.order;
    }
    bool empty() const { return sections_.empty(); }
    void clear() { sections_.clear(); }

private:
    struct Section {
        std::vector<std::string> order;               // the keys as spelt, file order
        std::map<std::string, std::string> values;    // lowercased key -> value
        void put(std::string const &key, std::string const &value)
        {
            std::string id = lower(key);
            if (values.find(id) == values.end()) order.push_back(key);
            values[id] = value;
        }
    };
    static std::string lower(std::string text)
    {
        for (char &c : text) c = (char)std::tolower((unsigned char)c);
        return text;
    }
    static std::string trim(std::string text)
    {
        size_t first = text.find_first_not_of(" \t\r\n");
        if (first == std::string::npos) return std::string();
        size_t last = text.find_last_not_of(" \t\r\n");
        return text.substr(first, last - first + 1);
    }
    // A std::map: a Section pointer stays valid while the file loads.
    std::map<std::string, Section> sections_;
};

}  // namespace yr_ext
