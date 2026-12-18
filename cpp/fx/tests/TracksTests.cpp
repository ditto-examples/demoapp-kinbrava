#include "TestMain.h"
#include "rrfx/Fx.h"
#include "rrfx/Motion.h"
#include "rrfx/Pulse.h"
#include "rrfx/Tracks.h"

#include <cmath>

using namespace rrfx;

namespace {
const Anchor kMe{0, 100, 100, 30, Layer::Party, true};
const Anchor kOpp{1, 100, 400, 50, Layer::Stage, false};

Engine make(Level level = Level::Full) {
    Engine e;
    e.setUnits(1, 1);
    e.setLevel(level);
    e.setAnchors({kMe, kOpp});
    return e;
}

void run(Engine& e, float seconds) {
    const int steps = static_cast<int>(seconds / 0.01f + 0.5f);
    for (int i = 0; i < steps; ++i) e.step(0.01f);
}

// Steps a track alone with a clock, as the engine does.
void run(HpTrack& t, double& clock, float seconds) {
    const int steps = static_cast<int>(seconds / 0.01f + 0.5f);
    for (int i = 0; i < steps; ++i) {
        clock += 0.01f;
        t.step(0.01f, clock);
    }
}

void run(PowerTrack& t, float seconds) {
    const int steps = static_cast<int>(seconds / 0.01f + 0.5f);
    for (int i = 0; i < steps; ++i) t.step(0.01f);
}
} // namespace

// ---------- HP ----------

TEST(opponentHpTweensOverPointTwo) {
    HpTrack t;
    double clock = 0;
    t.set(100, 100, false, Level::Full);       // the first State snaps
    CHECK_NEAR(t.shown(), 100, 1e-4);
    t.set(50, 100, false, Level::Full);
    CHECK_NEAR(t.shown(), 100, 1e-4);
    run(t, clock, 0.1f);
    CHECK_NEAR(t.shown(), 100 - 50 * easeOut(0.5f), 0.05);
    CHECK_NEAR(t.trail(), t.shown(), 1e-4);    // no trail on the opponent's bar
    run(t, clock, 0.1f);
    CHECK_NEAR(t.shown(), 50, 1e-3);
    CHECK(!t.animating());
    // The same value again doesn't restart the tween.
    t.set(50, 100, false, Level::Full);
    CHECK(!t.animating());
    CHECK_NEAR(t.max(), 100, 1e-4);
}

TEST(myHpEasesAndTrailHoldsThenFollows) {
    HpTrack t;
    double clock = 0;
    t.set(100, 100, true, Level::Full);
    t.set(60, 100, true, Level::Full);
    run(t, clock, 0.01f);
    CHECK_NEAR(t.shown(), 100 - 40 * (1 - std::exp(-18 * 0.01f)), 1e-3);
    CHECK_NEAR(t.trail(), 100, 1e-4);          // the trail holds 0.14 s
    run(t, clock, 0.12f);
    CHECK_NEAR(t.trail(), 100, 1e-4);
    run(t, clock, 0.03f);
    CHECK(t.trail() < 100);
    CHECK(t.trail() > t.shown());
    run(t, clock, 2.0f);
    CHECK_NEAR(t.shown(), 60, 1e-4);           // snapped within 0.25
    CHECK_NEAR(t.trail(), 60, 1e-4);
    CHECK(!t.animating());
    // A rise: no hold, the trail never sits below the shown value.
    t.set(80, 100, true, Level::Full);
    run(t, clock, 0.01f);
    CHECK(t.shown() > 60);
    CHECK(t.trail() >= t.shown() - 1e-4f);
}

TEST(reducedHpSnaps) {
    for (bool mine : {true, false}) {
        HpTrack t;
        double clock = 0;
        t.set(100, 100, mine, Level::Reduced);
        t.set(40, 100, mine, Level::Reduced);
        CHECK_NEAR(t.shown(), 40, 1e-4);
        CHECK_NEAR(t.trail(), 40, 1e-4);
        CHECK(!t.animating());
        // Switching to Reduced mid-slide snaps.
        HpTrack u;
        u.set(100, 100, mine, Level::Full);
        u.set(30, 100, mine, Level::Full);
        run(u, clock, 0.02f);
        u.setLevel(Level::Reduced);
        CHECK_NEAR(u.shown(), 30, 1e-4);
        CHECK_NEAR(u.trail(), 30, 1e-4);
        CHECK(!u.animating());
    }
    // The engine snaps its tracks too.
    auto e = make();
    e.setHp(0, 100, 100);
    e.setHp(0, 20, 100);
    run(e, 0.02f);
    e.setLevel(Level::Reduced);
    CHECK_NEAR(e.hp(0).shown(), 20, 1e-4);
    CHECK_NEAR(e.hp(0).trail(), 20, 1e-4);
}

