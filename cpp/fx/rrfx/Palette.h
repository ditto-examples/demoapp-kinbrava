#pragma once
#include <cstdint>
#include <string_view>

namespace rrfx {
enum class Element { None, Physical, Fire, Ice, Holy, Poison, Nature, Shadow };

// The names are lowercase, as in the JSON; anything else is None.
Element elementFrom(std::string_view name);
// 0xRRGGBB.
uint32_t elementColor(Element element);

// Colours the effects use (0xRRGGBB), moved unchanged from ArenaShellScene.cpp.
namespace palette {
constexpr uint32_t gold = 0xFFD75E;
constexpr uint32_t hurt = 0xFF613D;
constexpr uint32_t heal = 0x73D98C;
constexpr uint32_t block = 0x73C7FF;
constexpr uint32_t warn = 0xFF9E45;
constexpr uint32_t dropWarn = 0xFF7A45;
constexpr uint32_t hpRed = 0xD94040;
constexpr uint32_t trackDark = 0x181222; // (24,18,34); drawn at hpTrackAlpha or powerTrackAlpha
constexpr uint32_t gleam = 0xFFF4C2;
constexpr uint32_t white = 0xFFFFFF;
constexpr uint32_t draw = 0xE0A13B;      // result shimmer when it is neither a win nor a loss
constexpr uint32_t elementNone = 0xCCB8FF;
// Alphas (0..255) the bars and gauge are drawn with (ASC:2616, 2644, 2654).
constexpr int hpTrackAlpha = 220;    // trackDark behind my HP bar
constexpr int powerTrackAlpha = 235; // trackDark behind each power pip
constexpr int gleamAlpha = 190;      // the pip flash's gleam at its brightest (× PowerTrack::pipFlash())
// The pops' hard shadow (ASC:2547 enableShadow(BLACK, (0, -3)) in pixels): black, this far below the text in points
// (× density on Cocos; 3 px at the lab's density 2.625).
constexpr uint32_t popShadow = 0x000000;
constexpr float popShadowDy = -1.15f;
} // namespace palette
} // namespace rrfx
