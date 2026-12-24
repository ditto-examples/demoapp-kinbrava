#pragma once
#include "rrrules.h"
#include "rrarena_bot.h"
#include "CardEffects.hpp"
#include "Draw.hpp"
#include <unordered_map>

struct ArenaCards {
    raid::Draw<int32_t> draw;
    std::unordered_map<int32_t, cards::Effect> effects;
    cards::Chains chains;
    cards::Protection protection;
    const cards::Effect& effect(int id) const {
        static const cards::Effect empty;
        auto it = effects.find(id);
        return it == effects.end() ? empty : it->second;
    }
};
const cards::Effect& heroEffect(const rr_arena_hero*, int);
void configureBotCard(rr_arena_bot*, int, const cards::Effect&, bool soloSelf = false);
void configureCards(rr_arena_hero*, ArenaCards, int64_t matchMs);
bool canProtect(rr_arena_hero*, int);
struct rr_arena_room;
bool canProtect(const rr_arena_room*, int seat, int card);
void protectHero(rr_arena_hero*, int, int64_t);
rr_arena_hit landCard(rr_arena_hero*, int32_t, float, int64_t, int32_t, bool);
