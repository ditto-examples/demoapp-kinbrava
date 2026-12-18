/* The C header from C99: what Swift sees. rrfx.h gives the effect kind and element numbers a player hands over. */
#include "CTest.h"
#include "rrfx.h"
#include "rrsfx.h"

#include <string.h>

static int same(int32_t cue, const char* id) {
    rrsfx_cue c;
    return rrsfx_cue_at(cue, &c) && strcmp(c.id, id) == 0;
}

void rrsfx_c_test_catalog(void) {
    int32_t i, n = rrsfx_cue_count();
    rrsfx_cue c;
    C_CHECK(n == 51);
    C_CHECK(!rrsfx_cue_at(-1, &c));
    C_CHECK(!rrsfx_cue_at(n, &c));
    C_CHECK(!rrsfx_cue_at(0, NULL));
    for (i = 0; i < n; ++i) {
        memset(&c, 0, sizeof c);
        C_CHECK(rrsfx_cue_at(i, &c));
        C_CHECK(c.id != NULL && rrsfx_cue_index(c.id) == i);
        C_CHECK(c.duration_ms > 0);
        C_CHECK(c.category >= RRSFX_CATEGORY_MUSIC && c.category <= RRSFX_CATEGORY_UI);
    }
    C_CHECK(rrsfx_cue_index(NULL) == -1);
    C_CHECK(rrsfx_cue_index("nope") == -1);
    C_CHECK(rrsfx_cue_at(rrsfx_cue_index("music.arena"), &c) && c.loop && c.category == RRSFX_CATEGORY_MUSIC);
    C_CHECK(rrsfx_cue_at(rrsfx_cue_index("ui.tap"), &c) && !c.loop && c.category == RRSFX_CATEGORY_UI);
}

void rrsfx_c_test_mapping(void) {
    rrsfx_play out[2];
    memset(out, 0, sizeof out);
    C_CHECK(rrsfx_map_fx(RRFX_KIND_HIT, RRFX_ELEMENT_FIRE, true, false, out, 2) == 2);
    C_CHECK(same(out[0].cue, "sfx.hit.fire") && same(out[1].cue, "sfx.hit.weakness"));
    C_CHECK(rrsfx_map_fx(RRFX_KIND_HIT, RRFX_ELEMENT_FIRE, false, true, out, 2) == 1);
    C_CHECK(out[0].gain_db < -5.9f && out[0].gain_db > -6.1f);
    C_CHECK(rrsfx_map_fx(RRFX_KIND_HIT, RRFX_ELEMENT_FIRE, true, false, out, 1) == 2); /* count beyond cap */
    C_CHECK(rrsfx_map_fx(RRFX_KIND_HEAL, 0, false, false, NULL, 0) == 1);
    C_CHECK(rrsfx_map_fx(99, 0, false, false, out, 2) == 0);
    C_CHECK(rrsfx_map_fx(-1, 0, false, false, out, 2) == 0);
    C_CHECK(rrsfx_map_fx(RRFX_KIND_HIT, 42, false, false, out, 2) == 1 && same(out[0].cue, "sfx.hit.physical"));
    C_CHECK(rrsfx_map_raid(RRSFX_RAID_RUN_WON, 0, false, out, 2) == 1 && same(out[0].cue, "sting.victory"));
    C_CHECK(rrsfx_map_raid(RRSFX_RAID_OWN_CAST, 0, false, out, 2) == 1 && same(out[0].cue, "ui.card.cast"));
    C_CHECK(rrsfx_map_raid(RRSFX_RAID_DOOR_CHOSEN, 0, false, out, 2) == 1 && same(out[0].cue, "ui.ready"));
    C_CHECK(rrsfx_map_raid(99, 0, false, out, 2) == 0);
    C_CHECK(rrsfx_map_raid(-5, 0, false, out, 2) == 0);
}

