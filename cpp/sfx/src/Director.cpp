#include "rrsfx/Director.h"

#include <algorithm>
#include <cmath>

namespace rrsfx {
namespace {
const float kDuck = std::pow(10.0f, kStingDuckDb / 20.0f);

float frac(int64_t now, int64_t start, int64_t end) {
    if (end <= start || now >= end) return 1.0f;
    if (now <= start) return 0.0f;
    return static_cast<float>(now - start) / static_cast<float>(end - start);
}
} // namespace

Director::Director() { pending_.reserve(16); }

float Director::target(int cue) const {
    const Cue* c = cueAt(cue);
    if (c == nullptr || !settings_.soundOn || otherAudio_) return 0.0f;
    return linearGain(settings_.masterPct, settings_.musicPct, c->gainDb, false);
}

bool Director::audible() const { return wantCue_ >= 0 && target(wantCue_) > 0.0f; }

float Director::duck(int64_t now) const {
    if (!ducking_) return 1.0f;
    if (now < duckStartMs_) return duckFrom_;
    if (now < duckStartMs_ + kDuckRampMs) return duckFrom_ + (kDuck - duckFrom_) * frac(now, duckStartMs_, duckStartMs_ + kDuckRampMs);
    if (now < duckBackMs_) return kDuck;
    return kDuck + (1.0f - kDuck) * frac(now, duckBackMs_, duckBackMs_ + kDuckRampMs);
}

float Director::voiceGain(const MusicVoice& v, int64_t now) const {
    if (v.fadingIn) return frac(now, v.startMs, v.endMs) * target(v.cue) * duck(now);
    return v.fromGain * (1.0f - frac(now, v.startMs, v.endMs));
}

Director::MusicVoice* Director::current() { return currentSlot_ >= 0 ? &music_[currentSlot_] : nullptr; }

void Director::push(Op op, int voice, int cue, float gain, bool loop) {
    Command c{op};
    c.voice = voice;
    c.cue = cue;
    c.gain = gain;
    c.loop = loop;
    pending_.push_back(c);
}

void Director::fadeOut(MusicVoice& v, int64_t now) {
    v.fromGain = v.sent;
    v.fadingIn = false;
    v.fadeDone = false;
    v.startMs = now;
    v.endMs = now + kCrossfadeMs;
}

// A slot for a new track. When both are taken, the older fade-out (the one that ends first) stops now.
Director::MusicVoice* Director::freeSlot(int64_t) {
    for (int i = 0; i < 2; ++i)
        if (music_[i].voice < 0) return &music_[i];
    int victim = -1;
    for (int i = 0; i < 2; ++i)
        if (i != currentSlot_ && (victim < 0 || music_[i].endMs < music_[victim].endMs)) victim = i;
    push(Op::Stop, music_[victim].voice, -1, 0, false); // victim >= 0: at most one slot is current
    music_[victim] = MusicVoice{};
    return &music_[victim];
}

void Director::startCurrent(int64_t now) {
    if (MusicVoice* old = current()) {
        fadeOut(*old, now);
        currentSlot_ = -1;
    }
    MusicVoice* v = freeSlot(now);
    v->voice = nextVoice_++;
    v->cue = wantCue_;
    v->fadingIn = true;
    v->fadeDone = false;
    v->startMs = now;
    v->endMs = now + kCrossfadeMs;
    v->sent = 0;
    currentSlot_ = static_cast<int>(v - music_);
    push(Op::Start, v->voice, v->cue, 0, true);
}

void Director::reconcile(int64_t now) {
    MusicVoice* cur = current();
    if (!audible()) {
        if (cur != nullptr) {
            fadeOut(*cur, now);
            currentSlot_ = -1;
        }
        return;
    }
    if (cur == nullptr) {
        startCurrent(now);
        return;
    }
    if (cur->fadeDone) { // settled: a slider change applies at once
        const float g = voiceGain(*cur, now);
        if (g != cur->sent) {
            cur->sent = g;
            push(Op::Gain, cur->voice, -1, g, false);
        }
    }
}

void Director::setSettings(const Settings& s, int64_t now) {
    const bool wasOn = settings_.soundOn;
    settings_ = s;
    if (!s.soundOn) {
        if (wasOn) {
            push(Op::StopAll, -1, -1, 0, false);
            music_[0] = MusicVoice{};
            music_[1] = MusicVoice{};
            currentSlot_ = -1;
            ducking_ = false;
            limiter_.reset();
        }
        return;
    }
    reconcile(now);
}

void Director::setOtherAudio(bool playing, int64_t now) {
    if (otherAudio_ == playing) return;
    otherAudio_ = playing;
    if (settings_.soundOn) reconcile(now);
}

void Director::setMusic(MusicContext context, const std::string& wing, int64_t now) {
    const int cue = musicFor(context, wing);
    if (sameTrack(wantCue_, cue)) return;
    wantCue_ = cue;
    if (!settings_.soundOn) return;
    if (audible()) startCurrent(now);
    else reconcile(now);
}

void Director::startOneShot(int cue, float gainDb, int64_t now) {
    const Cue* c = cueAt(cue);
    if (c == nullptr || c->category == Category::Music) return;
    const float g = linearGain(settings_.masterPct, categoryPctFor(c->category, settings_.musicPct, settings_.effectsPct),
                               c->gainDb + gainDb, false);
    if (g <= 0.0f) return;
    if (!limiter_.admit(cue, now)) return;
    push(Op::Start, nextVoice_++, cue, g, false);
    if (c->category == Category::Sting) {
        duckFrom_ = duck(now);
        ducking_ = true;
        duckStartMs_ = now;
        duckBackMs_ = std::max<int64_t>(now + c->durationMs, now + kDuckRampMs);
    }
}

void Director::playFx(const FxEvent& event, int64_t now) {
    if (!settings_.soundOn) return;
    const Plays p = mapFx(event);
    for (int i = 0; i < p.count; ++i) startOneShot(p.items[i].cue, p.items[i].gainDb, now);
}

void Director::playRaid(const RaidCue& cue, int64_t now) {
    if (!settings_.soundOn) return;
    const Plays p = mapRaid(cue);
    for (int i = 0; i < p.count; ++i) startOneShot(p.items[i].cue, p.items[i].gainDb, now);
}

void Director::playCue(int cue, int64_t now) {
    if (!settings_.soundOn) return;
    startOneShot(cue, 0.0f, now);
}

void Director::tick(int64_t now) {
    if (!settings_.soundOn) return;
    for (MusicVoice& v : music_) {
        if (v.voice < 0) continue;
        if (!v.fadingIn && now >= v.endMs) {
            push(Op::Stop, v.voice, -1, 0, false);
            v = MusicVoice{};
            continue;
        }
        const float g = voiceGain(v, now);
        if (v.fadingIn && now >= v.endMs) v.fadeDone = true;
        if (g != v.sent) {
            v.sent = g;
            push(Op::Gain, v.voice, -1, g, false);
        }
    }
    if (ducking_ && now >= duckBackMs_ + kDuckRampMs) ducking_ = false;
}

void Director::resume(int64_t now) {
    MusicVoice* cur = current();
    if (cur != nullptr && cur->fadingIn && cur->startMs == now && cur->sent == 0.0f) return; // resumed already
    music_[0] = MusicVoice{};
    music_[1] = MusicVoice{};
    currentSlot_ = -1;
    limiter_.reset();
    if (settings_.soundOn && audible()) startCurrent(now);
}

bool Director::busy() const {
    if (ducking_) return true;
    for (const MusicVoice& v : music_)
        if (v.voice >= 0 && (!v.fadingIn || !v.fadeDone)) return true;
    return false;
}

std::vector<Command> Director::drain() {
    if (pending_.empty()) return {}; // an idle tick allocates nothing
    std::vector<Command> out;
    out.swap(pending_);
    pending_.reserve(16);
    return out;
}

void Director::drainInto(std::vector<Command>& out) {
    out.clear();
    out.swap(pending_); // pending_ keeps the caller's old storage
}

} // namespace rrsfx
