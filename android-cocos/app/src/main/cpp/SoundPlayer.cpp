#include "SoundPlayer.h"

#include "rrsfx/Director.h"

#include <AudioEngine.h>
#include <android/log.h>
#include <cocos2d.h>
#include <jni.h>

#include <atomic>
#include <chrono>
#include <cstdio>
#include <functional>
#include <mutex>
#include <unordered_map>
#include <unordered_set>
#include <vector>

using cocos2d::AudioEngine;

namespace {
// Filled by the JNI calls (any thread), emptied by tick() on the Cocos thread.
std::mutex inboxMutex;
std::vector<std::function<void(rrsfx::Director&, int64_t)>> inbox;
std::atomic<bool> logOn{false};
// Mirror of the live voice count (one-shots and music still playing), readable from any thread.
std::atomic<int> liveVoices{0};
std::atomic<bool> engineStarted{false};

void post(std::function<void(rrsfx::Director&, int64_t)> f) {
    std::lock_guard<std::mutex> lock(inboxMutex);
    inbox.push_back(std::move(f));
}

int64_t nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

std::string path(const char* id) { return std::string("sound/") + id + ".ogg"; }

// Does cocos2d-x give this file a player of its own? Mirrors AudioPlayerProvider::isSmallFile (cocos/audio/android):
// a .ogg of 128,000 bytes or more streams through its own UrlAudioPlayer; a smaller one is decoded and mixed by the
// ONE shared PcmAudioService buffer-queue player. Of the installed set only the music.* files are large. Keep in step
// with cocos2d-x if it is ever upgraded.
bool hasOwnPlayer(long bytes) { return bytes >= 128000; }

std::string jstr(JNIEnv* env, jstring s) {
    if (s == nullptr) return {};
    const char* c = env->GetStringUTFChars(s, nullptr);
    std::string out = c != nullptr ? c : "";
    if (c != nullptr) env->ReleaseStringUTFChars(s, c);
    return out;
}
} // namespace

struct SoundPlayer::Impl {
    rrsfx::Director director;
    std::unordered_map<int, int> voices; // Director voice → AudioEngine id
    bool started = false;
    std::unordered_set<std::string> ownPlayerCues; // cue ids that hasOwnPlayer()
    std::unordered_set<int> ownPlayerVoices;       // live Director voices playing such a cue
    std::vector<rrsfx::Command> drained;           // reused by run(): a tick's drain allocates nothing

    // The players the game itself holds: voices with their own player (the shared mixer is added by the JNI getter).
    void publish() { liveVoices.store(static_cast<int>(ownPlayerVoices.size()), std::memory_order_relaxed); }
};

SoundPlayer::SoundPlayer() : impl_(new Impl()) {}

SoundPlayer& SoundPlayer::shared() {
    static SoundPlayer player;
    return player;
}

void SoundPlayer::start() {
    if (impl_->started) return;
    impl_->started = true;
    engineStarted.store(true, std::memory_order_relaxed);
    int n = 0;
    const rrsfx::Cue* cues = rrsfx::catalog(&n);
    for (int i = 0; i < n; ++i)
    {
        if (cues[i].category != rrsfx::Category::Music) AudioEngine::preload(path(cues[i].id));
        if (hasOwnPlayer(cocos2d::FileUtils::getInstance()->getFileSize(path(cues[i].id)))) impl_->ownPlayerCues.insert(cues[i].id);
    }
    auto* scheduler = cocos2d::Director::getInstance()->getScheduler();
    scheduler->schedule([this](float) { tick(); }, this, 1.0f / 30.0f, false, "rrsound");
    tick();
}

void SoundPlayer::tick() {
    std::vector<std::function<void(rrsfx::Director&, int64_t)>> work;
    {
        std::lock_guard<std::mutex> lock(inboxMutex);
        work.swap(inbox);
    }
    const int64_t now = nowMs();
    for (auto& f : work) f(impl_->director, now);
    if (!work.empty() || impl_->director.busy()) impl_->director.tick(now);
    run();
}

void SoundPlayer::fx(const rrfx::Event& e) {
    rrsfx::FxEvent ev;
    ev.kind = static_cast<int>(e.kind);
    ev.element = static_cast<int>(e.element);
    ev.weakness = e.weakness;
    ev.popOnly = e.popOnly;
    impl_->director.playFx(ev, nowMs());
    run();
}

void SoundPlayer::raid(int kind, int element, bool weakness) {
    rrsfx::RaidCue c;
    c.kind = kind;
    c.element = element;
    c.weakness = weakness;
    impl_->director.playRaid(c, nowMs());
    run();
}

