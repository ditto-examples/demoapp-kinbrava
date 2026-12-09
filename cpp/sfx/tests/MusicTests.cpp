#include "TestMain.h"
#include "rrsfx.h"
#include "rrsfx/Sfx.h"

#include <fstream>
#include <regex>
#include <sstream>
#include <string>
#include <vector>

using namespace rrsfx;

TEST(eachContextHasItsTrack) {
    CHECK(musicFor(MusicContext::Menu) == cueIndex("music.menu"));
    CHECK(musicFor(MusicContext::Arena) == cueIndex("music.arena"));
    CHECK(musicFor(MusicContext::TourneyLobby) == cueIndex("music.tourney.lobby"));
    CHECK(musicFor(MusicContext::TourneyMatch) == cueIndex("music.tourney.match"));
    CHECK(musicFor(MusicContext::Champion) == cueIndex("music.champion"));
    CHECK(musicFor(MusicContext::RaidWing, "crypt") == cueIndex("music.wing.crypt"));
    CHECK(musicFor(MusicContext::RaidWing, "office_cubes") == cueIndex("music.wing.office_cubes"));
    CHECK(cueIndex("music.menu") >= 0 && cueIndex("music.wing.crypt") >= 0);
}

TEST(unknownWingFallsBackToMenu) {
    CHECK(musicFor(MusicContext::RaidWing, "no_such_wing") == cueIndex("music.menu"));
    CHECK(musicFor(MusicContext::RaidWing, "") == cueIndex("music.menu"));
    CHECK(musicFor(MusicContext::RaidWing) == cueIndex("music.menu"));
    CHECK(musicFor(static_cast<MusicContext>(42)) == cueIndex("music.menu"));
}

namespace {
// The "id" values of balance.json's top-level "wings" array (bracket depth, so the wings' own arrays don't end it).
std::vector<std::string> balanceWings() {
    std::ifstream in(RRSFX_BALANCE_JSON);
    std::stringstream ss;
    ss << in.rdbuf();
    const std::string text = ss.str();
    const size_t key = text.find("\"wings\"");
    if (key == std::string::npos) return {};
    const size_t open = text.find('[', key);
    if (open == std::string::npos) return {};
    int depth = 0;
    size_t close = open;
    for (; close < text.size(); ++close) {
        if (text[close] == '[') ++depth;
        else if (text[close] == ']' && --depth == 0) break;
    }
    const std::string wings = text.substr(open, close - open);
    std::vector<std::string> ids;
    const std::regex id("\"id\"\\s*:\\s*\"([^\"]+)\"");
    for (std::sregex_iterator it(wings.begin(), wings.end(), id), end; it != end; ++it) ids.push_back((*it)[1].str());
    return ids;
}
} // namespace

TEST(everyBalanceWingHasMusic) {
    const std::vector<std::string> wings = balanceWings();
    CHECK(wings.size() >= 1);
    CHECK(wings.size() == 13); // today's count; update it with a new wing (and its music.wing.<id> track)
    for (const std::string& w : wings) {
        const int cue = cueIndex("music.wing." + w);
        if (cue < 0) std::printf("  no music.wing.%s cue\n", w.c_str());
        CHECK(cue >= 0);
        CHECK(musicFor(MusicContext::RaidWing, w) == cue);
    }
}

TEST(sameTrackNeedsARealCue) {
    CHECK(!sameTrack(-1, -1));
    CHECK(sameTrack(3, 3));
    CHECK(!sameTrack(3, 4));
    CHECK(kCrossfadeMs == 1500);
    CHECK(kStingDuckDb == -12.f);
    CHECK(RRSFX_STING_DUCK_DB == kStingDuckDb);
}
