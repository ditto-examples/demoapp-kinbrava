#include "rrsfx/Sfx.h"

namespace rrsfx {
namespace {
constexpr float kGuardedDb = -6.0f; // a guarded hit (rrfx popOnly): the number and words only, so a quieter sound

// The cue indexes, looked up once from their ids. An id missing from the catalog stays -1 and its Play is skipped
// (the everyMappedCueExists test fails instead of a player crashing).
struct Ids {
    int cardCast, hitFire, hitIce, hitHoly, hitPoison, hitPhysical, hitWeakness, heal, shield, block, knockout, noPower,
        poisonTick, powerGift, windup, monsterHit, monsterDeath, bossEnter, roomCleared, enrage, lootPickup, runStart,
        victory, defeat, ready;
};

const Ids& ids() {
    static const Ids i{cueIndex("ui.card.cast"),       cueIndex("sfx.hit.fire"),      cueIndex("sfx.hit.ice"),
                       cueIndex("sfx.hit.holy"),       cueIndex("sfx.hit.poison"),    cueIndex("sfx.hit.physical"),
                       cueIndex("sfx.hit.weakness"),   cueIndex("sfx.heal"),          cueIndex("sfx.shield"),
                       cueIndex("sfx.block"),          cueIndex("sfx.knockout"),      cueIndex("sfx.no_power"),
                       cueIndex("sfx.poison_tick"),    cueIndex("sfx.power_gift"),    cueIndex("sfx.monster.windup"),
                       cueIndex("sfx.monster.hit"),    cueIndex("sfx.monster.death"), cueIndex("sfx.boss.enter"),
                       cueIndex("sfx.room_cleared"),   cueIndex("sfx.enrage"),        cueIndex("sfx.loot_pickup"),
                       cueIndex("sting.run_start"),    cueIndex("sting.victory"),     cueIndex("sting.defeat"),
                       cueIndex("ui.ready")};
    return i;
}

void add(Plays& p, int cue, float gainDb = 0) {
    if (cue < 0 || p.count >= 2) return;
    p.items[p.count].cue = cue;
    p.items[p.count].gainDb = gainDb;
    ++p.count;
}

int hitCue(int element) {
    const Ids& i = ids();
    switch (element) {
    case static_cast<int>(Element::Fire): return i.hitFire;
    case static_cast<int>(Element::Ice): return i.hitIce;
    case static_cast<int>(Element::Holy): return i.hitHoly;
    // Reuse approved cues. Keep one impact layer so weakness still fits.
    case static_cast<int>(Element::Nature): return i.hitHoly;
    case static_cast<int>(Element::Shadow): return i.hitPoison;
    case static_cast<int>(Element::Poison): return i.hitPoison;
    default: return i.hitPhysical; // Physical, None and any unknown number
    }
}

Plays one(int cue) {
    Plays p;
    add(p, cue);
    return p;
}

Plays hit(int element, bool weakness, float gainDb = 0) {
    Plays p;
    add(p, hitCue(element), gainDb);
    if (weakness) add(p, ids().hitWeakness, gainDb);
    return p;
}
} // namespace

int elementFrom(std::string_view name) {
    if (name == "physical") return static_cast<int>(Element::Physical);
    if (name == "fire") return static_cast<int>(Element::Fire);
    if (name == "ice") return static_cast<int>(Element::Ice);
    if (name == "holy") return static_cast<int>(Element::Holy);
    if (name == "poison") return static_cast<int>(Element::Poison);
    if (name == "nature") return static_cast<int>(Element::Nature);
    if (name == "shadow") return static_cast<int>(Element::Shadow);
    return static_cast<int>(Element::None);
}

Plays mapFx(const FxEvent& event) {
    const Ids& i = ids();
    switch (event.kind) {
    // The screen plays ui.card.cast for my own card; the effect event would click twice (guide 09).
    case static_cast<int>(FxKind::Cast): return Plays{};
    case static_cast<int>(FxKind::Hit): return hit(event.element, event.weakness, event.popOnly ? kGuardedDb : 0.0f);
    case static_cast<int>(FxKind::Heal): return one(i.heal);
    case static_cast<int>(FxKind::Shield): return one(i.shield);
    case static_cast<int>(FxKind::Block): return one(i.block);
    case static_cast<int>(FxKind::KnockOut): return one(i.knockout);
    case static_cast<int>(FxKind::NoPower): return one(i.noPower);
    case static_cast<int>(FxKind::Poison): return one(i.poisonTick);
    case static_cast<int>(FxKind::PowerGift): return one(i.powerGift);
    default: return Plays{};
    }
}

Plays mapRaid(const RaidCue& cue) {
    const Ids& i = ids();
    switch (cue.kind) {
    case static_cast<int>(RaidKind::OwnCast): return one(i.cardCast);
    case static_cast<int>(RaidKind::CastHit): return hit(cue.element, cue.weakness);
    case static_cast<int>(RaidKind::CastHeal): return one(i.heal);
    case static_cast<int>(RaidKind::CastBlocked): return one(i.block);
    case static_cast<int>(RaidKind::CastNoPower): return one(i.noPower);
    case static_cast<int>(RaidKind::CastKill): { // the element's hit (no weakness layer: two Plays at most) + the death
        Plays p = hit(cue.element, false);
        add(p, i.monsterDeath);
        return p;
    }
    case static_cast<int>(RaidKind::Targeted): return one(i.windup);
    case static_cast<int>(RaidKind::HitOnMe): return one(i.monsterHit);
    case static_cast<int>(RaidKind::MonsterAbility): return one(i.monsterHit);
    case static_cast<int>(RaidKind::MonsterDeath): return one(i.monsterDeath);
    case static_cast<int>(RaidKind::BossEnter): return one(i.bossEnter);
    case static_cast<int>(RaidKind::RoomCleared): return one(i.roomCleared);
    case static_cast<int>(RaidKind::Enrage): return one(i.enrage);
    case static_cast<int>(RaidKind::LootPickup): return one(i.lootPickup);
    case static_cast<int>(RaidKind::KnockedOut): return one(i.knockout);
    case static_cast<int>(RaidKind::RunStart): return one(i.runStart);
    case static_cast<int>(RaidKind::RunWon): return one(i.victory);
    case static_cast<int>(RaidKind::RunLost): return one(i.defeat);
    case static_cast<int>(RaidKind::DoorChosen): return one(i.ready);
    default: return Plays{};
    }
}

} // namespace rrsfx