TEST(hpHoldsUntilImpactThenSlides) {
    auto e = make();
    e.setHp(1, 100, 100);
    e.step(0.01f);
    Input in;
    in.seq = 1;
    in.source = Source::TourneyHit;
    in.caster = 0;
    in.target = 1;
    in.amount = 12;
    in.element = Element::Fire;
    e.push(in);
    e.setHp(1, 50, 100);                         // the State arrives before the bolt lands
    run(e, 0.25f);
    CHECK_NEAR(e.hp(1).shown(), 100, 1e-4);
    CHECK(e.active());
    run(e, 0.27f + 0.2f - 0.25f);
    CHECK_NEAR(e.hp(1).shown(), 50, 0.5);
    // At reduced level there is no bolt and no hold.
    auto r = make(Level::Reduced);
    r.setHp(1, 100, 100);
    in.seq = 2;
    r.push(in);
    r.setHp(1, 50, 100);
    r.step(0.01f);
    CHECK_NEAR(r.hp(1).shown(), 50, 1e-4);
}

// ---------- Power ----------

TEST(powerEasesAndFlashesOnAWholeRise) {
    PowerTrack p;
    p.set(2000, 0, 10, Level::Full);            // the first State snaps
    CHECK_NEAR(p.shown(), 2, 1e-4);
    CHECK_NEAR(p.pipFlash(), 0, 1e-6);
    p.set(3000, 0, 10, Level::Full);
    CHECK_NEAR(p.pipFlash(), 1, 1e-6);
    CHECK(p.flashPip() == 2);
    p.step(0.01f);
    CHECK_NEAR(p.shown(), 2 + (1 - std::exp(-14 * 0.01f)), 1e-4);
    run(p, 0.13f);
    CHECK_NEAR(p.pipFlash(), 0.14f / 0.28f, 1e-3);
    run(p, 0.2f);
    CHECK_NEAR(p.pipFlash(), 0, 1e-6);
    run(p, 1.0f);
    CHECK_NEAR(p.shown(), 3, 1e-6);              // snapped within 0.005
    CHECK(!p.animating());
    // A rise inside the same whole number doesn't flash.
    p.set(3500, 0, 10, Level::Full);
    CHECK_NEAR(p.pipFlash(), 0, 1e-6);
    // The refill between States, capped at the next whole point (reduced shows it as it is).
    PowerTrack r;
    r.set(3000, 1.0, 10, Level::Reduced);
    run(r, 0.5f);
    CHECK_NEAR(r.shown(), 3.5, 1e-3);
    CHECK(r.animating());
    run(r, 1.0f);
    CHECK_NEAR(r.shown(), 4, 1e-6);
    CHECK_NEAR(r.pipFlash(), 0, 1e-6);           // reduced: no flash
    // ...never past the max.
    PowerTrack m;
    m.set(9500, 2.0, 10, Level::Reduced);
    run(m, 2.0f);
    CHECK_NEAR(m.shown(), 10, 1e-6);
}

TEST(manaGiftFlashesThePip) {
    auto e = make();
    e.setPower(0, 3000, 0, 10);
    e.step(0.01f);
    CHECK_NEAR(e.power(0).pipFlash(), 0, 1e-6);
    Input in;
    in.seq = 1;
    in.source = Source::TourneyAssist;
    in.caster = 1;
    in.target = 0;
    in.power = 2;
    in.label = "Mana Gift";
    e.push(in);
    e.step(0);
    CHECK_NEAR(e.power(0).pipFlash(), 1, 1e-6);
    CHECK(e.power(0).flashPip() == 2);
    CHECK(e.active());
    // Reduced: no flash.
    auto r = make(Level::Reduced);
    r.setPower(0, 3000, 0, 10);
    in.seq = 2;
    r.push(in);
    r.step(0);
    CHECK_NEAR(r.power(0).pipFlash(), 0, 1e-6);
}

