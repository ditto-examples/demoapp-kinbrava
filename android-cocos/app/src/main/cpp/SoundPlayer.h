#pragma once
// Game sound on the Cocos player (plan 3, Task 7): a thin cocos2d-x AudioEngine player for the shared C++ Director
// (repo cpp/sfx, rrsfx::Director). The Director makes every decision; this only carries its commands out. Kotlin feeds it
// through the MainActivity natives (CocosSound.kt), the scenes through fx() and cue(). Apple's twin: RRNet SoundPlayer.
#include "rrfx/Fx.h"

#include <string>

class SoundPlayer {
public:
    // The Cocos thread's player (made on first use there).
    static SoundPlayer& shared();
    // Preloads every non-music cue and schedules tick() at 1/30 s on the Cocos scheduler. Once.
    void start();
    // The JNI inbox (settings, music, cues, other audio), then the Director's fade and duck steps, then its commands.
    void tick();
    // One effect event of an admitted duel input (rrfx::map's output). Cocos thread.
    void fx(const rrfx::Event& event);
    // One Raid moment of my hero (`RRSFX_RAID_*` kind, `RRFX_ELEMENT_*` element) from the Kotlin snapshot's "sounds",
    // through the shared Director::playRaid. Cocos thread.
    void raid(int kind, int element, bool weakness);
    // A UI, card or sting cue by id ("ui.tap"); an unknown id does nothing. Cocos thread.
    void cue(const std::string& id);

private:
    SoundPlayer();
    void run();
    struct Impl;
    Impl* impl_;
};
