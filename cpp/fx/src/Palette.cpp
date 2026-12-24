#include "rrfx/Palette.h"

namespace rrfx {
Element elementFrom(std::string_view name) {
    if (name == "fire") return Element::Fire;
    if (name == "ice") return Element::Ice;
    if (name == "poison") return Element::Poison;
    if (name == "nature") return Element::Nature;
    if (name == "shadow") return Element::Shadow;
    if (name == "physical") return Element::Physical;
    if (name == "holy") return Element::Holy;
    return Element::None;
}

uint32_t elementColor(Element element) {
    switch (element) {
    case Element::Fire: return 0xFF613D;
    case Element::Ice: return 0x73C7FF;
    case Element::Nature: return 0x52E6B6;
    case Element::Shadow: return 0xC89DFF;
    case Element::Poison: return 0x73E066;
    case Element::Physical: return 0xCCC7BD;
    case Element::Holy: return 0xFFD75E;
    case Element::None: break;
    }
    return palette::elementNone;
}
} // namespace rrfx
