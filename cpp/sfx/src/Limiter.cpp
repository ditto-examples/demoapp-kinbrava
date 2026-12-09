#include "rrsfx/Sfx.h"

namespace rrsfx {

bool Limiter::admit(int cue, int64_t nowMs) {
    const Cue* c = cueAt(cue);
    if (c == nullptr || cue >= kMaxCatalog) return false;
    if (c->category == Category::Music || c->category == Category::Sting) return true;

    // A clock that went backwards (a new player clock) doesn't hold a cue back.
    if (started_[cue] && nowMs >= lastStart_[cue] && nowMs - lastStart_[cue] < kMinGapMs) return false;

    int live = 0, sameCue = 0, free = -1;
    for (int i = 0; i < kMaxVoices; ++i) {
        Voice& v = voices_[i];
        if (v.cue >= 0 && (nowMs >= v.endMs || nowMs < v.startMs)) v.cue = -1; // ended, or from an older clock
        if (v.cue < 0) {
            if (free < 0) free = i;
            continue;
        }
        ++live;
        if (v.cue == cue) ++sameCue;
    }
    if (live >= kMaxVoices || sameCue >= kMaxPerCue || free < 0) return false;

    voices_[free].cue = cue;
    voices_[free].startMs = nowMs;
    voices_[free].endMs = nowMs + c->durationMs;
    lastStart_[cue] = nowMs;
    started_[cue] = true;
    return true;
}

void Limiter::reset() {
    for (Voice& v : voices_) v = Voice{};
    for (bool& s : started_) s = false;
}

} // namespace rrsfx
