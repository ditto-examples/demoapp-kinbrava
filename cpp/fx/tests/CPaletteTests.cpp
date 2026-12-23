// The C header's palette and alphas come from the C++ palette (one source).
#include "TestMain.h"
#include "rrfx.h"
#include "rrfx/Palette.h"

using namespace rrfx;

TEST(cPaletteMatchesCpp) {
    CHECK(rrfx_palette(RRFX_PALETTE_GOLD) == palette::gold);
    CHECK(rrfx_palette(RRFX_PALETTE_HURT) == palette::hurt);
    CHECK(rrfx_palette(RRFX_PALETTE_HEAL) == palette::heal);
    CHECK(rrfx_palette(RRFX_PALETTE_BLOCK) == palette::block);
    CHECK(rrfx_palette(RRFX_PALETTE_WARN) == palette::warn);
    CHECK(rrfx_palette(RRFX_PALETTE_DROP_WARN) == palette::dropWarn);
    CHECK(rrfx_palette(RRFX_PALETTE_HP_RED) == palette::hpRed);
    CHECK(rrfx_palette(RRFX_PALETTE_TRACK_DARK) == palette::trackDark);
    CHECK(rrfx_palette(RRFX_PALETTE_GLEAM) == palette::gleam);
    CHECK(rrfx_palette(RRFX_PALETTE_WHITE) == palette::white);
    CHECK(rrfx_palette(RRFX_PALETTE_DRAW) == palette::draw);
    CHECK(rrfx_palette(RRFX_PALETTE_ELEMENT_NONE) == palette::elementNone);
    CHECK(rrfx_palette(999) == 0);
    CHECK(rrfx_palette(RRFX_PALETTE_HP_RED) == 0xD94040);
    CHECK(rrfx_palette(RRFX_PALETTE_TRACK_DARK) == 0x181222);
    CHECK(rrfx_palette(RRFX_PALETTE_GLEAM) == 0xFFF4C2);

    CHECK(rrfx_element_color(RRFX_ELEMENT_FIRE) == elementColor(Element::Fire));
    CHECK(rrfx_element_color(RRFX_ELEMENT_ICE) == elementColor(Element::Ice));
    CHECK(rrfx_element_color(RRFX_ELEMENT_POISON) == elementColor(Element::Poison));
    CHECK(rrfx_element_color(RRFX_ELEMENT_PHYSICAL) == elementColor(Element::Physical));
    CHECK(rrfx_element_color(RRFX_ELEMENT_HOLY) == elementColor(Element::Holy));
    CHECK(rrfx_element_color(RRFX_ELEMENT_NONE) == palette::elementNone);
    CHECK(rrfx_element_from("nature") == RRFX_ELEMENT_NATURE);
    CHECK(rrfx_element_from("shadow") == RRFX_ELEMENT_SHADOW);
    CHECK(rrfx_element_color(RRFX_ELEMENT_NATURE) == 0x52E6B6);
    CHECK(rrfx_element_color(RRFX_ELEMENT_SHADOW) == 0xC89DFF);
    CHECK(rrfx_element_color(42) == palette::elementNone);

    CHECK(RRFX_HP_TRACK_ALPHA == palette::hpTrackAlpha && RRFX_HP_TRACK_ALPHA == 220);
    CHECK(RRFX_POWER_TRACK_ALPHA == palette::powerTrackAlpha && RRFX_POWER_TRACK_ALPHA == 235);
    CHECK(RRFX_GLEAM_ALPHA == palette::gleamAlpha && RRFX_GLEAM_ALPHA == 190);
}
