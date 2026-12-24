// The C API (include/rrfx.h): copy in, copy out, no rules of its own.
#include "rrfx.h"

#include "rrfx/Fx.h"
#include "rrfx/Pulse.h"
#include "rrfx/Tracks.h"
#include "rrfx/Words.h"

#include <new>
#include <vector>

struct rrfx_engine {
    rrfx::Engine engine;
    const rrfx::Frame* frame = nullptr; // the last rrfx_frame's
    std::vector<rrfx::Anchor> anchors;  // reused by rrfx_set_anchors
    rrfx::InputGate gate;               // rrfx_gate_prime / rrfx_gate_admit; reset with the engine
};

namespace {
using namespace rrfx;

static_assert(static_cast<int>(Source::KnockOut) == RRFX_SOURCE_KNOCK_OUT, "RRFX_SOURCE_* follow rrfx::Source");
static_assert(RRFX_MAX_DISCS == kMaxDiscs && RRFX_MAX_RINGS == kMaxRings && RRFX_MAX_TEXTS == kMaxTexts, "one source: rrfx/Fx.h");
static_assert(RRFX_CAST_ORIGIN_KEEP_MS == kCastOriginKeepMs, "one source: rrfx/Fx.h");
static_assert(RRFX_CAST_DRAG_MARK_KEEP_MS == kCastDragMarkKeepMs && RRFX_CARD_FLIGHT_REPEAT_MS == kCardFlightRepeatMs,
              "one source: rrfx/Fx.h");
static_assert(RRFX_CARD_FLIGHT_MS == kCardFlightMs && RRFX_MAX_CARD_FLIGHTS == kMaxCardFlights, "one source: rrfx/Tracks.h");
static_assert(static_cast<int>(SelfEffect::Shield) == 2, "RRFX_SELF_* follow rrfx::SelfEffect");
static_assert(static_cast<int>(Element::Shadow) == RRFX_ELEMENT_SHADOW, "RRFX_ELEMENT_* follow rrfx::Element");
static_assert(static_cast<int>(Kind::Cast) == RRFX_KIND_CAST && static_cast<int>(Kind::Hit) == RRFX_KIND_HIT &&
                  static_cast<int>(Kind::Heal) == RRFX_KIND_HEAL && static_cast<int>(Kind::Shield) == RRFX_KIND_SHIELD &&
                  static_cast<int>(Kind::Block) == RRFX_KIND_BLOCK && static_cast<int>(Kind::KnockOut) == RRFX_KIND_KNOCK_OUT &&
                  static_cast<int>(Kind::NoPower) == RRFX_KIND_NO_POWER && static_cast<int>(Kind::Poison) == RRFX_KIND_POISON &&
                  static_cast<int>(Kind::PowerGift) == RRFX_KIND_POWER_GIFT,
              "RRFX_KIND_* follow rrfx::Kind");
static_assert(static_cast<int>(Layer::Overlay) == 2, "RRFX_LAYER_* follow rrfx::Layer");
static_assert(static_cast<int>(Shape::Text) == 2, "RRFX_SHAPE_* follow rrfx::Shape");
static_assert(static_cast<int>(PulseKind::DragAura) == 6, "RRFX_PULSE_* follow rrfx::PulseKind");
static_assert(RRFX_HP_TRACK_ALPHA == palette::hpTrackAlpha, "one source: rrfx/Palette.h");
static_assert(RRFX_POWER_TRACK_ALPHA == palette::powerTrackAlpha, "one source: rrfx/Palette.h");
static_assert(RRFX_GLEAM_ALPHA == palette::gleamAlpha, "one source: rrfx/Palette.h");

bool inRange(int32_t v, int32_t last) { return v >= 0 && v <= last; }

Level levelOf(int32_t v) { return v == RRFX_LEVEL_REDUCED ? Level::Reduced : Level::Full; }

template <typename E> E enumOr(int32_t v, int32_t last, E fallback) {
    return inRange(v, last) ? static_cast<E>(v) : fallback;
}
// The C input as an rrfx::Input; false for NULL or an unknown source (nothing to push or map).
bool inputFrom(const rrfx_input* input, Input& in) {
    if (input == nullptr || !inRange(input->source, RRFX_SOURCE_KNOCK_OUT)) return false;
    in.seq = input->seq;
    in.source = static_cast<Source>(input->source);
    in.caster = input->caster;
    in.target = input->target;
    in.aimed = input->aimed;
    in.label = input->label != nullptr ? input->label : "";
    in.element = enumOr(input->element, RRFX_ELEMENT_SHADOW, Element::None);
    in.amount = input->amount;
    in.weakness = input->weakness;
    in.blocked = input->blocked;
    in.knockedOut = input->knocked_out;
    in.poison = input->poison;
    in.siphon = input->siphon;
    in.reflected = input->reflected;
    in.selfEffect = enumOr(input->self_effect, RRFX_SELF_SHIELD, SelfEffect::Cast);
    in.healed = input->healed;
    in.power = input->power;
    in.revived = input->revived;
    in.shielded = input->shielded;
    in.guarded = input->guarded;
    return true;
}
} // namespace

