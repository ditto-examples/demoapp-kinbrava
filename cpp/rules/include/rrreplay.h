#ifndef RR_REPLAY_H
#define RR_REPLAY_H
#include "rrrules.h"
#ifdef __cplusplus
extern "C" {
#endif

/* Fixed rogue_mage_v1 fixture played by the renderer benchmarks. */
typedef struct { int32_t at_ms, opponent, cast, card_index; } rr_replay_event;
typedef struct { int32_t event_index, attack; rr_arena_hit hit; } rr_replay_applied;
typedef struct {
    int32_t next, result; /* 0 playing, 1 win, 2 loss, 3 draw */
    int64_t elapsed, finished;
} rr_replay_cursor;

int32_t rr_replay_supported(int32_t version, int64_t match_ms);
int32_t rr_replay_card_count(void);
const char *rr_replay_card(int32_t index);
int32_t rr_replay_event_count(void);
rr_replay_event rr_replay_event_at(int32_t index);
/* Supply two fresh heroes and a zero-initialized cursor for a new game.
 * wire_ids maps the fixture's unique card IDs onto the caller's balance.
 * Returns the number of events applied, -1 for invalid inputs or -2 for an unaffordable scripted cast. */
int32_t rr_replay_advance(rr_replay_cursor *cursor, rr_arena_hero *local, rr_arena_hero *opponent,
                          int64_t start_ms, int64_t elapsed_ms, const int32_t *wire_ids, int32_t card_count,
                          rr_replay_applied *applied, int32_t capacity);

#ifdef __cplusplus
}
#endif
#endif
