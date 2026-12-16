#ifndef RR_ARENA_WITNESS_H
#define RR_ARENA_WITNESS_H
#include "rrrules.h"
#include "rrarena_clock.h"
#ifdef __cplusplus
extern "C" {
#endif
typedef struct rr_arena_witness rr_arena_witness;
/* The shadow is borrowed for the lifetime of this witness and starts at time zero. */
rr_arena_witness *rr_witness_create(rr_arena_hero *shadow);
void rr_witness_destroy(rr_arena_witness *w);
void rr_witness_sent(rr_arena_witness *w, uint32_t id, int32_t card, float multiplier, int64_t now);
void rr_witness_answered(rr_arena_witness *w, uint32_t id, rr_arena_hit hit, int64_t now);
void rr_witness_cast(rr_arena_witness *w, uint32_t seq, int64_t at, uint32_t id, int32_t card, int64_t now);
rr_arena_hit rr_witness_took(rr_arena_witness *w, uint32_t seq, int64_t at, uint32_t id, rr_arena_hit claimed, int64_t now);
void rr_witness_record(rr_arena_witness *w, uint32_t seq, int64_t at, uint32_t id, int64_t now);
rr_arena_end rr_witness_end(rr_arena_witness *w, uint32_t seq, int64_t at, rr_arena_end claim, int64_t now,
                             int64_t match_minus_local, int32_t clock_known);
const char *rr_witness_dispute(const rr_arena_witness *w);
int64_t rr_witness_replay_at(const rr_arena_witness *w, int64_t at);
int32_t rr_witness_verified(const rr_arena_witness *w);
#ifdef __cplusplus
}
#endif
#endif
