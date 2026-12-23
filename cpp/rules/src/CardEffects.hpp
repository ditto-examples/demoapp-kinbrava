#pragma once
#include <algorithm>
#include <cstdint>
#include <map>
#include <string>

namespace cards {
using Time = int64_t;
struct Effect {
    std::string setup, spend, alternate;
    int bonus = 0, altBonus = 0, ward = 0, lowWard = 0, regen = 0, ticks = 0;
    int returnCap = 0, hpCost = 0, gift = 0, hitBonus = 0;
    Time reflectMs = 0, wardMs = 0, interval = 0, setupMs = 0;
    bool primaryOnly = false, party = false, cleanse = false;

    template<class Json> static Effect read(const Json& c, const Json& fx, bool solo = false) {
        Effect e;
        e.setup = c.value("setup", "");
        e.spend = c.value("spend", "");
        e.alternate = c.value("spendAlt", "");
        e.bonus = c.value("bonus", 0);
        e.altBonus = c.value("bonusAlt", 0);
        e.hitBonus = c.value("hitBonus", 0);
        e.primaryOnly = c.value("primaryOnly", false);
        e.party = !solo && c.value("party", false);
        e.ward = c.value("ward", 0);
        e.lowWard = c.value("lowWard", 0);
        e.wardMs = fx.value("wardMs", 0);
        e.setupMs = fx.value("setupMs", 0);
        e.interval = fx.value("regenTickMs", 0);
        e.regen = c.value("regenPct", 0);
        e.ticks = c.value("regenTicks", 0);
        e.reflectMs = c.value("reflectMs", 0);
        e.returnCap = c.value("returnCap", 0);
        e.cleanse = c.value("cleanse", false);
        e.hpCost = c.value("hpCostPct", 0);
        if (e.hpCost) e.gift = c.value("powerGift", 0);
        if (solo) {
            if (int n = c.value("soloWard", 0)) e.ward = n;
            if (int n = c.value("soloTicks", 0)) e.ticks = n;
            if (int n = c.value("soloReflectMs", 0)) e.reflectMs = n;
            e.cleanse |= c.value("soloCleanse", false);
        }
        return e;
    }
    int payment(int maxHp) const { return hpCost ? std::max(1, maxHp * hpCost / 100) : 0; }
};

struct Chains {
    std::map<std::string, Time> until;
    // Hunter’s Mark is shared by all attackers and survives payoff cards.
    Time huntUntil = 0;
    int perHit = 0;
    std::string label(Time now) const {
        std::string text;
        if (now < huntUntil)
            text = "Hunt +" + std::to_string(perHit) + " " + std::to_string((huntUntil - now + 999) / 1000) + "s";
        for (const auto& [name, end] : until) {
            if (end <= now) continue;
            if (!text.empty()) text += " ";
            text += name + " " + std::to_string((end - now + 999) / 1000) + "s";
        }
        return text;
    }
    int land(const Effect& e, Time now, bool primary) {
        auto consume = [&](const auto& name) {
            auto i = until.find(name);
            if (i == until.end() || now >= i->second) return false;
            until.erase(i);
            return true;
        };
        int bonus = consume(e.spend) ? e.bonus : consume(e.alternate) ? e.altBonus : 0;
        if (now < huntUntil) bonus += perHit;
        if (e.hitBonus > 0) {
            perHit = e.hitBonus;
            huntUntil = now + e.setupMs;
        }
        if (!e.setup.empty() && (primary || !e.primaryOnly)) {
            if (e.setup == "Kick") until.erase("Palm");
            if (e.setup == "Palm") until.erase("Kick");
            until[e.setup] = now + e.setupMs;
        }
        return bonus;
    }
};

struct Protection {
    Time wardEnd = 0, reflectEnd = 0, next = 0, interval = 0;
    int ward = 0, cap = 0, regen = 0, ticks = 0;
    std::string source;

    bool accepts(const Effect& e) const { return !e.regen || !ticks || regen <= e.regen; }
    void apply(const Effect& e, Time now, bool low) {
        if (e.ward) {
            ward = low && e.lowWard ? e.lowWard : e.ward;
            wardEnd = now + e.wardMs;
        }
        if (e.reflectMs) {
            cap = e.returnCap;
            reflectEnd = now + e.reflectMs;
        }
        if (e.regen && accepts(e)) {
            if (!ticks || regen != e.regen) next = now + e.interval;
            interval = e.interval;
            ticks = e.ticks;
            regen = e.regen;
        }
    }
    int takeTick() {
        --ticks;
        next += interval;
        return regen;
    }
    int protect(int& damage, Time now, int percent) {
        if (ward && now < wardEnd) {
            damage = std::max(0, damage - ward);
            ward = 0;
        }
        if (now >= reflectEnd || !damage) return 0;
        reflectEnd = 0;
        int returned = cap ? std::min(damage, cap) : int(int64_t(damage) * percent / 100);
        damage -= returned;
        return returned;
    }
};
}
