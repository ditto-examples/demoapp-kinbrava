#include "ArenaCards.hpp"
#include <algorithm>
#include <vector>

namespace {
struct Card {
    int id, cost, damage, element, aim, revive, support;
    cards::Effect effect;
    bool soloSelf = false;
    int bonusAfter(const Card &starter) const {
        const auto &setup = starter.effect.setup;
        if (setup.empty()) return 0;
        return setup == effect.spend ? effect.bonus : setup == effect.alternate ? effect.altBonus : 0;
    }
};
struct View { int hp, power, glow, down, shield, guard; };
View view(const int32_t *data, int slot) {
    auto p = data + slot * 6;
    return {p[0], p[1], p[2], p[3], p[4], p[5]};
}
bool valid(const int32_t *v, int n, int s) { return v && (n == 2 || n == 4) && s >= 0 && s < n; }
int target(const Card &c, const int32_t *v, int n, int s, int max_power) {
    if (c.aim == 0) {
        int best = -1, best_hp = 0;
        bool best_weak = false;
        for (int i = 0; i < n; ++i) {
            const View enemy = view(v, i);
            if (i / (n / 2) == s / (n / 2) || enemy.down) continue;
            const bool weak = c.element >= 0 && enemy.glow == c.element;
            if (best < 0 || (weak && !best_weak) || (weak == best_weak && enemy.hp < best_hp)) {
                best = i;
                best_weak = weak;
                best_hp = enemy.hp;
            }
        }
        return best;
    }
    const int self = c.aim == 1 || c.aim == 3 ? s : -1;
    if (n != 4) return c.soloSelf ? s : self;
    const int partner = s ^ 1;
    const View mate = view(v, partner), me = view(v, s);
    if (c.revive) return mate.down ? partner : -1;
    if (mate.down || c.aim == 1) return self;
    const bool aimed = mate.glow >= 0 || mate.hp < me.hp;
    switch (c.support) {
        case 1: if (mate.hp < 500 && mate.hp < me.hp) return partner; break;
        case 2: if (aimed && !mate.guard) return partner; break;
        case 3: if (aimed && !mate.shield) return partner; break;
        case 4: if (mate.power < max_power * 500) return partner; break;
    }
    return self;
}
}

struct rr_arena_bot {
    std::vector<Card> cards;
    int max_power, stale;
    std::vector<int32_t> hand, ages;

    int pending = -1, pending_target = -1, previous = -1, previous_target = -1;

    const Card *card(int id) const {
        auto i = std::find_if(cards.begin(), cards.end(), [id](const Card &c) { return id == c.id; });
        return i == cards.end() ? nullptr : &*i;
    }
    int held(int id) const {
        auto i = std::find(hand.begin(), hand.end(), id);
        return i == hand.end() ? 0 : ages[i - hand.begin()];
    }
    void observe(const int32_t *next, int count) {
        if (!count) { hand.clear(); ages.clear(); pending = previous = -1; return; }
        if (int(hand.size()) == count && std::equal(hand.begin(), hand.end(), next)) return;
        // A poll isn't a cast. Only plan from a starter that actually left the hand.
        previous = std::find(next, next + count, pending) == next + count ? pending : -1;
        previous_target = pending_target;
        pending = -1;
        std::vector<int32_t> next_ages(count, 0);
        for (int i = 0; i < count; ++i) {
            auto old = std::find(hand.begin(), hand.end(), next[i]);
            if (old != hand.end()) next_ages[i] = 1 + ages[old - hand.begin()];
        }
        hand.assign(next, next + count);
        ages.swap(next_ages);
    }
};

void configureBotCard(rr_arena_bot *bot, int id, const cards::Effect &effect, bool soloSelf) {
    for (auto &c : bot->cards) if (c.id == id) {
        c.effect = effect;
        c.soloSelf = soloSelf;
        if (effect.regen) c.support = 1;
        if (effect.ward && c.aim == 2 && !c.support) c.support = 3;
        return;
    }
}