void rrsfx_c_test_music_limiter_gain(void) {
    rrsfx_limiter* l;
    int32_t fire = rrsfx_cue_index("sfx.hit.fire");
    C_CHECK(same(rrsfx_music_for(RRSFX_MUSIC_RAID_WING, "crypt"), "music.wing.crypt"));
    C_CHECK(same(rrsfx_music_for(RRSFX_MUSIC_RAID_WING, NULL), "music.menu"));
    C_CHECK(same(rrsfx_music_for(RRSFX_MUSIC_CHAMPION, NULL), "music.champion"));
    C_CHECK(same(rrsfx_music_for(RRSFX_MUSIC_MENU, "crypt"), "music.menu"));
    C_CHECK(same(rrsfx_music_for(77, NULL), "music.menu"));
    C_CHECK(same(rrsfx_music_for(-1, NULL), "music.menu"));

    C_CHECK(!rrsfx_limiter_admit(NULL, fire, 0));
    rrsfx_limiter_reset(NULL);
    rrsfx_limiter_free(NULL);
    l = rrsfx_limiter_new();
    C_CHECK(l != NULL);
    if (l != NULL) {
        C_CHECK(rrsfx_limiter_admit(l, fire, 0));
        C_CHECK(!rrsfx_limiter_admit(l, fire, 10));
        C_CHECK(!rrsfx_limiter_admit(l, -1, 100));
        rrsfx_limiter_reset(l);
        C_CHECK(rrsfx_limiter_admit(l, fire, 10));
        rrsfx_limiter_free(l);
    }

    C_CHECK(RRSFX_STING_DUCK_DB == -12.0f && RRSFX_CROSSFADE_MS == 1500);
    C_CHECK(rrsfx_gain(50, 100, 0, false) == 0.25f);
    C_CHECK(rrsfx_gain(100, 100, 0, true) == 0.0f);
    C_CHECK(rrsfx_category_pct(RRSFX_CATEGORY_STING, 30, 70) == 30);
    C_CHECK(rrsfx_category_pct(RRSFX_CATEGORY_UI, 30, 70) == 70);
    C_CHECK(rrsfx_category_pct(9, 30, 70) == 70);
}

void rrsfx_c_test_director_null_is_safe(void) {
    rrsfx_command out[4];
    rrsfx_director_free(NULL);
    rrsfx_director_settings(NULL, 80, 60, 80, true, 0);
    rrsfx_director_other_audio(NULL, true, 0);
    rrsfx_director_music(NULL, RRSFX_MUSIC_MENU, NULL, 0);
    rrsfx_director_fx(NULL, RRFX_KIND_HIT, RRFX_ELEMENT_FIRE, false, false, 0);
    rrsfx_director_cue(NULL, 0, 0);
    rrsfx_director_tick(NULL, 0);
    rrsfx_director_resume(NULL, 0);
    C_CHECK(!rrsfx_director_busy(NULL));
    C_CHECK(rrsfx_director_drain(NULL, out, 4) == 0);
    C_CHECK(RRSFX_DUCK_RAMP_MS == 200);
    C_CHECK(RRSFX_OP_START == 0 && RRSFX_OP_GAIN == 1 && RRSFX_OP_STOP == 2 && RRSFX_OP_STOP_ALL == 3);
}

void rrsfx_c_test_director_drains_in_pieces(void) {
    rrsfx_command out[2];
    rrsfx_director* d = rrsfx_director_new();
    C_CHECK(d != NULL);
    if (d == NULL) return;
    C_CHECK(rrsfx_director_drain(d, out, 2) == 0);
    rrsfx_director_music(d, RRSFX_MUSIC_MENU, NULL, 0);
    rrsfx_director_cue(d, rrsfx_cue_index("ui.tap"), 0);
    C_CHECK(rrsfx_director_busy(d));
    C_CHECK(rrsfx_director_drain(d, out, 1) == 1);
    C_CHECK(out[0].op == RRSFX_OP_START && same(out[0].cue, "music.menu") && out[0].loop && out[0].gain == 0.0f);
    C_CHECK(rrsfx_director_drain(d, NULL, 0) == 0);
    C_CHECK(rrsfx_director_drain(d, out, 1) == 1);
    C_CHECK(out[0].op == RRSFX_OP_START && same(out[0].cue, "ui.tap") && !out[0].loop);
    C_CHECK(rrsfx_director_drain(d, out, 1) == 0);
    rrsfx_director_free(d);
}