extern "C" {

rrfx_input rrfx_input_defaults(void) {
    rrfx_input in{};
    in.source = RRFX_SOURCE_ARENA_CAST;
    in.caster = in.target = in.aimed = -1;
    in.label = nullptr;
    in.element = RRFX_ELEMENT_NONE;
    in.self_effect = RRFX_SELF_CAST;
    return in;
}

rrfx_engine* rrfx_engine_new(void) { return new (std::nothrow) rrfx_engine(); }

void rrfx_engine_free(rrfx_engine* e) { delete e; }

void rrfx_set_units(rrfx_engine* e, float density, float text_scale) { e->engine.setUnits(density, text_scale); }

void rrfx_set_level(rrfx_engine* e, int32_t level) { e->engine.setLevel(levelOf(level)); }

void rrfx_set_anchors(rrfx_engine* e, const rrfx_anchor* anchors, int32_t count) {
    e->anchors.clear();
    for (int32_t i = 0; anchors != nullptr && i < count; ++i) {
        const rrfx_anchor& a = anchors[i];
        Anchor out;
        out.slot = a.slot;
        out.x = a.x;
        out.y = a.y;
        out.radius = a.radius;
        out.layer = enumOr(a.layer, RRFX_LAYER_OVERLAY, Layer::Stage);
        out.isMe = a.is_me;
        e->anchors.push_back(out);
    }
    e->engine.setAnchors(e->anchors);
}

void rrfx_set_hand_rect(rrfx_engine* e, float mid_x, float top) { e->engine.setHandRect(mid_x, top); }

void rrfx_set_cast_origin(rrfx_engine* e, int32_t slot, float x, float y) { e->engine.setCastOrigin(slot, x, y); }

void rrfx_set_cast_origin_for(rrfx_engine* e, int32_t slot, int64_t seq, float x, float y) {
    e->engine.setCastOrigin(slot, x, y, seq);
}

void rrfx_clear_hand_rect(rrfx_engine* e) { e->engine.clearHandRect(); }

void rrfx_push(rrfx_engine* e, const rrfx_input* input) {
    Input in;
    if (inputFrom(input, in)) e->engine.push(in);
}

int32_t rrfx_map(const rrfx_input* input, rrfx_event* out, int32_t cap) {
    Input in;
    if (!inputFrom(input, in)) return 0;
    const std::vector<Event> events = map(in);
    for (size_t i = 0; out != nullptr && i < events.size() && static_cast<int64_t>(i) < cap; ++i) {
        const Event& ev = events[i];
        rrfx_event& o = out[i];
        o.seq = ev.seq;
        o.kind = static_cast<int32_t>(ev.kind);
        o.actor = ev.actor;
        o.target = ev.target;
        o.element = static_cast<int32_t>(ev.element);
        o.weakness = ev.weakness;
        o.pop_only = ev.popOnly;
    }
    return static_cast<int32_t>(events.size());
}

void rrfx_push_result(rrfx_engine* e, int32_t outcome, float cx, float cy, float h) {
    e->engine.pushResult(outcome, cx, cy, h);
}

void rrfx_step(rrfx_engine* e, float dt) { e->engine.step(dt); }

bool rrfx_active(const rrfx_engine* e) { return e->engine.active(); }

double rrfx_clock(const rrfx_engine* e) { return e->engine.clock(); }

void rrfx_reset(rrfx_engine* e) {
    e->engine.reset();
    e->gate.reset();
    e->frame = nullptr;
}

bool rrfx_gate_prime(rrfx_engine* e, int64_t newest) { return e->gate.prime(newest); }

bool rrfx_gate_admit(rrfx_engine* e, int64_t seq) { return e->gate.admit(seq); }

int64_t rrfx_gate_last(const rrfx_engine* e) { return e->gate.last(); }

bool rrfx_gate_primed(const rrfx_engine* e) { return e->gate.primed(); }

int32_t rrfx_frame(rrfx_engine* e) {
    e->frame = &e->engine.frame();
    return static_cast<int32_t>(e->frame->drawables.size());
}

bool rrfx_drawable_at(const rrfx_engine* e, int32_t index, rrfx_drawable* out) {
    if (out == nullptr || e->frame == nullptr || index < 0 ||
        static_cast<size_t>(index) >= e->frame->drawables.size())
        return false;
    const Drawable& d = e->frame->drawables[static_cast<size_t>(index)];
    out->shape = static_cast<int32_t>(d.shape);
    out->layer = static_cast<int32_t>(d.layer);
    out->x = d.x;
    out->y = d.y;
    out->radius = d.radius;
    out->thickness = d.thickness;
    out->segments = d.segments;
    out->rgb = d.rgb;
    out->alpha = d.alpha;
    out->scale = d.scale;
    out->text = d.text.c_str();
    out->text_size = d.textSize;
    return true;
}

void rrfx_shake(const rrfx_engine* e, float* x, float* y, int32_t* slot) {
    const Frame* f = e->frame;
    if (x != nullptr) *x = f ? f->shakeX : 0.0f;
    if (y != nullptr) *y = f ? f->shakeY : 0.0f;
    if (slot != nullptr) *slot = f ? f->shakeSlot : -1;
}

float rrfx_card_fail_offset(const rrfx_engine* e) { return e->frame ? e->frame->cardFailOffsetX : 0.0f; }

void rrfx_set_hp(rrfx_engine* e, int32_t slot, float hp, float max) { e->engine.setHp(slot, hp, max); }

void rrfx_hp(const rrfx_engine* e, int32_t slot, float* shown, float* trail) {
    const HpTrack& t = e->engine.hp(slot);
    if (shown != nullptr) *shown = t.shown();
    if (trail != nullptr) *trail = t.trail();
}

void rrfx_set_power(rrfx_engine* e, int32_t slot, double power_milli, double refill_per_second, int32_t max) {
    e->engine.setPower(slot, power_milli, refill_per_second, max);
}

void rrfx_power(const rrfx_engine* e, int32_t slot, float* shown, float* flash, int32_t* pip) {
    const PowerTrack& t = e->engine.power(slot);
    if (shown != nullptr) *shown = t.shown();
    if (flash != nullptr) *flash = t.pipFlash();
    if (pip != nullptr) *pip = t.flashPip();
}

void rrfx_pulse(int32_t kind, double clock, int32_t level, uint32_t base_rgb, bool hovered, bool allowed,
                rrfx_ring_style* out) {
    if (out == nullptr) return;
    *out = rrfx_ring_style{};
    if (!inRange(kind, RRFX_PULSE_DRAG_AURA)) return; // unknown: not visible
    const RingStyle s = pulse(static_cast<PulseKind>(kind), clock, levelOf(level), base_rgb, hovered, allowed);
    out->alpha = s.alpha;
    out->pad = s.pad;
    out->thickness = s.thickness;
    out->radius = s.radius;
    out->rgb = s.rgb;
    out->visible = s.visible;
}

void rrfx_lift(float progress, float* scale, float* raise) {
    const CardLift l = liftFor(progress);
    if (scale != nullptr) *scale = l.scale;
    if (raise != nullptr) *raise = l.raise;
}

float rrfx_spring_back(float age) { return springBackFactor(age); }

float rrfx_lift_step(rrfx_lift_track* track, bool raised, float dt, int32_t level) {
    if (track == nullptr) return 0;
    Tween t;
    t.start = track->start; t.end = track->end; t.elapsed = track->elapsed; t.duration = track->duration;
    const Level l = level == RRFX_LEVEL_REDUCED ? Level::Reduced : Level::Full;
    cardLiftProgress(t, raised, l);
    if (l == Level::Full && dt > 0) t.advance(dt);
    track->start = t.start; track->end = t.end; track->elapsed = t.elapsed; track->duration = t.duration;
    return t.value();
}

void rrfx_card_flight_at(float sx, float sy, float ex, float ey, float age_ms, int32_t level, rrfx_card_flight* out) {
    if (out == nullptr) return;
    const CardFlight f = cardFlightAt(sx, sy, ex, ey, age_ms, levelOf(level));
    out->x = f.x;
    out->y = f.y;
    out->scale = f.scale;
    out->alpha = f.alpha;
    out->progress = f.progress;
    out->done = f.done;
}

bool rrfx_card_flies(int32_t source, int32_t caster, int32_t my_slot, bool poison, float drag_mark_age_ms,
                     float since_same_cast_ms, int32_t level) {
    if (!inRange(source, RRFX_SOURCE_KNOCK_OUT)) return false;
    return cardFlies(static_cast<Source>(source), caster, my_slot, poison, drag_mark_age_ms, since_same_cast_ms,
                     levelOf(level));
}

float rrfx_pop_shadow_dy(void) { return palette::popShadowDy; }

uint32_t rrfx_palette(int32_t id) {
    switch (id) {
    case RRFX_PALETTE_GOLD: return palette::gold;
    case RRFX_PALETTE_POP_SHADOW: return palette::popShadow;
    case RRFX_PALETTE_HURT: return palette::hurt;
    case RRFX_PALETTE_HEAL: return palette::heal;
    case RRFX_PALETTE_BLOCK: return palette::block;
    case RRFX_PALETTE_WARN: return palette::warn;
    case RRFX_PALETTE_DROP_WARN: return palette::dropWarn;
    case RRFX_PALETTE_HP_RED: return palette::hpRed;
    case RRFX_PALETTE_TRACK_DARK: return palette::trackDark;
    case RRFX_PALETTE_GLEAM: return palette::gleam;
    case RRFX_PALETTE_WHITE: return palette::white;
    case RRFX_PALETTE_DRAW: return palette::draw;
    case RRFX_PALETTE_ELEMENT_NONE: return palette::elementNone;
    default: return 0;
    }
}

uint32_t rrfx_element_color(int32_t element) {
    return elementColor(enumOr(element, RRFX_ELEMENT_SHADOW, Element::None));
}

int32_t rrfx_element_from(const char* name) {
    return static_cast<int32_t>(elementFrom(name != nullptr ? std::string_view(name) : std::string_view()));
}

const char* rrfx_word(int32_t id) {
    switch (id) {
    case RRFX_WORD_BLOCKED: return words::blocked();
    case RRFX_WORD_SHIELD: return words::shield();
    case RRFX_WORD_NO_POWER: return words::noPower();
    case RRFX_WORD_KNOCK_OUT: return words::knockOut();
    case RRFX_WORD_REFLECT: return words::reflect();
    case RRFX_WORD_WEAKNESS_SUFFIX: return words::weaknessSuffix();
    default: return "";
    }
}

} // extern "C"
