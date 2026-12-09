#include "TestMain.h"
#include "rrsfx/Sfx.h"

#include <string_view>
#include <vector>

using namespace rrsfx;

namespace {
std::vector<int> cuesOf(Category c) {
    int n = 0;
    const Cue* cues = catalog(&n);
    std::vector<int> out;
    for (int i = 0; i < n; ++i)
        if (cues[i].category == c) out.push_back(i);
    return out;
}
int longestEffectMs() {
    int n = 0, longest = 0;
    const Cue* cues = catalog(&n);
    for (int i = 0; i < n; ++i)
        if ((cues[i].category == Category::Effect || cues[i].category == Category::Ui) && cues[i].durationMs > longest)
            longest = cues[i].durationMs;
    return longest;
}
} // namespace

TEST(sevenHitsAdmitSix) {
    const std::vector<int> fx = cuesOf(Category::Effect);
    CHECK(fx.size() >= 7);
    Limiter l;
    int admitted = 0;
    for (int i = 0; i < 7; ++i) admitted += l.admit(fx[static_cast<size_t>(i)], 0) ? 1 : 0;
    CHECK(admitted == kMaxVoices);
    CHECK(kMaxVoices == 6);
}

TEST(fourOfOneCueAdmitThree) {
    const int fire = cueIndex("sfx.hit.fire");
    CHECK(cueAt(fire)->durationMs > 150);
    Limiter l;
    CHECK(l.admit(fire, 0));
    CHECK(l.admit(fire, 50));
    CHECK(l.admit(fire, 100));
    CHECK(!l.admit(fire, 150));
    CHECK(kMaxPerCue == 3);
}

TEST(gapUnder40msIsDropped) {
    const int fire = cueIndex("sfx.hit.fire");
    Limiter l;
    CHECK(l.admit(fire, 0));
    CHECK(!l.admit(fire, 39));
    CHECK(l.admit(fire, 40));
    CHECK(kMinGapMs == 40);
}

TEST(aDroppedRetriggerDoesNotMoveTheGap) {
    const int fire = cueIndex("sfx.hit.fire");
    Limiter l;
    CHECK(l.admit(fire, 0));
    CHECK(!l.admit(fire, 30)); // dropped, not queued, and not counted as a start
    CHECK(l.admit(fire, 40));
}

TEST(voicesEndAfterTheirLength) {
    const std::vector<int> fx = cuesOf(Category::Effect);
    Limiter l;
    for (int i = 0; i < 6; ++i) CHECK(l.admit(fx[static_cast<size_t>(i)], 0));
    CHECK(!l.admit(fx[6], 1));
    CHECK(l.admit(fx[6], longestEffectMs() + 1));
}

TEST(aShortVoiceFreesItsPlaceEarly) {
    const int tap = cueIndex("ui.tap"); // 88 ms
    const std::vector<int> fx = cuesOf(Category::Effect);
    Limiter l;
    CHECK(l.admit(tap, 0));
    for (int i = 0; i < 5; ++i) CHECK(l.admit(fx[static_cast<size_t>(i)], 0));
    CHECK(!l.admit(fx[5], 50));
    CHECK(l.admit(fx[5], cueAt(tap)->durationMs));
}

TEST(musicIsNotCounted) {
    const std::vector<int> fx = cuesOf(Category::Effect);
    const int menu = cueIndex("music.menu"), victory = cueIndex("sting.victory");
    Limiter l;
    for (int i = 0; i < 6; ++i) CHECK(l.admit(fx[static_cast<size_t>(i)], 0));
    CHECK(l.admit(menu, 0));
    CHECK(l.admit(menu, 1)); // no gap or per-cue rule either
    CHECK(l.admit(victory, 1));
    Limiter m;
    for (int i = 0; i < 6; ++i) CHECK(m.admit(menu, i));
    for (int i = 0; i < 6; ++i) CHECK(m.admit(fx[static_cast<size_t>(i)], 10));
}

TEST(unknownCueRefused) {
    Limiter l;
    CHECK(!l.admit(-1, 0));
    CHECK(!l.admit(9999, 0));
}

TEST(resetClears) {
    const std::vector<int> fx = cuesOf(Category::Effect);
    Limiter l;
    for (int i = 0; i < 6; ++i) CHECK(l.admit(fx[static_cast<size_t>(i)], 0));
    CHECK(!l.admit(fx[0], 1));
    l.reset();
    CHECK(l.admit(fx[0], 1));
    CHECK(l.admit(fx[6], 1));
}

TEST(catalogFitsTheLimiter) {
    int n = 0;
    catalog(&n);
    CHECK(n <= kMaxCatalog);
}

TEST(aClockThatGoesBackwardsFreesOldVoices) {
    const std::vector<int> fx = cuesOf(Category::Effect);
    const int tap = cueIndex("ui.tap");
    Limiter l;
    for (int i = 0; i < 6; ++i) CHECK(l.admit(fx[static_cast<size_t>(i)], 1000000000));
    // A new player clock (restarted near 0): voices started on the old clock don't hold the new one silent.
    CHECK(l.admit(tap, 5000));
    CHECK(l.admit(fx[0], 5000));
}
