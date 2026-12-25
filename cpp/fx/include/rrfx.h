/* rrfx: the duel's hit effects, as a C API (C99 and C++), for Swift (the RRFx SwiftPM target) and any C caller.
 * A thin copy-in, copy-out layer over rrfx::Engine (cpp/fx/rrfx/Fx.h); every rule and number lives there.
 *
 * Units: sizes are points × density (rrfx_set_units); text sizes also × the text scale. Coordinates are y-up.
 * Enumerations are int32_t constants (RRFX_*); an unknown value is ignored (an input) or read as the first value.
 * Strings handed in (rrfx_input.label) are copied; the caller may free or change them once the call returns.
 * A drawable's text points into the engine and stays valid until the next rrfx_frame, rrfx_reset or
 * rrfx_engine_free on that engine. It is never NULL ("" for discs and rings).
 * An engine is not thread-safe: use it from one thread (the render loop). */
#ifndef RRFX_H
#define RRFX_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct rrfx_engine rrfx_engine;

/* Castle title screen. Source and destination are distinct, tightly packed, top-down RGBA8
 * buffers of RRFX_MENU_BYTES bytes each. Time is monotonic seconds. */
enum { RRFX_MENU_WIDTH = 432, RRFX_MENU_HEIGHT = 576,
       RRFX_MENU_BYTES = RRFX_MENU_WIDTH * RRFX_MENU_HEIGHT * 4, RRFX_MENU_FPS = 15 };
void rrfx_menu_frame(const uint8_t* source, uint8_t* destination, double seconds);

/* Effects level. */
static const int32_t RRFX_LEVEL_FULL = 0;
static const int32_t RRFX_LEVEL_REDUCED = 1;

/* Where an input came from (rrfx::Source). */
static const int32_t RRFX_SOURCE_ARENA_CAST = 0;
static const int32_t RRFX_SOURCE_ARENA_HIT = 1;
static const int32_t RRFX_SOURCE_SELF_CAST = 2;
static const int32_t RRFX_SOURCE_NO_POWER = 3;
static const int32_t RRFX_SOURCE_TOURNEY_HIT = 4;
static const int32_t RRFX_SOURCE_TOURNEY_ASSIST = 5;
static const int32_t RRFX_SOURCE_KNOCK_OUT = 6;        /* a knockout no hit reported: the K.O. alone, caster -> target */

/* A self cast's card-stat pick (rrfx::SelfEffect). */
static const int32_t RRFX_SELF_CAST = 0;
static const int32_t RRFX_SELF_HEAL = 1;
static const int32_t RRFX_SELF_SHIELD = 2;

/* Elements (rrfx::Element). */
static const int32_t RRFX_ELEMENT_NONE = 0;
static const int32_t RRFX_ELEMENT_PHYSICAL = 1;
static const int32_t RRFX_ELEMENT_FIRE = 2;
static const int32_t RRFX_ELEMENT_ICE = 3;
static const int32_t RRFX_ELEMENT_HOLY = 4;
static const int32_t RRFX_ELEMENT_POISON = 5;
static const int32_t RRFX_ELEMENT_NATURE = 6;
static const int32_t RRFX_ELEMENT_SHADOW = 7;

/* Effect kinds (rrfx::Kind), as rrfx_map hands them out. */
static const int32_t RRFX_KIND_CAST = 0;
static const int32_t RRFX_KIND_HIT = 1;
static const int32_t RRFX_KIND_HEAL = 2;
static const int32_t RRFX_KIND_SHIELD = 3;
static const int32_t RRFX_KIND_BLOCK = 4;
static const int32_t RRFX_KIND_KNOCK_OUT = 5;
static const int32_t RRFX_KIND_NO_POWER = 6;
static const int32_t RRFX_KIND_POISON = 7;
static const int32_t RRFX_KIND_POWER_GIFT = 8;

/* Layers (rrfx::Layer). */
static const int32_t RRFX_LAYER_STAGE = 0;
static const int32_t RRFX_LAYER_PARTY = 1;
static const int32_t RRFX_LAYER_OVERLAY = 2;

/* Drawable shapes (rrfx::Shape). */
static const int32_t RRFX_SHAPE_DISC = 0;
static const int32_t RRFX_SHAPE_RING = 1;
static const int32_t RRFX_SHAPE_TEXT = 2;

