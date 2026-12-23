#include "rrscalars.h"
#include "RaidState.hpp"

namespace raid {
bool Room::pay(Seat& s, const Json& c, Time now) {
    int value = rr_power_spend(power(s, held(now)), num(c, "cost"));
    if (value < 0)
        return false;
    auto it = std::find(s.deck.begin(), s.deck.end(), str(c, "id"));
    if (it == s.deck.end())
        return false;
    s.draw.play(s.deck, str(c, "id"));
    s.power = value;
    s.anchor = held(now);
    return true;
}
Json Room::cast(const string& id, int wire, Time now, int index, optional<string> target) {
    auto s = seat(id);
    if (!s || over())
        return outcome("INVALID", wire);
    advanceToHeals(now);
    if (over()) return outcome("INVALID", wire);
    if (between())
        return outcome("NO_TARGET", wire);
    if (wire == num(raid(), "interruptWireId")) {
        if (s->interrupts >= num(raid(), "interruptsPerRun"))
            return outcome("INVALID", wire);
        if (!s->up())
            return outcome("KNOCKED_DOWN", wire);
        auto t = currentTell(now);
        if (!t)
            return outcome("NO_TARGET", wire);
        tell.reset();
        ++s->interrupts;
        emit("AbilityInterrupted",
             {{"monsterIndex", t->monster}, {"abilityWireId", t->ability}, {"byId", id}});
        auto a = wire_def(balance.at("abilities"), t->ability);
        if (a && str(*a, "kind") == "heal")
            phaseTwo(t->monster);
        tellOver(t->monster, now);
        Json result = outcome("OK", wire);
        result["monsterIndex"] = t->monster;
        return result;
    }
    if (auto item = wire_def(balance.at("loot"), wire))
        return useItem(*s, *item, target, now);
    auto c = wire_def(balance.at("cards"), wire);
    auto end = s->deck.begin() + min(s->deck.size(), size_t(num(raid(), "handSize")));
    if (!c || std::find(s->deck.begin(), end, str(*c, "id")) == end)
        return outcome("INVALID", wire);
    if (!s->up())
        return outcome("KNOCKED_DOWN", wire);
    const bool attacks = str(*c, "target", "monster") == "monster";
    Json result = attacks ? attack(*s, *c, now, index) : support(*s, *c, now, target);
    if (str(result, "status") == "OK") {
        const bool heals = num(*c, "regenPct") || num(*c, "partyHealPct") > 0 || flag(*c, "healCatch") || flag(*c, "revive") ||
                           num(*c, "soloHealPct") > 0 || num(*c, "selfHealPct") > 0;
        emit("CastLanded", {{"byId", id},
                            {"cardWireId", wire},
                            {"element", str(*c, "element", "none")},
                            {"attack", attacks},
                            {"weaknessHit", attacks && flag(result, "weaknessHit")},
                            {"kills", attacks ? num(result, "kills") : 0},
                            {"heal", heals}});
    }
    return result;
}
Json Room::attack(Seat& s, const Json& c, Time now, int index) {
    const int wire = num(c, "wireId");
    if (cleared)
        return outcome("NO_TARGET", wire);
    vector<int> targets;
    for (int i = 0; i < int(monsters.size()); ++i)
        if (monsters[i].hp > 0)
            targets.push_back(i);
    if (targets.empty())
        return outcome("NO_TARGET", wire);
    int primary = std::find(targets.begin(), targets.end(), index) == targets.end() ? targets.front() : index;
    if (flag(c, "targetsAll"))
        index = -1;
    else {
        if (std::find(targets.begin(), targets.end(), index) == targets.end())
            index = targets.front();
        targets = {index};
    }
    if (!pay(s, c, now))
        return outcome("NO_POWER", wire);
    Json o = outcome("OK", wire);
    o["monsterIndex"] = index;
    o["damage"] = 0;
    o["kills"] = 0;
    o["combos"] = Json::array();
    for (int i : targets)
        hitMonster(i, s, c, now, o, nullptr, i == primary);
    auto& hit = o["combos"];
    if (std::find(hit.begin(), hit.end(), "STEAM_BURST") != hit.end()) {
        int dealt = 0, kills = 0;
        vector<int> deaths;
        for (auto& m : monsters)
            if (m.hp > 0) {
                int damage = min(m.hp, num(balance.at("combo"), "steamBurstDamage"));
                m.hp -= damage;
                dealt += damage;
                if (!m.hp) {
                    ++kills;
                    addPoints(killPoints(m, now));
                    deaths.push_back(int(&m - monsters.data()));
                }
            }
        credit(s.id, dealt);
        o["damage"] = num(o, "damage") + dealt;
        o["kills"] = num(o, "kills") + kills;
        emit("Splash", {{"byId", s.id}, {"damage", dealt}, {"kills", kills}});
        for (int death : deaths)
            emit("MonsterDied", {{"monsterIndex", death}, {"byId", s.id}, {"cause", "splash"}});
    }
    for (size_t i = 0; i < hit.size(); ++i) {
        ++combos;
        addPoints(num(balance.at("scoring"), "combo"));
    }
    o["combo"] = !hit.empty();
    o["killed"] = num(o, "kills") > 0;
    if (int pct = num(c, "partyHealPct"); pct > 0)
        for (auto& member : seats)
            if (!member.dead)
                heal(member, pct, s.id, {});
    checkClear(now);
    return o;
}
std::pair<string, bool> Room::weakness(const Monster& m, Time now) const {
    auto& weak = balance.at("weakness");
    const Json* ws = &array(*m.def, "weaknesses");
    if (ws->empty())
        ws = &find_def(balance.at("wings"), str(*m.def, "wing"))->at("weaknesses");
    Time glow = ms(weak, "glowMs"), slot = glow + ms(weak, "darkMs"), period = slot * Time(ws->size());
    Time phase = (now - m.cycle) % period;
    if (phase < 0)
        phase += period;
    return {ws->at(phase / slot).get<string>(), phase % slot < glow};
}
void Room::hitMonster(int i, Seat& s, const Json& c, Time now, Json& o, bool *backstabbed, bool primary) {
    auto& m = monsters[i];
    const auto& combo = balance.at("combo");
    const auto& weak = balance.at("weakness");
    const auto& fx = balance.at("effects");
    const auto element = str(c, "element");
    const auto w = weakness(m, now);
    auto other = [&](const optional<Setup>& setup) {
        return setup && setup->by != s.id && now - setup->at <= ms(combo, "windowMs");
    };
    bool weaknessHit = flag(c, "alwaysWeakness") || (element == w.first && w.second);
    bool shatterCombo = now < m.freezeUntil && element == "physical" && other(m.frozenBy);
    bool shatter = now < m.freezeUntil && element == "physical" && (shatterCombo || flag(c, "shatters"));
    bool toxic = element == "fire" && m.poison && now <= m.poison->until && m.poison->by != s.id &&
                 now - m.poison->at <= ms(combo, "windowMs");
    bool judgment = m.markPct > 0 && other(m.mark);
    if (shatterCombo)
        o["combos"].push_back("SHATTER");
    if (element == "fire" && other(m.ice))
        o["combos"].push_back("STEAM_BURST");
    if (toxic)
        o["combos"].push_back("TOXIC_FLARE");
    if (judgment)
        o["combos"].push_back("JUDGMENT");
    int base = num(c, "damage");
    Time numerator = Time(base) * num(profile(), "playerDamagePct", 100) *
                     (weaknessHit ? num(weak, "multiplier") * 100 : num(weak, "resistPct", 100));
    Time denominator = 10000;
    if (shatter)
        numerator *= num(combo, "shatterMultiplier");
    if (flag(c, "backstab") && m.lastAttack && m.lastAttack->by != s.id &&
        now - m.lastAttack->at <= ms(fx, "backstabWindowMs")) {
        numerator *= 2;
        if (backstabbed) *backstabbed = true;
    }
    if (m.markPct && base > 0) {
        numerator *= 100 + (judgment ? num(combo, "judgmentPct") : m.markPct);
        denominator *= 100;
        m.markPct = 0;
        m.mark.reset();
    }
    int damage = max(base > 0 ? 1 : 0, int(numerator / denominator));
    if (toxic) {
        const auto& p = *m.poison;
        if (p.next <= p.until)
            damage +=
                p.perTick * int(max<Time>(0, 1 + (p.until - max(p.next, now)) / ms(fx, "poisonTickMs")));
        m.poison.reset();
    }
    damage += m.chains.land(cards::Effect::read(c, fx), now, primary);
    if (flag(c, "siphon")) {
        int gain = min(s.maxHp - s.hp, min(damage, m.hp));
        s.hp += gain;
        credit(s.id, 0, gain);
    }
    credit(s.id, min(damage, m.hp));
    m.hp = max(0, m.hp - damage);
    if (shatter) {
        m.freezeUntil = 0;
        m.frozenBy.reset();
        o["shattered"] = true;
    }
    if (m.hp > 0) {
        Setup by{s.id, now};
        if (ms(c, "freezeMs") > 0) {
            m.freezeUntil = max(m.freezeUntil, now + ms(c, "freezeMs"));
            m.frozenBy = by;
            o["froze"] = true;
        }
        if (element == "ice")
            m.ice = by;
        if (num(c, "poisonPerTick") > 0)
            m.poison = Poison{s.id, now, now + ms(fx, "poisonTickMs"), now + ms(c, "poisonMs"),
                              num(c, "poisonPerTick")};
        if (num(c, "markPct") > 0) {
            m.markPct = num(c, "markPct");
            m.mark = by;
        }
    } else {
        o["kills"] = num(o, "kills") + 1;
        addPoints(killPoints(m, now));
        emit("MonsterDied", {{"monsterIndex", i}, {"byId", s.id}, {"cause", "card"}});
    }
    o["damage"] = num(o, "damage") + damage;
    if (weaknessHit) {
        o["weaknessHit"] = true;
        addPoints(num(balance.at("scoring"), "weaknessHit"));
    }
}
Json Room::support(Seat& s, const Json& c, Time now, optional<string> wanted) {
    int wire = num(c, "wireId");
    const auto& mode = str(c, "target");
    optional<string> id = mode == "self" ? s.id : mode == "allyOrSelf" ? wanted.value_or(s.id) : wanted;
    auto target = id ? seat(*id) : nullptr;
    if (!target || (mode == "ally" && id == s.id))
        return outcome("NO_TARGET", wire);
    bool catchDown = flag(c, "healCatch") && target->unconscious();
    if (target->dead || (!catchDown && flag(c, "revive") != target->unconscious()))
        return outcome("NO_TARGET", wire);
    auto effect = cards::Effect::read(c, balance.at("effects"));
    int payment = effect.payment(s.maxHp);
    if (payment && (payment >= s.hp || power(s, now) >= num(balance.at("power"), "max") * 1000))
        return outcome("NO_TARGET", wire);
    auto eligible = [&](Seat& member) {
        return member.up() && (effect.party || &member == target) && member.protection.accepts(effect);
    };
    if (effect.regen && std::none_of(seats.begin(), seats.end(), eligible))
        return outcome("NO_TARGET", wire);
    if (!pay(s, c, now))
        return outcome("NO_POWER", wire);
    s.hp -= payment;
    for (auto& member : seats) if (eligible(member)) {
        // Away clocks resume by shifting pending ticks by the full absence.
        // Start a new or stronger heal at the frozen time, including party casts.
        const Time applied = effect.regen && member.away ? member.awaySince : now;
        member.protection.apply(effect, applied, member.hp * 2 < member.maxHp);
        if (effect.regen) member.protection.source = s.id;
    }
    if (num(c, "selfHealPct")) heal(s, num(c, "selfHealPct"), s.id, {});
    auto& h = balance.at("heal");
    Json o = outcome("OK", wire);
    o["targetPlayerId"] = *id;
    if (catchDown) {
        heal(*target, num(h, "catchPct"), s.id, "CAUGHT");
        return o;
    }
    if (flag(c, "healCatch") && s.id == *id) {
        heal(s, num(c, "soloHealPct"), s.id, {});
        return o;
    }
    if (ms(c, "blockMs") > 0)
        target->block = now + ms(c, "blockMs");
    if (ms(c, "dodgeMs") > 0)
        target->dodge = now + ms(c, "dodgeMs");
    if (ms(c, "tauntMs") > 0)
        target->taunt = now + ms(c, "tauntMs");
    if (ms(c, "guardMs") > 0) {
        target->guard = s.id;
        target->guardUntil = now + ms(c, "guardMs");
    }
    if (int gift = num(c, "powerGift"); gift > 0) {
        target->power = rr_power_gain(power(*target, held(now)), num(balance.at("power"), "max"), gift);
        target->anchor = held(now);
    }
    if (flag(c, "revive")) {
        target->hp = max(1, target->maxHp * num(raid(), "reviveHpPct") / 100);
        target->unconsciousUntil = 0;
        credit(s.id, 0, target->hp, s.id != *id);
        emit("HeroUp", {{"id", *id}, {"revivedBy", s.id}});
    }
    if (flag(c, "healCatch")) {
        o["catchId"] = nextCatch;
        heals.push_back({nextCatch, s.id, *id, now + ms(h, "windowMs") + ms(h, "graceMs")});
        emit("CatchPrompt",
             {{"catchId", nextCatch++}, {"fromId", s.id}, {"toId", *id}, {"windowMs", ms(h, "windowMs")}});
    }
    return o;
}
int Room::heal(Seat& target, int pct, optional<string> from, optional<string> quality) {
    if (target.dead)
        return 0;
    bool down = target.unconscious();
    int before = max(0, target.hp);
    target.hp = min(target.maxHp, before + max(1, target.maxHp * pct / 100));
    int amount = target.hp - before;
    if (from)
        credit(*from, 0, amount, down && *from != target.id);
    if (down) {
        target.unconsciousUntil = 0;
        emit("HeroUp", {{"id", target.id}, {"revivedBy", nullable(from)}});
    }
    emit("Healed", {{"fromId", from.value_or(target.id)},
                    {"toId", target.id},
                    {"amount", amount},
                    {"quality", nullable(quality)}});
    return amount;
}
int Room::resolve(Heal h, const string& quality) {
    heals.erase(std::remove_if(heals.begin(), heals.end(), [&](auto& x) { return x.id == h.id; }),
                heals.end());
    auto target = seat(h.to);
    return target ? heal(*target,
                         num(balance.at("heal"), quality == "PERFECT"  ? "perfectPct"
                                                 : quality == "CAUGHT" ? "catchPct"
                                                                       : "missPct"),
                         h.from, quality)
                  : 0;
}
Json Room::useItem(Seat& s, const Json& item, optional<string> id, Time now) {
    int wire = num(item, "wireId");
    if (!s.up())
        return outcome("KNOCKED_DOWN", wire);
    auto it = std::find(s.belt.begin(), s.belt.end(), wire);
    if (it == s.belt.end())
        return outcome("INVALID", wire);
    auto target = seat(id.value_or(s.id));
    if (!target || target->dead || (!target->up() && num(item, "healPct") <= 0))
        return outcome("NO_TARGET", wire);
    s.belt.erase(it);
    if (int pct = num(item, "healPct"); pct > 0)
        heal(*target, pct, s.id, {});
    if (flag(item, "refillPower")) {
        target->power = num(balance.at("power"), "max") * 1000;
        target->anchor = held(now);
    }
    emit("ItemUsed", {{"byId", s.id}, {"toId", target->id}, {"itemWireId", wire}});
    auto o = outcome("OK", wire);
    o["targetPlayerId"] = target->id;
    return o;
}
bool Room::claim(Seat& s, int id) {
    if (over() || !s.up() || int(s.belt.size()) >= num(raid(), "beltSlots"))
        return false;
    for (auto& item : items)
        if (item.id == id && !item.owner) {
            item.owner = s.id;
            int wire = num(*item.def, "wireId");
            s.belt.push_back(wire);
            int before = score;
            addPoints(num(balance.at("scoring"), "loot"));
            emit("LootClaimed", {{"lootId", id}, {"itemWireId", wire}, {"playerId", s.id}});
            if (results && !results->last) {
                int gained = score - before;
                initialScore += gained;
                for (auto key : {"roomPoints", "score"})
                    results->values[key] = num(results->values, key) + gained;
                emit("ResultsUpdated", {{"roomIndex", roomIndex}});
            }
            return true;
        }
    return false;
}
void Room::credit(const string& id, int d, int h, int v) {
    if (auto s = seat(id))
        for (auto p : {&s->room, &s->run}) {
            p->damage += d;
            p->healing += h;
            p->saves += v;
        }
}
void Room::tickPoison(int index, Time now) {
    auto& m = monsters[index];
    if (!m.poison)
        return;
    auto& p = *m.poison;
    const string by = p.by;
    int before = m.hp;
    while (m.hp > 0 && p.next <= now && p.next <= p.until) {
        m.hp = max(0, m.hp - p.perTick);
        p.next += ms(balance.at("effects"), "poisonTickMs");
    }
    if (before != m.hp) {
        credit(p.by, before - m.hp);
        emit("PoisonTick", {{"monsterIndex", index}, {"damage", before - m.hp}, {"killed", m.hp == 0}});
        if (!m.hp) {
            addPoints(killPoints(m, now));
            emit("MonsterDied", {{"monsterIndex", index}, {"byId", by}, {"cause", "poison"}});
        }
    }
    if (!m.hp || p.next > p.until)
        m.poison.reset();
}
int Room::killPoints(const Monster& m, Time now) const {
    const auto& s = balance.at("scoring");
    auto tier = str(*m.def, "tier");
    if (tier == "boss")
        return max(num(s, "bossKillFloor"),
                   num(s, "bossKill") -
                       num(s, "bossKillPerSecond") * int(max<Time>(0, now - startTime) / 1000));
    return num(s, tier == "elite" ? "eliteKill" : "monsterKill");
}
} // namespace raid
