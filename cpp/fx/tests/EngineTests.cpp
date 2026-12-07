#include "TestMain.h"
#include "rrfx/Fx.h"

#include <string>
#include <vector>

using namespace rrfx;

namespace {
constexpr float kDensity = 2.0f, kTextScale = 1.25f;
// Slot 0 is me (radius 30 -> R = max(40, 30) = 40), slot 1 the opponent (radius 50 -> R = 50).
const Anchor kMe{0, 100, 100, 30, Layer::Party, true};
const Anchor kOpp{1, 100, 400, 50, Layer::Stage, false};

Engine make(Level level = Level::Full) {
    Engine e;
    e.setUnits(kDensity, kTextScale);
    e.setLevel(level);
    e.setAnchors({kMe, kOpp});
    e.setHandRect(160, 60);
    return e;
}

void run(Engine& e, float seconds) {
    const int steps = static_cast<int>(seconds / 0.01f + 0.5f);
    for (int i = 0; i < steps; ++i) e.step(0.01f);
}

Input hit(int64_t seq, int caster, int target, int amount, bool weak = false) {
    Input i;
    i.seq = seq;
    i.source = Source::ArenaHit;
    i.caster = caster;
    i.target = target;
    i.amount = amount;
    i.weakness = weak;
    i.element = Element::Ice;
    i.label = "Frost";
    return i;
}

Input cast(int64_t seq, int caster, int target) {
    Input i;
    i.seq = seq;
    i.source = Source::ArenaCast;
    i.caster = caster;
    i.target = target;
    i.element = Element::Fire;
    return i;
}

std::vector<Drawable> of(Engine& e, Shape shape) {
    std::vector<Drawable> out;
    for (const auto& d : e.frame().drawables)
        if (d.shape == shape) out.push_back(d);
    return out;
}

const Drawable* text(Engine& e, const std::string& t) {
    for (const auto& d : e.frame().drawables)
        if (d.shape == Shape::Text && d.text == t) return &d;
    return nullptr;
}

int texts(Engine& e) { return static_cast<int>(of(e, Shape::Text).size()); }
} // namespace

// ---------- Hit ----------

TEST(hitFullSpawnsBurstShakeAndPop) {
    auto e = make();
    e.push(hit(1, 0, 1, 12));
    e.step(0);
    CHECK(e.burstCount() == 1);
    CHECK_NEAR(e.shakeAmplitude(), 3.5f * kDensity, 1e-4);
    const auto discs = of(e, Shape::Disc);
    CHECK(discs.size() == 1);
    CHECK_NEAR(discs[0].radius, 50 * 0.75f, 1e-3);     // the flash at R(0.75 + 0.35e), e = 0
    CHECK_NEAR(discs[0].alpha, 140, 1e-3);
    CHECK(discs[0].rgb == 0x73C7FF && discs[0].layer == Layer::Stage);
    const auto rings = of(e, Shape::Ring);
    CHECK(rings.size() == 1 && rings[0].segments == 40);
    CHECK_NEAR(rings[0].radius, 50 * 0.7f, 1e-3);
    CHECK_NEAR(rings[0].thickness, 3.2f * kDensity, 1e-3);
    const Drawable* pop = text(e, "-12");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->textSize, 17 * kDensity * kTextScale, 1e-3);
        CHECK(pop->rgb == 0xFF613D);
        CHECK_NEAR(pop->scale, 0.72f, 1e-3);
        CHECK_NEAR(pop->y, 400 + 50 * 0.45f, 1e-3);
        CHECK(pop->layer == Layer::Stage);
    }
    run(e, 0.24f);
    CHECK(e.burstCount() == 1);
    run(e, 0.02f);
    CHECK(e.burstCount() == 0);
    // The pop rises 34 pt over 0.42 s.
    run(e, 0.2f);
    pop = text(e, "-12");
    CHECK(pop != nullptr);
    if (pop) CHECK_NEAR(pop->y, 400 + 50 * 0.45f + 34 * kDensity, 1e-2);

    auto w = make();
    w.push(hit(1, 0, 1, 12, true));
    w.step(0);
    CHECK_NEAR(w.shakeAmplitude(), 7.5f * kDensity, 1e-4);
    pop = text(w, "-12 x3!");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->textSize, 20 * kDensity * kTextScale, 1e-3);
        CHECK(pop->rgb == 0xFFD75E);
    }
    run(w, 0.33f);
    CHECK(w.burstCount() == 1);
    run(w, 0.02f);
    CHECK(w.burstCount() == 0);
}

