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