void SoundPlayer::cue(const std::string& id) {
    const int index = rrsfx::cueIndex(id);
    if (index < 0) return;
    impl_->director.playCue(index, nowMs());
    run();
}

void SoundPlayer::run() {
    impl_->director.drainInto(impl_->drained);
    for (const rrsfx::Command& c : impl_->drained) {
        const rrsfx::Cue* cue = rrsfx::cueAt(c.cue);
        if (logOn.load(std::memory_order_relaxed)) {
            static const char* words[] = {"start", "gain", "stop", "stopAll"};
            __android_log_print(ANDROID_LOG_INFO, "RRSound", "SOUND %s v%d%s%s g=%.2f", words[static_cast<int>(c.op)], c.voice,
                                cue != nullptr ? " " : "", cue != nullptr ? cue->id : "", c.gain);
        }
        auto& voices = impl_->voices;
        switch (c.op) {
        case rrsfx::Op::Start: {
            if (cue == nullptr) break;
            const int id = AudioEngine::play2d(path(cue->id), c.loop, c.gain);
            if (id == AudioEngine::INVALID_AUDIO_ID) {
                __android_log_print(ANDROID_LOG_WARN, "RRSound", "SOUND skipped %s: could not play", cue->id);
                break;
            }
            voices[c.voice] = id;
            if (impl_->ownPlayerCues.count(cue->id) != 0) impl_->ownPlayerVoices.insert(c.voice);
            if (!c.loop) {
                const int voice = c.voice;
                AudioEngine::setFinishCallback(id, [this, voice](int, const std::string&) {
                    impl_->voices.erase(voice);
                    impl_->ownPlayerVoices.erase(voice);
                    impl_->publish();
                });
            }
            break;
        }
        case rrsfx::Op::Gain: {
            auto it = voices.find(c.voice);
            if (it != voices.end()) AudioEngine::setVolume(it->second, c.gain);
            break;
        }
        case rrsfx::Op::Stop: {
            auto it = voices.find(c.voice);
            if (it != voices.end()) {
                AudioEngine::stop(it->second);
                voices.erase(it);
                impl_->ownPlayerVoices.erase(c.voice);
            }
            break;
        }
        case rrsfx::Op::StopAll:
            for (auto& v : voices) AudioEngine::stop(v.second);
            voices.clear();
            impl_->ownPlayerVoices.clear();
            break;
        }
    }
    impl_->publish();
}

// ── JNI (static natives on MainActivity; CocosSound.kt) ─────────────────────────────────────────────────────────────

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeSoundSettings(JNIEnv*, jclass, jint master, jint music, jint effects,
                                                               jboolean on) {
    rrsfx::Settings s;
    s.masterPct = master;
    s.musicPct = music;
    s.effectsPct = effects;
    s.soundOn = on == JNI_TRUE;
    post([s](rrsfx::Director& d, int64_t now) { d.setSettings(s, now); });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeSoundMusic(JNIEnv* env, jclass, jint context, jstring wing) {
    const int ctx = context >= 0 && context <= static_cast<int>(rrsfx::MusicContext::Champion) ? context : 0;
    std::string w = jstr(env, wing);
    post([ctx, w](rrsfx::Director& d, int64_t now) { d.setMusic(static_cast<rrsfx::MusicContext>(ctx), w, now); });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeSoundCue(JNIEnv* env, jclass, jstring id) {
    const int index = rrsfx::cueIndex(jstr(env, id));
    if (index < 0) return;
    post([index](rrsfx::Director& d, int64_t now) { d.playCue(index, now); });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeSoundOtherAudio(JNIEnv*, jclass, jboolean playing) {
    const bool p = playing == JNI_TRUE;
    post([p](rrsfx::Director& d, int64_t now) { d.setOtherAudio(p, now); });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeSoundLog(JNIEnv*, jclass, jboolean on) {
    logOn.store(on == JNI_TRUE, std::memory_order_relaxed);
}

// The game's own active media players, so the playback callback can tell them from another app's. Any thread. That is
// the live voices with a player of their own (large files: the music), plus one once the engine runs: cocos2d-x keeps
// ONE OpenSL buffer-queue player (the PcmAudioService mixer every small effect goes through) active as USAGE_MEDIA, seen
// in dumpsys audio before any voice and with none. Overlapping effects add no players.
extern "C" JNIEXPORT jint JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeSoundLiveVoices(JNIEnv*, jclass) {
    return liveVoices.load(std::memory_order_relaxed) + (engineStarted.load(std::memory_order_relaxed) ? 1 : 0);
}
