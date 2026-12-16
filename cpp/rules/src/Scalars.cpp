#include "rrscalars.h"
#include "raid/RaidState.hpp"
#include <algorithm>

int64_t rr_random_range(uint64_t *state, int64_t from, int64_t to) {
    if (!state || from > to) return 0;
    raid::Random random{*state};
    auto value = random.between(from, to);
    *state = random.state;
    return value;
}
double rr_random_unit(uint64_t *state) {
    if (!state) return 0;
    raid::Random random{*state};
    auto value = (random.next() >> 11) * (1.0 / 9007199254740992.0);
    *state = random.state;
    return value;
}

namespace {
int32_t cap(int32_t points) {
    return int32_t(std::clamp<int64_t>(int64_t(points) * 1000, 0, INT32_MAX));
}
}
int32_t rr_power_available(int32_t anchored, int64_t at, int32_t max_points, int32_t refill, int64_t now) {
    const int32_t maximum = cap(max_points);
    anchored = std::clamp(anchored, 0, maximum);
    if (now <= at || refill <= 0) return anchored;
    const uint64_t delta = uint64_t(now) - uint64_t(at);
    if (delta > uint64_t((maximum - anchored) / refill)) return maximum;
    return anchored + int32_t(delta) * refill;
}
int32_t rr_power_spend(int32_t available, int32_t cost_points) {
    int64_t remaining = int64_t(available) - int64_t(cost_points) * 1000;
    return cost_points < 0 || remaining < 0 ? -1 : int32_t(remaining);
}
int32_t rr_power_gain(int32_t available, int32_t max_points, int32_t points) {
    return int32_t(std::clamp<int64_t>(int64_t(available) + int64_t(points) * 1000, 0, cap(max_points)));
}
