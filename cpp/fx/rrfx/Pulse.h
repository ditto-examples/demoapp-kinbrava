#pragma once
// The pulsing rings and outlines around heroes and cards, from ArenaShellScene.cpp renderFxFrame (:2548-2700) with
// today's numbers. The renderer draws the shape; this says how it looks at a moment of the engine's clock.
#include <cstdint>

#include "rrfx/Motion.h"

namespace rrfx {

enum class PulseKind {
    WeaknessHalo,    // ring round the opponent's portrait, in the weakness colour (baseRgb)
    OpponentShield,  // ring round the opponent's portrait
    MyShield,        // ring round my portrait
    Incoming,        // pill outline round the INCOMING! badge, in the element colour (baseRgb)
    DropRing,        // 2v2: rounded outline on a hero card a dragged card may land on (every level)
    TargetRing,      // 1v1: rounded outline on the opponent card while aiming (every level while dragging; the
                     // caller shows it for an armed card at full level only, as today)
    DragAura,        // rounded outline round the dragged card
};

// Sizes in points (× density on Cocos). alpha is 0..255.
// pad: how far the shape stands out from what it surrounds: the portrait's radius for the circular rings
// (WeaknessHalo, OpponentShield, MyShield: ring radius = portrait radius + pad), the rect's edges for the outlines.
// radius: the outline's corner radius (0 for the circular rings); for Incoming the corner radius is the badge's
// height / 2 + pad, which the caller knows, so radius is 0 there.
struct RingStyle {
    float alpha = 0, pad = 0, thickness = 0, radius = 0;
    uint32_t rgb = 0;
    bool visible = false;
};

// hovered: the finger (or pointer) is over the target (DropRing, TargetRing, DragAura). allowed: the dragged card may
// land there (DropRing; a ring neither allowed nor hovered is hidden). At reduced level only DropRing and TargetRing
// are visible, and TargetRing's pulse is fixed at 0.5.
RingStyle pulse(PulseKind kind, double clock, Level level, uint32_t baseRgb, bool hovered, bool allowed);

} // namespace rrfx