// ---------- Pulses ----------

TEST(pulseReducedKeepsOnlyDropAndTargetRings) {
    const PulseKind kinds[] = {PulseKind::WeaknessHalo, PulseKind::OpponentShield, PulseKind::MyShield,
                               PulseKind::Incoming,     PulseKind::DropRing,       PulseKind::TargetRing,
                               PulseKind::DragAura};
    for (PulseKind k : kinds) {
        const RingStyle full = pulse(k, 1.3, Level::Full, 0x123456, false, true);
        CHECK(full.visible);
        const RingStyle reduced = pulse(k, 1.3, Level::Reduced, 0x123456, false, true);
        CHECK(reduced.visible == (k == PulseKind::DropRing || k == PulseKind::TargetRing));
    }
    // The target ring's pulse is fixed at 0.5 when reduced.
    const RingStyle t = pulse(PulseKind::TargetRing, 1.3, Level::Reduced, 0, false, true);
    CHECK_NEAR(t.alpha, 115 + 95 * 0.5f, 1e-3);
    CHECK_NEAR(t.pad, 2 + 2 * 0.5f, 1e-4);
    CHECK_NEAR(t.thickness, 2.2f, 1e-4);
    CHECK_NEAR(t.radius, 14, 1e-4);
    CHECK(t.rgb == 0xFFD75E);
    const RingStyle th = pulse(PulseKind::TargetRing, 1.3, Level::Full, 0, true, true);
    CHECK(th.rgb == 0xFFFFFF);
    CHECK_NEAR(th.alpha, 235, 1e-4);
    CHECK_NEAR(th.pad, 4, 1e-4);
    CHECK_NEAR(th.thickness, 3, 1e-4);
    const float p7 = 0.5f + 0.5f * std::sin(1.3f * 7.0f);
    CHECK_NEAR(pulse(PulseKind::TargetRing, 1.3, Level::Full, 0, false, true).alpha, 115 + 95 * p7, 1e-3);

    // Today's numbers for the others.
    const RingStyle w = pulse(PulseKind::WeaknessHalo, 0, Level::Full, 0x73C7FF, false, true);
    CHECK(w.rgb == 0x73C7FF);
    CHECK_NEAR(w.alpha, 90 + 110 * 0.5f, 1e-3);
    CHECK_NEAR(w.pad, 6 + 3.5f * 0.5f, 1e-4);
    CHECK_NEAR(w.thickness, 2.5f, 1e-4);
    const float p1 = 0.5f + 0.5f * std::sin(1.0f);
    const RingStyle os = pulse(PulseKind::OpponentShield, 0, Level::Full, 0, false, true);
    CHECK(os.rgb == 0x73C7FF);
    CHECK_NEAR(os.alpha, 120 + 95 * p1, 1e-3);
    CHECK_NEAR(os.pad, 4, 1e-4);
    CHECK_NEAR(os.thickness, 2.4f, 1e-4);
    const RingStyle ms = pulse(PulseKind::MyShield, 0, Level::Full, 0, false, true);
    CHECK(ms.rgb == 0xFFD75E);
    CHECK_NEAR(ms.alpha, 120 + 95 * 0.5f, 1e-3);
    const RingStyle inc = pulse(PulseKind::Incoming, 0, Level::Full, 0xFF613D, false, true);
    CHECK(inc.rgb == 0xFF613D);
    CHECK_NEAR(inc.alpha, 85 + 110 * 0.5f, 1e-3);
    CHECK_NEAR(inc.pad, 3, 1e-4);
    CHECK_NEAR(inc.thickness, 2, 1e-4);
    // Drop rings: allowed gold 140; hovered 255; hovered and not allowed in the warning colour; else hidden.
    const RingStyle d = pulse(PulseKind::DropRing, 0, Level::Reduced, 0, false, true);
    CHECK(d.rgb == 0xFFD75E);
    CHECK_NEAR(d.alpha, 140, 1e-4);
    CHECK_NEAR(d.radius, 10, 1e-4);
    CHECK_NEAR(d.thickness, 3, 1e-4);
    CHECK_NEAR(d.pad, 0, 1e-4);
    CHECK_NEAR(pulse(PulseKind::DropRing, 0, Level::Full, 0, true, true).alpha, 255, 1e-4);
    const RingStyle dw = pulse(PulseKind::DropRing, 0, Level::Full, 0, true, false);
    CHECK(dw.visible && dw.rgb == 0xFF7A45);
    CHECK(!pulse(PulseKind::DropRing, 0, Level::Full, 0, false, false).visible);
    const RingStyle a = pulse(PulseKind::DragAura, 0, Level::Full, 0, false, true);
    CHECK(a.rgb == 0xFFD75E);
    CHECK_NEAR(a.alpha, 95, 1e-4);
    CHECK_NEAR(a.pad, 5, 1e-4);
    CHECK_NEAR(a.radius, 8, 1e-4);
    CHECK_NEAR(a.thickness, 2.5f, 1e-4);
    const RingStyle ah = pulse(PulseKind::DragAura, 0, Level::Full, 0, true, true);
    CHECK(ah.rgb == 0xFFFFFF);
    CHECK_NEAR(ah.alpha, 140, 1e-4);
}