/* Pulse kinds (rrfx::PulseKind). */
static const int32_t RRFX_PULSE_WEAKNESS_HALO = 0;
static const int32_t RRFX_PULSE_OPPONENT_SHIELD = 1;
static const int32_t RRFX_PULSE_MY_SHIELD = 2;
static const int32_t RRFX_PULSE_INCOMING = 3;
static const int32_t RRFX_PULSE_DROP_RING = 4;
static const int32_t RRFX_PULSE_TARGET_RING = 5;
static const int32_t RRFX_PULSE_DRAG_AURA = 6;

/* The effect words (they live only in cpp/fx). */
static const int32_t RRFX_WORD_BLOCKED = 0;
static const int32_t RRFX_WORD_SHIELD = 1;
static const int32_t RRFX_WORD_NO_POWER = 2;
static const int32_t RRFX_WORD_KNOCK_OUT = 3;
static const int32_t RRFX_WORD_REFLECT = 4;
static const int32_t RRFX_WORD_WEAKNESS_SUFFIX = 5;

/* Colours a renderer draws with (rrfx/Palette.h), read with rrfx_palette. */
static const int32_t RRFX_PALETTE_GOLD = 0;         /* the HP trail, gold rings */
static const int32_t RRFX_PALETTE_HURT = 1;
static const int32_t RRFX_PALETTE_HEAL = 2;         /* my HP bar's fill */
static const int32_t RRFX_PALETTE_BLOCK = 3;
static const int32_t RRFX_PALETTE_WARN = 4;
static const int32_t RRFX_PALETTE_DROP_WARN = 5;
static const int32_t RRFX_PALETTE_HP_RED = 6;       /* the opponent's HP bar */
static const int32_t RRFX_PALETTE_TRACK_DARK = 7;   /* behind the HP bar and the power pips */
static const int32_t RRFX_PALETTE_GLEAM = 8;        /* the pip flash */
static const int32_t RRFX_PALETTE_WHITE = 9;
static const int32_t RRFX_PALETTE_DRAW = 10;
static const int32_t RRFX_PALETTE_ELEMENT_NONE = 11;
static const int32_t RRFX_PALETTE_POP_SHADOW = 12;  /* the pops' hard shadow */

/* The most drawables of each shape one frame holds (rrfx/Fx.h's caps: 6 bolts × 6 discs, 8 bursts × at most 3 discs and
 * 1 ring, 10 pops): a renderer's fixed node pool is sized from these. static_assert-ed in CApi.cpp. */
static const int32_t RRFX_MAX_DISCS = 60;
static const int32_t RRFX_MAX_RINGS = 8;
static const int32_t RRFX_MAX_TEXTS = 10;

/* How long a renderer keeps the point where I let a card go, for my bolt's origin (the cast's input may come after the card
 * left the hand), in milliseconds. static_assert-ed in CApi.cpp. */
static const int32_t RRFX_CAST_ORIGIN_KEEP_MS = 600;
/* How long a renderer keeps the mark that I let a card go from a drag, at most: my first admitted input for that card
 * uses it up (rrfx_card_flies); and how soon the same card by the same caster may fly again. Milliseconds;
 * static_assert-ed in CApi.cpp. */
static const int32_t RRFX_CAST_DRAG_MARK_KEEP_MS = 3000;
static const int32_t RRFX_CARD_FLIGHT_REPEAT_MS = 100;

/* A cast card's flight (rrfx/Tracks.h): its length in milliseconds and how many fly at once (a third replaces the
 * oldest). static_assert-ed in CApi.cpp. */
static const int32_t RRFX_CARD_FLIGHT_MS = 240;
static const int32_t RRFX_MAX_CARD_FLIGHTS = 2;

/* Alphas (0..255) the bars and gauge are drawn with; static_assert-ed against rrfx/Palette.h in CApi.cpp. */
static const int32_t RRFX_HP_TRACK_ALPHA = 220;     /* TRACK_DARK behind my HP bar */
static const int32_t RRFX_POWER_TRACK_ALPHA = 235;  /* TRACK_DARK behind each power pip */
static const int32_t RRFX_GLEAM_ALPHA = 190;        /* GLEAM at its brightest; × the flash from rrfx_power */

