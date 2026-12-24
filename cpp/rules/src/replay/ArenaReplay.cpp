#include "rrreplay.h"
#include "rrarena_arrays.h"
#include <iterator>

namespace {
enum Card { poison_dagger, firebolt, shadowstep, frost_lance, bandage, exploit, backstab, scorch };
constexpr const char *cards[]{"poison_dagger", "firebolt", "shadowstep", "frost_lance", "bandage", "exploit", "backstab", "scorch"};
struct Cast { int32_t at; bool opponent; Card card; };
constexpr Cast script[]{
    {500, false, poison_dagger},
    {1000, true, firebolt},
    {2000, false, shadowstep},
    {2500, true, frost_lance},
    {3000, false, bandage},
    {4000, false, exploit},
    {4500, true, firebolt},
    {6000, false, poison_dagger},
    {6500, true, frost_lance},
    {8000, false, backstab},
    {8500, true, firebolt},
    {10500, true, frost_lance},
    {11000, false, exploit},
    {12500, true, firebolt},
    {13000, false, poison_dagger},
    {14500, true, scorch},
    {15000, false, backstab},
    {16500, true, firebolt},
    {18000, false, exploit},
    {18500, true, frost_lance},
    {20000, false, poison_dagger},
    {20500, true, firebolt},
    {22000, false, backstab},
    {22500, true, scorch},
    {24500, true, firebolt},
    {25000, false, exploit},
    {26500, true, frost_lance},
    {27000, false, poison_dagger},
    {28500, true, firebolt},
};
constexpr int32_t event_count = 2 * int32_t(std::size(script));
static_assert(std::size(cards) == scorch + 1);
bool finish(rr_replay_cursor &cursor, rr_arena_hero *local, rr_arena_hero *opponent, int64_t at) {
    bool local_down = rr_arena_hp(local) <= 0, opponent_down = rr_arena_hp(opponent) <= 0;
    if (!local_down && !opponent_down) return false;
    cursor.result = local_down && opponent_down ? 3 : local_down ? 2 : 1;
    cursor.finished = at;
    return true;
}
} // namespace

int32_t rr_replay_supported(int32_t version, int64_t match_ms) {
    return version == 18 && match_ms >= script[std::size(script) - 1].at;
}
int32_t rr_replay_card_count(void) { return int32_t(std::size(cards)); }
const char *rr_replay_card(int32_t index) {
    return index >= 0 && index < rr_replay_card_count() ? cards[index] : nullptr;
}
int32_t rr_replay_event_count(void) { return event_count; }
rr_replay_event rr_replay_event_at(int32_t index) {
    if (index < 0 || index >= event_count) return {-1, 0, 0, -1};
    const auto &cast = script[index / 2];
    bool fires = index % 2 != 0;
    return {cast.at - (fires ? 0 : 250), cast.opponent, fires, cast.card};
}
int32_t rr_replay_advance(rr_replay_cursor *cursor, rr_arena_hero *local, rr_arena_hero *opponent,
                          int64_t start, int64_t elapsed, const int32_t *wire_ids, int32_t card_count,
                          rr_replay_applied *applied, int32_t capacity) {
    if (!cursor || !local || !opponent || !wire_ids || card_count != rr_replay_card_count() ||
        !applied || capacity < event_count || cursor->next < 0 || cursor->next > event_count ||
        elapsed < cursor->elapsed || elapsed < 0 || start > INT64_MAX - elapsed) return -1;
    cursor->elapsed = elapsed;
    if (cursor->result) return 0;
    auto tick = [&](int64_t at) {
        rr_arena_tick(local, start + at);
        rr_arena_tick(opponent, start + at);
        return finish(*cursor, local, opponent, at);
    };
    int32_t count = 0;
    while (cursor->next < event_count) {
        auto event = rr_replay_event_at(cursor->next);
        if (event.at_ms > elapsed) break;
        if (tick(event.at_ms)) return count;
        rr_replay_applied change{cursor->next, 0, {}};
        if (event.cast) {
            auto caster = event.opponent ? opponent : local;
            auto target = event.opponent ? local : opponent;
            auto id = wire_ids[event.card_index];
            auto now = start + event.at_ms;
            if (rr_arena_cast(caster, id, now, 0) != RR_CAST_OK) return -2;
            change.attack = rr_arena_attack(caster, id);
            if (change.attack) {
                change.hit = rr_arena_land(target, id, 1.0f, now, -1);
                rr_arena_record(caster, id, &change.hit, now);
            }
        }
        applied[count++] = change;
        ++cursor->next;
        if (finish(*cursor, local, opponent, event.at_ms)) return count;
    }
    tick(elapsed);
    return count;
}
