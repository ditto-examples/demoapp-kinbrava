#include "RaidState.hpp"

namespace raid {
void Room::knockDown(Seat& hero, Time now) {
    hero.unconsciousUntil = now + reviveWindow();
    hero.block = hero.dodge = hero.taunt = 0;
    hero.guard.reset();
    hero.protection = {};
    ++roomDowns;
    ++totalDowns;
    heals.erase(std::remove_if(heals.begin(), heals.end(), [&](const Heal& h) { return h.to == hero.id; }),
                heals.end());
    emit("HeroDown", {{"id", hero.id}});
}

Json Room::strike(int index, Seat& target, int base, bool guardable, Time now) {
    Json hit = {{"monsterIndex", index}, {"targetId", target.id}, {"damage", 0},         {"blocked", false},
                {"dodged", false},       {"guardId", nullptr},    {"knockedDown", false}};
    if (target.dodge > now) {
        target.dodge = 0;
        hit["dodged"] = true;
    } else if (target.block > now) {
        target.block = 0;
        hit["blocked"] = true;
    } else {
        Seat* hurt = &target;
        if (guardable && target.guard && target.guardUntil > now) {
            auto guard = seat(*target.guard);
            if (guard && guard->active()) {
                hurt = guard;
                hit["guardId"] = guard->id;
                base = max(1, base * num(balance.at("effects"), "guardDamagePct") / 100);
                target.guard.reset();
                target.guardUntil = 0;
            }
        }
        int returned = hurt->protection.protect(base, now, num(balance.at("effects"), "reflectPct"));
        auto& attacker = monsters[index];
        if (returned && attacker.hp) {
            credit(hurt->id, min(returned, attacker.hp));
            attacker.hp = max(0, attacker.hp - returned);
            if (!attacker.hp) {
                addPoints(killPoints(attacker, now));
                emit("MonsterDied", {{"monsterIndex", index}, {"byId", hurt->id}, {"cause", "reflect"}});
            }
        }
        hurt->hp = max(0, hurt->hp - base);
        hurt->lastHit = index;
        hit["damage"] = base;
        hit["knockedDown"] = hurt->hp == 0;
        if (!hurt->hp)
            knockDown(*hurt, now);
    }
    return hit;
}

void Room::basicAttack(int index, Time now) {
    auto& monster = monsters[index];
    if (!monster.hp || !monster.attack || monster.attack > now)
        return;
    if (now < monster.freezeUntil) {
        monster.attack = monster.freezeUntil;
        return;
    }
    auto delay = attackDelay(headCount());
    monster.attack = now + (enraged ? delay * num(profile(), "enrageAttackPct") / 100 : delay);
    vector<Seat*> standing;
    for (auto& s : seats)
        if (s.active())
            standing.push_back(&s);
    if (standing.empty())
        return;
    auto taunting = [now](Seat* s) { return s->taunt > now; };
    auto t = currentTell(now);
    if (t && standing.size() > 1) {
        auto a = wire_def(array(balance, "abilities"), t->ability);
        if (a && str(*a, "kind") == "charge") {
            auto taunter = std::find_if(standing.begin(), standing.end(), taunting);
            auto charged = taunter != standing.end() ? optional<string>((*taunter)->id) : t->target;
            standing.erase(
                std::remove_if(standing.begin(), standing.end(), [&](Seat* s) { return s->id == charged; }),
                standing.end());
        }
    }
    auto taunter = std::find_if(standing.begin(), standing.end(), taunting);
    Seat* target = taunter == standing.end() ? standing[rng.below(standing.size())] : *taunter;
    if (taunter != standing.end())
        target->taunt = 0;
    int base = int(ms(*monster.def, "damage") * num(profile(), "damagePct", 100) *
                   (enraged ? num(profile(), "enrageDamagePct", 100) : 100) / 10000);
    emit("MonsterAttack", strike(index, *target, base, true, now));
    monster.lastAttack = Setup{target->id, now};
}

int Room::abilityDamage(const Json& a, int targetMaxHp) const {
    if (str(a, "kind") == "heal")
        return 0;
    int base = int(ms(a, "damage") * num(profile(), "damagePct", 100) *
                   (enraged ? num(profile(), "enrageDamagePct", 100) : 100) / 10000);
    return flag(a, "signature") && flag(profile(), "lethalSignature") ? max(base, targetMaxHp) : base;
}

optional<Tell> Room::currentTell(Time now) const {
    if (!tell || over() || cleared || !monsters[tell->monster].hp)
        return std::nullopt;
    auto t = *tell;
    auto& m = monsters[t.monster];
    auto from = max(t.counted, m.frozenBy ? m.frozenBy->at : Time(0));
    t.end += max<Time>(0, min(now, m.freezeUntil) - from);
    return t;
}

void Room::tellOver(int index, Time now) {
    auto& m = monsters[index];
    int pct = m.phaseTwo ? num(*m.def, "phaseTwoGapPct", 100) : 100;
    auto interval = abilityInterval();
    if (m.nextAbility)
        m.nextAbility = now + interval * pct / 100;
    quiet = now + ms(profile(), "minQuietMs") * pct / 100;
    lastTell = now;
}

void Room::phaseTwo(int index) {
    if (monsters[index].phaseTwo)
        return;
    monsters[index].phaseTwo = true;
    emit("PhaseTwo", {{"monsterIndex", index}});
}

void Room::abilities(Time now) {
    if (tell) {
        int i = tell->monster;
        tell = currentTell(now);
        if (!tell)
            tellOver(i, now);
        else {
            tell->counted = now;
            if (now >= tell->end && now >= monsters[i].freezeUntil) {
                auto endedTell = *tell;
                tell.reset();
                land(endedTell, now);
                tellOver(i, now);
            }
        }
    }
    if (tell)
        return;
    vector<Seat*> standing;
    for (auto& s : seats)
        if (s.active())
            standing.push_back(&s);
    auto begin = [&](int i, const Json& a, optional<string> target) {
        const auto& m = monsters[i];
        auto windup = ms(a, "windupMs");
        if (windup <= 0)
            windup = ms(profile(), "windupMs");
        int pct = m.phaseTwo ? num(*m.def, "phaseTwoWindupPct", 100) : 100;
        windup = max(ms(raid(), "minWindupMs"), windup * pct / 100);
        tell = Tell{i, num(a, "wireId"), target, now, now + windup, now};
        emit("AbilityTelegraph", {{"telegraph", tell->json()}});
    };
    for (int i = 0; i < int(monsters.size()); ++i) {
        auto& m = monsters[i];
        if (!m.hp || m.recovered || standing.empty())
            continue;
        auto id = optstr(*m.def, "recovery");
        if (!id)
            continue;
        auto a = find_def(array(balance, "abilities"), *id);
        if (!a)
            throw std::invalid_argument("Unknown recovery: " + *id);
        if (Time(m.hp) * 100 >= Time(m.maxHp) * num(*a, "belowPct") ||
            (lastTell && now < *lastTell + ms(*a, "quietBeforeMs")))
            continue;
        m.recovered = true;
        begin(i, *a, std::nullopt);
        return;
    }
    if (now < quiet)
        return;
    for (int i = 0; i < int(monsters.size()); ++i) {
        auto& m = monsters[i];
        if (!m.hp || !m.nextAbility || m.nextAbility > now)
            continue;
        if (now < m.freezeUntil) {
            m.nextAbility = m.freezeUntil;
            continue;
        }
        m.nextAbility = now + abilityInterval();
        if (standing.empty())
            continue;
        auto& pool = array(*m.def, "abilities");
        auto signature = optstr(*m.def, "signature");
        string id;
        if (flag(*m.def, "cycleAbilities") && !pool.empty())
            id = pool.at(m.uses % pool.size()).get<string>();
        else if (signature && (!(m.uses % 2) || pool.empty()))
            id = *signature;
        else if (!pool.empty())
            id = pool.at(rng.below(pool.size())).get<string>();
        else {
            m.nextAbility = 0;
            continue;
        }
        auto a = find_def(array(balance, "abilities"), id);
        if (!a)
            throw std::invalid_argument("Unknown ability: " + id);
        ++m.uses;
        optional<string> target;
        if (str(*a, "kind") == "charge")
            target = standing[rng.below(standing.size())]->id;
        begin(i, *a, target);
        return;
    }
}

void Room::land(const Tell& t, Time now) {
    auto a = wire_def(array(balance, "abilities"), t.ability);
    if (!a)
        return;
    Json hits = Json::array();
    auto& m = monsters[t.monster];
    auto type = str(*a, "kind");
    if (type == "charge" && t.target) {
        auto s = seat(*t.target);
        if (s && s->active()) {
            for (auto& hero : seats)
                if (hero.active() && hero.taunt > now) {
                    s = &hero;
                    hero.taunt = 0;
                    break;
                }
            m.lastAttack = Setup{s->id, now};
            hits.push_back(strike(t.monster, *s, abilityDamage(*a, s->maxHp), true, now));
        }
    } else if (type == "slam") {
        for (auto& s : seats)
            if (s.active())
                hits.push_back(strike(t.monster, s, abilityDamage(*a, s.maxHp), false, now));
    }
    emit("AbilityLanded", {{"monsterIndex", t.monster}, {"abilityWireId", t.ability}, {"hits", hits}});
    if (type == "heal" && m.hp > 0) {
        int old = m.hp;
        m.hp = max(old, max(1, int(Time(m.maxHp) * num(*a, "healToPct") / 100)));
        emit("MonsterRecovered", {{"monsterIndex", t.monster},
                                  {"abilityWireId", t.ability},
                                  {"amount", m.hp - old},
                                  {"hp", m.hp}});
        phaseTwo(t.monster);
    }
}
} // namespace raid