// ---------- Cards ----------

TEST(liftAndSpringBackMatchToday) {
    Tween lift;
    CHECK_NEAR(cardLiftProgress(lift, true, Level::Full), 0, 1e-6);
    lift.advance(liftSeconds * 0.5f);
    CHECK_NEAR(cardLiftProgress(lift, true, Level::Full), easeOut(0.5f), 1e-5);   // no restart
    lift.advance(liftSeconds);
    CHECK_NEAR(cardLiftProgress(lift, true, Level::Full), 1, 1e-6);
    Tween snap;
    CHECK_NEAR(cardLiftProgress(snap, true, Level::Reduced), 1, 1e-6);
    CHECK_NEAR(cardLiftProgress(snap, false, Level::Reduced), 0, 1e-6);

    const CardLift up = liftFor(1);
    CHECK_NEAR(up.scale, 1.06f, 1e-6);
    CHECK_NEAR(up.raise, 14, 1e-6);
    const CardLift half = liftFor(0.5f);
    CHECK_NEAR(half.scale, 1.03f, 1e-6);
    CHECK_NEAR(half.raise, 7, 1e-6);

    CHECK_NEAR(springBackFactor(0), 1, 1e-6);
    CHECK_NEAR(springBackFactor(0.1f), 1 - spring(0.1f, 0.2f, 0), 1e-6);
    CHECK_NEAR(springBackFactor(0.3f), 0, 1e-6);
    CHECK_NEAR(springBackFactor(1.0f), 0, 1e-6);
}

// ---------- Fix round 1 ----------

TEST(holdBeforeFirstStateSurvives) {
    auto e = make();
    Input in;
    in.seq = 1;
    in.source = Source::TourneyHit;
    in.caster = 0;
    in.target = 1;
    in.amount = 12;
    in.element = Element::Ice;
    e.push(in);
    e.step(0.01f);                               // the bolt flies; slot 1 has no State yet
    e.setHp(1, 100, 100);                        // the first State snaps...
    e.setHp(1, 50, 100);                         // ...and the next one is held until the impact
    run(e, 0.2f);
    CHECK_NEAR(e.hp(1).shown(), 100, 1e-4);
    run(e, 0.3f);
    CHECK_NEAR(e.hp(1).shown(), 50, 0.5);
}

TEST(trackReferencesStayValid) {
    auto e = make();
    e.setHp(0, 80, 100);
    e.setPower(0, 3000, 0, 10);
    const HpTrack& hp0 = e.hp(0);
    const PowerTrack& p0 = e.power(0);
    for (int slot = 1; slot < 40; ++slot) {
        e.setHp(slot, 10, 100);
        e.setPower(slot, 1000, 0, 10);
    }
    CHECK(&hp0 == &e.hp(0));
    CHECK(&p0 == &e.power(0));
    CHECK_NEAR(hp0.shown(), 80, 1e-4);
    CHECK_NEAR(p0.shown(), 3, 1e-4);
}

// ---------- Card flight: a cast card not dragged there flies to its target ----------

