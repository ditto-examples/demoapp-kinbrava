#include "../Text.hpp"
#include "Catalog.hpp"
#include <algorithm>
namespace rrgame {
namespace {
struct Range {
  unsigned first, last;
  bool letter;
};
constexpr Range allowed[] = {
#include "LetterDigitRanges.inc"
};
const Range *nameRange(unsigned value) {
  auto r =
      std::lower_bound(std::begin(allowed), std::end(allowed), value,
                       [](Range range, unsigned c) { return range.last < c; });
  return r != std::end(allowed) && r->first <= value ? r : nullptr;
}
} // namespace
Json names(const string &op, const Json &q) {
  const auto raw = word(q, "raw");
  if (op == "nameProblem" && rr_text::trim(raw).empty())
    return "Give your hero a name";
  string name, letters;
  size_t count = 0;
  for (size_t i = 0; i < raw.size();) {
    size_t begin = i;
    unsigned c = static_cast<unsigned char>(raw[i++]);
    if (c >= 128) {
      int extra = c < 224 ? 1 : c < 240 ? 2 : 3;
      c &= 0x7f >> (extra + 1);
      while (extra-- && i < raw.size())
        c = (c << 6) | (static_cast<unsigned char>(raw[i++]) & 63);
    }
    const auto *range = nameRange(c);
    if (c < 128 && std::isalpha(static_cast<unsigned char>(c)))
      letters += static_cast<char>(std::tolower(c));
    else if (c == 0x212a)
      letters += 'k';
    else if (c == 0x130)
      letters += 'i';
    else if (c > 127 && range && range->letter)
      letters += raw.substr(begin, i - begin);
    if (!range && c != ' ' && c != 39 && c != '-')
      continue;
    if (c == ' ' && (name.empty() || name.back() == ' '))
      continue;
    if (count < 12) {
      name += raw.substr(begin, i - begin);
      ++count;
    }
  }
  if (op == "cleanName")
    return name;
  for (const auto *blocked :
       {"fuck", "shit", "cunt", "bitch", "nigg", "fag", "rape", "nazi", "whore",
        "slut", "dick", "cock", "pussy"})
    if (letters.find(blocked) != string::npos)
      return "Pick a different name";
  return nullptr;
}
} // namespace rrgame