TEST(hitReducedSpawnsOnlyAPlainPop) {
    auto e = make(Level::Reduced);
    e.push(hit(1, 0, 1, 12, true));
    e.step(0);
    CHECK(e.burstCount() == 0 && e.boltCount() == 0);
    CHECK(e.shakeAmplitude() == 0);
    CHECK(of(e, Shape::Disc).empty() && of(e, Shape::Ring).empty());
    const Drawable* pop = text(e, "-12 x3!");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->scale, 1, 1e-6);
        CHECK_NEAR(pop->y, 400 + 50 * 0.7f, 1e-3);
        CHECK_NEAR(pop->x, 100, 1e-3);
        CHECK_NEAR(pop->textSize, 20 * kDensity * kTextScale, 1e-3);
    }
    run(e, 0.3f);
    pop = text(e, "-12 x3!");
    CHECK(pop != nullptr);
    if (pop) CHECK_NEAR(pop->y, 400 + 50 * 0.7f, 1e-3); // no rise
}

TEST(siphonHealsTheCasterOnAFullHit) {
    auto e = make();
    auto i = hit(1, 0, 1, 5);
    i.siphon = true;
    e.push(i);
    e.step(0);
    CHECK(e.burstCount() == 2);
    bool healRing = false;
    for (const auto& d : of(e, Shape::Ring))
        if (d.rgb == 0x73D98C && d.segments == 32 && d.layer == Layer::Party) healRing = true;
    CHECK(healRing);
}

// ---------- Block ----------

TEST(blockFullAndReduced) {
    auto e = make();
    auto i = hit(1, 1, 0, 0);
    i.blocked = true;
    e.push(i);
    e.step(0);
    CHECK(e.burstCount() == 1);
    CHECK_NEAR(e.shakeAmplitude(), 2.0f * kDensity, 1e-4);
    const auto rings = of(e, Shape::Ring);
    CHECK(rings.size() == 1 && rings[0].segments == 6 && rings[0].rgb == 0x73C7FF);
    CHECK_NEAR(rings[0].thickness, 3.5f * kDensity, 1e-4);
    const Drawable* pop = text(e, "BLOCKED!");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->textSize, 16 * kDensity * kTextScale, 1e-3);
        CHECK(pop->rgb == 0x73C7FF && pop->layer == Layer::Party);
        CHECK_NEAR(pop->y, 100 + 40 * 0.55f, 1e-3);
    }
    run(e, 0.25f);
    CHECK(e.burstCount() == 1);
    run(e, 0.02f);
    CHECK(e.burstCount() == 0);

    auto r = make(Level::Reduced);
    r.push(i);
    r.step(0);
    CHECK(r.burstCount() == 0 && r.shakeAmplitude() == 0);
    pop = text(r, "BLOCKED!");
    CHECK(pop != nullptr && pop->scale == 1);
}

// ---------- Heal, Shield ----------

TEST(healFullAndReduced) {
    auto e = make();
    std::vector<Event> ev(1);
    ev[0].seq = 1;
    ev[0].kind = Kind::Heal;
    ev[0].actor = ev[0].target = 0;
    ev[0].amount = 1200;
    e.pushEvents(ev);
    e.step(0);
    CHECK(e.burstCount() == 1 && e.shakeAmplitude() == 0);
    CHECK(of(e, Shape::Disc).size() == 3); // three sparks
    const Drawable* pop = text(e, "+1,200");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->textSize, 17 * kDensity * kTextScale, 1e-3);
        CHECK(pop->rgb == 0x73D98C);
    }
    run(e, 0.29f);
    CHECK(e.burstCount() == 1);
    run(e, 0.02f);
    CHECK(e.burstCount() == 0);

    auto r = make(Level::Reduced);
    r.pushEvents(ev);
    r.step(0);
    CHECK(r.burstCount() == 0);
    CHECK(text(r, "+1,200") != nullptr);
}

