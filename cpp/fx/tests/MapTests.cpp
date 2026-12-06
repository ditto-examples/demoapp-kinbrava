#include "TestMain.h"
#include "rrfx/Fx.h"

#include <string>

using namespace rrfx;

namespace {
Input in(Source source, int caster, int target) {
    Input i;
    i.seq = 7;
    i.source = source;
    i.caster = caster;
    i.target = target;
    i.label = "Fire Bolt";
    i.element = Element::Fire;
    return i;
}
} // namespace

TEST(arenaCastIsACastWithTheBoltAtTheCast) {
    const auto ev = map(in(Source::ArenaCast, 0, 1));
    CHECK(ev.size() == 1);
    CHECK(ev[0].kind == Kind::Cast);
    CHECK(ev[0].actor == 0 && ev[0].target == 1);
    CHECK(!ev[0].boltAtHit);
    CHECK(ev[0].element == Element::Fire);
    CHECK(ev[0].seq == 7);
}

TEST(arenaBlockedHitIsABlock) {
    auto i = in(Source::ArenaHit, 1, 0);
    i.blocked = true;
    const auto ev = map(i);
    CHECK(ev.size() == 1);
    CHECK(ev[0].kind == Kind::Block);
    CHECK(ev[0].actor == 1 && ev[0].target == 0);
    CHECK(ev[0].label.empty());
}

TEST(arenaHitIsAHitPlusKnockOut) {
    auto i = in(Source::ArenaHit, 0, 1);
    i.amount = 12;
    i.weakness = true;
    i.siphon = true;
    i.reflected = 4;
    i.knockedOut = true;
    const auto ev = map(i);
    CHECK(ev.size() == 2);
    CHECK(ev[0].kind == Kind::Hit);
    CHECK(ev[0].amount == 12 && ev[0].weakness && ev[0].siphon && ev[0].reflected == 4 && !ev[0].reflectedWord);
    CHECK(ev[1].kind == Kind::KnockOut);
    CHECK(ev[1].target == 1 && ev[1].seq == 7);
    i.knockedOut = false;
    CHECK(map(i).size() == 1);
}

TEST(selfCastLabelsFollowTheEffect) {
    auto i = in(Source::SelfCast, 0, -1);
    i.label = "Focus";
    auto ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::Cast && ev[0].actor == 0 && ev[0].target == 0);
    CHECK(ev[0].label == "Focus!");
    i.selfEffect = SelfEffect::Shield;
    i.label = "Iron Skin";
    ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::Shield && ev[0].label == "IRON SKIN");
    CHECK(ev[0].target == 0);
    i.selfEffect = SelfEffect::Heal;
    i.label = "Mend";
    i.amount = 1250;
    ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::Heal && ev[0].amount == 1250);
    // Today's replay controller labels a self heal "+N" (CocosReplayController.kt:303).
    CHECK(ev[0].label == "+1,250");
}

TEST(knockOutIsAKnockOutOnly) {
    // A knockout no hit reported (the Arena's state edge, ArenaKoLatch): the K.O. alone, from the other hero.
    auto i = in(Source::KnockOut, 1, 0);
    i.amount = 40; // ignored
    const auto ev = map(i);
    CHECK(ev.size() == 1);
    CHECK(ev[0].kind == Kind::KnockOut && ev[0].actor == 1 && ev[0].target == 0 && ev[0].seq == 7);
    Source s = Source::ArenaCast;
    CHECK(sourceFrom("KNOCK_OUT", s) && s == Source::KnockOut);
}

TEST(noPowerIsNoPower) {
    const auto ev = map(in(Source::NoPower, 0, 0));
    CHECK(ev.size() == 1 && ev[0].kind == Kind::NoPower && ev[0].label.empty());
}

TEST(tourneyPoisonIsAPoisonPopOnly) {
    auto i = in(Source::TourneyHit, 2, 1);
    i.poison = true;
    i.amount = 9;
    const auto ev = map(i);
    CHECK(ev.size() == 1);
    CHECK(ev[0].kind == Kind::Poison && ev[0].target == 1 && ev[0].amount == 9);
}

TEST(tourneySelfCastIsACastWithTheName) {
    // A tournament card the caster cast on itself comes in as a SELF_CAST (DuelFxInput.from / of): its name pops.
    auto i = in(Source::SelfCast, 3, 3);
    i.label = "Rage";
    const auto ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::Cast && ev[0].actor == 3 && ev[0].target == 3);
    CHECK(ev[0].label == "Rage!");
}

TEST(tourneyBlockedHitIsABoltThenABlock) {
    auto i = in(Source::TourneyHit, 0, 2);
    i.blocked = true;
    const auto ev = map(i);
    CHECK(ev.size() == 2);
    CHECK(ev[0].kind == Kind::Cast && ev[0].boltAtHit && ev[0].target == 2);
    CHECK(ev[1].kind == Kind::Block && ev[1].target == 2);
}

TEST(tourneyGuardedHitBlocksOnTheGuard) {
    auto i = in(Source::TourneyHit, 0, 3); // the guard took it
    i.aimed = 2;
    i.amount = 6;
    i.weakness = true;
    i.reflected = 1;
    i.knockedOut = true;
    auto ev = map(i);
    CHECK(ev.size() == 4);
    CHECK(ev[0].kind == Kind::Cast && ev[0].boltAtHit && ev[0].target == 3);
    CHECK(ev[1].kind == Kind::Block && ev[1].target == 3 && ev[1].noWord && ev[1].label.empty());
    CHECK(ev[2].kind == Kind::Hit && ev[2].target == 3 && ev[2].amount == 6 && ev[2].popOnly);
    CHECK(ev[2].weakness && ev[2].reflectedWord && ev[2].reflected == 0);
    CHECK(ev[3].kind == Kind::KnockOut && ev[3].target == 3);
    for (const auto& e : ev) CHECK(e.seq == 7);
    i.knockedOut = false;
    CHECK(map(i).size() == 3);
    // Nothing got through: a plain block, with its word, and the K.O. still carried.
    i.amount = 0;
    i.knockedOut = true;
    ev = map(i);
    CHECK(ev.size() == 3);
    CHECK(ev[1].kind == Kind::Block && !ev[1].noWord);
    CHECK(ev[2].kind == Kind::KnockOut);
}

