#pragma once
// The duel's hit effects: which effects an input makes (map) and how they play out over time (Engine).
// Every rule and number is today's Cocos Arena replay (ArenaShellScene.cpp), moved here so the Cocos scene and the
// SpriteKit scene draw the same effects. Sizes are points × density; text sizes are points × density × textScale.
// Coordinates are renderer space, y-up.
#include <cstdint>
#include <deque>
#include <string>
#include <string_view>
#include <vector>

#include "rrfx/Palette.h"
#include "rrfx/Tracks.h"

namespace rrfx {

// KnockOut: a knockout no hit reported (the Arena's state edge past ArenaKoLatch): the K.O. alone, caster -> target.
enum class Source { ArenaCast, ArenaHit, SelfCast, NoPower, TourneyHit, TourneyAssist, KnockOut };
// The caller's card-stat pick for a self cast, as the replay controller does.
enum class SelfEffect { Cast, Heal, Shield };

struct Input {
    int64_t seq = 0;
    Source source = Source::ArenaCast;
    // target: who took it. aimed: the tournament's aimed_slot, set only for a hit a Guard Ally guard (the target)
    // took for its partner; callers pass -1 when the wire's aimed_slot is absent, and never aimed == target for an
    // unguarded hit.
    int caster = -1, target = -1, aimed = -1;
    std::string label;            // the card's catalog name ("" if none)
    Element element = Element::None;
    int amount = 0;               // damage, or hp change magnitude
    bool weakness = false, blocked = false, knockedOut = false, poison = false, siphon = false;
    int reflected = 0;            // Arena: the number; tournament: 1 = yes
    SelfEffect selfEffect = SelfEffect::Cast;
    int healed = 0, power = 0;
    bool revived = false, shielded = false, guarded = false;
};

enum class Kind { Cast, Hit, Heal, Shield, Block, KnockOut, NoPower, Poison, PowerGift };

// Whether an input starts a card flight (cardFlightAt): a cast of one of my cards (ArenaCast, SelfCast, TourneyHit that
// isn't a poison tick, TourneyAssist; caster == mySlot, mySlot >= 0) at the full level, that
// - wasn't released from a drag: `dragMarkAgeMs` is how long ago I let this card go from a drag (the renderer keeps one
//   mark per card id until my first admitted input for that card uses it up), negative for none; a mark younger than
//   kCastDragMarkKeepMs stops the flight (the input may come back from the host, or with the opponent's answer, well
//   after the bolt origin's kCastOriginKeepMs);
// - isn't the same cast again: `sinceSameCastMs` is how long ago this renderer last admitted an input of the same card by
//   the same caster (flown or not), negative for none; within kCardFlightRepeatMs it doesn't fly again (an "all" card
//   reports a hit per opponent, and the two may straddle a frame or a batch).
// Another hero's cast never flies: its cards are not shown.
bool cardFlies(Source source, int caster, int mySlot, bool poison, float dragMarkAgeMs, float sinceSameCastMs, Level level);

// The engine's caps, and so the most drawables of each shape one frame can hold (a renderer's fixed pool is sized from
// these through rrfx.h's RRFX_MAX_*): a bolt in flight is 6 discs; a burst at most 3 discs (a heal) and 1 ring; a pop 1 text.
constexpr int kMaxBolts = 6, kMaxBursts = 8, kMaxPops = 10;
constexpr int kBoltDiscs = 6, kBurstDiscs = 3, kBurstRings = 1;
constexpr int kMaxDiscs = kMaxBolts * kBoltDiscs + kMaxBursts * kBurstDiscs;
constexpr int kMaxRings = kMaxBursts * kBurstRings;
constexpr int kMaxTexts = kMaxPops;
// How long a renderer keeps the point where I let a card go, for my bolt's origin: the cast's input may come after the
// card left the hand (milliseconds).
constexpr int kCastOriginKeepMs = 600;
// How long a renderer keeps the mark that I let a card go from a drag, at most (cardFlies): it is used up by my first
// admitted input for that card; this limit only drops a mark whose cast never came back (refused, or the match ended).
constexpr int kCastDragMarkKeepMs = 3000;
// How soon the same card by the same caster may fly again (cardFlies), in milliseconds.
constexpr int kCardFlightRepeatMs = 100;

struct Event {
    int64_t seq = 0;
    Kind kind = Kind::Cast;
    int actor = -1, target = -1;
    Element element = Element::None;
    int amount = 0;
    bool weakness = false, siphon = false;
    int reflected = 0;            // "REFLECT -N" at the caster (the Arena)
    bool reflectedWord = false;   // "REFLECT" at the caster (the tournament)
    std::string label;            // the pop's text; "" = the kind's default word
    bool boltAtHit = false;       // a Cast whose bolt flies now and whose following events land on arrival
    bool popOnly = false;         // Hit: the number and words only, no burst and no shake (a guarded hit)
    bool noWord = false;          // Block: the burst and shake only, no BLOCKED! (a guarded hit)
};

// Pure: one input's effect events, in order, all with the input's seq.
std::vector<Event> map(const Input& input);

// The side-based Cocos events' kind names (Kotlin's CocosEventKind: CAST, HIT, HEAL, SHIELD, BLOCK, KO, FAIL). False for
// any other name, and `out` is left as it was.
bool kindFrom(std::string_view name, Kind& out);
// The Kotlin DuelFxInput's enum names (Source: ARENA_CAST … TOURNEY_ASSIST; SelfEffect: CAST, HEAL, SHIELD), as the Cocos
// snapshot's "fxInputs" carry them. False for any other name, and `out` is left as it was.
bool sourceFrom(std::string_view name, Source& out);
bool selfEffectFrom(std::string_view name, SelfEffect& out);

// A renderer's floor for a numbered input list it is sent again and again (newest last). The first list after reset() only
// sets the floor, so a scene rebuilt mid-match or a phone that joins late plays nothing stale; later lists admit what is
// newer, once.
class InputGate {
public:
    void reset() { last_ = 0; primed_ = false; }
    // Call once per list with its newest seq (0 for none). True: the first list since reset(), play none of it.
    bool prime(int64_t newest) {
        if (primed_) return false;
        primed_ = true;
        last_ = newest > 0 ? newest : 0;
        return true;
    }
    // True once for each seq above the floor, which then moves to it.
    bool admit(int64_t seq) {
        if (seq <= last_) return false;
        last_ = seq;
        return true;
    }
    // The floor now (the newest seq primed or admitted), and whether a list primed it since reset().
    int64_t last() const { return last_; }
    bool primed() const { return primed_; }

private:
    int64_t last_ = 0;
    bool primed_ = false;
};

enum class Layer { Stage, Party, Overlay };

struct Anchor {
    int slot = -1;
    float x = 0, y = 0, radius = 0;
    Layer layer = Layer::Stage;
    bool isMe = false;
};

enum class Shape { Disc, Ring, Text };

struct Drawable {
    Shape shape = Shape::Disc;
    Layer layer = Layer::Overlay;
    float x = 0, y = 0, radius = 0, thickness = 0;
    int segments = 0;
    uint32_t rgb = 0;
    float alpha = 0;              // 0..255
    float scale = 1;
    std::string text;
    float textSize = 0;
};

struct Frame {
    std::vector<Drawable> drawables;
    float shakeX = 0, shakeY = 0;
    int shakeSlot = -1;           // the slot whose hit started the running shake
    float cardFailOffsetX = 0;    // NO POWER's card shake, for every card but the dragged one
};

class Engine {
public:
    Engine();