TEST(shieldFullAndReduced) {
    auto e = make();
    Input i;
    i.seq = 1;
    i.source = Source::SelfCast;
    i.caster = 1;
    i.selfEffect = SelfEffect::Shield;
    i.label = "Iron Skin";
    e.push(i);
    e.step(0);
    CHECK(e.burstCount() == 1);
    const auto rings = of(e, Shape::Ring);
    CHECK(rings.size() == 1 && rings[0].segments == 6 && rings[0].rgb == 0xFFD75E);
    const Drawable* pop = text(e, "IRON SKIN");
    CHECK(pop != nullptr);
    if (pop) CHECK_NEAR(pop->textSize, 15 * kDensity * kTextScale, 1e-3);
    run(e, 0.27f);
    CHECK(e.burstCount() == 1);
    run(e, 0.02f);
    CHECK(e.burstCount() == 0);

    auto r = make(Level::Reduced);
    r.push(i);
    r.step(0);
    CHECK(r.burstCount() == 0);
    CHECK(text(r, "IRON SKIN") != nullptr);

    // A shield event with no label says SHIELD.
    auto s = make();
    std::vector<Event> ev(1);
    ev[0].seq = 1;
    ev[0].kind = Kind::Shield;
    ev[0].actor = ev[0].target = 1;
    s.pushEvents(ev);
    s.step(0);
    CHECK(text(s, "SHIELD") != nullptr);
}

// ---------- K.O. ----------

TEST(knockOutFullAndReduced) {
    auto e = make();
    auto i = hit(1, 0, 1, 0);
    i.knockedOut = true;
    e.push(i);
    e.step(0);
    CHECK(e.burstCount() == 2); // the hit's and the K.O.'s
    CHECK_NEAR(e.shakeAmplitude(), 9.0f * kDensity, 1e-4);
    bool koRing = false;
    for (const auto& d : of(e, Shape::Ring))
        if (d.rgb == 0xFFD75E && std::fabs(d.radius - 50 * 1.15f * 0.7f) < 1e-3 && std::fabs(d.thickness - 4.5f * kDensity) < 1e-4)
            koRing = true;
    CHECK(koRing);
    const Drawable* pop = text(e, "K.O.!");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->textSize, 22 * kDensity * kTextScale, 1e-3);
        CHECK_NEAR(pop->y, 400 + 50 * 0.25f, 1e-3);
    }
    CHECK(text(e, "-0") == nullptr); // amount 0 makes no number pop
    run(e, 0.41f);
    CHECK(e.burstCount() == 1);
    run(e, 0.02f);
    CHECK(e.burstCount() == 0);

    auto r = make(Level::Reduced);
    r.push(i);
    r.step(0);
    CHECK(r.burstCount() == 0 && r.shakeAmplitude() == 0);
    CHECK(text(r, "K.O.!") != nullptr);
}

// ---------- NO POWER ----------

TEST(noPowerFullAndReduced) {
    auto e = make();
    Input i;
    i.seq = 1;
    i.source = Source::NoPower;
    i.caster = 0;
    e.push(i);
    e.step(0);
    const Drawable* pop = text(e, "NO POWER");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK(pop->layer == Layer::Overlay && pop->rgb == 0xFF9E45);
        CHECK_NEAR(pop->x, 160 - 10 * kDensity, 1e-3); // the first pop's scatter
        CHECK_NEAR(pop->y, 60 - 12 * kDensity, 1e-3);
        CHECK_NEAR(pop->textSize, 15 * kDensity * kTextScale, 1e-3);
    }
    e.step(0.01f);
    CHECK(e.frame().cardFailOffsetX != 0);
    run(e, 0.2f);
    CHECK(e.frame().cardFailOffsetX == 0);

    auto r = make(Level::Reduced);
    r.push(i);
    r.step(0.01f);
    CHECK(r.frame().cardFailOffsetX == 0);
    CHECK(text(r, "NO POWER") != nullptr);
}

