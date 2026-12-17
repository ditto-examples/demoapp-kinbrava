/* The C header from C99: what Swift sees. */
#include "CTest.h"
#include "rrfx.h"

#include <string.h>

void rrfx_c_test_api_round_trip(void) {
    rrfx_engine* e = rrfx_engine_new();
    C_CHECK(e != NULL);
    if (e == NULL) return;
    rrfx_set_units(e, 1.0f, 1.0f);
    rrfx_set_level(e, RRFX_LEVEL_FULL);

    rrfx_anchor anchors[2];
    memset(anchors, 0, sizeof anchors);
    anchors[0].slot = 0;
    anchors[0].x = 100;
    anchors[0].y = 100;
    anchors[0].radius = 30;
    anchors[0].layer = RRFX_LAYER_PARTY;
    anchors[0].is_me = true;
    anchors[1].slot = 1;
    anchors[1].x = 100;
    anchors[1].y = 400;
    anchors[1].radius = 50;
    anchors[1].layer = RRFX_LAYER_STAGE;
    anchors[1].is_me = false;
    rrfx_set_anchors(e, anchors, 2);
    rrfx_set_hp(e, 1, 100, 100);

    {
        char label[16];
        rrfx_input in = rrfx_input_defaults();
        C_CHECK(in.aimed == -1 && in.caster == -1 && in.target == -1);
        in.seq = 1;
        in.source = RRFX_SOURCE_TOURNEY_HIT;
        in.caster = 0;
        in.target = 1;
        in.amount = 12;
        in.element = RRFX_ELEMENT_FIRE;
        strcpy(label, "Fireball");
        in.label = label;
        rrfx_push(e, &in);
        /* Strings are copied in: the caller's buffer may change at once. */
        strcpy(label, "XXXXXXXX");
    }
    rrfx_set_hp(e, 1, 50, 100);

    for (int i = 0; i < 30; ++i) rrfx_step(e, 0.01f);
    C_CHECK(rrfx_active(e));

    {
        const int32_t n = rrfx_frame(e);
        bool found = false;
        int32_t i;
        C_CHECK(n > 0);
        for (i = 0; i < n; ++i) {
            rrfx_drawable d;
            C_CHECK(rrfx_drawable_at(e, i, &d));
            C_CHECK(d.text != NULL);
            if (d.shape == RRFX_SHAPE_TEXT && strcmp(d.text, "-12") == 0) {
                found = true;
                C_CHECK(d.layer == RRFX_LAYER_STAGE);
                C_CHECK(d.rgb == 0xFF613D);
                C_CHECK(d.text_size >= 10);
            }
        }
        C_CHECK(found);
        {
            rrfx_drawable out;
            C_CHECK(!rrfx_drawable_at(e, n, &out));
            C_CHECK(!rrfx_drawable_at(e, -1, &out));
        }
    }

    {
        float x = 99, y = 99;
        int32_t slot = -5;
        rrfx_shake(e, &x, &y, &slot);
        C_CHECK(slot == 1);                    /* the hit's shake is still running at 0.3 s */
        C_CHECK(rrfx_card_fail_offset(e) == 0);
    }
    {
        float shown = 0, trail = 0;
        rrfx_hp(e, 1, &shown, &trail);
        C_CHECK(shown < 100 && shown > 50);    /* sliding since the impact at 0.27 s */
    }
    {
        float shown = 0, flash = 0;
        int32_t pip = -1;
        rrfx_set_power(e, 0, 2000, 0, 10);
        rrfx_set_power(e, 0, 3000, 0, 10);
        rrfx_power(e, 0, &shown, &flash, &pip);
        C_CHECK(shown == 2 && flash == 1 && pip == 2);
    }
    {
        rrfx_ring_style s;
        rrfx_pulse(RRFX_PULSE_DROP_RING, 0, RRFX_LEVEL_REDUCED, 0, false, true, &s);
        C_CHECK(s.visible && s.rgb == 0xFFD75E && s.alpha == 140);
        rrfx_pulse(RRFX_PULSE_MY_SHIELD, 0, RRFX_LEVEL_REDUCED, 0, false, true, &s);
        C_CHECK(!s.visible);
    }
    {
        float scale = 0, raise = 0;
        rrfx_lift(1, &scale, &raise);
        C_CHECK(scale > 1.059f && scale < 1.061f && raise == 14);
        C_CHECK(rrfx_spring_back(0) == 1 && rrfx_spring_back(0.3f) == 0);
    }
    {
        /* The lift eases over the module's liftSeconds (.15) at full level, snaps when reduced, and a repeated aim
         * doesn't restart it. */
        rrfx_lift_track t;
        memset(&t, 0, sizeof t);
        C_CHECK(rrfx_lift_step(&t, false, 0.016f, RRFX_LEVEL_FULL) == 0);
        const float a = rrfx_lift_step(&t, true, 0.05f, RRFX_LEVEL_FULL);
        C_CHECK(a > 0 && a < 1);
        const float b = rrfx_lift_step(&t, true, 0.05f, RRFX_LEVEL_FULL);
        C_CHECK(b > a && b < 1);
        C_CHECK(rrfx_lift_step(&t, true, 0.1f, RRFX_LEVEL_FULL) == 1);
        C_CHECK(rrfx_lift_step(&t, false, 0, RRFX_LEVEL_REDUCED) == 0);
        C_CHECK(rrfx_lift_step(&t, true, 0, RRFX_LEVEL_REDUCED) == 1);
        C_CHECK(rrfx_lift_step(NULL, true, 0.1f, RRFX_LEVEL_FULL) == 0);
        C_CHECK(rrfx_pop_shadow_dy() < 0);
        C_CHECK(rrfx_palette(RRFX_PALETTE_POP_SHADOW) == 0x000000);
    }

    C_CHECK(strcmp(rrfx_word(RRFX_WORD_KNOCK_OUT), "K.O.!") == 0);
    C_CHECK(strcmp(rrfx_word(RRFX_WORD_BLOCKED), "BLOCKED!") == 0);
    C_CHECK(strcmp(rrfx_word(RRFX_WORD_SHIELD), "SHIELD") == 0);
    C_CHECK(strcmp(rrfx_word(RRFX_WORD_NO_POWER), "NO POWER") == 0);
    C_CHECK(strcmp(rrfx_word(RRFX_WORD_REFLECT), "REFLECT") == 0);
    C_CHECK(strcmp(rrfx_word(RRFX_WORD_WEAKNESS_SUFFIX), " x3!") == 0);
    C_CHECK(strcmp(rrfx_word(999), "") == 0);

    /* Task 7: the cast origin by seq and clearing the hand reach the C header. */
    rrfx_reset(e);
    rrfx_set_cast_origin_for(e, 0, 1, 140, 30);
    rrfx_clear_hand_rect(e);
    {
        rrfx_input in = rrfx_input_defaults();
        int32_t n, i;
        bool charge = false, noPower = false;
        in.seq = 1;
        in.source = RRFX_SOURCE_ARENA_CAST;
        in.caster = 0;
        in.target = 1;
        rrfx_push(e, &in);
        in.seq = 2;
        in.source = RRFX_SOURCE_NO_POWER;
        in.target = 0;
        rrfx_push(e, &in);
        rrfx_step(e, 0);
        n = rrfx_frame(e);
        for (i = 0; i < n; ++i) {
            rrfx_drawable d;
            if (!rrfx_drawable_at(e, i, &d)) continue;
            if (d.shape == RRFX_SHAPE_DISC && d.x == 140 && d.y == 30) charge = true;
            if (d.shape == RRFX_SHAPE_TEXT && strcmp(d.text, "NO POWER") == 0 && d.y == 130) noPower = true;
        }
        C_CHECK(charge);
        C_CHECK(noPower);
    }

    rrfx_reset(e);
    C_CHECK(!rrfx_active(e));
    C_CHECK(rrfx_clock(e) > 0.29);
    rrfx_engine_free(e);
    rrfx_engine_free(NULL);
}