/* One effect input (rrfx::Input); start from rrfx_input_defaults(). */
typedef struct rrfx_input {
    int64_t seq;
    int32_t source;
    int32_t caster, target, aimed; /* -1 = none; aimed only for a hit a Guard Ally guard took */
    const char* label;             /* the card's catalog name; NULL = "" */
    int32_t element;
    int32_t amount;
    bool weakness, blocked, knocked_out, poison, siphon;
    int32_t reflected;             /* Arena: the number; tournament: 1 = yes */
    int32_t self_effect;
    int32_t healed, power;
    bool revived, shielded, guarded;
} rrfx_input;

/* One mapped effect event (rrfx::Event), the part a sound needs: kind (RRFX_KIND_*), heroes by slot, element. */
typedef struct rrfx_event {
    int64_t seq;
    int32_t kind, actor, target, element;
    bool weakness, pop_only;
} rrfx_event;

/* A hero's place on screen (rrfx::Anchor). */
typedef struct rrfx_anchor {
    int32_t slot;
    float x, y, radius;
    int32_t layer;
    bool is_me;
} rrfx_anchor;

/* One thing to draw this frame (rrfx::Drawable). alpha is 0..255. */
typedef struct rrfx_drawable {
    int32_t shape;
    int32_t layer;
    float x, y, radius, thickness;
    int32_t segments;              /* rings: 6 = the hex ring */
    uint32_t rgb;                  /* 0xRRGGBB */
    float alpha;
    float scale;
    const char* text;              /* valid until the next rrfx_frame; never NULL */
    float text_size;
} rrfx_drawable;

/* How a pulsing ring or outline looks (rrfx::RingStyle); sizes in points, see rrfx/Pulse.h. */
typedef struct rrfx_ring_style {
    float alpha, pad, thickness, radius;
    uint32_t rgb;
    bool visible;
} rrfx_ring_style;

rrfx_input rrfx_input_defaults(void);

rrfx_engine* rrfx_engine_new(void);           /* NULL if out of memory */
void rrfx_engine_free(rrfx_engine* e);         /* NULL is fine */

void rrfx_set_units(rrfx_engine* e, float density, float text_scale);
void rrfx_set_level(rrfx_engine* e, int32_t level);
void rrfx_set_anchors(rrfx_engine* e, const rrfx_anchor* anchors, int32_t count);
void rrfx_set_hand_rect(rrfx_engine* e, float mid_x, float top);
void rrfx_set_cast_origin(rrfx_engine* e, int32_t slot, float x, float y);
/* The origin of that slot's cast numbered seq (rrfx::Engine::setCastOrigin): each cast of a batch keeps its own. */
void rrfx_set_cast_origin_for(rrfx_engine* e, int32_t slot, int64_t seq, float x, float y);
void rrfx_clear_hand_rect(rrfx_engine* e);     /* no hand on screen: NO POWER shows over my anchor */
void rrfx_push(rrfx_engine* e, const rrfx_input* input);
/* The effect events one input maps to (rrfx::map), with no engine: copies up to cap of them into out and returns how
 * many map produced (may exceed cap; then only the first cap are written). NULL input or an unknown source → 0. */
int32_t rrfx_map(const rrfx_input* input, rrfx_event* out, int32_t cap);
void rrfx_push_result(rrfx_engine* e, int32_t outcome /* 1 win, -1 lose, 0 other */, float cx, float cy, float h);
void rrfx_step(rrfx_engine* e, float dt);
bool rrfx_active(const rrfx_engine* e);
double rrfx_clock(const rrfx_engine* e);       /* the engine's clock, for rrfx_pulse */
void rrfx_reset(rrfx_engine* e);               /* a new match */

/* A renderer's floor for the numbered input list it is sent again and again, newest last (rrfx::InputGate), kept per
 * engine and cleared by rrfx_reset. Call rrfx_gate_prime once per list with its newest seq (0 for none): true for the
 * first list since the engine was made or reset, and then push none of it (a scene rebuilt mid-match, or a phone that
 * joins late, plays nothing stale). Otherwise push each input that rrfx_gate_admit lets through (true once per seq above
 * the floor, which then moves to it). */
bool rrfx_gate_prime(rrfx_engine* e, int64_t newest);
bool rrfx_gate_admit(rrfx_engine* e, int64_t seq);
/* The gate's floor (the newest seq primed or admitted; 0 after a reset) and whether a list primed it since the reset:
 * a renderer can skip building a list whose newest seq is not above it. */