// Task 7 (b): with the hand gone (watching, a layout with no hand), NO POWER shows over my portrait again.
TEST(clearHandRectPutsNoPowerAtMyAnchor) {
    auto e = make();
    e.clearHandRect();
    Input i;
    i.seq = 1;
    i.source = Source::NoPower;
    i.caster = 0;
    e.push(i);
    e.step(0);
    const Drawable* pop = text(e, "NO POWER");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->x, 100 - 10 * kDensity, 1e-3); // the first pop's scatter
        CHECK_NEAR(pop->y, 100 + 40, 1e-3);            // my portrait's top (R = 40)
    }
    // A new hand rect brings it back to the hand.
    e.setHandRect(160, 60);
    i.seq = 2;
    e.push(i);
    e.step(0);
    bool atHand = false;
    for (const auto& d : e.frame().drawables)
        if (d.shape == Shape::Text && d.text == "NO POWER" && std::abs(d.y - (60 - 12 * kDensity)) < 1e-3) atHand = true;
    CHECK(atHand);
}

// ---------- Poison ----------

TEST(poisonFullAndReduced) {
    Input i;
    i.seq = 1;
    i.source = Source::TourneyHit;
    i.caster = 0;
    i.target = 1;
    i.poison = true;
    i.amount = 9;
    auto e = make();
    e.push(i);
    e.step(0);
    CHECK(e.burstCount() == 0 && e.boltCount() == 0 && e.shakeAmplitude() == 0);
    const Drawable* pop = text(e, "-9");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK(pop->rgb == 0x73E066);
        CHECK_NEAR(pop->scale, 0.72f, 1e-3);
    }
    auto r = make(Level::Reduced);
    r.push(i);
    r.step(0);
    pop = text(r, "-9");
    CHECK(pop != nullptr && pop->scale == 1);
}

// ---------- Words ----------

TEST(reflectWordInTournamentReflectNumberInArena) {
    auto a = make();
    auto i = hit(1, 0, 1, 10);
    i.reflected = 5;
    a.push(i);
    a.step(0);
    const Drawable* pop = text(a, "REFLECT -5");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->y, 100 + 40 * 0.5f, 1e-3); // at the caster
        CHECK_NEAR(pop->textSize, 13 * kDensity * kTextScale, 1e-3);
    }

    auto t = make(Level::Reduced);
    Input h;
    h.seq = 1;
    h.source = Source::TourneyHit;
    h.caster = 0;
    h.target = 1;
    h.amount = 10;
    h.reflected = 1;
    t.push(h);
    t.step(0);
    CHECK(text(t, "REFLECT") != nullptr);
    CHECK(text(t, "REFLECT -1") == nullptr);
}

TEST(selfCastLabelPopsAboveTheCaster) {
    auto e = make();
    Input i;
    i.seq = 1;
    i.source = Source::SelfCast;
    i.caster = 0;
    i.label = "Focus";
    e.push(i);
    e.step(0);
    CHECK(e.boltCount() == 0);
    const Drawable* pop = text(e, "Focus!");
    CHECK(pop != nullptr);
    if (pop) {
        CHECK_NEAR(pop->y, 100 + 40 * 0.6f, 1e-3);
        CHECK(pop->rgb == 0xFFD75E);
        CHECK_NEAR(pop->textSize, 14 * kDensity * kTextScale, 1e-3);
    }
}

// ---------- Bolts ----------

TEST(arenaBoltLeavesFromTheCastOriginAndChargesFirst) {
    auto e = make();
    e.setCastOrigin(0, 140, 30);
    e.push(cast(1, 0, 1));
    e.step(0);
    CHECK(e.boltCount() == 1);
    auto discs = of(e, Shape::Disc);
    CHECK(discs.size() == 2); // the charge circle and its core
    CHECK_NEAR(discs[0].x, 140, 1e-3);
    CHECK_NEAR(discs[0].y, 30, 1e-3);
    CHECK_NEAR(discs[0].radius, 6 * kDensity, 1e-3);
    CHECK(discs[0].rgb == 0xFF613D && discs[0].layer == Layer::Stage);
    run(e, 0.1f);
    discs = of(e, Shape::Disc);
    CHECK(discs.size() == 6); // 4 trail dots, the head and its core
    run(e, 0.2f);
    CHECK(e.boltCount() == 0);

    // The origin is used once; the next bolt starts at the caster.
    e.push(cast(2, 0, 1));
    e.step(0);
    discs = of(e, Shape::Disc);
    CHECK(!discs.empty());
    if (!discs.empty()) CHECK_NEAR(discs[0].y, 100, 1e-3);
}