void rrsfx_c_test_director_raid(void) {
    rrsfx_command out[4];
    rrsfx_director_raid(NULL, RRSFX_RAID_RUN_START, 0, false, 0); /* safe */
    C_CHECK(rrsfx_element_from("ice") == RRFX_ELEMENT_ICE);
    C_CHECK(rrsfx_element_from("fire") == RRFX_ELEMENT_FIRE);
    C_CHECK(rrsfx_element_from("lava") == RRFX_ELEMENT_NONE);
    C_CHECK(rrsfx_element_from(NULL) == 0);
    rrsfx_director* d = rrsfx_director_new();
    C_CHECK(d != NULL);
    if (d == NULL) return;
    rrsfx_director_raid(d, RRSFX_RAID_RUN_START, 0, false, 0);
    C_CHECK(rrsfx_director_drain(d, out, 4) == 1);
    C_CHECK(out[0].op == RRSFX_OP_START && same(out[0].cue, "sting.run_start"));
    rrsfx_director_free(d);
}

/* A literal size: in C a static const is not a constant expression, so out[RRSFX_RAID_MAX_CUES]
 * would be a variable-length array, which MSVC (the Windows desktop build) refuses. */
enum { TEST_RAID_CUES = 8 };

void rrsfx_c_test_raid_host(void) {
    rrsfx_raid_cue out[TEST_RAID_CUES];
    rrsfx_host_event e;
    memset(&e, 0, sizeof e);
    C_CHECK(TEST_RAID_CUES == RRSFX_RAID_MAX_CUES);
    C_CHECK(rrsfx_raid_host(NULL, out, 4) == 0);
    C_CHECK(rrsfx_host_type(NULL) == -1);
    C_CHECK(rrsfx_host_type("Splash") == -1);
    C_CHECK(rrsfx_host_type("CastLanded") == RRSFX_HOST_CAST_LANDED);
    C_CHECK(RRSFX_HOST_ROOM_STARTED == 0 && RRSFX_HOST_RAID_LOST == 16);
    e.type = RRSFX_HOST_CAST_LANDED;
    e.element = RRFX_ELEMENT_FIRE;
    e.attack = true;
    e.weakness = true;
    C_CHECK(rrsfx_raid_host(&e, out, RRSFX_RAID_MAX_CUES) == 1);
    C_CHECK(out[0].kind == RRSFX_RAID_CAST_HIT && out[0].element == RRFX_ELEMENT_FIRE && out[0].weakness);
    C_CHECK(rrsfx_raid_host(&e, out, 0) == 1);
    C_CHECK(rrsfx_raid_host(&e, NULL, 4) == 1);
}

