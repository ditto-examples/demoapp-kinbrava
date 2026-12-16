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
    int64_t local = 0;
    const int via = rr_start_decide(f.agreed,offset,has_offset,now,f.owner,sub(now,f.received),&local);
    f.waiting = via == 0;
    if (f.waiting) return;
    f.via = via;
    f.target = via == 1 ? local : via == 2 ? now : std::max(f.own_target,now);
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
rr_stamp rr_stamp_wire(int64_t ms, int32_t counter) {
    constexpr int32_t max_counter = 1'000'000;
    return {ms < 0 ? INT64_MAX : ms, counter < 0 ? max_counter : std::min(counter, max_counter)};
}
int32_t rr_stamp_compare(rr_stamp a, rr_stamp b) {
    auto x = std::tie(a.ms, a.counter);
    auto y = std::tie(b.ms, b.counter);
    return int32_t(x > y) - int32_t(x < y);
}
rr_stamp rr_stamp_limit(rr_stamp stamp, int64_t now, int64_t window, int32_t future_only) {
    window = std::max<int64_t>(0, window);
    int64_t lower = sub(now, window);
    int64_t upper = now > INT64_MAX - window ? INT64_MAX : now + window;
    if (!future_only && stamp.ms < lower) return {lower, 0};
    if (stamp.ms > upper) return {upper, 0};
    return stamp;
}
void rr_offset_add(int64_t *samples, int64_t now, int32_t rtt, int64_t responder) {
    constexpr int64_t max_clock_ms = 3'155'760'000'000;
    if (!samples || rtt < 0 || now < 0 || now > max_clock_ms || responder < 0 || responder > max_clock_ms) return;
    int count = int(std::clamp<int64_t>(samples[0], 0, 16));
    if (count == 16) {
        std::move(samples + 3, samples + RR_OFFSET_FIELDS, samples + 1);
        --count;
    }
    samples[1 + 2 * count] = rtt;
    samples[2 + 2 * count] = responder - (now - rtt / 2);
    samples[0] = count + 1;
}
int32_t rr_offset_best(const int64_t *samples, int64_t *offset) {
    if (!samples || !offset || samples[0] < 1) return 0;
    int best = 1;
    for (int i = 3; i < 2 * std::min<int64_t>(samples[0], 16); i += 2)
        if (samples[i] < samples[best]) best = i;
    *offset = samples[best + 1];
    return 1;
}
int32_t rr_end_status(int32_t mine, int32_t theirs, int64_t since, int64_t now) {
    if (!mine) return 0;
    if (theirs) return 1;
    return sub(now, since) >= 10'000 ? 2 : 0;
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
int32_t rr_start_receive(rr_start_flow *f, int64_t agreed, int64_t now, int64_t offset, int32_t has_offset) {
    if (f->owner) return 1;
    if (f->started) return 2;
    if (f->has_agreed) return 3;
    f->agreed = agreed; f->has_agreed = 1; f->received = now;
    if (f->counting) evaluate(*f, now, offset, has_offset);
    return 0;
}
int32_t rr_start_tick(rr_start_flow *f, int64_t now, int64_t offset, int32_t has_offset) {
    if (!f->counting || f->started) return 0;
    if (f->waiting || (!f->owner && has_offset && now < f->target)) evaluate(*f, now, offset, has_offset);
    if (f->waiting || now < f->target) return 0;
    f->started = 1;
    return 1;
}
int32_t rr_start_decide(int64_t agreed, int64_t offset, int32_t known, int64_t now, int32_t owner, int64_t waited, int64_t *local) {
    if (!owner && !known) return waited >= 2500 ? 3 : 0;
    *local = owner ? agreed : sub(agreed,offset);
    if (*local < now) return 2;
    return sub(*local,now) > 10000 ? 4 : 1;
}
void rr_clock_fields(int32_t merge, int64_t prev, int32_t count, int64_t remote, int32_t rc, int64_t now, int64_t out[2]) {
    const auto next = merge ? rr_clock_merge({prev,count},{remote,rc},now) : rr_clock_tick({prev,count},now);
    out[0] = next.ms;
    out[1] = next.counter;
}
int32_t rr_result_fields(int64_t ms, int32_t c, int32_t dead, int32_t hp, int64_t r, int32_t rc, int32_t rd, int32_t rh, int32_t smaller) {
    return rr_arena_result({{ms,c},dead,hp},{{r,rc},rd,rh},smaller);
}
int32_t rr_start_fields(int64_t s[11], int32_t op, int64_t now, int64_t agreed, int64_t offset, int32_t known) {
    rr_start_flow f{s[0],s[1],s[2],s[3],s[4],int(s[5]),int(s[6]),int(s[7]),int(s[8]),int(s[9]),int(s[10])};
    const int result = op == 0 ? rr_start_countdown(&f,now) : op == 1 ? rr_start_receive(&f,agreed,now,offset,known) : rr_start_tick(&f,now,offset,known);
    const int64_t fields[]{f.target,f.agreed,f.own_target,f.received,f.countdown,f.owner,f.counting,f.has_agreed,f.waiting,f.started,f.via};
    std::copy_n(fields,11,s);
    return result;
}