// Task 7 (a): two of my casts in one batch: each bolt leaves from its own card, not the second from my portrait.
TEST(twoCastsInOneBatchEachLeaveFromTheirOwnOrigin) {
    auto e = make();
    e.setCastOrigin(0, 140, 30);
    e.setCastOrigin(0, 200, 35);
    e.push(cast(1, 0, 1));
    e.push(cast(2, 0, 1));
    e.step(0);
    CHECK(e.boltCount() == 2);
    auto discs = of(e, Shape::Disc);
    CHECK(discs.size() == 4); // each bolt's charge circle and its core
    if (discs.size() == 4) {
        CHECK_NEAR(discs[0].x, 140, 1e-3);
        CHECK_NEAR(discs[0].y, 30, 1e-3);
        CHECK_NEAR(discs[2].x, 200, 1e-3);
        CHECK_NEAR(discs[2].y, 35, 1e-3);
    }
}

// Task 7 (a): an origin named by its cast's seq goes to that cast; an older one whose cast never played (the backlog
// rule skipped it) is dropped, so it can't send a later bolt from the wrong card.
TEST(aCastOriginKeyedBySeqGoesToItsCastAndStaleOnesDrop) {
    auto e = make();
    e.setCastOrigin(0, 120, 30, 1);
    e.setCastOrigin(0, 200, 35, 5);
    e.push(cast(5, 0, 1));
    e.step(0);
    auto discs = of(e, Shape::Disc);
    CHECK(!discs.empty());
    if (!discs.empty()) CHECK_NEAR(discs[0].x, 200, 1e-3);
    run(e, 0.4f);
    e.push(cast(6, 0, 1));
    e.step(0);
    discs = of(e, Shape::Disc);
    CHECK(!discs.empty());
    if (!discs.empty()) CHECK_NEAR(discs[0].y, 100, 1e-3); // my portrait: seq 1's origin was dropped
}

// Task 7 (a): a bolt that can't fly (its target has no anchor) still uses up its origin.
TEST(aCastWithNoTargetAnchorUsesUpItsOrigin) {
    auto e = make();
    e.setCastOrigin(0, 140, 30);
    e.push(cast(1, 0, 7));
    e.step(0);
    CHECK(e.boltCount() == 0);
    e.push(cast(2, 0, 1));
    e.step(0);
    auto discs = of(e, Shape::Disc);
    CHECK(!discs.empty());
    if (!discs.empty()) CHECK_NEAR(discs[0].y, 100, 1e-3);
}

TEST(aHitRemovesItsCastersBolts) {
    auto e = make();
    e.push(cast(1, 0, 1));
    e.step(0.01f);
    e.push(cast(2, 1, 0));
    e.step(0.01f);
    CHECK(e.boltCount() == 2);
    e.push(hit(3, 0, 1, 4));
    e.step(0.01f);
    CHECK(e.boltCount() == 1);
}

TEST(missingAnchorsDrawNothingAndNeverCrash) {
    auto e = make();
    e.push(cast(1, 0, 7));
    e.push(hit(2, 5, 6, 4));
    e.step(0.01f);
    CHECK(e.boltCount() == 0 && e.burstCount() == 0 && e.popCount() == 0);
    e.frame();
}

TEST(limitsCapBoltsBurstsPops) {
    auto e = make();
    int64_t seq = 0;
    for (int k = 0; k < 20; ++k) {
        e.push(cast(++seq, 0, 1));
        e.step(0.001f);
        CHECK(e.boltCount() <= 6);
    }
    for (int k = 0; k < 20; ++k) {
        e.push(hit(++seq, 1, 0, 10 + k));
        e.step(0.001f);
        CHECK(e.burstCount() <= 8);
        CHECK(e.popCount() <= 10);
        CHECK(texts(e) <= 12);
    }
    CHECK(e.boltCount() == 6);
    CHECK(e.burstCount() == 8);
    CHECK(e.popCount() == 10);
    CHECK(text(e, "-29") != nullptr); // the newest kept
    CHECK(text(e, "-10") == nullptr); // the oldest dropped
}

