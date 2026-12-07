#pragma once
#include <string>
#include <string_view>

namespace rrfx {
// The effect words live only here.
namespace words {
const char* blocked();
const char* shield();
const char* noPower();
const char* knockOut();
const char* reflect();
const char* weaknessSuffix();
} // namespace words

// "REFLECT -N", N with thousands separators.
std::string reflectAmount(int n);
// 1234567 -> "1,234,567"; negative keeps its sign.
std::string groupedInt(int value);
// ASCII upper case.
std::string upper(std::string_view text);
} // namespace rrfx
