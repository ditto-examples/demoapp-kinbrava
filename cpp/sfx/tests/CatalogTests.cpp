#include "TestMain.h"
#include "rrsfx/Sfx.h"

#include <set>
#include <string>
#include <string_view>

using namespace rrsfx;

namespace {
bool startsWith(std::string_view s, std::string_view p) { return s.substr(0, p.size()) == p; }
}

TEST(catalogHas51UniqueCues) {
    int n = 0;
    const Cue* cues = catalog(&n);
    CHECK(cues != nullptr);
    CHECK(n == 51);
    std::set<std::string> ids;
    for (int i = 0; i < n; ++i) ids.insert(cues[i].id);
    CHECK(static_cast<int>(ids.size()) == n);
    for (int i = 0; i < n; ++i) CHECK(cueIndex(cues[i].id) == i);
}

TEST(cueIndexFindsKnownIdsOnly) {
    CHECK(cueIndex("music.arena") >= 0);
    CHECK(cueIndex("nope") == -1);
    CHECK(cueIndex("") == -1);
    CHECK(cueIndex({}) == -1);
}

TEST(onlyMusicLoops) {
    int n = 0;
    const Cue* cues = catalog(&n);
    for (int i = 0; i < n; ++i) {
        const bool music = startsWith(cues[i].id, "music.");
        CHECK(cues[i].loop == music);
        CHECK((cues[i].category == Category::Music) == music);
        CHECK(cues[i].durationMs > 0);
    }
}

TEST(stingsAreStings) {
    int n = 0;
    const Cue* cues = catalog(&n);
    int stings = 0;
    for (int i = 0; i < n; ++i)
        if (startsWith(cues[i].id, "sting.")) {
            ++stings;
            CHECK(cues[i].category == Category::Sting);
        }
    CHECK(stings == 4);
}
