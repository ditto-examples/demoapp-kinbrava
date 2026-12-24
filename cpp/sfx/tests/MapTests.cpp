#include "TestMain.h"
#include "rrfx/Fx.h"
#include "rrsfx/Sfx.h"

using namespace rrsfx;

namespace {
FxEvent fx(FxKind k, Element e = Element::None, bool weakness = false, bool popOnly = false) {
    FxEvent ev;
    ev.kind = static_cast<int>(k);
    ev.element = static_cast<int>(e);
    ev.weakness = weakness;
    ev.popOnly = popOnly;
    return ev;
}
RaidCue raid(RaidKind k, Element e = Element::None, bool weakness = false) {
    RaidCue c;
    c.kind = static_cast<int>(k);
    c.element = static_cast<int>(e);
    c.weakness = weakness;
    return c;
}
bool is(const Plays& p, const char* a) { return p.count == 1 && p.items[0].cue == cueIndex(a) && cueIndex(a) >= 0; }
bool is(const Plays& p, const char* a, const char* b) {
    return p.count == 2 && p.items[0].cue == cueIndex(a) && p.items[1].cue == cueIndex(b) && cueIndex(a) >= 0 &&
           cueIndex(b) >= 0;
}
} // namespace

TEST(fxCastPlaysNothing) { CHECK(mapFx(fx(FxKind::Cast)).count == 0); }

TEST(elementNames) {
    CHECK(elementFrom("none") == static_cast<int>(Element::None));
    CHECK(elementFrom("") == static_cast<int>(Element::None));
    CHECK(elementFrom("physical") == static_cast<int>(Element::Physical));
    CHECK(elementFrom("fire") == static_cast<int>(Element::Fire));
    CHECK(elementFrom("ice") == static_cast<int>(Element::Ice));
    CHECK(elementFrom("holy") == static_cast<int>(Element::Holy));
    CHECK(elementFrom("poison") == static_cast<int>(Element::Poison));
    CHECK(elementFrom("nature") == static_cast<int>(Element::Nature));
    CHECK(elementFrom("shadow") == static_cast<int>(Element::Shadow));
    CHECK(elementFrom("lava") == static_cast<int>(Element::None));
}

TEST(fxHitByElement) {
    CHECK(is(mapFx(fx(FxKind::Hit, Element::Fire)), "sfx.hit.fire"));
    CHECK(is(mapFx(fx(FxKind::Hit, Element::Ice)), "sfx.hit.ice"));
    CHECK(is(mapFx(fx(FxKind::Hit, Element::Holy)), "sfx.hit.holy"));
    CHECK(is(mapFx(fx(FxKind::Hit, Element::Poison)), "sfx.hit.poison"));
    CHECK(is(mapFx(fx(FxKind::Hit, Element::Nature)), "sfx.hit.holy"));
    CHECK(is(mapFx(fx(FxKind::Hit, Element::Shadow)), "sfx.hit.poison"));
    CHECK(is(mapFx(fx(FxKind::Hit, Element::Physical)), "sfx.hit.physical"));
    CHECK(is(mapFx(fx(FxKind::Hit, Element::None)), "sfx.hit.physical"));
}

TEST(fxWeaknessAddsTheWeaknessLayer) {
    CHECK(is(mapFx(fx(FxKind::Hit, Element::Ice, true)), "sfx.hit.ice", "sfx.hit.weakness"));
}

TEST(guardedHitIsQuieter) {
    const Plays loud = mapFx(fx(FxKind::Hit, Element::Fire, true));
    const Plays p = mapFx(fx(FxKind::Hit, Element::Fire, true, true));
    CHECK(is(p, "sfx.hit.fire", "sfx.hit.weakness"));
    CHECK_NEAR(p.items[0].gainDb, loud.items[0].gainDb - 6.0f, 1e-4);
    CHECK_NEAR(p.items[1].gainDb, loud.items[1].gainDb - 6.0f, 1e-4);
    CHECK_NEAR(loud.items[0].gainDb, 0.0f, 1e-6);
}

TEST(fxOtherKinds) {
    CHECK(is(mapFx(fx(FxKind::Heal)), "sfx.heal"));
    CHECK(is(mapFx(fx(FxKind::Shield)), "sfx.shield"));
    CHECK(is(mapFx(fx(FxKind::Block)), "sfx.block"));
    CHECK(is(mapFx(fx(FxKind::KnockOut)), "sfx.knockout"));
    CHECK(is(mapFx(fx(FxKind::NoPower)), "sfx.no_power"));
    CHECK(is(mapFx(fx(FxKind::Poison)), "sfx.poison_tick"));
    CHECK(is(mapFx(fx(FxKind::PowerGift)), "sfx.power_gift"));
}