    void setUnits(float density, float textScale);
    // Switching to Reduced clears bolts, bursts, shake, fail shake and the shimmer; events waiting for a bolt land now.
    void setLevel(Level level);
    void setAnchors(const std::vector<Anchor>& anchors);
    void setHandRect(float midX, float top);           // where NO POWER shows
    void clearHandRect();                              // no hand on screen: NO POWER shows over my anchor
    // The card a bolt of that slot leaves from. Kept in order per slot, so each of several casts in one batch gets its
    // own. With a seq (> 0) it belongs to that cast: a bolt takes the origin of its own seq, else the oldest one with no
    // seq; origins of that slot with an older seq (casts that never played: the backlog rule) are dropped then.
    void setCastOrigin(int slot, float x, float y, int64_t seq = 0);
    // map + push; drops seq <= the last pushed. Of the first batch since construction or reset() (a backlog), only the
    // last 2 of more than 4 play; later batches play everything.
    void push(const Input& input);
    void pushEvents(const std::vector<Event>& events); // already-mapped events (Cocos side-based); same seq rule
    void pushResult(int outcome /*1 win, -1 lose, 0 other*/, float cx, float cy, float h);
    void step(float dt);                               // dt clamped to 0.05
    bool active() const;                               // anything still animating
    const Frame& frame();                              // rebuilt in place, no reallocation once warm
    double clock() const;
    // A new match: forgets every effect, the pending inputs, the last seq and the tracks (Cocos resetFxState).
    void reset();

