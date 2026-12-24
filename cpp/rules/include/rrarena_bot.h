#ifndef RR_ARENA_BOT_H
#define RR_ARENA_BOT_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
typedef struct rr_arena_bot rr_arena_bot;
/* Table of seven integers per card: wire id, cost, damage, element (-1 if none),
   aim (0 attack, 1 self, 2 ally, 3 ally or self, 4 other), revive, support
   (0 none, 1 healing, 2 guard, 3 block, 4 mana gift, 5 life cost). */
rr_arena_bot *rr_bot_create(const int32_t *cards, int32_t fields, int32_t max_power, int32_t stale_after);
void rr_bot_destroy(rr_arena_bot *bot);
int32_t rr_bot_held(const rr_arena_bot *bot, int32_t card);
/* Six integers per seat: HP per mille, power milli, glowing element (-1 if dark),
   knocked out, shielded, guarded. solo selects the peer duel's self-defense policy. */
int32_t rr_bot_pick(rr_arena_bot *bot, const int32_t *views, int32_t seats, int32_t slot,
                    const int32_t *hand, int32_t count, int32_t solo);
int32_t rr_bot_target(const rr_arena_bot *bot, const int32_t *views, int32_t seats, int32_t slot, int32_t card);
/* 0 opponent, 1 partner, 2 revive, 3 me, 4 me or partner. Unknown id returns -1. */
int32_t rr_bot_tap(const rr_arena_bot *bot, int32_t card);
#ifdef __cplusplus
}
#endif
#endif
