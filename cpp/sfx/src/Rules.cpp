#include "rrsfx/Rules.h"

#include <algorithm>
#include <cstdint>

namespace rrsfx {

MusicContext musicForPlayer(Screen screen, bool raidFighting, bool tourneyMatch) {
    switch (screen) {
    case Screen::Menu: return MusicContext::Menu;
    case Screen::Raid: return raidFighting ? MusicContext::RaidWing : MusicContext::Menu;
    case Screen::Arena: return MusicContext::Arena;
    case Screen::Tournament: return tourneyMatch ? MusicContext::TourneyMatch : MusicContext::TourneyLobby;
    }
    return MusicContext::Menu;
}

MusicContext musicForHost(bool tournamentMode, Booth booth, bool raidRunning) {
    if (tournamentMode) {
        switch (booth) {
        case Booth::Lobby: return MusicContext::TourneyLobby;
        case Booth::Match: return MusicContext::TourneyMatch;
        case Booth::Champion: return MusicContext::Champion;
        }
        return MusicContext::Menu;
    }
    return raidRunning ? MusicContext::RaidWing : MusicContext::Menu;
}

int arenaSting(ArenaOutcome outcome) {
    switch (outcome) {
    case ArenaOutcome::Win: return cueIndex("sting.victory");
    case ArenaOutcome::Lose: return cueIndex("sting.defeat");
    case ArenaOutcome::Draw: break;
    }
    return -1;
}

int ResultStings::next(std::string_view tournament, std::string_view match, bool won) {
    std::string key;
    key.reserve(tournament.size() + 1 + match.size());
    key.append(tournament).append("/").append(match);
    if (!played_.insert(std::move(key)).second) return -1;
    return cueIndex(won ? "sting.victory" : "sting.defeat");
}

int sliderStep(int value, int delta) {
    const long long v = static_cast<long long>(value) + delta;
    return static_cast<int>(std::min(100LL, std::max(0LL, v)));
}

bool pctValid(int value) { return value >= 0 && value <= 100; }

namespace {
// Space, tab, newline, CR, VT, FF (ASCII whitespace; Unicode spaces are left alone).
bool isSpace(char c) { return c == ' ' || (c >= '\t' && c <= '\r'); }

std::string_view trimSpaces(std::string_view s) {
    while (!s.empty() && isSpace(s.front())) s.remove_prefix(1);
    while (!s.empty() && isSpace(s.back())) s.remove_suffix(1);
    return s;
}
} // namespace

int parseOn(std::string_view raw) {
    const std::string_view t = trimSpaces(raw);
    auto is = [&](std::string_view w) {
        return t.size() == w.size() && std::equal(t.begin(), t.end(), w.begin(), [](char a, char b) {
                   return (a >= 'A' && a <= 'Z' ? a + 32 : a) == b;
               });
    };
    if (is("on")) return 1;
    if (is("off")) return 0;
    return -1;
}

int parsePct(std::string_view raw) {
    std::string_view t = trimSpaces(raw);
    bool negative = false;
    if (!t.empty() && (t.front() == '+' || t.front() == '-')) {
        negative = t.front() == '-';
        t.remove_prefix(1);
    }
    if (t.empty() || t.size() > 9) return -1; // 9 digits can't overflow; anything longer is out of range anyway
    int v = 0;
    for (char c : t) {
        if (c < '0' || c > '9') return -1;
        v = v * 10 + (c - '0');
    }
    if (negative && v != 0) return -1; // "-0" is 0, as Swift Int("-0") and Kotlin toIntOrNull
    return pctValid(v) ? v : -1;
}

bool stingAudible(bool on, int master, int music) { return on && master > 0 && music > 0; }

const char* word(Word which) {
    switch (which) {
    case Word::Section: return "SOUND";
    case Word::On: return "ON";
    case Word::Off: return "OFF";
    case Word::Master: return "MASTER";
    case Word::Music: return "MUSIC";
    case Word::Effects: return "EFFECTS";
    case Word::Footer: return "Plays along with your own music and follows the device volume.";
    }
    return "";
}

std::string row(std::string_view name, int pct) {
    std::string s(name);
    s += " \xC2\xB7 ";
    s += std::to_string(pct);
    s += "%";
    return s;
}

} // namespace rrsfx
