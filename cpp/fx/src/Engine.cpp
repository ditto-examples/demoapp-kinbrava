// The effects' timelines and frame, ported from ArenaShellScene.cpp (processPresentationEvents, spawnPop,
// triggerShake, update and renderFxFrame's bolts, bursts and pops) with today's numbers.
#include "rrfx/Fx.h"
#include "rrfx/Motion.h"
#include "rrfx/Words.h"

#include <algorithm>
#include <cmath>

namespace rrfx {
namespace {
constexpr float kPi = 3.14159265f;
constexpr float kAnticipate = 0.05f, kFlight = 0.22f;
// Every drawable a frame can hold (Fx.h's maxima), reserved once so a frame never reallocates.
constexpr size_t kDrawableReserve = kMaxDiscs + kMaxRings + kMaxTexts;
} // namespace

Engine::Engine() {
    frame_.drawables.reserve(kDrawableReserve);
    bolts_.reserve(static_cast<size_t>(kMaxBolts) + 1);
    bursts_.reserve(static_cast<size_t>(kMaxBursts) + 1);
    pops_.reserve(static_cast<size_t>(kMaxPops) + 1);
}

void Engine::setUnits(float density, float textScale) {
    density_ = density > 0 ? density : 1;
    textScale_ = textScale > 0 ? textScale : 1;
}

void Engine::setLevel(Level level) {
    if (level == level_) return;
    level_ = level;
    for (auto& t : tracks_) {
        t.hp.setLevel(level_);
        t.power.setLevel(level_);
    }
    if (level_ != Level::Reduced) return;
    // ASC:1227-1240.
    bolts_.clear();
    bursts_.clear();
    shakeAge_ = shakeDuration_ = shakeAmp_ = 0;
    shakeSlot_ = -1;
    cardFailAge_ = 0;
    resultAge_ = resultDuration_ = 0;
    // At reduced level there is no bolt: what waited for one lands now.
    for (const auto& d : delayed_) apply(d.event, true);
    delayed_.clear();
}

void Engine::setAnchors(const std::vector<Anchor>& anchors) { anchors_ = anchors; }

void Engine::setHandRect(float midX, float top) {
    hasHand_ = true;
    handMidX_ = midX;
    handTop_ = top;
}

void Engine::clearHandRect() { hasHand_ = false; }

void Engine::setCastOrigin(int slot, float x, float y, int64_t seq) {
    // A bound on origins nobody takes (a cast whose bolt never flew): the oldest goes.
    constexpr size_t kMaxOrigins = 16;
    if (castOrigins_.size() >= kMaxOrigins) castOrigins_.erase(castOrigins_.begin());
    castOrigins_.push_back({slot, x, y, seq > 0 ? seq : 0});
}

bool Engine::takeCastOrigin(int slot, int64_t seq, float& x, float& y) {
    auto found = castOrigins_.end();
    for (auto it = castOrigins_.begin(); it != castOrigins_.end(); ++it) {
        if (it->slot == slot && seq > 0 && it->seq == seq) {
            found = it;
            break;
        }
    }
    if (found == castOrigins_.end()) {
        for (auto it = castOrigins_.begin(); it != castOrigins_.end(); ++it) {
            if (it->slot == slot && it->seq == 0) {
                found = it;
                break;
            }
        }
    }
    bool taken = false;
    if (found != castOrigins_.end()) {
        x = found->x;
        y = found->y;
        castOrigins_.erase(found);
        taken = true;
    }
    // This slot's origins for older casts will never be taken: their casts were skipped.
    if (seq > 0) {
        castOrigins_.erase(std::remove_if(castOrigins_.begin(), castOrigins_.end(),
                                          [&](const CastOrigin& o) { return o.slot == slot && o.seq > 0 && o.seq < seq; }),
                           castOrigins_.end());
    }
    return taken;
}

void Engine::push(const Input& input) {
    if (input.seq <= lastSeq_) return;
    lastSeq_ = input.seq;
    batch_.push_back({input.seq, map(input)});
}

void Engine::pushEvents(const std::vector<Event>& events) {
    // As processPresentationEvents: everything above the last seq at the start of the call is new.
    const int64_t floor = lastSeq_;
    int64_t maxSeq = lastSeq_;
    bool appended = false;
    for (const auto& e : events) {
        if (e.seq <= floor) continue;
        if (appended && !batch_.empty() && batch_.back().seq == e.seq) {
            batch_.back().events.push_back(e);
        } else {
            batch_.push_back({e.seq, {e}});
            appended = true;
        }
        maxSeq = std::max(maxSeq, e.seq);
    }
    lastSeq_ = maxSeq;
}

void Engine::pushResult(int outcome, float cx, float cy, float h) {
    // ASC:1249-1259: the first FINISHED, full level only.
    if (reduced()) return;
    resultAge_ = 0;
    resultDuration_ = 0.34f;
    const uint32_t ink = outcome > 0 ? palette::gold : (outcome < 0 ? palette::hurt : palette::draw);
    bursts_.push_back({cx, cy, std::max(32.0f * density_, h * 0.45f), ink, 0.0f, 0.38f, BurstKind::Result,
                       Layer::Overlay});
    if (bursts_.size() > static_cast<size_t>(kMaxBursts)) bursts_.erase(bursts_.begin());
}

void Engine::reset() {
    firstBatch_ = true;
    lastSeq_ = 0;
    batch_.clear();
    delayed_.clear();
    castOrigins_.clear();
    bolts_.clear();
    bursts_.clear();
    pops_.clear();
    shakeAge_ = shakeDuration_ = shakeAmp_ = 0;
    shakeSlot_ = -1;
    cardFailAge_ = 0;
    resultAge_ = resultDuration_ = 0;
    tracks_.clear();
}

// ---------- Tracks ----------

Engine::SlotTracks& Engine::tracksFor(int slot) {
    for (auto& t : tracks_)
        if (t.slot == slot) return t;
    tracks_.push_back({slot, HpTrack(), PowerTrack()});
    return tracks_.back();
}

const Engine::SlotTracks* Engine::findTracks(int slot) const {
    for (const auto& t : tracks_)
        if (t.slot == slot) return &t;
    return nullptr;
}

void Engine::setHp(int slot, float hp, float max) {
    const Anchor* a = anchor(slot);
    tracksFor(slot).hp.set(hp, max, a != nullptr && a->isMe, level_);
}

const HpTrack& Engine::hp(int slot) const {
    static const HpTrack empty;
    const SlotTracks* t = findTracks(slot);
    return t ? t->hp : empty;
}

void Engine::setPower(int slot, double powerMilli, double refillPerSecond, int max) {
    tracksFor(slot).power.set(powerMilli, refillPerSecond, max, level_);
}

const PowerTrack& Engine::power(int slot) const {
    static const PowerTrack empty;
    const SlotTracks* t = findTracks(slot);
    return t ? t->power : empty;
}

// ---------- Playing inputs ----------

void Engine::flush() {
    if (batch_.empty()) return;
    // Skip a catch-up backlog so newer state isn't buried under stale effects (ASC:2297): only the first batch since
    // construction or reset() (Task 7 fix 1, ruling B). A later busy moment plays every input; the caps bound what draws.
    const size_t start = firstBatch_ && batch_.size() > 4 ? batch_.size() - 2 : 0;
    firstBatch_ = false;
    for (size_t i = start; i < batch_.size(); ++i) play(batch_[i]);
    batch_.clear();
}

void Engine::play(const Group& group) {
    bool waitForBolt = false;
    for (const auto& e : group.events) {
        if (waitForBolt) {
            delayed_.push_back({kAnticipate + kFlight, e});
            continue;
        }
        if (e.kind == Kind::Cast && e.boltAtHit) {
            // The tournament's bolt leaves at the hit; what follows lands when it arrives.
            if (!reduced() && e.actor != e.target) waitForBolt = spawnBolt(e);
            // The target's bar holds until the bolt lands, then slides to the newest State.
            if (waitForBolt) tracksFor(e.target).hp.holdUntil(clock_ + kAnticipate + kFlight);
            continue;
        }
        apply(e, false);
    }
}

const Anchor* Engine::anchor(int slot) const {
    if (slot < 0) return nullptr;
    for (const auto& a : anchors_)
        if (a.slot == slot) return &a;
    return nullptr;
}

float Engine::radiusOf(const Anchor& a) const { return std::max(density_ * 20.0f, a.radius); }

float Engine::textSize(float points) const { return points * density_ * textScale_; }

void Engine::removeBolts(int actor, int64_t onlySeq) {
    bolts_.erase(std::remove_if(bolts_.begin(), bolts_.end(),
                                [&](const Bolt& b) { return onlySeq < 0 ? b.actor == actor : b.seq == onlySeq; }),
                 bolts_.end());
}

void Engine::apply(const Event& e, bool landing) {
    const Anchor* target = anchor(e.target);
    const Anchor* actor = anchor(e.actor);
    const float targetR = target ? radiusOf(*target) : 0.0f;
    const float actorR = actor ? radiusOf(*actor) : 0.0f;
    const uint32_t elemInk = elementColor(e.element);
    const bool full = !reduced();

    switch (e.kind) {
    case Kind::Cast:
        if (e.actor != e.target) {
            if (full) {
                spawnBolt(e);
            } else {
                float x, y;
                takeCastOrigin(e.actor, e.seq, x, y);
            }
        } else if (!e.label.empty() && actor) {
            spawnPop(e.label, actor->x, actor->y + actorR * 0.6f, palette::gold, 14.0f, actor->layer);
        }
        break;
    case Kind::Hit:
        removeBolts(e.actor, landing ? e.seq : -1);
        if (full && target && !e.popOnly) {
            spawnBurst(target->x, target->y, targetR, elemInk, e.weakness ? 0.34f : 0.25f, BurstKind::Hit,
                       target->layer);
            triggerShake(e.weakness ? 7.5f : 3.5f, e.weakness ? 0.22f : 0.14f, e.target);
            if (e.siphon && actor)
                spawnBurst(actor->x, actor->y, actorR * 0.9f, palette::heal, 0.26f, BurstKind::Heal, actor->layer);
        }
        if (e.amount > 0 && target) {
            std::string text = "-" + groupedInt(e.amount);
            if (e.weakness) text += words::weaknessSuffix();
            const float settleY = full ? targetR * 0.45f : targetR * 0.7f;
            spawnPop(text, target->x, target->y + settleY, e.weakness ? palette::gold : palette::hurt,
                     e.weakness ? 20.0f : 17.0f, target->layer);
        }
        if ((e.reflected > 0 || e.reflectedWord) && actor) {
            const std::string text = e.reflected > 0 ? reflectAmount(e.reflected) : std::string(words::reflect());
            spawnPop(text, actor->x, actor->y + actorR * 0.5f, palette::gold, 13.0f, actor->layer);
        }
        break;
    case Kind::Block:
        removeBolts(e.actor, landing ? e.seq : -1);
        if (!target) break;
        if (full) {
            spawnBurst(target->x, target->y, targetR, palette::block, 0.26f, BurstKind::Block, target->layer);
            triggerShake(2.0f, 0.10f, e.target);
        }
        if (e.noWord) break;
        spawnPop(e.label.empty() ? std::string(words::blocked()) : e.label, target->x, target->y + targetR * 0.55f,
                 palette::block, 16.0f, target->layer);
        break;
    case Kind::Heal:
        if (!target) break;
        if (full) spawnBurst(target->x, target->y, targetR, palette::heal, 0.30f, BurstKind::Heal, target->layer);
        spawnPop(e.label.empty() ? "+" + groupedInt(e.amount) : e.label, target->x, target->y + targetR * 0.55f,
                 palette::heal, 17.0f, target->layer);
        break;
    case Kind::Shield:
        if (!target) break;
        if (full) spawnBurst(target->x, target->y, targetR, palette::gold, 0.28f, BurstKind::Shield, target->layer);
        spawnPop(e.label.empty() ? std::string(words::shield()) : e.label, target->x, target->y + targetR * 0.55f,
                 palette::gold, 15.0f, target->layer);
        break;
    case Kind::KnockOut:
        if (!target) break;
        if (full) {
            spawnBurst(target->x, target->y, targetR * 1.15f, palette::hurt, 0.42f, BurstKind::KnockOut,
                       target->layer);
            triggerShake(9.0f, 0.28f, e.target);
        }
        spawnPop(words::knockOut(), target->x, target->y + targetR * 0.25f, palette::gold, 22.0f, target->layer);
        break;
    case Kind::NoPower: {
        if (full) cardFailAge_ = 0.18f;
        float x, y;
        if (hasHand_) {
            x = handMidX_;
            y = handTop_ - density_ * 12.0f;
        } else if (actor) {
            x = actor->x;
            y = actor->y + actorR;
        } else {
            break;
        }
        spawnPop(e.label.empty() ? std::string(words::noPower()) : e.label, x, y, palette::warn, 15.0f,
                 Layer::Overlay);
        break;
    }
    case Kind::Poison:
        // A tick: the number only, no burst, no shake.
        if (e.amount > 0 && target) {
            const float settleY = full ? targetR * 0.45f : targetR * 0.7f;
            spawnPop("-" + groupedInt(e.amount), target->x, target->y + settleY, elementColor(Element::Poison),
                     17.0f, target->layer);
        }
        break;
    case Kind::PowerGift:
        if (full && e.target >= 0) tracksFor(e.target).power.flash();
        if (!e.label.empty() && target)
            spawnPop(e.label, target->x, target->y + targetR * 0.6f, palette::gold, 14.0f, target->layer);
        break;
    }
}

void Engine::spawnPop(const std::string& text, float x, float y, uint32_t rgb, float points, Layer layer) {
    // ASC:2258.
    if (text.empty()) return;
    if (pops_.size() >= static_cast<size_t>(kMaxPops)) pops_.erase(pops_.begin());
    const bool plain = reduced();
    // Today's source computes (size % 3) - 1 in size_t, which wraps to 2^64 for every third pop and throws it off
    // screen; this is the intended -1, 0, +1.
    const float scatterX = plain ? 0.0f : static_cast<float>(static_cast<int>(pops_.size() % 3) - 1) * density_ * 10.0f;
    Pop pop;
    pop.text = text;
    pop.x = x + scatterX;
    pop.y = y;
    pop.rgb = rgb;
    pop.age = 0;
    pop.duration = 1.15f;
    pop.scalePeak = plain ? 1.0f : 1.18f;
    pop.rise = plain ? 0.0f : density_ * 34.0f;
    pop.plain = plain;
    pop.textSize = std::max(10.0f, textSize(points));
    pop.layer = layer;
    pops_.push_back(std::move(pop));
}

void Engine::spawnBurst(float x, float y, float radius, uint32_t rgb, float duration, BurstKind kind, Layer layer) {
    if (bursts_.size() >= static_cast<size_t>(kMaxBursts)) bursts_.erase(bursts_.begin());
    bursts_.push_back({x, y, radius, rgb, 0.0f, duration, kind, layer});
}

bool Engine::spawnBolt(const Event& e) {
    const Anchor* target = anchor(e.target);
    const Anchor* actor = anchor(e.actor);
    float sx = 0, sy = 0;
    // Taken first: a bolt that can't fly still uses up its card's origin.
    const bool hasOrigin = takeCastOrigin(e.actor, e.seq, sx, sy);
    if (!target) return false;
    if (!hasOrigin) {
        if (!actor) return false;
        sx = actor->x;
        sy = actor->y;
    }
    if (bolts_.size() >= static_cast<size_t>(kMaxBolts)) bolts_.erase(bolts_.begin());
    bolts_.push_back({sx, sy, target->x, target->y, elementColor(e.element), 0.0f, kAnticipate, kFlight,
                      actor ? actor->isMe : false, e.actor, e.seq, target->layer});
    return true;
}

void Engine::triggerShake(float amplitudePoints, float duration, int slot) {
    // ASC:2248: a smaller shake never replaces a running bigger one.
    if (reduced() || amplitudePoints <= 0.0f || duration <= 0.0f) return;
    const float amp = amplitudePoints * density_;
    if (shakeDuration_ <= 0.0f || amp >= shakeAmp_) {
        shakeAmp_ = amp;
        shakeSlot_ = slot;
    }
    shakeAge_ = 0.0f;
    shakeDuration_ = std::max(shakeDuration_, duration);
}

// ---------- Time ----------

void Engine::step(float dt) {
    flush();
    const float d = std::max(0.0f, std::min(dt, 0.05f));
    if (d <= 0.0f) return;
    clock_ += d;

    for (auto it = bolts_.begin(); it != bolts_.end();) {
        it->age += d;
        if (it->age >= it->anticipate + it->duration) it = bolts_.erase(it);
        else ++it;
    }
    for (auto it = bursts_.begin(); it != bursts_.end();) {
        it->age += d;
        if (it->age >= it->duration) it = bursts_.erase(it);
        else ++it;
    }
    for (auto it = pops_.begin(); it != pops_.end();) {
        it->age += d;
        if (it->age >= it->duration) it = pops_.erase(it);
        else ++it;
    }
    if (shakeDuration_ > 0.0f) {
        shakeAge_ += d;
        if (shakeAge_ >= shakeDuration_) {
            shakeAge_ = shakeDuration_ = shakeAmp_ = 0.0f;
            shakeSlot_ = -1;
        }
    }
    if (cardFailAge_ > 0.0f) cardFailAge_ = std::max(0.0f, cardFailAge_ - d);
    if (resultDuration_ > 0.0f) {
        resultAge_ += d;
        if (resultAge_ >= resultDuration_) resultAge_ = resultDuration_ = 0.0f;
    }
    for (auto& t : tracks_) {
        t.hp.step(d, clock_);
        t.power.step(d);
    }

    // Tournament events whose bolt has arrived land now, in order.
    if (!delayed_.empty()) {
        size_t kept = 0;
        for (size_t i = 0; i < delayed_.size(); ++i) {
            delayed_[i].wait -= d;
            if (delayed_[i].wait <= 1e-4f) apply(delayed_[i].event, true);
            else delayed_[kept++] = delayed_[i];
        }
        delayed_.resize(kept);
    }
}

bool Engine::active() const {
    if (!bolts_.empty() || !bursts_.empty() || !pops_.empty() || !delayed_.empty() || !batch_.empty() ||
        shakeDuration_ > 0.0f || cardFailAge_ > 0.0f || resultDuration_ > 0.0f)
        return true;
    for (const auto& t : tracks_)
        if (t.hp.animating() || t.power.animating()) return true;
    return false;
}

double Engine::clock() const { return clock_; }

// ---------- Frame ----------

const Frame& Engine::frame() {
    flush();
    frame_.drawables.clear();
    renderBolts();
    renderBursts();
    renderPops();

    frame_.shakeX = frame_.shakeY = 0;
    frame_.shakeSlot = -1;
    if (shakeDuration_ > 0.0f) {
        // ASC:2502-2514.
        const float amp = shakeAmp_ * (1.0f - shakeAge_ / shakeDuration_);
        frame_.shakeX = std::sin(shakeAge_ * 68.0f) * amp;
        frame_.shakeY = std::cos(shakeAge_ * 54.0f) * amp * 0.65f;
        frame_.shakeSlot = shakeSlot_;
    }
    // ASC:2515-2524.
    frame_.cardFailOffsetX =
        cardFailAge_ > 0.0f ? std::sin(cardFailAge_ * 90.0f) * density_ * 4.0f * (cardFailAge_ / 0.18f) : 0.0f;
    return frame_;
}

Drawable& Engine::emit(Shape shape, Layer layer, float x, float y, uint32_t rgb, float alpha) {
    frame_.drawables.emplace_back();
    Drawable& d = frame_.drawables.back();
    d.shape = shape;
    d.layer = layer;
    d.x = x;
    d.y = y;
    d.rgb = rgb;
    d.alpha = alpha;
    return d;
}

void Engine::renderBolts() {
    // ASC:2706-2736.
    for (const auto& b : bolts_) {
        if (b.age < b.anticipate) {
            const float u = clamp01(b.age / std::max(0.01f, b.anticipate));
            emit(Shape::Disc, b.layer, b.sx, b.sy, b.rgb, 210.0f * (1.0f - u * 0.35f)).radius =
                density_ * (6.0f + 10.0f * u);
            emit(Shape::Disc, b.layer, b.sx, b.sy, palette::white, 220.0f * u).radius = density_ * 4.5f;
            continue;
        }
        const float t = clamp01((b.age - b.anticipate) / std::max(0.01f, b.duration));
        const float side = b.fromMe ? -1.0f : 1.0f;
        auto sample = [&](float u, float& x, float& y) {
            const float curve = std::sin(u * kPi) * density_ * 24.0f * side;
            x = b.sx + (b.ex - b.sx) * u + curve * 0.4f;
            y = b.sy + (b.ey - b.sy) * u;
        };
        float x, y;
        for (int k = 4; k >= 1; --k) {
            sample(std::max(0.0f, t - k * 0.06f), x, y);
            emit(Shape::Disc, b.layer, x, y, b.rgb, 160.0f * (5 - k) / 5.0f).radius = density_ * (9.0f - k * 1.3f);
        }
        sample(t, x, y);
        emit(Shape::Disc, b.layer, x, y, b.rgb, 235.0f).radius = density_ * 10.5f;
        emit(Shape::Disc, b.layer, x, y, palette::white, 240.0f).radius = density_ * 5.0f;
    }
}

void Engine::renderBursts() {
    // ASC:2739-2776.
    for (const auto& b : bursts_) {
        const float u = clamp01(b.age / std::max(0.01f, b.duration));
        const float ease = easeOutCubic(u);
        switch (b.kind) {
        case BurstKind::Hit:
        case BurstKind::KnockOut: {
            const bool ko = b.kind == BurstKind::KnockOut;
            emit(Shape::Disc, b.layer, b.x, b.y, b.rgb, (ko ? 190.0f : 140.0f) * (1.0f - u)).radius =
                b.baseRadius * (0.75f + 0.35f * ease);
            Drawable& ring = emit(Shape::Ring, b.layer, b.x, b.y, ko ? palette::gold : b.rgb, 230.0f * (1.0f - u));
            ring.radius = b.baseRadius * (0.7f + 0.85f * ease);
            ring.thickness = density_ * (ko ? 4.5f : 3.2f) * (1.0f - 0.5f * u);
            ring.segments = 40;
            break;
        }
        case BurstKind::Block:
        case BurstKind::Shield: {
            Drawable& ward = emit(Shape::Ring, b.layer, b.x, b.y, b.rgb, 220.0f * (1.0f - u));
            ward.radius = b.baseRadius * (0.85f + 0.55f * ease);
            ward.thickness = density_ * 3.5f;
            ward.segments = 6;
            emit(Shape::Disc, b.layer, b.x, b.y, b.rgb, 90.0f * (1.0f - u)).radius = b.baseRadius * 0.9f;
            break;
        }
        case BurstKind::Heal: {
            Drawable& ring =
                emit(Shape::Ring, b.layer, b.x, b.y + density_ * 14.0f * ease, b.rgb, 200.0f * (1.0f - u));
            ring.radius = b.baseRadius * (0.65f + 0.45f * ease);
            ring.thickness = density_ * 2.5f;
            ring.segments = 32;
            for (int p = -1; p <= 1; ++p) {
                emit(Shape::Disc, b.layer, b.x + p * b.baseRadius * 0.45f, b.y + density_ * (8.0f + 26.0f * ease),
                     b.rgb, 210.0f * (1.0f - u))
                    .radius = density_ * 3.0f;
            }
            break;
        }
        case BurstKind::Result: {
            Drawable& ring = emit(Shape::Ring, b.layer, b.x, b.y, b.rgb, 175.0f * (1.0f - u));
            ring.radius = b.baseRadius * (0.6f + 1.1f * ease);
            ring.thickness = density_ * 3.0f * (1.0f - 0.4f * u);
            ring.segments = 48;
            break;
        }
        }
    }
}

void Engine::renderPops() {
    // ASC:2780-2828.
    for (const auto& p : pops_) {
        const float u = clamp01(p.age / std::max(0.01f, p.duration));
        float scale = 1.0f, offsetY = 0.0f, alpha = 1.0f;
        if (!p.plain) {
            const float riseT = easeOutBack(std::min(1.0f, p.age / 0.24f));
            offsetY = p.rise * clamp01(p.age / 0.42f);
            scale = 0.72f + (p.scalePeak - 0.72f) * riseT;
            if (p.age > 0.24f) {
                const float settle = clamp01((p.age - 0.24f) / 0.14f);
                scale = p.scalePeak + (1.0f - p.scalePeak) * settle;
            }
        }
        if (u > 0.68f) alpha = 1.0f - clamp01((u - 0.68f) / 0.32f);
        Drawable& d = emit(Shape::Text, p.layer, p.x, p.y + offsetY, p.rgb, 255.0f * alpha);
        d.scale = scale;
        d.text = p.text;
        d.textSize = p.textSize;
    }
}
} // namespace rrfx