int64_t rrfx_gate_last(const rrfx_engine* e);
bool rrfx_gate_primed(const rrfx_engine* e);

/* Builds the frame and returns how many drawables it has; read them with rrfx_drawable_at. */
int32_t rrfx_frame(rrfx_engine* e);
bool rrfx_drawable_at(const rrfx_engine* e, int32_t index, rrfx_drawable* out); /* false if out of range */
/* The last frame's shake offset and the slot whose hit started it (-1 = none). Any pointer may be NULL. */
void rrfx_shake(const rrfx_engine* e, float* x, float* y, int32_t* slot);
/* The last frame's NO POWER card shake (x), for every card but the dragged one. */
float rrfx_card_fail_offset(const rrfx_engine* e);

void rrfx_set_hp(rrfx_engine* e, int32_t slot, float hp, float max);
void rrfx_hp(const rrfx_engine* e, int32_t slot, float* shown, float* trail);
void rrfx_set_power(rrfx_engine* e, int32_t slot, double power_milli, double refill_per_second, int32_t max);
void rrfx_power(const rrfx_engine* e, int32_t slot, float* shown, float* flash, int32_t* pip);

void rrfx_pulse(int32_t kind, double clock, int32_t level, uint32_t base_rgb, bool hovered, bool allowed,
                rrfx_ring_style* out);
void rrfx_lift(float progress, float* scale, float* raise);
float rrfx_spring_back(float age);
/* One hand card's lift (rrfx::cardLiftProgress over liftSeconds, the SwiftUI ease-out): start from a zeroed track; each
 * frame aim it at raised (selected or dragged) and advance it dt seconds (at full level only; reduced snaps); returns the
 * progress 0..1 for rrfx_lift. */
typedef struct rrfx_lift_track {
    float start, end, elapsed, duration;
} rrfx_lift_track;
float rrfx_lift_step(rrfx_lift_track* track, bool raised, float dt, int32_t level);
/* A cast card's flight (rrfx::CardFlight): the face's centre (y-up), its scale (× the hand card's size), alpha 0..1,
 * progress 0..1, and done (draw nothing). */
typedef struct rrfx_card_flight {
    float x, y, scale, alpha, progress;
    bool done;
} rrfx_card_flight;
/* Where a flight from (sx, sy) to (ex, ey) is age_ms after it started (rrfx::cardFlightAt); always done when reduced.
 * NULL out is fine. */
void rrfx_card_flight_at(float sx, float sy, float ex, float ey, float age_ms, int32_t level, rrfx_card_flight* out);
/* Whether an input starts a card flight (rrfx::cardFlies): a cast of my card (RRFX_SOURCE_ARENA_CAST, _SELF_CAST,
 * _TOURNEY_HIT that is no poison tick, _TOURNEY_ASSIST; caster == my_slot >= 0) at the full level, not let go from a drag
 * (drag_mark_age_ms: how long ago this card was let go from a drag, the mark kept until my first admitted input for the
 * card uses it up; under RRFX_CAST_DRAG_MARK_KEEP_MS stops it) and not the same cast again (since_same_cast_ms: since the
 * last admitted input of this card by this caster; under RRFX_CARD_FLIGHT_REPEAT_MS stops it). Negative: none. An
 * unknown source: false. */
bool rrfx_card_flies(int32_t source, int32_t caster, int32_t my_slot, bool poison, float drag_mark_age_ms,
                     float since_same_cast_ms, int32_t level);
/* How far below a pop its shadow sits, in points (negative: down; × density on Cocos). */
float rrfx_pop_shadow_dy(void);

/* A palette colour (0xRRGGBB, RRFX_PALETTE_*); 0 for an unknown id. */
uint32_t rrfx_palette(int32_t id);
/* An element's colour (RRFX_ELEMENT_*); an unknown element has ELEMENT_NONE's. */
uint32_t rrfx_element_color(int32_t element);

/* An element by its lowercase name ("fire", as Kotlin's DuelFxInput and Swift's RaidElement name it); NULL, "" or an unknown
 * name is RRFX_ELEMENT_NONE. */
int32_t rrfx_element_from(const char* name);

/* An effect word; "" for an unknown id. The pointer is static. */
const char* rrfx_word(int32_t id);

#ifdef __cplusplus
}
#endif

#endif /* RRFX_H */
