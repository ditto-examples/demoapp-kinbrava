// The sound rules the screens follow: which music each screen plays, the result stings, and the SOUND settings rules
// (defaults, slider step, switch parsing, sting audibility, the SOUND words). One copy for Swift, Kotlin and MonoGame.
// The Director decides how; these only decide what. The caller adds the Raid wing to a RaidWing context.
#pragma once
#include "rrsfx/Sfx.h"

#include <string>
#include <string_view>
#include <unordered_set>

namespace rrsfx {

// ── Music per screen ──────────────────────────────────────────────────────────────────────────────────────────────

// A phone's screen (SETTINGS over a page keeps that page's music: pass the page under it).
enum class Screen { Menu, Raid, Arena, Tournament };
// The host's tournament booth screen: registration and bracket, a booth match, the champion's done view.
enum class Booth { Lobby, Match, Champion };

// A phone: the Raid fight plays its wing (RaidWing; otherwise the menu track); the Arena the Arena track; the
// Tournament page the lobby track, or the match track while my match counts down or is live or I watch one; everything
// else (and an unknown screen) the menu track.
MusicContext musicForPlayer(Screen screen, bool raidFighting, bool tourneyMatch);

// The host: in PVP TOURNAMENT mode its booth screen (an unknown one: the menu track); otherwise a running Raid room's
// wing (RaidWing) or the menu track.
MusicContext musicForHost(bool tournamentMode, Booth booth, bool raidRunning);

// ── Stings ────────────────────────────────────────────────────────────────────────────────────────────────────────

enum class ArenaOutcome { Win, Lose, Draw };
// An Arena match's first result: Win → sting.victory, Lose → sting.defeat, Draw (or unknown) → -1. A cue index.
int arenaSting(ArenaOutcome outcome);

// A tournament phone's result sting: once per match of a tournament (a later booth correction plays nothing). Keyed by
// tournament + "/" + match id: every bracket names its matches r1m0, r1m1...
class ResultStings {
public:
    // The cue index (won → sting.victory, lost → sting.defeat) the first time, -1 after.
    int next(std::string_view tournament, std::string_view match, bool won);

private:
    std::unordered_set<std::string> played_;
};

// ── SOUND settings ────────────────────────────────────────────────────────────────────────────────────────────────

constexpr int kDefaultMaster = 80;
constexpr int kDefaultMusic = 60;
constexpr int kDefaultEffects = 80;
constexpr int kSliderStep = 10;

// One − or + on a slider: value + delta clamped to 0..100.
int sliderStep(int value, int delta);
bool pctValid(int value); // 0..100

// A launch switch: "on" / "off" in any case, ASCII whitespace around trimmed (space, tab, LF, VT, FF, CR) → 1 / 0,
// anything else -1.
int parseOn(std::string_view raw);
// A launch switch integer: 0..100 after trimming ASCII whitespace as parseOn → the number, anything else -1.
int parsePct(std::string_view raw);

// A sting will be heard: SOUND on and Master and Music above 0 (stings follow Master x Music).
bool stingAudible(bool on, int master, int music);

enum class Word { Section, On, Off, Master, Music, Effects, Footer };
// The SOUND section's words; "" for an unknown one.
const char* word(Word which);
// "MASTER · 80%" (UTF-8 middle dot).
std::string row(std::string_view name, int pct);

} // namespace rrsfx