TEST(smallerShakeNeverReplacesBigger) {
    auto e = make();
    auto ko = hit(1, 0, 1, 0);
    ko.knockedOut = true;
    e.push(ko);
    e.step(0.01f);
    e.push(hit(2, 0, 1, 3));
    e.step(0.01f);
    CHECK_NEAR(e.shakeAmplitude(), 9.0f * kDensity, 1e-4);
    // ...and a bigger one does.
    auto f = make();
    f.push(hit(1, 0, 1, 3));
    f.step(0.01f);
    f.push(hit(2, 0, 1, 3, true));
    f.step(0.01f);
    CHECK_NEAR(f.shakeAmplitude(), 7.5f * kDensity, 1e-4);
    CHECK(f.frame().shakeSlot == 1);
}

TEST(aBacklogPlaysOnlyTheLastTwo) {
    // Task 7 fix 1 (ruling B): the rule is for a backlog only, the first batch after construction or reset().
    auto e = make();
    for (int k = 1; k <= 6; ++k) e.push(hit(k, 0, 1, k));
    e.step(0.01f);
    CHECK(e.lastSeq() == 6);
    CHECK(e.popCount() == 2);
    CHECK(text(e, "-5") != nullptr && text(e, "-6") != nullptr);
    CHECK(text(e, "-4") == nullptr);
    // Four new inputs all play.
    auto f = make();
    for (int k = 1; k <= 4; ++k) f.push(hit(k, 0, 1, k));
    f.step(0.01f);
    CHECK(f.popCount() == 4);
    // After reset() the next batch is a backlog again.
    e.reset();
    e.setAnchors({kMe, kOpp});
    for (int k = 1; k <= 6; ++k) e.push(hit(k, 0, 1, 10 + k));
    e.step(0.01f);
    CHECK(text(e, "-16") != nullptr);
    CHECK(text(e, "-14") == nullptr);
}

// Task 7 fix 1 (ruling B): a busy moment after the first batch plays every input; the caps bound what draws.
TEST(laterBusyBatchesPlayEverything) {
    auto e = make();
    e.push(hit(1, 0, 1, 1));
    e.step(0.01f);
    run(e, 1.5f); // the first pop is gone
    CHECK(e.popCount() == 0);
    for (int k = 2; k <= 7; ++k) e.push(hit(k, 0, 1, k));
    e.step(0.01f);
    CHECK(e.popCount() == 6);
    for (int k = 2; k <= 7; ++k) CHECK(text(e, "-" + std::to_string(k)) != nullptr);
    // Twelve at once: every one is played, the pop cap (10) bounds what draws.
    for (int k = 8; k <= 19; ++k) e.push(hit(k, 0, 1, k));
    e.step(0.01f);
    CHECK(e.lastSeq() == 19);
    CHECK(e.popCount() == 10);
    CHECK(text(e, "-19") != nullptr && text(e, "-10") != nullptr);
}

// Task 7 fix 1 (ruling A): a renderer that is sent the same input list again and again. The first list after a reset only
// sets the floor (a scene rebuilt mid-match, a phone joining late: nothing stale plays); later lists admit newer seqs once.
TEST(anInputGatePrimesOnTheFirstListThenAdmitsNewerSeqs) {
    InputGate g;
    CHECK(g.prime(12));          // the first list: nothing plays
    CHECK(!g.admit(12) && !g.admit(3));
    CHECK(!g.prime(14));         // primed: the next list plays what is new
    CHECK(g.admit(13) && g.admit(14));
    CHECK(!g.admit(14));
    g.reset();
    CHECK(g.prime(0));           // an empty first list: the floor is 0
    CHECK(!g.prime(1));
    CHECK(g.admit(1));
}