namespace {
// The straight line's y at the flight's progress (the arc is measured against it).
float lineY(float sy, float ey, float progress) { return sy + (ey - sy) * progress; }
} // namespace

TEST(cardFlightStartsAtTheCardAndEndsAtTheTarget) {
    const CardFlight a = cardFlightAt(10, 20, 110, 420, 0, Level::Full);
    CHECK_NEAR(a.x, 10, 1e-4);
    CHECK_NEAR(a.y, 20, 1e-4);
    CHECK_NEAR(a.scale, 1, 1e-4);
    CHECK_NEAR(a.alpha, 1, 1e-4);
    CHECK_NEAR(a.progress, 0, 1e-4);
    CHECK(!a.done);
    const CardFlight b = cardFlightAt(10, 20, 110, 420, static_cast<float>(kCardFlightMs), Level::Full);
    CHECK_NEAR(b.x, 110, 1e-3);
    CHECK_NEAR(b.y, 420, 1e-3);
    CHECK_NEAR(b.scale, cardFlightEndScale, 1e-4);
    CHECK_NEAR(b.alpha, 0, 1e-4);
    CHECK_NEAR(b.progress, 1, 1e-4);
    CHECK(b.done);
    // Before the start reads as the start; after the end stays done.
    const CardFlight early = cardFlightAt(10, 20, 110, 420, -50, Level::Full);
    CHECK_NEAR(early.x, 10, 1e-4);
    CHECK(!early.done);
    CHECK(cardFlightAt(10, 20, 110, 420, 1000, Level::Full).done);
}

TEST(cardFlightNumbers) {
    CHECK(kCardFlightMs == 240);
    CHECK_NEAR(cardFlightEndScale, 0.35f, 1e-6);
    CHECK_NEAR(cardFlightFadeFrom, 0.6f, 1e-6);
    CHECK(kMaxCardFlights == 2);
}

TEST(cardFlightProgressRisesAndEasesOut) {
    float last = -1, lastScale = 2;
    for (int ms = 0; ms <= kCardFlightMs; ms += 8) {
        const CardFlight f = cardFlightAt(0, 0, 0, 400, static_cast<float>(ms), Level::Full);
        CHECK(f.progress > last);
        CHECK(f.scale < lastScale);
        CHECK(f.done == (ms >= kCardFlightMs));
        last = f.progress;
        lastScale = f.scale;
    }
    // Ease-out cubic: past a third of the way after a quarter of the time.
    CHECK_NEAR(cardFlightAt(0, 0, 0, 400, kCardFlightMs * 0.25f, Level::Full).progress, easeOutCubic(0.25f), 1e-4);
    CHECK(cardFlightAt(0, 0, 0, 400, kCardFlightMs * 0.25f, Level::Full).progress > 0.5f);
}

TEST(cardFlightArcsAboveTheStraightLine) {
    // Up the screen (y-up), down to my own hero, and sideways: always above the line between the ends mid-flight.
    const float half = kCardFlightMs * 0.5f;
    const CardFlight up = cardFlightAt(100, 100, 100, 500, half, Level::Full);
    CHECK(up.y > lineY(100, 500, up.progress) + 1);
    CHECK_NEAR(up.x, 100, 1e-4);
    const CardFlight down = cardFlightAt(100, 300, 140, 120, half, Level::Full);
    CHECK(down.y > lineY(300, 120, down.progress) + 1);
    const CardFlight side = cardFlightAt(0, 0, 300, 0, half, Level::Full);
    CHECK(side.y > 1);
    // A slight arc: its height is a part of the distance, none at the ends.
    CHECK(side.y <= cardFlightArc * 300 + 1e-3);
    CHECK_NEAR(cardFlightAt(0, 0, 300, 0, 0, Level::Full).y, 0, 1e-4);
    CHECK_NEAR(cardFlightAt(0, 0, 300, 0, static_cast<float>(kCardFlightMs), Level::Full).y, 0, 1e-3);
}

