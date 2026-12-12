#include "rrrules.h"
#include <algorithm>
#include <cmath>
#include <limits>
#include <memory>
#include <vector>

namespace {
// Saturation keeps values received from the wire within a signed HP or timestamp.
int32_t bounded(int64_t n) {
    return static_cast<int32_t>(std::clamp<int64_t>(n, 0, INT32_MAX));
}
int64_t after(int64_t now, int64_t duration) {
    return duration > 0 && now > INT64_MAX - duration ? INT64_MAX : now + duration;
}
}

struct rr_arena_hero {
    rr_arena_config config;
    std::vector<rr_arena_card> cards;
    std::vector<int32_t> deck, order, weaknesses;
    int32_t hp, power, mark = 0, damage_dealt = 0, weakness_hits = 0;
    int32_t before_ko = 0, heal_while_down = 0, poison = 0;
    int64_t start, anchor, block = 0, dodge = 0, reflect = 0, next_poison = 0, poison_end = 0;

    rr_arena_hero(const rr_arena_config &c, const rr_arena_card *all, int count, const int32_t *d, int n,
                  const int32_t *w, int nw, int64_t at)
        : config(c), cards(all, all + count), deck(d, d + n), order(deck), weaknesses(w, w + nw),
          hp(c.hp), power(c.starting_power * 1000), start(at), anchor(at) {}

    const rr_arena_card *find(int32_t id) const {
        auto i = std::find_if(cards.begin(), cards.end(), [id](const auto &c) { return c.id == id; });
        return i == cards.end() ? nullptr : &*i;
    }
    int32_t available(int64_t now) const {
        const int32_t cap = config.max_power * 1000;
        if (now <= anchor || config.refill_per_second == 0) return power;
        const uint64_t elapsed = static_cast<uint64_t>(now) - static_cast<uint64_t>(anchor);
        const int32_t refill = config.refill_per_second;
        if (elapsed > static_cast<uint64_t>((cap - power) / refill)) return cap;
        return power + static_cast<int32_t>(elapsed) * refill;
    }
    std::pair<int32_t, bool> weakness(int64_t now) const {
        const auto slot = config.glow_ms + config.dark_ms;
        const auto period = slot * static_cast<int64_t>(weaknesses.size());
        auto mod = [period](int64_t x) { auto r = x % period; return r < 0 ? r + period : r; };
        auto t = mod(mod(now) - mod(start));
        return {weaknesses[static_cast<size_t>(t / slot)], t % slot < config.glow_ms};
    }
    void lose(int32_t damage) {
        if (damage <= 0 || hp == 0) return;
        if (damage >= hp) before_ko = hp;
        hp = std::max(0, hp - damage);
    }
    void heal(int32_t pct) {
        if (hp > 0 && pct > 0)
            hp = static_cast<int32_t>(std::min<int64_t>(config.hp, hp + std::max<int64_t>(1, int64_t(config.hp) * pct / 100)));
    }
};

rr_arena_hero *rr_arena_create(const rr_arena_config *c, const rr_arena_card *cards, int32_t nc,
                               const int32_t *deck, int32_t nd, const int32_t *w, int32_t nw, int64_t start) {
    if (!c || !cards || nc <= 0 || !deck || nd <= 0 || !w || nw <= 0 || c->hp <= 0 ||
        c->hand_size <= 0 || c->max_power < 0 || c->max_power > INT32_MAX / 1000 || c->starting_power < 0 ||
        c->starting_power > c->max_power || c->refill_per_second < 0 || c->glow_ms <= 0 ||
        c->dark_ms < 0 || c->glow_ms > INT64_MAX / nw - c->dark_ms || c->poison_tick_ms <= 0) return nullptr;
    try {
        auto hero = std::make_unique<rr_arena_hero>(*c, cards, nc, deck, nd, w, nw, start);
        for (int id : hero->deck) if (!hero->find(id)) return nullptr;
        return hero.release();
    } catch (...) { return nullptr; }
}
void rr_arena_destroy(rr_arena_hero *h) { delete h; }

