#include "rrrules.h"
#include <cstdio>
#include <cstdlib>
#include <memory>

#define CHECK(expr) do { if (!(expr)) { std::fprintf(stderr, "Failed at line %d: %s\n", __LINE__, #expr); std::exit(1); } } while (false)

int main() {
    rr_arena_config config{100, 2, 10, 4, 2, 2, 50, 1000, 500, 1000};
    rr_arena_card cards[3]{};
    cards[0].id = 1; cards[0].cost = 2; cards[0].attack = 1; cards[0].damage = 15;
    cards[0].poison_per_tick = 3; cards[0].poison_ms = 4000; cards[0].siphon = 1;
    cards[1].id = 2; cards[1].cost = 3; cards[1].block_ms = 3000;
    cards[2].id = 3; cards[2].cost = 8; cards[2].attack = 1; cards[2].damage = 60;
    int deck[]{1, 2, 3}, weakness[]{0, 1};
    std::unique_ptr<rr_arena_hero, decltype(&rr_arena_destroy)> hero(
        rr_arena_create(&config, cards, 3, deck, 3, weakness, 2, 0), rr_arena_destroy);
    auto *h = hero.get();
    CHECK(h);
    CHECK(rr_arena_cast(h, 3, 0, 0) == RR_CAST_INVALID);
    CHECK(rr_arena_cast(h, 2, 0, 0) == RR_CAST_OK);
    int hand[2]{};
    CHECK(rr_arena_hand(h, hand, 2) == 2 && hand[0] == 1 && hand[1] == 3);
    CHECK(rr_arena_cast(h, 3, 1000, 0) == RR_CAST_NO_POWER);
    CHECK(rr_arena_land(h, 1, 1.f, 1000, -1).blocked);
    auto hit = rr_arena_land(h, 1, 1.f, 1100, -1);
    CHECK(hit.damage == 15 && !hit.weak && !hit.blocked);
    CHECK(rr_arena_tick(h, 4600) == 9);
    CHECK(rr_arena_tick(h, 4600) == 0);
    CHECK(rr_arena_tick(h, 8000) == 3);
    CHECK(!rr_arena_snapshot(h, 8000).poisoned);
    CHECK(rr_arena_land(h, 3, 3.f, 8000, 0).knocked_out);
    rr_arena_record(h, 1, &hit, 8000);
    rr_arena_void_knockout(h);
    CHECK(rr_arena_snapshot(h, 8000).hp == 88);
    rr_arena_void_blow(h, 15, 0);
    CHECK(rr_arena_snapshot(h, 8000).damage_dealt == 0);
    rr_arena_knockout(h, 8000);
    CHECK(rr_arena_revive(h, 25, 8000) == 25);
    CHECK(rr_arena_hand(h, hand, 2) == 2 && hand[1] == 2);
    CHECK(rr_arena_snapshot(h, 8000).power_milli == 0);
    CHECK(rr_arena_gift(h, 3, 8000) == 3);
    CHECK(rr_arena_snapshot(h, 8500).power_milli == 4000);
    CHECK(rr_arena_heal(h, 15, 8500) == 15);
    CHECK(rr_arena_weak_to(h, 1, -3000));
    CHECK(!rr_arena_weak_to(h, 1, -1));
}
