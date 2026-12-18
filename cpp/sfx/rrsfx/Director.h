#pragma once
// rrsfx::Director: every playback decision, as plain commands for a thin player (Apple SoundPlayer, Cocos
// SoundPlayer.cpp). The screens say what happened (a music context, an effect event, a cue); the Director decides
// which voice starts, at what gain, every fade and duck step, sound off and other audio playing. No audio I/O.
// Not thread-safe: one per player, called from one thread.
#include "rrsfx/Sfx.h"

#include <cstdint>
#include <string>
#include <vector>

namespace rrsfx {

constexpr int kDuckRampMs = 200; // music ramps down under a sting, and back, over this long

// Per-device settings: sliders 0..100 (step 10 in the UI), SOUND ON/OFF.
struct Settings {
    int masterPct = 80, musicPct = 60, effectsPct = 80;
    bool soundOn = true;
};

enum class Op { Start, Gain, Stop, StopAll };

// One player command. Start: play `cue` on the new `voice` at `gain` (looping for music; music starts at 0 and fades
// in through Gain commands). Gain: set `voice`'s gain. Stop: stop `voice`. StopAll: stop every voice.
struct Command {
    Op op;
    int voice = -1;
    int cue = -1;
    float gain = 0;
    bool loop = false;
};

class Director {
public:
    Director();

    void setSettings(const Settings& settings, int64_t nowMs);
    // Other audio (the user's music or podcast) playing: the game's music is silenced, effects keep playing.
    void setOtherAudio(bool playing, int64_t nowMs);
    void setMusic(MusicContext context, const std::string& wing, int64_t nowMs);
    void playFx(const FxEvent& event, int64_t nowMs);
    // Ui, Effect and Sting cues; a Music cue or a bad index does nothing.
    void playCue(int cue, int64_t nowMs);
    // A Raid moment (mapRaid): each of its cues plays as playCue plays it (a sting ducks the music).
    void playRaid(const RaidCue& cue, int64_t nowMs);
    // Fade and duck steps, stops after fade-outs, unducking.
    void tick(int64_t nowMs);
    // The player lost every voice (engine restarted): start the current track again, fading in.
    void resume(int64_t nowMs);
    // A fade or duck is in progress (players tick only while busy).
    bool busy() const;
    // Every command since the last drain, in order.
    std::vector<Command> drain();
    // The same into the caller's buffer, which is cleared first. Reused every tick, it allocates nothing once warm
    // (its storage and the Director's swap places).
    void drainInto(std::vector<Command>& out);

private:
    struct MusicVoice {
        int voice = -1;   // -1: slot empty
        int cue = -1;
        bool fadingIn = true; // false: fading out to a stop
        bool fadeDone = false;
        float fromGain = 0; // fading out: the gain it fades from
        int64_t startMs = 0, endMs = 0;
        float sent = 0;   // the last gain the player was told
    };

    float target(int cue) const;      // the music gain without the duck; 0 when inaudible
    bool audible() const;
    float duck(int64_t nowMs) const;
    float voiceGain(const MusicVoice& v, int64_t nowMs) const;
    void reconcile(int64_t nowMs);    // audibility or settings changed
    void startCurrent(int64_t nowMs);
    void fadeOut(MusicVoice& v, int64_t nowMs);
    MusicVoice* current();
    MusicVoice* freeSlot(int64_t nowMs);
    void startOneShot(int cue, float gainDb, int64_t nowMs);
    void push(Op op, int voice, int cue, float gain, bool loop);

    Settings settings_;
    bool otherAudio_ = false;
    int wantCue_ = -1;     // the current context's track, -1 before any context
    int currentSlot_ = -1; // the slot playing wantCue_ (fading in or settled), -1 none
    MusicVoice music_[2];
    int nextVoice_ = 1;
    Limiter limiter_;

    bool ducking_ = false;
    int64_t duckStartMs_ = 0, duckBackMs_ = 0;
    float duckFrom_ = 1;

    std::vector<Command> pending_;
};

} // namespace rrsfx
