#include "rrfx/Words.h"

#include <cstdlib>

namespace rrfx {
namespace words {
const char* blocked() { return "BLOCKED!"; }
const char* shield() { return "SHIELD"; }
const char* noPower() { return "NO POWER"; }
const char* knockOut() { return "K.O.!"; }
const char* reflect() { return "REFLECT"; }
const char* weaknessSuffix() { return " x3!"; }
} // namespace words

std::string groupedInt(int value) {
    const bool neg = value < 0;
    const std::string digits = std::to_string(std::abs(value));
    std::string out;
    out.reserve(digits.size() + digits.size() / 3 + 1);
    if (neg) out.push_back('-');
    for (size_t i = 0; i < digits.size(); ++i) {
        if (i > 0 && (digits.size() - i) % 3 == 0) out.push_back(',');
        out.push_back(digits[i]);
    }
    return out;
}

std::string reflectAmount(int n) {
    return std::string(words::reflect()) + " -" + groupedInt(n);
}

std::string upper(std::string_view text) {
    std::string out(text);
    for (char& c : out)
        if (c >= 'a' && c <= 'z') c = static_cast<char>(c - 'a' + 'A');
    return out;
}
} // namespace rrfx
