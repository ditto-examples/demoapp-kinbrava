#pragma once
// The HP bars, the power gauge and the hand's card motion, ported from ArenaShellScene.cpp (the HP gauges at
// :1489 and :1711-1721, the power gauge at :1773-1797, update :2432-2480, placeCard :1937, returnDraggedCard :2117)
// with today's numbers. Values are the game's units (HP, power points); sizes are points.
#include "rrfx/Motion.h"

namespace rrfx {

// One hero's HP bar. The opponent's (not mine) is a Tween over healthSeconds; mine eases with 1-exp(-18dt), snapping
// within 0.25, under a gold damage trail that holds 0.14 s on a drop and then eases with 1-exp(-7dt). The first set
// (before the first State) and every set at reduced level snap.
class HpTrack {
public:
    void set(float hp, float max, bool mine, Level level);
    // Freezes shown() and the trail until the engine's clock passes `clock` (a tournament bolt still in flight).
    void holdUntil(double clock);
    void step(float dt, double clock);
    // Switching to Reduced snaps to the newest value and drops the hold; switching back keeps the value.
    void setLevel(Level level);

    float shown() const;
    float trail() const;          // the opponent's bar has no trail: shown()
    float max() const { return max_; }
    bool mine() const { return mine_; }
    bool animating() const;       // still moving or held

private:
    bool hasState_ = false, mine_ = false, reduced_ = false;
    float max_ = 1;
    Tween opponent_;
    float target_ = 0, display_ = 0, trail_ = 0, trailHold_ = 0;
    double holdUntil_ = 0, clock_ = 0;
};

// One hero's power gauge (in points; set takes milli-points as the wire's powerMilli). Between States it refills at
// refillPerSecond from the last value, never past the next whole point nor the max. Full level eases with
// 1-exp(-14dt), snapping at 0.005; a rise of the whole number flashes the newest pip for 0.28 s. Reduced shows the
// value as it is and never flashes.
class PowerTrack {
public:
    void set(double powerMilli, double refillPerSecond, int max, Level level);
    void step(float dt);
    void flash();                 // a PowerGift: flash the newest pip (full level only)
    void setLevel(Level level);

    float shown() const { return static_cast<float>(display_); }
    float pipFlash() const;       // 0..1, the gleam's alpha is palette::gleamAlpha × this
    int flashPip() const;         // the pip that gleams: the newest whole one
    int max() const { return max_; }
    bool animating() const;

private:
    bool hasState_ = false, reduced_ = false;
    int max_ = 0, prevWhole_ = 0;
    double target_ = 0, display_ = 0;
    double refillRate_ = 0, refillBase_ = 0, refillCap_ = 0, refillElapsed_ = 0;
    float flash_ = 0;
};

// A hand card's lift: aims `lift` at 1 (raised: selected or dragged) or 0 over liftSeconds (at once when reduced)
// and returns its value, the progress. The caller advances the Tween at full level only, as Cocos does.
float cardLiftProgress(Tween& lift, bool raised, Level level);

struct CardLift {
    float scale = 1;              // 1 + 0.06 p
    float raise = 0;              // 14 p points; the caller adds height × (scale − 1) / 2 so the bottom stays put
};
CardLift liftFor(float progress);

// A dropped card's way home: its offset × this. 0 once the spring settled (age >= 0.3 s). Full level only.
float springBackFactor(float age);

} // namespace rrfx