TEST(repeatedSeqIsDropped) {
    auto e = make();
    e.push(hit(5, 0, 1, 1));
    e.step(0.01f);
    e.push(hit(5, 0, 1, 2));
    e.push(hit(4, 0, 1, 3));
    std::vector<Event> ev(1);
    ev[0].seq = 5;
    ev[0].kind = Kind::Heal;
    ev[0].actor = ev[0].target = 0;
    ev[0].amount = 9;
    e.pushEvents(ev);
    e.step(0.01f);
    CHECK(e.popCount() == 1);
    CHECK(e.lastSeq() == 5);
}

TEST(tournamentBoltLandsAfterFlight) {
    Input h;
    h.seq = 1;
    h.source = Source::TourneyHit;
    h.caster = 0;
    h.target = 1;
    h.amount = 12;
    h.element = Element::Holy;
    auto e = make();
    e.push(h);
    e.step(0);
    CHECK(e.boltCount() == 1);
    run(e, 0.26f);
    CHECK(text(e, "-12") == nullptr);
    CHECK(e.burstCount() == 0 && e.shakeAmplitude() == 0);
    CHECK(e.active());
    run(e, 0.02f);
    CHECK(text(e, "-12") != nullptr);
    CHECK(e.burstCount() == 1);

    auto r = make(Level::Reduced);
    r.push(h);
    r.step(0);
    CHECK(r.boltCount() == 0);
    CHECK(text(r, "-12") != nullptr);
}

TEST(guardedHitIsABlockBurstWithTheHitsNumber) {
    Input h;
    h.seq = 1;
    h.source = Source::TourneyHit;
    h.caster = 0;
    h.target = 1; // the guard
    h.aimed = 2;
    h.amount = 12;
    h.weakness = true;
    h.element = Element::Fire;
    auto e = make();
    e.push(h);
    run(e, 0.28f); // the bolt lands
    CHECK(e.burstCount() == 1);
    int hexRings = 0, roundRings = 0;
    for (const auto& d : of(e, Shape::Ring)) {
        if (d.segments == 6) ++hexRings;
        if (d.segments == 40) ++roundRings;
    }
    CHECK(hexRings == 1 && roundRings == 0);
    CHECK_NEAR(e.shakeAmplitude(), 2.0f * kDensity, 1e-4);
    CHECK(text(e, "-12 x3!") != nullptr);
    CHECK(text(e, "BLOCKED!") == nullptr);
    CHECK(text(e, "K.O.!") == nullptr);

    h.weakness = false;
    h.knockedOut = true;
    h.reflected = 1;
    auto k = make();
    k.push(h);
    run(k, 0.28f);
    CHECK(text(k, "-12") != nullptr);
    CHECK(text(k, "K.O.!") != nullptr);
    CHECK(text(k, "REFLECT") != nullptr);
    CHECK(text(k, "BLOCKED!") == nullptr);
    CHECK_NEAR(k.shakeAmplitude(), 9.0f * kDensity, 1e-4); // the K.O.'s shake, as for any K.O.
}

TEST(switchingToReducedClearsMotion) {
    auto e = make();
    e.push(cast(1, 0, 1));
    auto ko = hit(2, 1, 0, 8);
    ko.knockedOut = true;
    e.push(ko);
    Input np;
    np.seq = 3;
    np.source = Source::NoPower;
    np.caster = 0;
    e.push(np);
    Input th;
    th.seq = 4;
    th.source = Source::TourneyHit;
    th.caster = 1;
    th.target = 0;
    th.amount = 6;
    e.push(th);
    e.pushResult(1, 200, 300, 80);
    e.step(0.01f);
    CHECK(e.boltCount() > 0 && e.burstCount() > 0 && e.shakeAmplitude() > 0);
    CHECK(e.frame().cardFailOffsetX != 0);
    const int pops = e.popCount();
    e.setLevel(Level::Reduced);
    CHECK(e.boltCount() == 0 && e.burstCount() == 0 && e.shakeAmplitude() == 0);
    const auto& f = e.frame();
    CHECK(f.shakeX == 0 && f.shakeY == 0 && f.cardFailOffsetX == 0);
    // The tournament hit waiting for its bolt lands at once, as a plain pop.
    CHECK(e.popCount() == pops + 1);
    const Drawable* pop = text(e, "-6");
    CHECK(pop != nullptr && pop->scale == 1);
    run(e, 1.2f);
    CHECK(!e.active());
}

