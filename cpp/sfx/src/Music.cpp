#include "rrsfx/Sfx.h"

#include <string>

namespace rrsfx {

int musicFor(MusicContext context, std::string_view wing) {
    switch (context) {
    case MusicContext::RaidWing: {
        if (!wing.empty()) {
            std::string id = "music.wing.";
            id.append(wing);
            const int cue = cueIndex(id);
            if (cue >= 0) return cue;
        }
        break;
    }
    case MusicContext::Arena: return cueIndex("music.arena");
    case MusicContext::TourneyLobby: return cueIndex("music.tourney.lobby");
    case MusicContext::TourneyMatch: return cueIndex("music.tourney.match");
    case MusicContext::Champion: return cueIndex("music.champion");
    case MusicContext::Menu: break;
    }
    return cueIndex("music.menu");
}

bool sameTrack(int playingCue, int wantedCue) { return playingCue >= 0 && playingCue == wantedCue; }

} // namespace rrsfx
