// HP and power tracks and the card motion, ported from ArenaShellScene.cpp with today's numbers.
#include "rrfx/Tracks.h"

#include "rrfx/Fx.h"

#include <algorithm>
#include <cmath>

namespace rrfx {
namespace {
constexpr float kTrailHold = 0.14f, kHpSnap = 0.25f;
constexpr double kPowerSnap = 0.005;
constexpr float kPipFlash = 0.28f;
} // namespace

// ---------- HP (ASC:1489, 1711-1721, 2450-2470) ----------

void HpTrack::set(float hp, float max, bool mine, Level level) {
    reduced_ = level == Level::Reduced;
    max_ = std::max(1.0f, max);
    const bool snap = !hasState_ || reduced_;
    if (mine != mine_) {
        // A track that changes kind (the anchors changed) carries on from what it shows.
        const float current = shown();
        mine_ = mine;
        opponent_.target(current, 0);
        target_ = trail_ = display_ = current;
        trailHold_ = 0;
    }
    hasState_ = true;
    // A hold set before the first State is kept: the next State slides only once the bolt lands.
    if (reduced_) holdUntil_ = 0;
    if (!mine_) {
        opponent_.target(hp, snap ? 0 : healthSeconds);
        return;
    }
    if (snap) {
        display_ = trail_ = hp;
        trailHold_ = 0;
    } else if (hp < target_) {
        trailHold_ = kTrailHold;
        if (trail_ < display_) trail_ = display_;
    } else if (hp > target_) {
        trail_ = std::max(trail_, display_);
    }
    target_ = hp;
}

void HpTrack::holdUntil(double clock) {
    if (reduced_) return;
    holdUntil_ = std::max(holdUntil_, clock);
}

void HpTrack::step(float dt, double clock) {
    clock_ = clock;
    if (reduced_ || dt <= 0) return;
    if (clock <= holdUntil_) return;
    // The step that passes the hold moves only for the time since the impact.
    const float d = std::min(dt, static_cast<float>(clock - holdUntil_));
    if (!mine_) {
        opponent_.advance(d);
        return;
    }
    const float hpEase = 1.0f - std::exp(-18.0f * d);
    const float trailEase = 1.0f - std::exp(-7.0f * d);
    if (std::fabs(display_ - target_) > kHpSnap) display_ += (target_ - display_) * hpEase;
    else display_ = target_;
    if (trailHold_ > 0) trailHold_ = std::max(0.0f, trailHold_ - d);
    else if (trail_ > display_ + kHpSnap) trail_ += (display_ - trail_) * trailEase;
    else trail_ = display_;
}

void HpTrack::setLevel(Level level) {
    reduced_ = level == Level::Reduced;
    if (!reduced_) return;
    holdUntil_ = 0;
    opponent_.target(opponent_.end, 0);
    display_ = trail_ = target_;
    trailHold_ = 0;
}

float HpTrack::shown() const { return mine_ ? display_ : opponent_.value(); }

float HpTrack::trail() const { return mine_ ? trail_ : opponent_.value(); }

bool HpTrack::animating() const {
    if (!reduced_ && holdUntil_ > clock_) return true;
    if (!mine_) return opponent_.running();
    return std::fabs(display_ - target_) > kHpSnap || std::fabs(trail_ - display_) > kHpSnap || trailHold_ > 0;
}

// ---------- Power (ASC:1773-1797, 2432-2480) ----------

void PowerTrack::set(double powerMilli, double refillPerSecond, int max, Level level) {
    reduced_ = level == Level::Reduced;
    max_ = std::max(0, max);
    const double value = powerMilli / 1000.0;
    const int whole = static_cast<int>(std::floor(value));
    if (!hasState_ || reduced_) {
        display_ = value;
    } else if (whole > prevWhole_) {
        flash_ = kPipFlash;
    }
    prevWhole_ = whole;
    hasState_ = true;
    target_ = value;
    refillRate_ = std::max(0.0, refillPerSecond);
    refillBase_ = value;
    refillCap_ = std::min<double>(max_, std::floor(value) + 1.0);
    refillElapsed_ = 0;
}

void PowerTrack::step(float dt) {
    if (dt <= 0) return;
    // Fold-in 1: the local refill, at every level (a gauge filling isn't an effect).
    if (refillRate_ > 0) {
        refillElapsed_ += dt;
        target_ = std::min(refillCap_, refillBase_ + refillRate_ * refillElapsed_);
        if (reduced_) display_ = target_;
    }
    if (reduced_) return;
    const double ease = 1.0 - std::exp(-14.0 * dt);
    if (std::fabs(display_ - target_) > kPowerSnap) display_ += (target_ - display_) * ease;
    else display_ = target_;
    if (flash_ > 0) flash_ = std::max(0.0f, flash_ - dt);
}

void PowerTrack::flash() {
    if (!reduced_) flash_ = kPipFlash;
}

void PowerTrack::setLevel(Level level) {
    reduced_ = level == Level::Reduced;
    if (!reduced_) return;
    display_ = target_;
    flash_ = 0;
}

float PowerTrack::pipFlash() const { return clamp01(flash_ / kPipFlash); }

int PowerTrack::flashPip() const { return std::max(0, std::min(max_ - 1, prevWhole_ - 1)); }

bool PowerTrack::animating() const {
    const bool refilling = refillRate_ > 0 && target_ < refillCap_;
    return refilling || (!reduced_ && (std::fabs(display_ - target_) > kPowerSnap || flash_ > 0));
}

// ---------- Cards (ASC:1937, 2117, 2443) ----------

float cardLiftProgress(Tween& lift, bool raised, Level level) {
    lift.target(raised ? 1.0f : 0.0f, level == Level::Reduced ? 0.0f : liftSeconds);
    return lift.value();
}

CardLift liftFor(float progress) {
    CardLift out;
    out.scale = 1 + liftScale * progress;
    out.raise = liftPoints * progress;
    return out;
}

float springBackFactor(float age) {
    if (age >= returnSettled) return 0;
    return 1 - spring(age, returnPeriod, 0);
}

// ---------- Card flight ----------

CardFlight cardFlightAt(float sx, float sy, float ex, float ey, float ageMs, Level level) {
    CardFlight out;
    if (level == Level::Reduced) {
        out.x = ex;
        out.y = ey;
        out.scale = cardFlightEndScale;
        out.alpha = 0;
        out.progress = 1;
        out.done = true;
        return out;
    }
    const float t = clamp01(ageMs / static_cast<float>(kCardFlightMs));
    const float p = easeOutCubic(t);
    const float dx = ex - sx, dy = ey - sy;
    // The arc: a bump of cardFlightArc × the distance at mid-way (4p(1 − p)), up the screen; none at either end.
    const float arc = cardFlightArc * std::sqrt(dx * dx + dy * dy) * 4.0f * p * (1.0f - p);
    out.x = sx + dx * p;
    out.y = sy + dy * p + arc;
    out.scale = 1.0f + (cardFlightEndScale - 1.0f) * p;
    out.alpha = t <= cardFlightFadeFrom ? 1.0f : clamp01((1.0f - t) / (1.0f - cardFlightFadeFrom));
    out.progress = p;
    out.done = ageMs >= static_cast<float>(kCardFlightMs);
    if (out.done) {
        out.x = ex;
        out.y = ey;
        out.alpha = 0;
    }
    return out;
}

bool cardFlies(Source source, int caster, int mySlot, bool poison, float dragMarkAgeMs, float sinceSameCastMs, Level level) {
    const bool fromDrag = dragMarkAgeMs >= 0 && dragMarkAgeMs < static_cast<float>(kCastDragMarkKeepMs);
    const bool again = sinceSameCastMs >= 0 && sinceSameCastMs < static_cast<float>(kCardFlightRepeatMs);
    if (level == Level::Reduced || fromDrag || again || mySlot < 0 || caster != mySlot) return false;
    switch (source) {
    case Source::ArenaCast:
    case Source::SelfCast:
    case Source::TourneyAssist:
        return true;
    case Source::TourneyHit:
        return !poison;
    default:
        return false;
    }
}

} // namespace rrfx