/* Task 8: the input gate (rrfx::InputGate) through the C API, for Swift's FxEngine. The first list after a new engine or
   rrfx_reset only sets the floor; later lists admit each newer seq once. */
void rrfx_c_test_input_gate(void) {
    rrfx_engine* e = rrfx_engine_new();
    C_CHECK(e != NULL);
    if (e == NULL) return;
    C_CHECK(!rrfx_gate_primed(e) && rrfx_gate_last(e) == 0);
    C_CHECK(rrfx_gate_prime(e, 7));      /* the first list: primes, plays none */
    C_CHECK(rrfx_gate_primed(e) && rrfx_gate_last(e) == 7);
    C_CHECK(!rrfx_gate_prime(e, 9));     /* later lists: not a prime */
    C_CHECK(!rrfx_gate_admit(e, 7));     /* at the floor */
    C_CHECK(rrfx_gate_admit(e, 8));
    C_CHECK(!rrfx_gate_admit(e, 8));     /* once */
    C_CHECK(rrfx_gate_admit(e, 9));
    C_CHECK(rrfx_gate_last(e) == 9);     /* the floor follows each admitted seq */
    C_CHECK(rrfx_element_from("fire") == RRFX_ELEMENT_FIRE);
    C_CHECK(rrfx_element_from("holy") == RRFX_ELEMENT_HOLY);
    C_CHECK(rrfx_element_from("") == RRFX_ELEMENT_NONE);
    C_CHECK(rrfx_element_from(NULL) == RRFX_ELEMENT_NONE);
    C_CHECK(rrfx_element_from("FIRE") == RRFX_ELEMENT_NONE);
    rrfx_reset(e);                       /* a new match: primes again */
    C_CHECK(!rrfx_gate_primed(e) && rrfx_gate_last(e) == 0);
    C_CHECK(rrfx_gate_prime(e, 0));
    C_CHECK(rrfx_gate_admit(e, 1));
    rrfx_engine_free(e);
}