int32_t rr_arena_tick(rr_arena_hero *h, int64_t now) {
    if (h->hp == 0) h->poison = 0;
    if (h->next_poison > h->poison_end) h->poison = 0;
    if (!h->poison || h->next_poison > std::min(now, h->poison_end)) return 0;
    // Compute due ticks in constant time, preserving the HP just before the lethal tick.
    auto elapsed = uint64_t(std::min(now, h->poison_end)) - uint64_t(h->next_poison);
    auto lethal = (int64_t(h->hp) + h->poison - 1) / h->poison;
    auto due_before_last = elapsed / uint64_t(h->config.poison_tick_ms);
    int32_t before = h->hp;
    if (due_before_last >= static_cast<uint64_t>(lethal - 1)) {
        h->hp -= static_cast<int32_t>((lethal - 1) * h->poison);
        h->lose(h->hp);
        h->poison = 0;
    } else {
        auto ticks = static_cast<int64_t>(due_before_last + 1);
        h->lose(static_cast<int32_t>(ticks * h->poison));
        auto remaining = uint64_t(h->poison_end) - uint64_t(h->next_poison);
        if (static_cast<uint64_t>(ticks) > remaining / uint64_t(h->config.poison_tick_ms)) h->poison = 0;
        else h->next_poison = static_cast<int64_t>(uint64_t(h->next_poison) + uint64_t(ticks) * uint64_t(h->config.poison_tick_ms));
    }
    return before - h->hp;
}
rr_arena_view rr_arena_snapshot(rr_arena_hero *h, int64_t now) {
    rr_arena_tick(h, now);
    auto [element, glowing] = h->weakness(now);
    return {h->hp, h->config.hp, h->available(now), element, glowing && h->hp > 0,
            h->hp > 0 && (now < h->block || now < h->dodge), h->hp > 0 && now < h->reflect,
            h->poison != 0, h->mark > 0, h->damage_dealt, h->weakness_hits};
}
int32_t rr_arena_hand(const rr_arena_hero *h, int32_t *out, int32_t capacity) {
    int n = std::min(h->config.hand_size, static_cast<int32_t>(h->order.size()));
    if (out && capacity >= n) std::copy_n(h->order.begin(), n, out);
    return n;
}
int32_t rr_arena_attack(const rr_arena_hero *h, int32_t card) {
    auto c = h->find(card);
    return c && c->attack;
}
rr_hero_cast_status rr_arena_cast(rr_arena_hero *h, int32_t id, int64_t now, int32_t pay_only) {
    rr_arena_tick(h, now);
    auto card = h->find(id);
    auto end = h->order.begin() + rr_arena_hand(h, nullptr, 0);
    if (!h->hp || !card || std::find(h->order.begin(), end, id) == end) return RR_CAST_INVALID;
    int64_t remaining = h->available(now) - int64_t(card->cost) * 1000;
    if (remaining < 0) return RR_CAST_NO_POWER;
    h->power = static_cast<int32_t>(remaining);
    h->anchor = now;
    h->order.erase(std::remove(h->order.begin(), h->order.end(), id), h->order.end());
    h->order.push_back(id);
    if (!pay_only) {
        if (!card->attack) {
            if (card->block_ms > 0) h->block = after(now, card->block_ms);
            if (card->dodge_ms > 0) h->dodge = after(now, card->dodge_ms);
            if (card->taunt_ms > 0) h->reflect = after(now, card->taunt_ms);
            h->heal(card->self_heal_pct + card->solo_heal_pct);
        }
        h->heal(card->party_heal_pct);
    }
    return RR_CAST_OK;
}
int32_t rr_arena_weak_to(const rr_arena_hero *h, int32_t id, int64_t now) {
    auto c = h->find(id);
    auto [element, glowing] = h->weakness(now);
    return c && (c->always_weak || (glowing && element == c->element));
}
rr_arena_hit rr_arena_land(rr_arena_hero *h, int32_t id, float multiplier, int64_t now, int32_t override_weak) {
    rr_arena_tick(h, now);
    auto c = h->find(id);
    if (!h->hp || !c || !c->attack) return {0, 0, !h->hp, 0, 0};
    if (now < h->dodge || now < h->block) {
        (now < h->dodge ? h->dodge : h->block) = 0;
        return {0, 0, 0, 1, 0};
    }
    bool weak = override_weak < 0 ? rr_arena_weak_to(h, id, now) != 0 : override_weak != 0;
    int damage = bounded(int64_t(c->damage) * (weak ? h->config.weakness_multiplier : 1));
    if (h->mark > 0 && c->damage > 0) {
        damage = bounded(int64_t(damage) * (100LL + h->mark) / 100);
        h->mark = 0;
    }
    const float scaled = damage * std::clamp(multiplier, 0.0f, 3.0f);
    damage = std::isnan(scaled) ? 0 : bounded(static_cast<int64_t>(scaled));
    int reflected = 0;
    if (now < h->reflect) {
        reflected = bounded(int64_t(damage) * h->config.reflect_pct / 100);
        damage -= reflected;
        h->reflect = 0;
    }
    h->lose(damage);
    if (h->hp > 0) {
        if (c->mark_pct > 0) h->mark = c->mark_pct;
        if (c->poison_per_tick > 0) {
            h->poison = c->poison_per_tick;
            h->next_poison = after(now, h->config.poison_tick_ms);
            h->poison_end = after(now, c->poison_ms);
        }
    }
    return {damage, weak, !h->hp, 0, reflected};
}
void rr_arena_record(rr_arena_hero *h, int32_t id, const rr_arena_hit *hit, int64_t now) {
    rr_arena_tick(h, now);
    h->damage_dealt = bounded(int64_t(h->damage_dealt) + hit->damage);
    if (hit->weak) ++h->weakness_hits;
    auto c = h->find(id);
    if (c && c->siphon) {
        if (h->hp == 0) h->heal_while_down = bounded(int64_t(h->heal_while_down) + hit->damage);
        else h->hp = std::min(h->config.hp, bounded(int64_t(h->hp) + hit->damage));
    }
    h->lose(hit->reflected);
}
void rr_arena_void_knockout(rr_arena_hero *h) {
    if (!h->hp && h->before_ko > 0) h->hp = std::min(h->config.hp, bounded(int64_t(h->before_ko) + h->heal_while_down));
    h->heal_while_down = 0;
}
void rr_arena_void_blow(rr_arena_hero *h, int32_t damage, int32_t weak) {
    h->damage_dealt = bounded(int64_t(h->damage_dealt) - damage);
    if (weak && h->weakness_hits > 0) --h->weakness_hits;
}
void rr_arena_knockout(rr_arena_hero *h, int64_t now) { rr_arena_tick(h, now); h->lose(h->hp); }
int32_t rr_arena_heal(rr_arena_hero *h, int32_t pct, int64_t now) {
    rr_arena_tick(h, now);
    int before = h->hp;
    h->heal(pct);
    return h->hp - before;
}
void rr_arena_shield(rr_arena_hero *h, int64_t duration, int64_t now) {
    rr_arena_tick(h, now);
    if (h->hp && duration > 0) h->block = after(now, duration);
}
int32_t rr_arena_gift(rr_arena_hero *h, int32_t points, int64_t now) {
    rr_arena_tick(h, now);
    if (!h->hp) return 0;
    int before = h->available(now);
    h->power = std::min(h->config.max_power * 1000, bounded(before + int64_t(points) * 1000));
    h->anchor = now;
    return (h->power - before + 500) / 1000;
}
int32_t rr_arena_revive(rr_arena_hero *h, int32_t pct, int64_t now) {
    if (h->hp) return 0;
    h->hp = static_cast<int>(std::clamp<int64_t>(int64_t(h->config.hp) * pct / 100, 1, h->config.hp));
    h->power = 0; h->anchor = now;
    h->order = h->deck;
    h->poison = h->mark = h->before_ko = h->heal_while_down = 0;
    h->block = h->dodge = h->reflect = 0;
    return h->hp;
}

