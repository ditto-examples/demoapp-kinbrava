#include "rrarena_witness.h"
#include <algorithm>
#include <new>
#include <optional>
#include <string>
#include <unordered_map>

struct rr_arena_witness {
    explicit rr_arena_witness(rr_arena_hero *h) : shadow(h) {}
    rr_arena_hero *shadow;
    struct Cast { int32_t card; float multiplier; int64_t sent; bool answered; };
    struct Answer { rr_arena_hit hit; int64_t sent; };
    std::unordered_map<uint32_t, Cast> mine;
    std::unordered_map<uint32_t, int32_t> theirs;
    std::unordered_map<uint32_t, Answer> answers;
    bool verified = true;
    std::string dispute;
    uint32_t seq = 0;
    int64_t last_at = 0;
    std::optional<int64_t> low, high, down;
    void problem(const std::string &detail) { if (dispute.empty()) dispute = detail; }
    void bound(int64_t at, int64_t now, std::optional<int64_t> sent) {
        high = std::min(high.value_or(INT64_MAX), now - at);
        if (sent) low = std::max(low.value_or(INT64_MIN), *sent - at);
        if (low && *low > *high + 25) problem("log times don't fit one clock");
    }
    bool step(uint32_t next, int64_t at, int64_t now, std::optional<int64_t> sent) {
        if (!verified || next != seq + 1) { verified = false; return false; }
        seq = next;
        if (at < last_at) problem("log time went backwards");
        last_at = std::max(last_at, at);
        bound(last_at, now, sent);
        return true;
    }
    void note_down(int64_t at) {
        if (!down && rr_arena_snapshot(shadow, at).hp == 0) down = at;
    }
};
rr_arena_witness *rr_witness_create(rr_arena_hero *shadow) {
    return shadow ? new (std::nothrow) rr_arena_witness(shadow) : nullptr;
}
void rr_witness_destroy(rr_arena_witness *w) { delete w; }
const char *rr_witness_dispute(const rr_arena_witness *w) { return w->dispute.empty() ? nullptr : w->dispute.c_str(); }
int32_t rr_witness_verified(const rr_arena_witness *w) { return w->verified; }
void rr_witness_sent(rr_arena_witness *w, uint32_t id, int32_t card, float multiplier, int64_t now) {
    w->mine[id] = {card, multiplier, now, false};
}
void rr_witness_answered(rr_arena_witness *w, uint32_t id, rr_arena_hit hit, int64_t now) {
    w->answers[id] = {hit, now};
}
void rr_witness_cast(rr_arena_witness *w, uint32_t seq, int64_t at, uint32_t id, int32_t card, int64_t now) {
    if (!w->step(seq, at, now, {})) return;
    if (id) w->theirs[id] = card;
    if (rr_arena_cast(w->shadow, card, at, 0) != RR_CAST_OK) w->problem("cast a card the hero could not play");
    w->note_down(at);
}
rr_arena_hit rr_witness_took(rr_arena_witness *w, uint32_t seq, int64_t at, uint32_t id, rr_arena_hit claimed, int64_t now) {
    auto i = w->mine.find(id);
    std::optional<int64_t> sent;
    if (i != w->mine.end()) sent = i->second.sent;
    if (!w->step(seq, at, now, sent)) return claimed;
    if (i == w->mine.end()) { w->problem("answered a cast I never sent"); return claimed; }
    auto &cast = i->second;
    if (cast.answered) { w->problem("answered a cast twice"); return claimed; }
    cast.answered = true;
    auto real = rr_arena_land(w->shadow, cast.card, cast.multiplier, at, -1);
    if (real.damage != claimed.damage || real.weak != claimed.weak || real.reflected != claimed.reflected ||
        real.blocked != claimed.blocked || real.knocked_out != claimed.knocked_out) w->problem("hit " + std::to_string(id) + " differs from replay");
    w->note_down(at);
    return real;
}
void rr_witness_record(rr_arena_witness *w, uint32_t seq, int64_t at, uint32_t id, int64_t now) {
    auto a = w->answers.find(id);
    auto c = w->theirs.find(id);
    std::optional<int64_t> sent;
    if (a != w->answers.end()) sent = a->second.sent;
    if (!w->step(seq, at, now, sent)) return;
    if (a == w->answers.end() || c == w->theirs.end()) { w->problem("counted an answer I never sent"); return; }
    rr_arena_record(w->shadow, c->second, &a->second.hit, at);
    w->note_down(at);
}
rr_arena_end rr_witness_end(rr_arena_witness *w, uint32_t seq, int64_t at, rr_arena_end claim, int64_t now,
                             int64_t match_minus_local, int32_t clock_known) {
    if (!w->verified || seq != w->seq) { w->verified = false; return claim; }
    if (at < w->last_at) w->problem("end precedes last log entry");
    w->bound(at, now, {});
    auto view = rr_arena_snapshot(w->shadow, std::max(w->last_at, at));
    w->note_down(std::max(w->last_at, at));
    if (view.hp > 0) {
        if (claim.dead) return claim;
        int hp = static_cast<int>(int64_t(view.hp) * 1000 / view.max_hp);
        if (hp != claim.hp_per_mille) w->problem("ending HP differs from replay");
        return {{}, 0, hp};
    }
    auto down = w->down.value_or(at);
    auto latest = w->high ? down + *w->high : now;
    auto earliest = w->low ? std::min(down + *w->low, latest) : latest;
    if (claim.dead) {
        const auto local = claim.stamp.ms - match_minus_local;
        if (!clock_known || (local >= earliest - 500 && local <= latest + 500)) return claim;
        w->problem("knockout stamp outside replay window");
    } else w->problem("claims to stand after a replayed knockout");
    return {{earliest + (latest - earliest) / 2 + match_minus_local, 0}, 1, 0};
}

int64_t rr_witness_replay_at(const rr_arena_witness *w, int64_t at) { return std::max(at,w->last_at); }