/* Final review: a knockout no hit reported comes in as RRFX_SOURCE_KNOCK_OUT (the K.O. word over the target), and a frame
   never draws more of a shape than RRFX_MAX_* (a renderer's fixed pool is sized from them): six bolts in flight and eight
   heal bursts at once reach the disc maximum exactly. */
void rrfx_c_test_knock_out_and_maxima(void) {
    rrfx_engine* e = rrfx_engine_new();
    rrfx_anchor anchors[2];
    int64_t seq = 0;
    int32_t i, n, discs = 0, rings = 0, texts = 0;
    bool ko = false;
    C_CHECK(e != NULL);
    if (e == NULL) return;
    rrfx_set_units(e, 1.0f, 1.0f);
    memset(anchors, 0, sizeof anchors);
    anchors[0].slot = 0; anchors[0].x = 100; anchors[0].y = 100; anchors[0].radius = 30; anchors[0].is_me = true;
    anchors[1].slot = 1; anchors[1].x = 100; anchors[1].y = 400; anchors[1].radius = 50;
    rrfx_set_anchors(e, anchors, 2);
    {
        rrfx_input in = rrfx_input_defaults();
        in.seq = ++seq;
        in.source = RRFX_SOURCE_KNOCK_OUT;
        in.caster = 0;
        in.target = 1;
        rrfx_push(e, &in);
    }
    rrfx_step(e, 0.01f);
    n = rrfx_frame(e);
    for (i = 0; i < n; ++i) {
        rrfx_drawable d;
        rrfx_drawable_at(e, i, &d);
        if (d.shape == RRFX_SHAPE_TEXT && strcmp(d.text, rrfx_word(RRFX_WORD_KNOCK_OUT)) == 0) ko = d.y > 300;
    }
    C_CHECK(ko);

    rrfx_reset(e);
    {
        rrfx_input in = rrfx_input_defaults();
        in.seq = ++seq; /* the first batch after a reset: one input, so the rest are a later batch that plays in full */
        in.source = RRFX_SOURCE_NO_POWER;
        in.caster = 0;
        in.target = 0;
        rrfx_push(e, &in);
        rrfx_step(e, 0.01f);
        for (i = 0; i < 8; ++i) {
            in = rrfx_input_defaults();
            in.seq = ++seq;
            in.source = RRFX_SOURCE_SELF_CAST;
            in.self_effect = RRFX_SELF_HEAL;
            in.caster = i % 2;
            in.target = i % 2;
            in.amount = 5;
            rrfx_push(e, &in);
        }
        for (i = 0; i < 9; ++i) {
            in = rrfx_input_defaults();
            in.seq = ++seq;
            in.source = RRFX_SOURCE_ARENA_CAST;
            in.caster = 0;
            in.target = 1;
            rrfx_push(e, &in);
        }
    }
    rrfx_step(e, 0.1f);
    n = rrfx_frame(e);
    for (i = 0; i < n; ++i) {
        rrfx_drawable d;
        rrfx_drawable_at(e, i, &d);
        if (d.shape == RRFX_SHAPE_DISC) ++discs;
        else if (d.shape == RRFX_SHAPE_RING) ++rings;
        else ++texts;
    }
    C_CHECK(discs == RRFX_MAX_DISCS);
    C_CHECK(rings <= RRFX_MAX_RINGS && rings == 8);
    C_CHECK(texts <= RRFX_MAX_TEXTS);
    rrfx_engine_free(e);
}

void rrfx_c_test_map_hands_out_events(void) {
    rrfx_event out[8];
    int32_t n, i, hits = 0;
    rrfx_input in = rrfx_input_defaults();
    in.seq = 7;
    in.source = RRFX_SOURCE_ARENA_HIT;
    in.caster = 0;
    in.target = 1;
    in.element = RRFX_ELEMENT_FIRE;
    in.amount = 12;
    in.weakness = true;
    memset(out, 0, sizeof out);
    n = rrfx_map(&in, out, 8);
    C_CHECK(n >= 1 && n <= 8);
    for (i = 0; i < n && i < 8; ++i) {
        C_CHECK(out[i].seq == 7);
        if (out[i].kind == RRFX_KIND_HIT && out[i].element == RRFX_ELEMENT_FIRE && out[i].weakness && out[i].target == 1)
            ++hits;
    }
    C_CHECK(hits == 1);

    {
        rrfx_event untouched;
        memset(&untouched, 0x5a, sizeof untouched);
        C_CHECK(rrfx_map(&in, &untouched, 0) == n);
        C_CHECK(untouched.kind == 0x5a5a5a5a); /* nothing written */
    }
    C_CHECK(rrfx_map(NULL, out, 4) == 0);

    in = rrfx_input_defaults();
    in.seq = 8;
    in.source = RRFX_SOURCE_NO_POWER;
    in.caster = 0;
    n = rrfx_map(&in, out, 8);
    C_CHECK(n >= 1);
    {
        bool found = false;
        for (i = 0; i < n && i < 8; ++i)
            if (out[i].kind == RRFX_KIND_NO_POWER) found = true;
        C_CHECK(found);
    }
}

