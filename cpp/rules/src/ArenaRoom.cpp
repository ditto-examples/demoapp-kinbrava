#include "rrarena_room.h"
#include "rrarena_arrays.h"
#include <algorithm>
#include <array>
#include <deque>
#include <memory>
#include <optional>
#include <vector>

const rr_arena_card *rr_hero_card(const rr_arena_hero *, int32_t);
rr_arena_hero *rr_clone_hero(const rr_arena_hero *hero);

namespace {
struct Seat {
    std::unique_ptr<rr_arena_hero, decltype(&rr_arena_destroy)> hero{nullptr, rr_arena_destroy};
    int guard = -1, poisoner = -1, poison_damage = 0;
    int64_t guard_until = 0;
    bool reported = false;
    std::vector<int32_t> last_hand, ages;
    std::optional<int64_t> bot_cast;
};
}
struct rr_arena_room {
    rr_room_config config;
    std::vector<rr_room_card> cards;
    std::vector<Seat> seats;
    uint32_t bots;
    int64_t start, now, end;
    rr_room_result result{};
    std::deque<rr_room_event> events;

    rr_arena_room(rr_room_config c, rr_arena_hero *const *heroes, int count, const rr_room_card *all,
                  int card_count, uint32_t mask, int64_t at)
        : config(c), cards(all, all + card_count), seats(count), bots(mask), start(at), now(at), end(at + c.duration) {
        for (int i = 0; i < count; ++i) seats[i].hero.reset(rr_clone_hero(heroes[i]));
    }
    int size() const { return static_cast<int>(seats.size()); }
    bool valid(int s) const { return s >= 0 && s < size(); }
    int team(int s) const { return s < size() / 2 ? 0 : 1; }
    int partner(int s) const { return size() == 4 ? s ^ 1 : -1; }
    rr_arena_hero *hero(int s) const { return seats[s].hero.get(); }
    bool down(int s) const { return rr_arena_hp(hero(s)) == 0; }
    bool opponent(int s, int t) const { return valid(t) && team(s) != team(t) && !down(t); }
    int damage(int s) const { return rr_arena_damage(hero(s)) + seats[s].poison_damage; }
    bool guarded(int s) const {
        auto &seat = seats[s];
        return valid(seat.guard) && seat.guard_until > (result.ended ? result.at : now) && !down(seat.guard) && !down(s);
    }
    void check_ko(int s, int64_t at) {
        if (down(s) && !seats[s].reported) {
            seats[s].reported = true;
            rr_room_event e{}; e.kind = 5; e.target = s; e.at = at; events.push_back(e);
        }
    }
    const rr_room_card *card(int id) const {
        auto i = std::find_if(cards.begin(), cards.end(), [id](const auto &c) { return c.hero.id == id; });
        return i == cards.end() ? nullptr : &*i;
    }
    void finish(int winner, int reason, int64_t at) { result = {1, winner, reason, at}; rr_room_event e{}; e.kind = 6; events.push_back(e); }
    void tick(int64_t time) {
        if (result.ended) return;
        now = std::max(time, now);
        const auto at = std::min(end, now);
        std::array<int64_t,2> hp{}, max{}, dealt{};
        for (int s = 0; s < size(); ++s) {
            int poison = rr_arena_tick(hero(s), at);
            if (poison > 0) {
                rr_room_event e{}; e.kind = 3; e.target = s; e.damage = poison; events.push_back(e);
                int source = seats[s].poisoner;
                if (valid(source)) seats[source].poison_damage += poison;
            }
            check_ko(s, at);
            auto v = rr_arena_snapshot(hero(s), at);
            hp[team(s)] += v.hp;
            max[team(s)] += v.max_hp;
        }
        if ((hp[0] == 0) != (hp[1] == 0)) { finish(hp[0] == 0 ? 1 : 0, 1, at); return; }
        if (hp[0] && now < end) return;
        int64_t a = hp[0]*1000/max[0], b = hp[1]*1000/max[1];
        if (a != b) { finish(a > b ? 0 : 1, 2, at); return; }
        for (int s = 0; s < size(); ++s) dealt[team(s)] += damage(s);
        if (dealt[0] != dealt[1]) finish(dealt[0] > dealt[1] ? 0 : 1, 3, at);
        else finish(-1, 4, at);
    }
    void strike(int s, int t, const rr_room_card &card) {
        int hurt = t;
        float multiplier = 1;
        int weak = -1;
        if (guarded(t) && !rr_arena_snapshot(hero(t), now).shielded) {
            hurt = seats[t].guard;
            seats[t].guard = -1;
            weak = rr_arena_weak_to(hero(t), card.hero.id, now);
            multiplier = config.guard_damage_pct / 100.f;
        }
        auto hit = rr_arena_land(hero(hurt), card.hero.id, multiplier, now, weak);
        if (!hit.blocked && !hit.knocked_out && card.hero.poison_per_tick > 0) seats[hurt].poisoner = s;
        rr_arena_record(hero(s), card.hero.id, &hit, now);
        rr_room_event e{};
        e.kind = 1; e.caster = s; e.target = hurt; e.aimed = t; e.card = card.hero.id;
        e.damage = hit.damage; e.weak = hit.weak; e.blocked = hit.blocked; e.reflected = hit.reflected; e.knocked_out = hit.knocked_out;
        events.push_back(e);
        check_ko(hurt, now); check_ko(s, now);
    }
    bool team_down(int side) const {
        for (int s = 0; s < size(); ++s) if (team(s) == side && !down(s)) return false;
        return true;
    }
    int cast(int s, int id, int t, int64_t time) {
        tick(time);
        auto c = card(id);
        if (result.ended || !valid(s) || !c) return RR_CAST_INVALID;
        const int mate = partner(s);
        rr_room_event e{};
        e.caster = s; e.card = id; e.target = mate;
        if (c->hero.attack) {
            if (!opponent(s, t)) return 3;
            auto paid = rr_arena_cast(hero(s), id, now, 0);
            if (paid != RR_CAST_OK) return paid;
            if (valid(mate) && c->hero.party_heal_pct > 0) {
                e.healed = rr_arena_heal(hero(mate), c->hero.party_heal_pct, now);
                if (e.healed) { e.kind = 2; events.push_back(e); }
            }
            strike(s, t, *c);
            if (c->targets_all) for (int i = 0; i < size(); ++i) if (i != t && opponent(s, i)) strike(s, i, *c);
            if (team_down(team(t))) finish(team(s), 1, now);
            else if (team_down(team(s))) finish(team(t), 1, now);
            return RR_CAST_OK;
        }
        if ((size() == 4 && valid(t) && team(t) != team(s)) || (c->ally && (!valid(mate) || t != mate))) return 3;
        if (valid(mate) && t == mate && (c->ally || c->ally_or_self)) {
            if (bool(c->revive) != down(mate)) return 3;
            auto paid = rr_arena_cast(hero(s), id, now, 1);
            if (paid != RR_CAST_OK) return paid;
            e.kind = 2;
            if (c->revive) {
                e.revived = 1; e.healed = rr_arena_revive(hero(mate), config.revive_hp_pct, now);
                seats[mate].reported = false; seats[mate].poisoner = -1; seats[mate].guard = -1;
                for (auto &seat : seats) if (seat.guard == mate) seat.guard = -1;
            } else {
                e.healed = rr_arena_heal(hero(mate), c->hero.solo_heal_pct, now);
                if (c->hero.block_ms > 0) { rr_arena_shield(hero(mate), c->hero.block_ms, now); e.shielded = 1; }
                if (c->power_gift > 0) e.power = rr_arena_gift(hero(mate), c->power_gift, now);
                if (c->guard_ms > 0) { seats[mate].guard = s; seats[mate].guard_until = now + c->guard_ms; e.guarded = 1; }
            }
            events.push_back(e);
            return RR_CAST_OK;
        }
        auto paid = rr_arena_cast(hero(s), id, now, 0);
        if (paid == RR_CAST_OK) { e.kind = 4; e.target = s; events.push_back(e); }
        return paid;
    }
    static int share(rr_arena_view v) { return static_cast<int>(int64_t(v.hp)*1000/v.max_hp); }
    int target(int s, const rr_room_card &c) {
        if (c.hero.attack) {
            int best = -1;
            bool best_weak = false;
            int best_hp = 1001;
            for (int t = 0; t < size(); ++t) if (opponent(s, t)) {
                auto v = rr_arena_snapshot(hero(t), now);
                bool weak = v.glowing && v.weakness == c.hero.element;
                int hp = share(v);
                if (best < 0 || (weak && !best_weak) || (weak == best_weak && hp < best_hp)) {
                    best = t; best_weak = weak; best_hp = hp;
                }
            }
            return best;
        }
        int self = c.self || c.ally_or_self ? s : -1, p = partner(s);
        if (p < 0) return c.ally ? -1 : self;
        if (c.revive) return down(p) ? p : -1;
        if (down(p) || c.self) return self;
        auto mate = rr_arena_snapshot(hero(p), now), me = rr_arena_snapshot(hero(s), now);
        bool aimed = mate.glowing || share(mate) < share(me);
        bool support = false;
        if (c.hero.solo_heal_pct || c.heal_catch) support = share(mate) < 500 && share(mate) < share(me);
        else if (c.guard_ms) support = aimed && !guarded(p);
        else if (c.hero.block_ms) support = aimed && !mate.shielded;
        else if (c.power_gift) support = mate.power_milli < config.max_power * 500;
        return support ? p : self;
    }
    void bot(int s) {
        auto &seat = seats[s];
        if (down(s) || (seat.bot_cast && now - *seat.bot_cast < 1500)) return;
        auto me = rr_arena_snapshot(hero(s), now);
        std::vector<int32_t> hand(rr_arena_hand(hero(s), nullptr, 0));
        rr_arena_hand(hero(s), hand.data(), int(hand.size()));
        if (hand != seat.last_hand) {
            std::vector<int32_t> ages;
            for (auto id : hand) {
                auto i = std::find(seat.last_hand.begin(), seat.last_hand.end(), id);
                ages.push_back(i == seat.last_hand.end() ? 0 : 1 + seat.ages[i-seat.last_hand.begin()]);
            }
            seat.last_hand = hand;
            seat.ages = std::move(ages);
        }
        int best = -1, best_target = -1, best_rank = 0, best_value = 0;
        for (size_t i = 0; i < hand.size(); ++i) {
            auto &c = *card(hand[i]);
            if (int64_t(c.hero.cost)*1000 > me.power_milli) continue;
            int t = target(s, c), rank = 0, value = 0;
            if (!valid(t)) continue;
            if (!c.hero.attack) {
                if (c.revive && t == partner(s)) rank = 6;
                else if (share(me) < 500 && !me.shielded && t == s) rank = 5;
                else if (t == partner(s)) rank = 4;
            } else {
                auto other = rr_arena_snapshot(hero(t), now);
                if (other.glowing && other.weakness == c.hero.element) rank = 3;
                else if (me.power_milli >= 6000) {
                    if (seat.ages[i] >= 5) { rank = 2; value = seat.ages[i]; }
                    else { rank = 1; value = c.hero.damage; }
                }
            }
            if (rank > best_rank || (rank && rank == best_rank && value > best_value)) {
                best = hand[i]; best_target = t; best_rank = rank; best_value = value;
            }
        }
        if (best >= 0) { seat.bot_cast = now; cast(s, best, best_target, now); }
    }
};
rr_arena_room *rr_room_create(const rr_room_config *c, rr_arena_hero *const *h, int32_t n,
                              const rr_room_card *a, int32_t count, uint32_t bots, int64_t start) {
    if (!c || !h || (n != 2 && n != 4) || !a || count <= 0 || c->duration <= 0 || start > INT64_MAX - c->duration) return nullptr;
    for (int i = 0; i < n; ++i) if (!h[i]) return nullptr;
    try { return new rr_arena_room(*c, h, n, a, count, bots, start); } catch (...) { return nullptr; }
}
void rr_room_destroy(rr_arena_room *r) { delete r; }
void rr_room_tick(rr_arena_room *r, int64_t now) {
    if (now >= r->start && !r->result.ended) {
        for (int s = 0; s < r->size(); ++s) if ((r->bots & (1u << s)) && !r->result.ended) {
            r->tick(now);
            if (!r->result.ended) r->bot(s);
        }
    }
    r->tick(now);
}
int32_t rr_room_cast(rr_arena_room *r, int32_t s, int32_t id, int32_t t, int64_t now) {
    if (!r->valid(s) || (r->bots & (1u << s)) || now < r->start) return RR_CAST_INVALID;
    return r->cast(s, id, t, now);
}
void rr_room_forfeit(rr_arena_room *r, int32_t side, int64_t now) {
    r->tick(now);
    if (!r->result.ended && (side == 0 || side == 1)) r->finish(1-side, 5, r->now);
}
rr_room_result rr_room_result_of(const rr_arena_room *r) { return r->result; }
int32_t rr_room_event_next(rr_arena_room *r, rr_room_event *out) {
    if (r->events.empty()) return 0;
    *out = r->events.front(); r->events.pop_front(); return 1;
}
rr_arena_view rr_room_view(rr_arena_room *r, int32_t s, int64_t now) {
    r->tick(now);
    return r->valid(s) ? rr_arena_snapshot(r->hero(s), r->result.ended ? r->result.at : r->now) : rr_arena_view{};
}
int32_t rr_room_guarded(const rr_arena_room *r, int32_t slot) { return r->valid(slot) && r->guarded(slot); }
int32_t rr_room_hand(const rr_arena_room *r, int32_t s, int32_t *out, int32_t n) {
    return r->valid(s) ? rr_arena_hand(r->hero(s), out, n) : 0;
}
int32_t rr_room_damage(const rr_arena_room *r, int32_t s) { return r->valid(s) ? r->damage(s) : 0; }
int64_t rr_room_remaining(const rr_arena_room *r) {
    return std::max<int64_t>(0, r->end - (r->result.ended ? r->result.at : r->now));
}
int32_t rr_room_direct_cast(rr_arena_room *r, int32_t s, int32_t c, int32_t t, int64_t now) { return r->cast(s, c, t, now); }
int32_t rr_room_team_share(const rr_arena_room *r, int32_t team) {
    int64_t hp = 0, max = 0;
    for (int s = 0; s < r->size(); ++s) if (r->team(s) == team) {
        auto view = rr_arena_snapshot(r->hero(s), r->result.ended ? r->result.at : r->now);
        hp += view.hp; max += view.max_hp;
    }
    return max ? static_cast<int>(hp * 1000 / max) : 0;
}
rr_arena_room *rr_room_from_arrays(rr_arena_hero *const *heroes, int32_t n, const int64_t *config,
                                   const int64_t *data, int32_t count, uint32_t bots, int64_t start) {
    if (!heroes || (n != 2 && n != 4) || !heroes[0] || !config || !data || count <= 0 || count % 9) return nullptr;
    rr_room_config c{int(config[0]), int(config[1]), int(config[2]), config[3]};
    try {
        std::vector<rr_room_card> cards;
        for (int i = 0; i < count; i += 9) {
            auto p = data + i;
            auto h = rr_hero_card(heroes[0], int(p[0]));
            if (!h) return nullptr;
            cards.push_back({*h, int(p[1]), int(p[2]), int(p[3]), int(p[4]), int(p[5]), int(p[6]), int(p[7]), p[8]});
        }
        return rr_room_create(&c, heroes, n, cards.data(), int(cards.size()), bots, start);
    } catch (...) { return nullptr; }
}
void rr_room_view_fields(rr_arena_room *r, int32_t slot, int64_t now, int32_t out[10]) {
    auto v = rr_room_view(r, slot, now);
    const int fields[]{v.hp, v.max_hp, v.power_milli, v.weakness, v.glowing, v.shielded, v.reflecting,
                       v.poisoned, v.marked, rr_room_guarded(r, slot)};
    std::copy_n(fields, 10, out);
}
void rr_room_result_fields(const rr_arena_room *r, int64_t out[4]) {
    const auto v = rr_room_result_of(r);
    out[0] = v.ended; out[1] = v.winner; out[2] = v.reason; out[3] = v.at;
}
int32_t rr_room_event_fields(rr_arena_room *r, int64_t out[16]) {
    rr_room_event v;
    if (!rr_room_event_next(r, &v)) return 0;
    const int64_t fields[]{v.kind,v.caster,v.target,v.aimed,v.card,v.damage,v.weak,v.blocked,v.reflected,
                           v.knocked_out,v.healed,v.power,v.revived,v.shielded,v.guarded,v.at};
    std::copy_n(fields, 16, out);
    return 1;
}