    // Per-slot HP bars and power gauges. The bar is "mine" when the slot's anchor isMe (set anchors first). A
    // tournament bolt (boltAtHit) holds its target's bar until it lands; a PowerGift flashes its target's pip.
    // step() steps them; switching to Reduced snaps them. An unknown slot reads as an empty track.
    // The references hp() and power() return stay valid until reset() or the engine's end (setting another slot
    // doesn't move them); for an unknown slot it is a shared empty track that never changes.
    void setHp(int slot, float hp, float max);
    const HpTrack& hp(int slot) const;
    void setPower(int slot, double powerMilli, double refillPerSecond, int max);
    const PowerTrack& power(int slot) const;

    // Read-outs (tests and renderers' diagnostics).
    int64_t lastSeq() const { return lastSeq_; }
    int boltCount() const { return static_cast<int>(bolts_.size()); }
    int burstCount() const { return static_cast<int>(bursts_.size()); }
    int popCount() const { return static_cast<int>(pops_.size()); }
    float shakeAmplitude() const { return shakeDuration_ > 0 ? shakeAmp_ : 0; }
    Level level() const { return level_; }

private:
    struct Bolt {
        float sx, sy, ex, ey;
        uint32_t rgb;
        float age, anticipate, duration;
        bool fromMe;
        int actor;
        int64_t seq;
        Layer layer;
    };
    enum class BurstKind { Hit = 0, Block = 1, Heal = 2, Shield = 3, KnockOut = 4, Result = 5 };
    struct Burst {
        float x, y, baseRadius;
        uint32_t rgb;
        float age, duration;
        BurstKind kind;
        Layer layer;
    };
    struct Pop {
        std::string text;
        float x, y;
        uint32_t rgb;
        float age, duration, scalePeak, rise, textSize;
        bool plain;
        Layer layer;
    };
    struct Group {
        int64_t seq;
        std::vector<Event> events;
    };
    struct Delayed {
        float wait;
        Event event;
    };
    struct CastOrigin {
        int slot;
        float x, y;
        int64_t seq;
    };

    const Anchor* anchor(int slot) const;
    float radiusOf(const Anchor& a) const;
    float textSize(float points) const;
    bool reduced() const { return level_ == Level::Reduced; }

    void flush();
    void play(const Group& group);
    void apply(const Event& event, bool landing);
    void spawnPop(const std::string& text, float x, float y, uint32_t rgb, float points, Layer layer);
    void spawnBurst(float x, float y, float radius, uint32_t rgb, float duration, BurstKind kind, Layer layer);
    bool spawnBolt(const Event& event);
    bool takeCastOrigin(int slot, int64_t seq, float& x, float& y);
    void triggerShake(float amplitudePoints, float duration, int slot);
    void removeBolts(int actor, int64_t onlySeq); // onlySeq < 0: every bolt of that actor

    void renderBolts();
    void renderBursts();
    void renderPops();
    Drawable& emit(Shape shape, Layer layer, float x, float y, uint32_t rgb, float alpha);

    float density_ = 1, textScale_ = 1;
    Level level_ = Level::Full;
    std::vector<Anchor> anchors_;
    bool hasHand_ = false;
    float handMidX_ = 0, handTop_ = 0;
    std::vector<CastOrigin> castOrigins_;

    int64_t lastSeq_ = 0;
    bool firstBatch_ = true;      // the backlog rule's batch: the first since construction or reset()
    std::vector<Group> batch_;
    std::vector<Delayed> delayed_;

    std::vector<Bolt> bolts_;
    std::vector<Burst> bursts_;
    std::vector<Pop> pops_;
    float shakeAge_ = 0, shakeDuration_ = 0, shakeAmp_ = 0;
    int shakeSlot_ = -1;
    float cardFailAge_ = 0;
    float resultAge_ = 0, resultDuration_ = 0;
    double clock_ = 0;

    struct SlotTracks {
        int slot;
        HpTrack hp;
        PowerTrack power;
    };
    SlotTracks& tracksFor(int slot);
    const SlotTracks* findTracks(int slot) const;
    std::deque<SlotTracks> tracks_; // a deque: adding a slot never moves another slot's tracks

    Frame frame_;
};

} // namespace rrfx