void rrfx_c_test_card_flight(void) {
    rrfx_card_flight f;
    memset(&f, 0, sizeof f);
    C_CHECK(RRFX_CARD_FLIGHT_MS == 240 && RRFX_MAX_CARD_FLIGHTS == 2);
    rrfx_card_flight_at(10, 20, 110, 420, 0, RRFX_LEVEL_FULL, &f);
    C_CHECK(f.x == 10 && f.y == 20 && f.scale == 1 && f.alpha == 1 && f.progress == 0 && !f.done);
    rrfx_card_flight_at(10, 20, 110, 420, 120, RRFX_LEVEL_FULL, &f);
    C_CHECK(f.progress > 0.5f && f.progress < 1 && f.y > 20 + 400 * f.progress && !f.done);
    C_CHECK(f.scale < 1 && f.scale > 0.35f && f.alpha == 1);
    rrfx_card_flight_at(10, 20, 110, 420, (float)RRFX_CARD_FLIGHT_MS, RRFX_LEVEL_FULL, &f);
    C_CHECK(f.done && f.alpha == 0 && f.scale > 0.349f && f.scale < 0.351f);
    C_CHECK(f.x > 109.99f && f.x < 110.01f && f.y > 419.99f && f.y < 420.01f);
    rrfx_card_flight_at(10, 20, 110, 420, 0, RRFX_LEVEL_REDUCED, &f);
    C_CHECK(f.done && f.alpha == 0);
    rrfx_card_flight_at(10, 20, 110, 420, 0, RRFX_LEVEL_FULL, NULL); /* NULL out is fine */

    C_CHECK(RRFX_CAST_DRAG_MARK_KEEP_MS == 3000 && RRFX_CARD_FLIGHT_REPEAT_MS == 100);
    C_CHECK(rrfx_card_flies(RRFX_SOURCE_ARENA_CAST, 0, 0, false, -1, -1, RRFX_LEVEL_FULL));
    C_CHECK(rrfx_card_flies(RRFX_SOURCE_TOURNEY_ASSIST, 1, 1, false, -1, -1, RRFX_LEVEL_FULL));
    C_CHECK(!rrfx_card_flies(RRFX_SOURCE_ARENA_CAST, 0, 0, false, 0, -1, RRFX_LEVEL_FULL));
    C_CHECK(!rrfx_card_flies(RRFX_SOURCE_TOURNEY_HIT, 0, 0, false, 800, -1, RRFX_LEVEL_FULL)); /* a drag mark at 800 ms */
    C_CHECK(rrfx_card_flies(RRFX_SOURCE_TOURNEY_HIT, 0, 0, false, (float)RRFX_CAST_DRAG_MARK_KEEP_MS, -1, RRFX_LEVEL_FULL));
    C_CHECK(!rrfx_card_flies(RRFX_SOURCE_TOURNEY_HIT, 0, 0, false, -1, 50, RRFX_LEVEL_FULL)); /* the same cast again */
    C_CHECK(rrfx_card_flies(RRFX_SOURCE_TOURNEY_HIT, 0, 0, false, -1, (float)RRFX_CARD_FLIGHT_REPEAT_MS, RRFX_LEVEL_FULL));
    C_CHECK(!rrfx_card_flies(RRFX_SOURCE_ARENA_CAST, 0, 0, false, -1, -1, RRFX_LEVEL_REDUCED));
    C_CHECK(!rrfx_card_flies(RRFX_SOURCE_TOURNEY_HIT, 0, 0, true, -1, -1, RRFX_LEVEL_FULL));
    C_CHECK(!rrfx_card_flies(RRFX_SOURCE_ARENA_HIT, 0, 0, false, -1, -1, RRFX_LEVEL_FULL));
    C_CHECK(!rrfx_card_flies(RRFX_SOURCE_TOURNEY_HIT, 1, 0, false, -1, -1, RRFX_LEVEL_FULL));
    C_CHECK(!rrfx_card_flies(99, 0, 0, false, -1, -1, RRFX_LEVEL_FULL));
}