void rrsfx_c_test_raid_phone(void) {
    rrsfx_raid_cue out[TEST_RAID_CUES];
    const int32_t calm[2] = {100, 100};
    const int32_t hit[2] = {0, 100};
    rrsfx_raid_phone* p;
    C_CHECK(RRSFX_PROTO_CAST_OK == 1 && RRSFX_PROTO_CAST_NO_POWER == 2);
    C_CHECK(RRSFX_PROTO_PHASE_LOBBY == 1 && RRSFX_PROTO_PHASE_ROOM == 2 && RRSFX_PROTO_PHASE_DOORS == 3 &&
            RRSFX_PROTO_PHASE_BOSS == 4 && RRSFX_PROTO_PHASE_RESULTS == 5);
    C_CHECK(RRSFX_PROTO_ROOM_KIND_BOSS == 4);
    C_CHECK(RRSFX_PROTO_OUTCOME_DEFEAT == 1 && RRSFX_PROTO_OUTCOME_ENDED == 2 && RRSFX_PROTO_OUTCOME_VICTORY == 3);
    C_CHECK(RRSFX_PROTO_LIFE_UP == 1 && RRSFX_PROTO_LIFE_UNCONSCIOUS == 2 && RRSFX_PROTO_LIFE_DEAD == 3);
    C_CHECK(RRSFX_KILL_MATCH_MS == 500 && RRSFX_MAX_MONSTERS == 16);
    /* NULL safe */
    rrsfx_raid_phone_free(NULL);
    rrsfx_raid_phone_reset(NULL);
    C_CHECK(rrsfx_raid_phone_cast(NULL, RRSFX_PROTO_CAST_NO_POWER, 0, false, 0, 0, 0, out, 4) == 0);
    C_CHECK(rrsfx_raid_phone_hurt(NULL, 10, false, out, 4) == 0);
    C_CHECK(rrsfx_raid_phone_targeted(NULL, out, 4) == 0);
    C_CHECK(rrsfx_raid_phone_healed(NULL, true, 10, out, 4) == 0);
    C_CHECK(rrsfx_raid_phone_item(NULL, true, out, 4) == 0);
    C_CHECK(rrsfx_raid_phone_phase(NULL, RRSFX_PROTO_PHASE_ROOM, 0, 1, 0, out, 4) == 0);
    C_CHECK(rrsfx_raid_phone_results(NULL, 1, out, 4) == 0);
    C_CHECK(rrsfx_raid_phone_state(NULL, true, RRSFX_PROTO_LIFE_UP, calm, 2, 0, out, 4) == 0);
    p = rrsfx_raid_phone_new();
    C_CHECK(p != NULL);
    if (p == NULL) return;
    /* prime, then the edges */
    C_CHECK(rrsfx_raid_phone_state(p, false, RRSFX_PROTO_LIFE_UP, calm, 2, 0, out, RRSFX_RAID_MAX_CUES) == 0);
    C_CHECK(rrsfx_raid_phone_state(p, true, RRSFX_PROTO_LIFE_UNCONSCIOUS, hit, 2, 10, out, RRSFX_RAID_MAX_CUES) == 3);
    C_CHECK(out[0].kind == RRSFX_RAID_ENRAGE && out[1].kind == RRSFX_RAID_KNOCKED_OUT &&
            out[2].kind == RRSFX_RAID_MONSTER_DEATH);
    C_CHECK(rrsfx_raid_phone_state(p, false, RRSFX_PROTO_LIFE_UP, NULL, 2, 20, out, 4) == 0); /* NULL: no monsters */
    C_CHECK(rrsfx_raid_phone_cast(p, RRSFX_PROTO_CAST_OK, RRFX_ELEMENT_FIRE, true, 12, 0, 30, out, 4) == 1);
    C_CHECK(out[0].kind == RRSFX_RAID_CAST_HIT && out[0].element == RRFX_ELEMENT_FIRE && out[0].weakness);
    C_CHECK(rrsfx_raid_phone_hurt(p, 20, false, out, 4) == 1 && out[0].kind == RRSFX_RAID_HIT_ON_ME);
    C_CHECK(rrsfx_raid_phone_targeted(p, out, 4) == 1 && out[0].kind == RRSFX_RAID_TARGETED);
    C_CHECK(rrsfx_raid_phone_healed(p, true, 5, out, 4) == 1 && out[0].kind == RRSFX_RAID_CAST_HEAL);
    C_CHECK(rrsfx_raid_phone_item(p, true, out, 4) == 1 && out[0].kind == RRSFX_RAID_LOOT_PICKUP);
    C_CHECK(rrsfx_raid_phone_results(p, 1, out, 4) == 0); /* no room seen start in this connection: a replay */
    C_CHECK(rrsfx_raid_phone_phase(p, RRSFX_PROTO_PHASE_ROOM, 2, 1, 0, out, 4) == 0); /* the first room seen: late */
    C_CHECK(rrsfx_raid_phone_phase(p, RRSFX_PROTO_PHASE_ROOM, 3, 1, 0, out, 4) == 0);
    C_CHECK(rrsfx_raid_phone_results(p, 3, out, 4) == 1 && out[0].kind == RRSFX_RAID_ROOM_CLEARED);
    /* cap 1 returns the total: a run start in the boss room (index 0) is two moments */
    rrsfx_raid_phone_reset(p);
    memset(out, 0, sizeof out);
    C_CHECK(rrsfx_raid_phone_phase(p, RRSFX_PROTO_PHASE_BOSS, 0, RRSFX_PROTO_ROOM_KIND_BOSS, 0, out, 1) == 2);
    C_CHECK(out[0].kind == RRSFX_RAID_RUN_START && out[1].kind == 0);
    rrsfx_raid_phone_reset(p);
    C_CHECK(rrsfx_raid_phone_phase(p, RRSFX_PROTO_PHASE_BOSS, 0, RRSFX_PROTO_ROOM_KIND_BOSS, 0, NULL, 4) == 2);
    rrsfx_raid_phone_free(p);
}

