// The phone's Raid moments (rrsfx/Raid.h PhoneRaid): feedback messages always play; State edges only once primed.
#include "rrsfx/Raid.h"

#include <algorithm>

namespace rrsfx {
namespace {
void add(RaidMoments& m, RaidKind kind, int element = 0, bool weakness = false) {
    if (m.count >= kMaxRaidCues) return;
    RaidCue& c = m.items[m.count++];
    c.kind = static_cast<int>(kind);
    c.element = element;
    c.weakness = weakness;
}
} // namespace

void PhoneRaid::reset() { *this = PhoneRaid(); }

RaidMoments PhoneRaid::cast(int outcome, int element, bool weakness, int damage, int kills, int64_t nowMs) {
    RaidMoments m;
    if (outcome == kCastNoPower) {
        add(m, RaidKind::CastNoPower);
        return m;
    }
    if (outcome != kCastOk || damage <= 0) return m; // the screen already played ui.card.cast
    if (kills <= 0) {
        add(m, RaidKind::CastHit, element, weakness);
        return m;
    }
    // A death State showed just before this result was this kill: it has played its sound, so the kill is a hit.
    kills = std::min(kills, kMaxMonsters); // from the network: no more than the board can hold
    bool matched = false;
    for (int k = 0; k < kills; ++k) {
        int found = -1;
        for (int i = 0; i < deathCount_; ++i) {
            const int64_t age = nowMs - deaths_[i];
            if (age >= 0 && age <= kKillMatchMs) {
                found = i;
                break;
            }
        }
        if (found < 0) {
            killCredit_ = std::min(killCredit_ + 1, kMaxMonsters); // the death is still to come in State: it plays nothing
            continue;
        }
        matched = true;
        std::copy(deaths_ + found + 1, deaths_ + deathCount_, deaths_ + found);
        --deathCount_;
    }
    if (matched) add(m, RaidKind::CastHit, element, weakness);
    else add(m, RaidKind::CastKill, element);
    return m;
}

RaidMoments PhoneRaid::hurt(int damage, bool protectedHit) {
    RaidMoments m;
    if (protectedHit) add(m, RaidKind::CastBlocked);
    else if (damage > 0) add(m, RaidKind::HitOnMe);
    return m;
}

RaidMoments PhoneRaid::targeted() {
    RaidMoments m;
    add(m, RaidKind::Targeted);
    return m;
}

RaidMoments PhoneRaid::healed(bool mine, int amount) {
    RaidMoments m;
    if (mine && amount > 0) add(m, RaidKind::CastHeal);
    return m;
}

RaidMoments PhoneRaid::item(bool mine) {
    RaidMoments m;
    if (mine) add(m, RaidKind::LootPickup);
    return m;
}

RaidMoments PhoneRaid::phase(int phase, int roomIndex, int roomKind, int outcome) {
    RaidMoments m;
    if (phase == kPhaseLobby) {
        reset();
        return m;
    }
    if (phase == kPhaseRoom || phase == kPhaseBoss) {
        if (roomIndex <= lastRoom_) return m; // the same or an older room
        // The first room seen since a reset with index > 0 only records the index, whichever of State and PhaseChange
        // came first (State is on rr_live, PhaseChange on rr_ctrl: no order between them on a reconnect).
        const bool lateJoin = lastRoom_ < 0 && roomIndex > 0;
        // A room whose start this connection saw happen: after an earlier room, or room 0 (with or without LOBBY first:
        // a MonoGame host sends Welcome then ROOM 0; ruling R21). Only its RoomResults can be new; a reconnect's first
        // room above 0 may be one whose results are already open.
        roomEdge_ = lastRoom_ >= 0 || roomIndex == 0 ? roomIndex : -1;
        lastRoom_ = roomIndex;
        hpCount_ = -1; // the next State is the new room's baseline
        killCredit_ = 0;
        deathCount_ = 0;
        if (lateJoin) return m; // a late joiner or a reconnect: no stale room sound
        if (roomIndex == 0) add(m, RaidKind::RunStart);
        if (roomKind == kRoomKindBoss || phase == kPhaseBoss) add(m, RaidKind::BossEnter);
        return m;
    }
    if (phase == kPhaseResults) {
        // New only if this connection saw a room before it: a reconnect into the results replays RESULTS first.
        const bool play = lastRoom_ >= 0 && !runOver_;
        runOver_ = true; // once per run (a rejoin into the results plays nothing later)
        if (!play) return m;
        if (outcome == kOutcomeVictory) add(m, RaidKind::RunWon);
        else if (outcome == kOutcomeDefeat) add(m, RaidKind::RunLost);
    }
    return m;
}

RaidMoments PhoneRaid::results(int roomIndex) {
    RaidMoments m;
    if (roomIndex <= lastResults_) return m;
    lastResults_ = roomIndex;
    if (roomIndex == roomEdge_) add(m, RaidKind::RoomCleared); // else a replay of results already open at connect
    return m;
}

RaidMoments PhoneRaid::state(bool enraged, int myLife, const int* monsterHpPct, int monsters, int64_t nowMs) {
    RaidMoments m;
    const int n = monsterHpPct == nullptr ? 0 : std::clamp(monsters, 0, kMaxMonsters);
    if (primed_) {
        if (enraged && !enraged_) add(m, RaidKind::Enrage);
        if (life_ == kLifeUp && myLife == kLifeUnconscious) add(m, RaidKind::KnockedOut);
        for (int i = 0; i < std::min(n, hpCount_); ++i) {
            if (hp_[i] <= 0 || monsterHpPct[i] > 0) continue;
            if (killCredit_ > 0) {
                --killCredit_; // my CastResult kill already played it
                continue;
            }
            add(m, RaidKind::MonsterDeath);
            if (deathCount_ == kMaxDeaths) {
                std::copy(deaths_ + 1, deaths_ + kMaxDeaths, deaths_);
                --deathCount_;
            }
            deaths_[deathCount_++] = nowMs;
        }
    }
    primed_ = true;
    enraged_ = enraged;
    life_ = myLife;
    std::copy(monsterHpPct, monsterHpPct + n, hp_);
    hpCount_ = n;
    return m;
}

} // namespace rrsfx
