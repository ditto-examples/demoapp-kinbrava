// Ring and outline pulses, from ArenaShellScene.cpp renderFxFrame (:2548-2700) with today's numbers.
#include "rrfx/Pulse.h"

#include "rrfx/Palette.h"

#include <cmath>

namespace rrfx {
namespace {
float wave(double clock, float rate, float phase = 0) {
    return 0.5f + 0.5f * std::sin(static_cast<float>(clock) * rate + phase);
}
} // namespace

RingStyle pulse(PulseKind kind, double clock, Level level, uint32_t baseRgb, bool hovered, bool allowed) {
    const bool reduced = level == Level::Reduced;
    RingStyle s;
    switch (kind) {
    case PulseKind::WeaknessHalo: { // :2548
        const float p = wave(clock, 5.2f);
        s.rgb = baseRgb;
        s.alpha = 90 + 110 * p;
        s.pad = 6 + 3.5f * p;
        s.thickness = 2.5f;
        s.visible = !reduced;
        break;
    }
    case PulseKind::OpponentShield: { // :2556
        const float p = wave(clock, 4.4f, 1.0f);
        s.rgb = palette::block;
        s.alpha = 120 + 95 * p;
        s.pad = 4;
        s.thickness = 2.4f;
        s.visible = !reduced;
        break;
    }
    case PulseKind::MyShield: { // :2661
        const float p = wave(clock, 4.4f);
        s.rgb = palette::gold;
        s.alpha = 120 + 95 * p;
        s.pad = 4;
        s.thickness = 2.4f;
        s.visible = !reduced;
        break;
    }
    case PulseKind::Incoming: { // :2564
        const float p = wave(clock, 11.0f);
        s.rgb = baseRgb;
        s.alpha = 85 + 110 * p;
        s.pad = 2 + 2 * p;
        s.thickness = 2;
        s.visible = !reduced;
        break;
    }
    case PulseKind::DropRing: // :2580, every level
        s.rgb = hovered && !allowed ? palette::dropWarn : palette::gold;
        s.alpha = hovered ? 255 : 140;
        s.radius = 10;
        s.thickness = 3;
        s.visible = allowed || hovered;
        break;
    case PulseKind::TargetRing: { // :2592, every level; the pulse is fixed when reduced
        const float p = reduced ? 0.5f : wave(clock, 7.0f);
        s.rgb = hovered ? palette::white : palette::gold;
        s.alpha = hovered ? 235 : 115 + 95 * p;
        s.pad = hovered ? 4 : 2 + 2 * p;
        s.radius = 14;
        s.thickness = hovered ? 3 : 2.2f;
        s.visible = true;
        break;
    }
    case PulseKind::DragAura: // :2670
        s.rgb = hovered ? palette::white : palette::gold;
        s.alpha = hovered ? 140 : 95;
        s.pad = 5;
        s.radius = 8;
        s.thickness = 2.5f;
        s.visible = !reduced;
        break;
    }
    return s;
}

} // namespace rrfx
