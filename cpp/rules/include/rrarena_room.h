#ifndef RR_ARENA_ROOM_H
#define RR_ARENA_ROOM_H
#include "rrrules.h"
#ifdef __cplusplus
extern "C" {
#endif
typedef struct rr_arena_room rr_arena_room;
typedef struct {
    rr_arena_card hero;
    int32_t ally, ally_or_self, self, revive, heal_catch, power_gift, targets_all;
    int64_t guard_ms;
    int32_t party;
} rr_room_card;
typedef struct {
    int32_t max_power, guard_damage_pct, revive_hp_pct;
    int64_t duration;
} rr_room_config;
typedef struct {
    /* 1 hit, 2 assist, 3 poison, 4 self cast, 5 knockout. */
    int32_t kind, caster, target, aimed, card, damage, weak, blocked, reflected, knocked_out;
    int32_t healed, power, revived, shielded, guarded;
    int64_t at;
} rr_room_event;
typedef struct {
    int32_t ended, winner, reason; /* 1 knockout, 2 time HP, 3 time damage, 4 replay, 5 forfeit */
    int64_t at;
} rr_room_result;
/* Copies the supplied heroes. Bot mask bits select the seats operated by this booth. */
rr_arena_room *rr_room_create(const rr_room_config *config, rr_arena_hero *const *heroes, int32_t slots,
                              const rr_room_card *cards, int32_t card_count, uint32_t bot_mask, int64_t start);
void rr_room_destroy(rr_arena_room *room);
void rr_room_tick(rr_arena_room *room, int64_t now);
int32_t rr_room_cast(rr_arena_room *room, int32_t slot, int32_t card, int32_t target, int64_t now);
void rr_room_forfeit_slot(rr_arena_room *room, int32_t slot, int64_t now);
void rr_room_forfeit(rr_arena_room *room, int32_t team, int64_t now);
rr_room_result rr_room_result_of(const rr_arena_room *room);
int32_t rr_room_event_next(rr_arena_room *room, rr_room_event *out);
const char *rr_room_effects(rr_arena_room *room, int32_t slot, int64_t now);
rr_arena_view rr_room_view(rr_arena_room *room, int32_t slot, int64_t now);
int32_t rr_room_guarded(const rr_arena_room *room, int32_t slot);
// Whether regeneration on this card has an eligible recipient in the current room.
int32_t rr_room_accepts_regen(const rr_arena_room *room, int32_t slot, int32_t card);
int32_t rr_room_hand(const rr_arena_room *room, int32_t slot, int32_t *out, int32_t capacity);
int32_t rr_room_damage(const rr_arena_room *room, int32_t slot);
int64_t rr_room_remaining(const rr_arena_room *room);
int32_t rr_room_direct_cast(rr_arena_room *room, int32_t slot, int32_t card, int32_t target, int64_t now);
int32_t rr_room_team_of(const rr_arena_room *room, int32_t slot);
/* -1 for a missing partner or invalid slot. */
int32_t rr_room_partner_of(const rr_arena_room *room, int32_t slot);
int32_t rr_room_team_share(const rr_arena_room *room, int32_t team);
rr_arena_room *rr_room_from_arrays(rr_arena_hero *const *heroes, int32_t seats, const int64_t *config,
                                   const int64_t *cards, int32_t fields, uint32_t bots, int64_t start);
void rr_room_view_fields(rr_arena_room *room, int32_t slot, int64_t now, int32_t out[10]);
void rr_room_result_fields(const rr_arena_room *room, int64_t out[4]);
int32_t rr_room_event_fields(rr_arena_room *room, int64_t out[16]);
#ifdef __cplusplus
}
#endif
#endif
