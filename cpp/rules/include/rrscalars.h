#ifndef RR_SCALARS_H
#define RR_SCALARS_H
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif
/* state is the SplitMix64 state; seed it with the shared match seed. */
int64_t rr_random_range(uint64_t *state, int64_t from, int64_t to);
double rr_random_unit(uint64_t *state);

/* Power is stored as thousandths of a point at the last change. */
int32_t rr_power_available(int32_t anchored, int64_t anchor_ms, int32_t max_points, int32_t refill_per_second,
                           int64_t now_ms);
int32_t rr_power_spend(int32_t available, int32_t cost_points); /* -1 when unavailable */
int32_t rr_power_gain(int32_t available, int32_t max_points, int32_t points);
#ifdef __cplusplus
}
#endif
#endif
