#ifndef RR_ARENA_ARRAYS_H
#define RR_ARENA_ARRAYS_H
#include "rrrules.h"
#ifdef __cplusplus
extern "C" {
#endif
/* Kotlin arrays use signed 64-bit elements for input fields (including millisecond durations).
 * Fields are in declaration order from rr_arena_config and rr_arena_card. */
enum { RR_CONFIG_FIELDS = 10, RR_CARD_FIELDS = 16, RR_VIEW_FIELDS = 11, RR_HIT_FIELDS = 5 };
rr_arena_hero *rr_arena_from_arrays(const int64_t *config, int32_t config_size, const int64_t *cards, int32_t card_fields,
                                    const int32_t *deck, int32_t deck_size, const int32_t *weaknesses, int32_t weakness_size, int64_t start);
void rr_arena_view_fields(rr_arena_hero *hero, int64_t now, int32_t out[RR_VIEW_FIELDS]);
void rr_arena_hit_fields(rr_arena_hero *hero, int32_t card, float multiplier, int64_t now, int32_t weak, int32_t out[RR_HIT_FIELDS]);
int32_t rr_arena_hp(const rr_arena_hero *hero);
int32_t rr_arena_damage(const rr_arena_hero *hero);
int32_t rr_arena_weakness_hits(const rr_arena_hero *hero);
void rr_arena_record_damage(rr_arena_hero *hero, int32_t card, int32_t damage, int32_t weak, int32_t reflected, int64_t now);
#ifdef __cplusplus
}
#endif
#endif
