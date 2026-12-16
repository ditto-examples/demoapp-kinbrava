#pragma once
#include <algorithm>
#include <iterator>
#include <string>
#include <string_view>

namespace rr_text {
// The mobile event filter ignores Unicode whitespace at both ends of the label.
inline std::string trim(const std::string &s) {
    static constexpr std::string_view spaces[] = {
        " ", "\t", "\r", "\n", "\f", "\v", u8"\u001c", u8"\u001d", u8"\u001e", u8"\u001f",
        u8"\u00a0", u8"\u1680", u8"\u2000", u8"\u2001", u8"\u2002", u8"\u2003", u8"\u2004", u8"\u2005",
        u8"\u2006", u8"\u2007", u8"\u2008", u8"\u2009", u8"\u200a", u8"\u2028", u8"\u2029",
        u8"\u202f", u8"\u205f", u8"\u3000"
    };
    std::string_view v(s);
    for (;;) {
        auto it = std::find_if(std::begin(spaces), std::end(spaces), [&](auto w){ return v.substr(0,w.size()) == w; });
        if (it == std::end(spaces)) break;
        v.remove_prefix(it->size());
    }
    for (;;) {
        auto it = std::find_if(std::begin(spaces), std::end(spaces), [&](auto w){
            return v.size() >= w.size() && v.substr(v.size()-w.size()) == w;
        });
        if (it == std::end(spaces)) break;
        v.remove_suffix(it->size());
    }
    return std::string(v);
}
}
