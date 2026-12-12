#include "rrarena_clock.h"
#include <algorithm>
#include <tuple>

namespace {
int64_t sub(int64_t a, int64_t b) {
    if (b > 0 && a < INT64_MIN + b) return INT64_MIN;
    if (b < 0 && a > INT64_MAX + b) return INT64_MAX;
    return a - b;
}
void evaluate(rr_start_flow& f, int64_t now, int64_t offset, bool has_offset) {
    if (!f.has_agreed) return;
    if (!f.owner && !has_offset && sub(now, f.received) < 2500) { f.waiting = 1; return; }
    f.waiting = 0;
    int64_t local = f.owner ? f.agreed : sub(f.agreed, offset);
    if ((!f.owner && !has_offset) || sub(local, now) > 10000) f.target = std::max(f.own_target, now);
    else f.target = std::max(now, local);
}
int32_t increment(int32_t counter) { return counter == INT32_MAX ? counter : counter + 1; }
}
int32_t rr_arena_result(rr_arena_end mine, rr_arena_end theirs, int32_t smaller_key) {
    if (mine.dead && theirs.dead) {
        auto a = std::tie(mine.stamp.ms, mine.stamp.counter), b = std::tie(theirs.stamp.ms, theirs.stamp.counter);
        if (a != b) return a > b ? 1 : -1;
        return smaller_key ? 1 : -1;
    }
    if (mine.dead || theirs.dead) return mine.dead ? -1 : 1;
    return (mine.hp_per_mille > theirs.hp_per_mille) - (mine.hp_per_mille < theirs.hp_per_mille);
}
rr_stamp rr_clock_tick(rr_stamp prev, int64_t now) {
    return now > prev.ms ? rr_stamp{now, 0} : rr_stamp{prev.ms, increment(prev.counter)};
}
rr_stamp rr_clock_merge(rr_stamp prev, rr_stamp remote, int64_t now) {
    auto ms = std::max({now, prev.ms, remote.ms});
    int32_t count = std::max(ms == prev.ms ? prev.counter : -1, ms == remote.ms ? remote.counter : -1);
    return {ms, increment(count)};
}
int32_t rr_start_countdown(rr_start_flow *f, int64_t now) {
    if (f->counting || f->started) return 0;
    f->counting = 1;
    f->own_target = f->target = now > INT64_MAX - f->countdown ? INT64_MAX : now + f->countdown;
    if (f->owner) { f->agreed = f->target; f->has_agreed = 1; }
    evaluate(*f, now, 0, false);
    return f->owner;
}
void rr_start_receive(rr_start_flow *f, int64_t agreed, int64_t now, int64_t offset, int32_t has_offset) {
    if (f->owner || f->started || f->has_agreed) return;
    f->agreed = agreed; f->has_agreed = 1; f->received = now;
    if (f->counting) evaluate(*f, now, offset, has_offset);
}
int32_t rr_start_tick(rr_start_flow *f, int64_t now, int64_t offset, int32_t has_offset) {
    if (!f->counting || f->started) return 0;
    if (f->waiting || (!f->owner && has_offset && now < f->target)) evaluate(*f, now, offset, has_offset);
    if (f->waiting || now < f->target) return 0;
    f->started = 1;
    return 1;
}