TEST(cardFlightFadesOverItsLastPart) {
    const float fadeStart = kCardFlightMs * cardFlightFadeFrom;
    CHECK_NEAR(cardFlightAt(0, 0, 0, 400, fadeStart - 1, Level::Full).alpha, 1, 1e-4);
    CHECK_NEAR(cardFlightAt(0, 0, 0, 400, fadeStart, Level::Full).alpha, 1, 1e-4);
    const float mid = cardFlightAt(0, 0, 0, 400, (fadeStart + kCardFlightMs) / 2, Level::Full).alpha;
    CHECK_NEAR(mid, 0.5f, 1e-3);
    CHECK_NEAR(cardFlightAt(0, 0, 0, 400, kCardFlightMs - 0.001f, Level::Full).alpha, 0, 1e-3);
}

TEST(cardFlightNeverPlaysReduced) {
    for (float ms : {0.0f, 100.0f, 240.0f}) {
        const CardFlight f = cardFlightAt(10, 20, 110, 420, ms, Level::Reduced);
        CHECK(f.done);
        CHECK_NEAR(f.alpha, 0, 1e-6);
    }
}

TEST(cardFliesOnlyForMyCastsNotDraggedThere) {
    const float none = -1;  // no drag mark for the card; no earlier input of the same card and caster
    // My casts: an Arena cast, a self card, a tournament hit and a partner card fly unless a drag let them go there.
    for (Source s : {Source::ArenaCast, Source::SelfCast, Source::TourneyHit, Source::TourneyAssist}) {
        CHECK(cardFlies(s, 2, 2, false, none, none, Level::Full));
        CHECK(!cardFlies(s, 2, 2, false, 0, none, Level::Full));   // released from a drag: already there
        CHECK(!cardFlies(s, 2, 2, false, none, none, Level::Reduced));
        CHECK(!cardFlies(s, 3, 2, false, none, none, Level::Full));  // someone else's: their cards aren't shown
    }
    // Not a cast of a card: a hit report, NO POWER, a knockout, a poison tick.
    CHECK(!cardFlies(Source::ArenaHit, 0, 0, false, none, none, Level::Full));
    CHECK(!cardFlies(Source::NoPower, 0, 0, false, none, none, Level::Full));
    CHECK(!cardFlies(Source::KnockOut, 0, 0, false, none, none, Level::Full));
    CHECK(!cardFlies(Source::TourneyHit, 0, 0, true, none, none, Level::Full));
    // Watching (no slot of mine).
    CHECK(!cardFlies(Source::TourneyHit, 0, -1, false, none, none, Level::Full));
}

TEST(aDragMarkOutlivesTheBoltOriginUntilItsLimit) {
    // A tournament hit comes back from the host, the desktop Arena's own hit with the opponent's answer: well past the
    // bolt origin's kCastOriginKeepMs. A card let go from a drag still doesn't fly then.
    CHECK(kCastDragMarkKeepMs == 3000);
    CHECK(kCastDragMarkKeepMs > kCastOriginKeepMs);
    CHECK(!cardFlies(Source::TourneyHit, 0, 0, false, 800, -1, Level::Full));
    CHECK(!cardFlies(Source::ArenaCast, 0, 0, false, 800, -1, Level::Full));
    CHECK(!cardFlies(Source::ArenaCast, 0, 0, false, kCastDragMarkKeepMs - 1, -1, Level::Full));
    // A mark older than the limit is stale (a refused cast's): the card flies.
    CHECK(cardFlies(Source::ArenaCast, 0, 0, false, kCastDragMarkKeepMs, -1, Level::Full));
    CHECK(cardFlies(Source::ArenaCast, 0, 0, false, 5000, -1, Level::Full));
}

TEST(theSameCardAndCasterFlyOnceWithinTheRepeatWindow) {
    // An "all" card reports a hit per opponent; the two may straddle a frame or a batch.
    CHECK(kCardFlightRepeatMs == 100);
    CHECK(!cardFlies(Source::TourneyHit, 0, 0, false, -1, 0, Level::Full));
    CHECK(!cardFlies(Source::TourneyHit, 0, 0, false, -1, 40, Level::Full));
    CHECK(!cardFlies(Source::ArenaCast, 0, 0, false, -1, kCardFlightRepeatMs - 1, Level::Full));
    CHECK(cardFlies(Source::ArenaCast, 0, 0, false, -1, kCardFlightRepeatMs, Level::Full));
    CHECK(cardFlies(Source::ArenaCast, 0, 0, false, -1, 900, Level::Full));
}