TEST(tourneyBlockedHitCarriesTheKnockOut) {
    auto i = in(Source::TourneyHit, 0, 2);
    i.blocked = true;
    i.knockedOut = true;
    const auto ev = map(i);
    CHECK(ev.size() == 3);
    CHECK(ev[1].kind == Kind::Block && !ev[1].noWord);
    CHECK(ev[2].kind == Kind::KnockOut && ev[2].target == 2);
}

TEST(tourneyHitIsABoltThenAHit) {
    auto i = in(Source::TourneyHit, 1, 2);
    i.amount = 30;
    i.weakness = true;
    i.reflected = 1;
    i.knockedOut = true;
    const auto ev = map(i);
    CHECK(ev.size() == 3);
    CHECK(ev[0].kind == Kind::Cast && ev[0].boltAtHit);
    CHECK(ev[1].kind == Kind::Hit && ev[1].amount == 30 && ev[1].weakness && ev[1].reflectedWord && ev[1].reflected == 0);
    CHECK(ev[2].kind == Kind::KnockOut && ev[2].target == 2);
    for (const auto& e : ev) CHECK(e.seq == 7);
}

TEST(assistReviveIsAHealWithTheName) {
    auto i = in(Source::TourneyAssist, 0, 1);
    i.label = "Revive";
    i.revived = true;
    i.healed = 60;
    const auto ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::Heal && ev[0].label == "REVIVE" && ev[0].target == 1);
}

TEST(assistShieldOrGuardIsAShieldWithTheName) {
    auto i = in(Source::TourneyAssist, 0, 1);
    i.label = "Divine Shield";
    i.shielded = true;
    auto ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::Shield && ev[0].label == "DIVINE SHIELD");
    i.shielded = false;
    i.guarded = true;
    i.label = "Guard Ally";
    ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::Shield && ev[0].label == "GUARD ALLY");
}

TEST(assistHealIsAPlusPop) {
    auto i = in(Source::TourneyAssist, 2, 3);
    i.label = "Heal";
    i.healed = 1500;
    const auto ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::Heal && ev[0].amount == 1500 && ev[0].label == "+1,500");
}

TEST(assistManaGiftFlashesThePartner) {
    auto i = in(Source::TourneyAssist, 2, 3);
    i.label = "Mana Gift";
    i.power = 2;
    const auto ev = map(i);
    CHECK(ev.size() == 1 && ev[0].kind == Kind::PowerGift && ev[0].target == 3 && ev[0].actor == 2);
    CHECK(ev[0].amount == 2 && ev[0].label == "MANA GIFT");
}

TEST(cocosKindNamesMapToKinds) {
    Kind k = Kind::Poison;
    CHECK(kindFrom("CAST", k) && k == Kind::Cast);
    CHECK(kindFrom("HIT", k) && k == Kind::Hit);
    CHECK(kindFrom("HEAL", k) && k == Kind::Heal);
    CHECK(kindFrom("SHIELD", k) && k == Kind::Shield);
    CHECK(kindFrom("BLOCK", k) && k == Kind::Block);
    CHECK(kindFrom("KO", k) && k == Kind::KnockOut);
    CHECK(kindFrom("FAIL", k) && k == Kind::NoPower);
    k = Kind::Poison;
    CHECK(!kindFrom("POISON", k) && k == Kind::Poison);
    CHECK(!kindFrom("", k) && k == Kind::Poison);
    CHECK(!kindFrom("cast", k) && k == Kind::Poison);
}

// Task 7: the Kotlin DuelFxInput's enum names (the Cocos snapshot's "fxInputs") to the module's.
TEST(kotlinInputNamesMapToSourcesAndSelfEffects) {
    Source s = Source::TourneyAssist;
    CHECK(sourceFrom("ARENA_CAST", s) && s == Source::ArenaCast);
    CHECK(sourceFrom("ARENA_HIT", s) && s == Source::ArenaHit);
    CHECK(sourceFrom("SELF_CAST", s) && s == Source::SelfCast);
    CHECK(sourceFrom("NO_POWER", s) && s == Source::NoPower);
    CHECK(sourceFrom("TOURNEY_HIT", s) && s == Source::TourneyHit);
    CHECK(sourceFrom("TOURNEY_ASSIST", s) && s == Source::TourneyAssist);
    s = Source::NoPower;
    CHECK(!sourceFrom("HIT", s) && s == Source::NoPower);
    CHECK(!sourceFrom("", s) && s == Source::NoPower);
    SelfEffect f = SelfEffect::Heal;
    CHECK(selfEffectFrom("CAST", f) && f == SelfEffect::Cast);
    CHECK(selfEffectFrom("HEAL", f) && f == SelfEffect::Heal);
    CHECK(selfEffectFrom("SHIELD", f) && f == SelfEffect::Shield);
    f = SelfEffect::Heal;
    CHECK(!selfEffectFrom("shield", f) && f == SelfEffect::Heal);
}
