#ifndef RR_RULES_H
#define RR_RULES_H
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Values in this interface are local to the rules engine. Stream messages still use messages.proto. */
typedef struct rr_arena_hero rr_arena_hero;
typedef struct {
    int32_t hp, hand_size, max_power, starting_power, refill_per_second;
    int32_t weakness_multiplier, reflect_pct;
    int64_t glow_ms, dark_ms, poison_tick_ms;
} rr_arena_config;

typedef struct {
    int32_t id, cost, damage, element, attack, always_weak, mark_pct, poison_per_tick;
    int32_t self_heal_pct, solo_heal_pct, party_heal_pct, siphon;
    int64_t block_ms, dodge_ms, taunt_ms, poison_ms;
} rr_arena_card;

typedef enum { RR_CAST_OK, RR_CAST_NO_POWER, RR_CAST_INVALID } rr_hero_cast_status;
typedef struct {
    int32_t hp, max_hp, power_milli, weakness, glowing, shielded, reflecting, poisoned, marked;
    int32_t damage_dealt, weakness_hits;
} rr_arena_view;
typedef struct { int32_t damage, weak, knocked_out, blocked, reflected; } rr_arena_hit;

/* Copies the balance, cards, weakness cycle and ordered deck. NULL indicates an invalid setup. */
rr_arena_hero *rr_arena_create(const rr_arena_config *config, const rr_arena_card *cards, int32_t card_count,
                               const int32_t *deck, int32_t deck_count, const int32_t *weaknesses,
                               int32_t weakness_count, int64_t start_ms);
void rr_arena_destroy(rr_arena_hero *hero);
int32_t rr_arena_tick(rr_arena_hero *hero, int64_t now);
// Stop timed effects when the local match ends before the deadline.
void rr_arena_seal(rr_arena_hero *hero, int64_t now);
// Check healing strength separately so the bot still tracks held cards at full power.
int32_t rr_arena_accepts_regen(const rr_arena_hero *hero, int32_t card);
// Additional conditions on a solo card after ticking. Empty when eligible.
const char *rr_arena_refusal(const rr_arena_hero *hero, int32_t card, int64_t now);
// Public status text, valid until the next effects call on this thread.
const char *rr_arena_effects(rr_arena_hero *hero, int64_t now);
rr_arena_view rr_arena_snapshot(rr_arena_hero *hero, int64_t now);
int32_t rr_arena_hand(const rr_arena_hero *hero, int32_t *out, int32_t capacity);
int32_t rr_arena_attack(const rr_arena_hero *hero, int32_t card);
rr_hero_cast_status rr_arena_cast(rr_arena_hero *hero, int32_t card, int64_t now, int32_t pay_only);
/* weakness_override is -1 for an ordinary hit, 0 or 1 for a hit redirected by Guard Ally. */
rr_arena_hit rr_arena_land(rr_arena_hero *hero, int32_t card, float multiplier, int64_t now, int32_t weakness_override);
int32_t rr_arena_weak_to(const rr_arena_hero *hero, int32_t card, int64_t now);
void rr_arena_record(rr_arena_hero *hero, int32_t card, const rr_arena_hit *hit, int64_t now);
void rr_arena_void_knockout(rr_arena_hero *hero);
void rr_arena_void_blow(rr_arena_hero *hero, int32_t damage, int32_t weak);
void rr_arena_knockout(rr_arena_hero *hero, int64_t now);
int32_t rr_arena_heal(rr_arena_hero *hero, int32_t pct, int64_t now);
void rr_arena_shield(rr_arena_hero *hero, int64_t duration, int64_t now);
int32_t rr_arena_gift(rr_arena_hero *hero, int32_t points, int64_t now);
int32_t rr_arena_revive(rr_arena_hero *hero, int32_t pct, int64_t now);

#ifdef __cplusplus
}
#endif
#endif