TEST(resultShimmerIsFullOnly) {
    auto e = make();
    e.pushResult(-1, 200, 300, 200);
    CHECK(e.burstCount() == 1);
    auto rings = of(e, Shape::Ring);
    CHECK(rings.size() == 1 && rings[0].rgb == 0xFF613D && rings[0].segments == 48 && rings[0].layer == Layer::Overlay);
    CHECK_NEAR(rings[0].radius, 200 * 0.45f * 0.6f, 1e-3);
    run(e, 0.37f);
    CHECK(e.burstCount() == 1);
    run(e, 0.02f);
    CHECK(e.burstCount() == 0);
    auto small = make();
    small.pushResult(0, 0, 0, 10);
    rings = of(small, Shape::Ring);
    CHECK(rings.size() == 1 && rings[0].rgb == 0xE0A13B);
    CHECK_NEAR(rings[0].radius, 32 * kDensity * 0.6f, 1e-3);
    auto r = make(Level::Reduced);
    r.pushResult(1, 0, 0, 10);
    CHECK(r.burstCount() == 0 && !r.active());
}

TEST(busyTwoVTwoKeepsEveryInputAndCapsDrawables) {
    Engine e;
    e.setUnits(kDensity, kTextScale);
    e.setAnchors({{0, 100, 100, 30, Layer::Party, true},
                  {1, 200, 100, 30, Layer::Party, false},
                  {2, 100, 400, 30, Layer::Stage, false},
                  {3, 200, 400, 30, Layer::Stage, false}});
    // Four heroes hit within 100 ms, a poison tick and an assist: one batch.
    int64_t seq = 100;
    const int casters[4] = {0, 1, 2, 3}, targets[4] = {2, 3, 0, 1};
    for (int k = 0; k < 4; ++k) {
        Input h;
        h.seq = ++seq;
        h.source = Source::TourneyHit;
        h.caster = casters[k];
        h.target = targets[k];
        h.amount = 20 + k;
        e.push(h);
    }
    Input p;
    p.seq = ++seq;
    p.source = Source::TourneyHit;
    p.caster = 2;
    p.target = 0;
    p.poison = true;
    p.amount = 3;
    e.push(p);
    Input a;
    a.seq = ++seq;
    a.source = Source::TourneyAssist;
    a.caster = 0;
    a.target = 1;
    a.label = "Heal";
    a.healed = 40;
    e.push(a);
    CHECK(e.lastSeq() == seq); // every input accepted
    e.step(0.01f);
    // More than 4 new inputs: only the last 2 play.
    CHECK(e.popCount() == 2);
    CHECK(text(e, "-3") != nullptr && text(e, "+40") != nullptr);
    CHECK(e.boltCount() == 0);
    // The next frames' inputs all play, and the caps hold.
    for (int round = 0; round < 6; ++round) {
        for (int k = 0; k < 4; ++k) {
            Input h;
            h.seq = ++seq;
            h.source = Source::TourneyHit;
            h.caster = casters[k];
            h.target = targets[k];
            h.amount = 1;
            h.knockedOut = round == 5;
            e.push(h);
            e.step(0.02f);
            CHECK(e.boltCount() <= 6 && e.burstCount() <= 8 && e.popCount() <= 10 && texts(e) <= 12);
        }
    }
    run(e, 0.3f);
    CHECK(e.burstCount() <= 8 && e.popCount() <= 10 && texts(e) <= 12);
    CHECK(e.lastSeq() == seq);
}

TEST(frameDoesNotReallocateWhenWarm) {
    auto e = make();
    int64_t seq = 0;
    auto feed = [&] {
        e.push(cast(++seq, 0, 1));
        e.push(hit(++seq, 1, 0, 7, true));
        auto ko = hit(++seq, 0, 1, 3);
        ko.knockedOut = true;
        e.push(ko);
    };
    for (int k = 0; k < 20; ++k) {
        feed();
        e.step(0.01f);
        e.frame();
    }
    const size_t cap = e.frame().drawables.capacity();
    for (int k = 0; k < 100; ++k) {
        feed();
        e.step(0.016f);
        e.frame();
        CHECK(e.frame().drawables.capacity() == cap);
    }
}