void rrsfx_c_test_rules(void) {
    char buf[64];
    rrsfx_stings* s;
    int32_t victory, defeat;
    /* music */
    C_CHECK(rrsfx_music_player(RRSFX_SCREEN_RAID, true, false) == RRSFX_MUSIC_RAID_WING);
    C_CHECK(rrsfx_music_player(RRSFX_SCREEN_RAID, false, false) == RRSFX_MUSIC_MENU);
    C_CHECK(rrsfx_music_player(RRSFX_SCREEN_ARENA, false, false) == RRSFX_MUSIC_ARENA);
    C_CHECK(rrsfx_music_player(RRSFX_SCREEN_TOURNAMENT, false, false) == RRSFX_MUSIC_TOURNEY_LOBBY);
    C_CHECK(rrsfx_music_player(RRSFX_SCREEN_TOURNAMENT, false, true) == RRSFX_MUSIC_TOURNEY_MATCH);
    C_CHECK(rrsfx_music_player(-1, true, true) == RRSFX_MUSIC_MENU);
    C_CHECK(rrsfx_music_player(99, true, true) == RRSFX_MUSIC_MENU);
    C_CHECK(rrsfx_music_host(false, RRSFX_BOOTH_LOBBY, true) == RRSFX_MUSIC_RAID_WING);
    C_CHECK(rrsfx_music_host(false, RRSFX_BOOTH_LOBBY, false) == RRSFX_MUSIC_MENU);
    C_CHECK(rrsfx_music_host(true, RRSFX_BOOTH_LOBBY, false) == RRSFX_MUSIC_TOURNEY_LOBBY);
    C_CHECK(rrsfx_music_host(true, RRSFX_BOOTH_MATCH, false) == RRSFX_MUSIC_TOURNEY_MATCH);
    C_CHECK(rrsfx_music_host(true, RRSFX_BOOTH_CHAMPION, false) == RRSFX_MUSIC_CHAMPION);
    C_CHECK(rrsfx_music_host(true, 77, false) == RRSFX_MUSIC_MENU);
    /* stings */
    victory = rrsfx_arena_sting(RRSFX_ARENA_WIN);
    defeat = rrsfx_arena_sting(RRSFX_ARENA_LOSE);
    C_CHECK(victory >= 0 && defeat >= 0 && victory != defeat);
    C_CHECK(victory == rrsfx_cue_index("sting.victory") && defeat == rrsfx_cue_index("sting.defeat"));
    C_CHECK(rrsfx_arena_sting(RRSFX_ARENA_DRAW) == -1 && rrsfx_arena_sting(55) == -1);
    C_CHECK(rrsfx_stings_next(NULL, "t", "m", true) == -1);
    rrsfx_stings_free(NULL);
    s = rrsfx_stings_new();
    C_CHECK(s != NULL);
    if (s == NULL) return;
    C_CHECK(rrsfx_stings_next(s, "t1", "r1m0", true) == victory);
    C_CHECK(rrsfx_stings_next(s, "t1", "r1m0", false) == -1);
    C_CHECK(rrsfx_stings_next(s, "t1", "r1m1", false) == defeat);
    C_CHECK(rrsfx_stings_next(s, NULL, NULL, true) == victory); /* NULL reads as "" */
    rrsfx_stings_free(s);
    /* settings */
    C_CHECK(RRSFX_DEFAULT_MASTER == 80 && RRSFX_DEFAULT_MUSIC == 60 && RRSFX_DEFAULT_EFFECTS == 80 && RRSFX_SLIDER_STEP == 10);
    C_CHECK(rrsfx_slider_step(90, 10) == 100 && rrsfx_slider_step(100, 10) == 100 && rrsfx_slider_step(0, -10) == 0);
    C_CHECK(rrsfx_pct_valid(0) && rrsfx_pct_valid(100) && !rrsfx_pct_valid(101) && !rrsfx_pct_valid(-1));
    C_CHECK(rrsfx_parse_on("OFF") == 0 && rrsfx_parse_on(" on ") == 1 && rrsfx_parse_on("loud") == -1);
    C_CHECK(rrsfx_parse_on(NULL) == -1 && rrsfx_parse_pct(NULL) == -1);
    C_CHECK(rrsfx_parse_pct("0") == 0 && rrsfx_parse_pct("100") == 100 && rrsfx_parse_pct("150") == -1 &&
            rrsfx_parse_pct("abc") == -1);
    C_CHECK(rrsfx_parse_pct("+5") == 5 && rrsfx_parse_pct("+") == -1 && rrsfx_parse_pct("-0") == 0 &&
            rrsfx_parse_on("on\n") == 1);
    C_CHECK(rrsfx_sting_audible(true, 80, 60) && !rrsfx_sting_audible(false, 80, 60) && !rrsfx_sting_audible(true, 0, 60) &&
            !rrsfx_sting_audible(true, 80, 0));
    /* words */
    C_CHECK(strcmp(rrsfx_word(RRSFX_WORD_SECTION), "SOUND") == 0 && strcmp(rrsfx_word(RRSFX_WORD_ON), "ON") == 0 &&
            strcmp(rrsfx_word(RRSFX_WORD_OFF), "OFF") == 0 && strcmp(rrsfx_word(RRSFX_WORD_MASTER), "MASTER") == 0 &&
            strcmp(rrsfx_word(RRSFX_WORD_MUSIC), "MUSIC") == 0 && strcmp(rrsfx_word(RRSFX_WORD_EFFECTS), "EFFECTS") == 0);
    C_CHECK(strcmp(rrsfx_word(RRSFX_WORD_FOOTER), "Plays along with your own music and follows the device volume.") == 0);
    C_CHECK(strcmp(rrsfx_word(-1), "") == 0 && strcmp(rrsfx_word(7), "") == 0);
    /* row: snprintf semantics */
    C_CHECK(rrsfx_row("MASTER", 80, buf, (int32_t)sizeof buf) == 13);
    C_CHECK(strcmp(buf, "MASTER \xC2\xB7 80%") == 0);
    memset(buf, 'x', sizeof buf);
    C_CHECK(rrsfx_row("MASTER", 80, buf, 4) == 13);
    C_CHECK(strcmp(buf, "MAS") == 0 && buf[4] == 'x');
    C_CHECK(rrsfx_row("MASTER", 80, NULL, 0) == 13);
    C_CHECK(rrsfx_row("MASTER", 80, NULL, 4) == 13);
    C_CHECK(rrsfx_row(NULL, 5, buf, (int32_t)sizeof buf) == 6 && strcmp(buf, " \xC2\xB7 5%") == 0);
}