TEST(raidOwnCastAndOutcomes) {
    CHECK(is(mapRaid(raid(RaidKind::OwnCast)), "ui.card.cast"));
    CHECK(is(mapRaid(raid(RaidKind::CastHit, Element::Holy)), "sfx.hit.holy"));
    CHECK(is(mapRaid(raid(RaidKind::CastHit, Element::Fire, true)), "sfx.hit.fire", "sfx.hit.weakness"));
    CHECK(is(mapRaid(raid(RaidKind::CastHeal)), "sfx.heal"));
    CHECK(is(mapRaid(raid(RaidKind::CastBlocked)), "sfx.block"));
    CHECK(is(mapRaid(raid(RaidKind::CastNoPower)), "sfx.no_power"));
    CHECK(is(mapRaid(raid(RaidKind::CastKill, Element::Ice, true)), "sfx.hit.ice", "sfx.monster.death"));
}

TEST(raidMonsterSide) {
    CHECK(is(mapRaid(raid(RaidKind::Targeted)), "sfx.monster.windup"));
    CHECK(is(mapRaid(raid(RaidKind::HitOnMe)), "sfx.monster.hit"));
    CHECK(is(mapRaid(raid(RaidKind::MonsterAbility)), "sfx.monster.hit"));
    CHECK(is(mapRaid(raid(RaidKind::MonsterDeath)), "sfx.monster.death"));
    CHECK(is(mapRaid(raid(RaidKind::BossEnter)), "sfx.boss.enter"));
    CHECK(is(mapRaid(raid(RaidKind::RoomCleared)), "sfx.room_cleared"));
    CHECK(is(mapRaid(raid(RaidKind::Enrage)), "sfx.enrage"));
    CHECK(is(mapRaid(raid(RaidKind::LootPickup)), "sfx.loot_pickup"));
    CHECK(is(mapRaid(raid(RaidKind::KnockedOut)), "sfx.knockout"));
}

TEST(raidRunMoments) {
    CHECK(is(mapRaid(raid(RaidKind::RunStart)), "sting.run_start"));
    CHECK(is(mapRaid(raid(RaidKind::RunWon)), "sting.victory"));
    CHECK(is(mapRaid(raid(RaidKind::RunLost)), "sting.defeat"));
    CHECK(is(mapRaid(raid(RaidKind::DoorChosen)), "ui.ready"));
}

TEST(kindNumbersMatchRrfx) {
#define SAME_KIND(K) CHECK(static_cast<int>(rrsfx::FxKind::K) == static_cast<int>(rrfx::Kind::K))
    SAME_KIND(Cast); SAME_KIND(Hit); SAME_KIND(Heal); SAME_KIND(Shield); SAME_KIND(Block);
    SAME_KIND(KnockOut); SAME_KIND(NoPower); SAME_KIND(Poison); SAME_KIND(PowerGift);
#undef SAME_KIND
#define SAME_ELEMENT(E) CHECK(static_cast<int>(rrsfx::Element::E) == static_cast<int>(rrfx::Element::E))
    SAME_ELEMENT(None); SAME_ELEMENT(Physical); SAME_ELEMENT(Fire); SAME_ELEMENT(Ice); SAME_ELEMENT(Holy);
    SAME_ELEMENT(Poison);
#undef SAME_ELEMENT
}

TEST(unknownInputsPlayNothing) {
    FxEvent ev;
    ev.kind = 99;
    CHECK(mapFx(ev).count == 0);
    ev.kind = -1;
    CHECK(mapFx(ev).count == 0);
    ev.kind = static_cast<int>(FxKind::Hit);
    ev.element = 42;
    CHECK(is(mapFx(ev), "sfx.hit.physical"));
    ev.element = -3;
    CHECK(is(mapFx(ev), "sfx.hit.physical"));
    RaidCue c;
    c.kind = 99;
    CHECK(mapRaid(c).count == 0);
    c.kind = -1;
    CHECK(mapRaid(c).count == 0);
}

TEST(everyMappedCueExists) {
    for (int k = 0; k <= static_cast<int>(FxKind::PowerGift); ++k)
        for (int e = 0; e <= static_cast<int>(Element::Shadow); ++e)
            for (int f = 0; f < 4; ++f) {
                FxEvent ev;
                ev.kind = k;
                ev.element = e;
                ev.weakness = (f & 1) != 0;
                ev.popOnly = (f & 2) != 0;
                const Plays p = mapFx(ev);
                // Cast plays nothing (the screen clicks for my own card); every other kind plays 1 or 2 cues.
                CHECK(p.count <= 2 && (p.count >= 1 || k == static_cast<int>(FxKind::Cast)));
                for (int i = 0; i < p.count; ++i) CHECK(p.items[i].cue >= 0);
            }
    for (int k = 0; k <= static_cast<int>(RaidKind::DoorChosen); ++k)
        for (int e = 0; e <= static_cast<int>(Element::Shadow); ++e)
            for (int w = 0; w < 2; ++w) {
                RaidCue c;
                c.kind = k;
                c.element = e;
                c.weakness = w != 0;
                const Plays p = mapRaid(c);
                CHECK(p.count >= 1 && p.count <= 2);
                for (int i = 0; i < p.count; ++i) CHECK(p.items[i].cue >= 0);
            }
}