rr_arena_bot *rr_bot_create(const int32_t *cards, int fields, int max_power, int stale) {
    if (!cards || fields <= 0 || fields % 7) return nullptr;
    try {
        std::vector<Card> catalog;
        for (int i = 0; i < fields; i += 7) {
            auto p = cards + i;
            catalog.push_back({p[0],p[1],p[2],p[3],p[4],p[5],p[6],{}});
        }
        return new rr_arena_bot{std::move(catalog),max_power,stale,{},{}};
    } catch (...) { return nullptr; }
}
void rr_bot_destroy(rr_arena_bot *bot) { delete bot; }
int rr_bot_held(const rr_arena_bot *bot, int id) { return bot->held(id); }
int rr_bot_target(const rr_arena_bot *bot, const int32_t *v, int n, int s, int id) {
    auto c = bot->card(id);
    return c && valid(v, n, s) ? target(*c, v, n, s, bot->max_power) : -1;
}
int rr_bot_tap(const rr_arena_bot *bot, int id) {
    auto c = bot->card(id);
    if (!c) return -1;
    if (!c->aim) return 0;
    if (c->revive) return 2;
    if (c->aim == 2) return 1;
    return c->aim == 3 ? 4 : 3;
}
int rr_bot_pick(rr_arena_bot *bot, const int32_t *v, int n, int s, const int32_t *hand, int count, int solo) {
    if (!valid(v,n,s) || count < 0 || (!hand && count)) return -1;
    bot->observe(hand, count);
    const View me = view(v,s);
    const auto *starter = bot->card(bot->previous);
    int best = -1, best_rank = 0, best_value = 0;
    for (int i = 0; i < count; ++i) {
        auto c = bot->card(hand[i]);
        if (!c || int64_t(c->cost) * 1000 > me.power) continue;
        int aim = target(*c,v,n,s,bot->max_power);
        int rank = 0, value = 0;
        if (c->support == 5) {
            // Trade only while saving power for attacks. Never pay life in a defensive emergency.
            if (me.hp >= 500 && me.power < std::min(6, bot->max_power) * 1000) rank = 1;
        } else if (c->aim != 0) {
            if (!solo && n == 4 && c->revive && aim == (s ^ 1)) rank = 6;
            else if (me.hp < 500 && !me.shield && (solo || aim == s)) rank = 5;
            else if (!solo && n == 4 && aim == (s ^ 1)) rank = 4;
        } else if (aim >= 0 && c->element >= 0 && view(v,aim).glow == c->element) rank = 3;
        else if (starter && aim >= 0 && aim == bot->previous_target && c->bonusAfter(*starter)) {
            // Spend before the usual power threshold. A new glow or an urgent save still wins.
            rank = 2;
            value = c->damage + c->bonusAfter(*starter);
        } else if (me.power >= 6000) {
            if (bot->ages[i] >= bot->stale) { rank = 2; value = bot->ages[i]; }
            else {
                rank = 1;
                value = c->damage;
                // Compare the two casts with playing the finisher first, without
                // assuming a power refill or that an unseen card will be drawn.
                if (!c->effect.setup.empty()) for (int j = 0; j < count; ++j) {
                    const auto *next = bot->card(hand[j]);
                    if (j == i || !next || (int64_t(next->cost) + c->cost) * 1000 > me.power) continue;
                    if (target(*next, v, n, s, bot->max_power) != aim) continue;
                    value = std::max(value, c->damage + next->bonusAfter(*c));
                }
            }
        }
        if (rank > best_rank || (rank && rank == best_rank && value > best_value)) {
            best = c->id; best_rank = rank; best_value = value;
        }
    }
    if (best >= 0) {
        bot->pending = best;
        bot->pending_target = rr_bot_target(bot, v, n, s, best);
    }
    return best;
}