#include "rrarena_arrays.h"

rr_arena_hero *rr_arena_from_arrays(const int64_t *c, int32_t cs, const int64_t *a, int32_t as,
                                    const int32_t *deck, int32_t nd, const int32_t *w, int32_t nw, int64_t start) {
    if (!c || cs != RR_CONFIG_FIELDS || !a || as <= 0 || as % RR_CARD_FIELDS) return nullptr;
    rr_arena_config config{int(c[0]), int(c[1]), int(c[2]), int(c[3]), int(c[4]), int(c[5]), int(c[6]), c[7], c[8], c[9]};
    try {
        std::vector<rr_arena_card> cards;
        cards.reserve(as / RR_CARD_FIELDS);
        for (int i = 0; i < as; i += RR_CARD_FIELDS) {
            auto p = a + i;
            cards.push_back({int(p[0]), int(p[1]), int(p[2]), int(p[3]), int(p[4]), int(p[5]), int(p[6]), int(p[7]),
                             int(p[8]), int(p[9]), int(p[10]), int(p[11]), p[12], p[13], p[14], p[15]});
        }
        return rr_arena_create(&config, cards.data(), int(cards.size()), deck, nd, w, nw, start);
    } catch (...) { return nullptr; }
}
void rr_arena_view_fields(rr_arena_hero *hero, int64_t now, int32_t out[RR_VIEW_FIELDS]) {
    auto v = rr_arena_snapshot(hero, now);
    const int32_t fields[]{v.hp, v.max_hp, v.power_milli, v.weakness, v.glowing, v.shielded, v.reflecting,
                           v.poisoned, v.marked, v.damage_dealt, v.weakness_hits};
    std::copy_n(fields, RR_VIEW_FIELDS, out);
}
void rr_arena_hit_fields(rr_arena_hero *h, int32_t card, float multiplier, int64_t now, int32_t weak, int32_t out[RR_HIT_FIELDS]) {
    auto v = rr_arena_land(h, card, multiplier, now, weak);
    const int32_t fields[]{v.damage, v.weak, v.knocked_out, v.blocked, v.reflected};
    std::copy_n(fields, RR_HIT_FIELDS, out);
}
int32_t rr_arena_hp(const rr_arena_hero *h) { return h->hp; }
int32_t rr_arena_damage(const rr_arena_hero *h) { return h->damage_dealt; }
int32_t rr_arena_weakness_hits(const rr_arena_hero *h) { return h->weakness_hits; }
void rr_arena_record_damage(rr_arena_hero *h, int32_t card, int32_t damage, int32_t weak, int32_t reflected, int64_t now) {
    rr_arena_hit hit{damage, weak, 0, 0, reflected};
    rr_arena_record(h, card, &hit, now);
}

// A room owns its heroes independently of the caller's handles.
rr_arena_hero *rr_clone_hero(const rr_arena_hero *h) { return new rr_arena_hero(*h); }

const rr_arena_card *rr_hero_card(const rr_arena_hero *h, int32_t id) { return h->find(id); }
