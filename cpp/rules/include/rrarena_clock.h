#ifndef RR_ARENA_CLOCK_H
#define RR_ARENA_CLOCK_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
typedef struct { int64_t ms; int32_t counter; } rr_stamp;
typedef struct { rr_stamp stamp; int32_t dead, hp_per_mille; } rr_arena_end;
/* Result from my seat: 1 win, 0 draw, -1 loss. */
int32_t rr_arena_result(rr_arena_end mine, rr_arena_end theirs, int32_t smaller_key);
rr_stamp rr_clock_tick(rr_stamp previous, int64_t now);
rr_stamp rr_clock_merge(rr_stamp previous, rr_stamp received, int64_t now);
typedef struct {
    int64_t target, agreed, own_target, received, countdown;
    int32_t owner, counting, has_agreed, waiting, started, via;
} rr_start_flow;
int32_t rr_start_countdown(rr_start_flow *flow, int64_t now);
int32_t rr_start_receive(rr_start_flow *flow, int64_t agreed, int64_t now, int64_t offset, int32_t has_offset);
int32_t rr_start_tick(rr_start_flow *flow, int64_t now, int64_t offset, int32_t has_offset);
/* Decision codes: 0 waiting, 1 at, 2 late, 3 no offset, 4 implausible. */
int32_t rr_start_decide(int64_t agreed, int64_t offset, int32_t known, int64_t now, int32_t owner, int64_t waited, int64_t *local);
void rr_clock_fields(int32_t merge, int64_t previous, int32_t counter, int64_t remote, int32_t remote_counter,
                     int64_t now, int64_t out[2]);
int32_t rr_result_fields(int64_t my_ms, int32_t my_counter, int32_t my_dead, int32_t my_hp,
                         int64_t their_ms, int32_t their_counter, int32_t their_dead, int32_t their_hp, int32_t smaller);
int32_t rr_start_fields(int64_t state[11], int32_t op, int64_t now, int64_t agreed, int64_t offset, int32_t known);
#ifdef __cplusplus
}
#endif
#endif
