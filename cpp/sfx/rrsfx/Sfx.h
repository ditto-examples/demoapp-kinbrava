#pragma once
// rrsfx: which sound plays for every duel effect, Raid moment and screen, and how loud. Pure rules, no audio I/O;
// the Apple and Cocos players ask it and play files named by cue id. C API for Swift: include/rrsfx.h.
#include <string_view>

namespace rrsfx {

// ── The cue catalog (generated from audio/<set>/<set>.json into src/CatalogData.inc) ──────────────────────────────

enum class Category { Music, Sting, Effect, Ui };

struct Cue {
    const char* id;     // "sfx.hit.fire": the file name in each app, without the extension
    Category category;
    float gainDb;       // base gain
    bool loop;          // music loops; nothing else does
    int durationMs;     // the approved take's length
};

// Every cue, in catalog order; *count gets how many (count may be NULL).
const Cue* catalog(int* count);
// A cue's index in the catalog, or -1 for an unknown id.
int cueIndex(std::string_view id);
// The cue at an index, or nullptr when out of range.
const Cue* cueAt(int index);

// ── Duel effects and Raid moments → cues (one table both platforms use) ─────────────────────────────────────────────

// The same numbers as rrfx::Kind and rrfx::Element (pinned by the kindNumbersMatchRrfx test, which links both).
enum class FxKind { Cast, Hit, Heal, Shield, Block, KnockOut, NoPower, Poison, PowerGift };
enum class Element { None, Physical, Fire, Ice, Holy, Poison };

// One mapped effect event (rrfx_event's kind, element and flags). Plain ints, so any number from the C side is safe:
// an unknown kind plays nothing, an unknown element on a hit is a physical hit.
struct FxEvent {
    int kind = 0;
    int element = 0;
    bool weakness = false, popOnly = false;
};

// One sound to start: a catalog index and a gain in dB added to the cue's base gain.
struct Play {
    int cue = -1;
    float gainDb = 0;
};
struct Plays {
    Play items[2];
    int count = 0;
};

Plays mapFx(const FxEvent& event);

// The Raid's moments (spec 1b): each phone plays its own hero's, the host the room's.
enum class RaidKind {
    OwnCast, CastHit, CastHeal, CastBlocked, CastNoPower, CastKill, Targeted, HitOnMe, MonsterAbility, MonsterDeath,
    BossEnter, RoomCleared, Enrage, LootPickup, KnockedOut, RunStart, RunWon, RunLost, DoorChosen
};
struct RaidCue {
    int kind = 0;
    int element = 0;
    bool weakness = false;
};

Plays mapRaid(const RaidCue& cue);

// ── Music ─────────────────────────────────────────────────────────────────────────────────────────────────────────

// One loop per context (the Raid lobby and results use Menu).
enum class MusicContext { Menu, RaidWing, Arena, TourneyLobby, TourneyMatch, Champion };

// The track's cue index. RaidWing → music.wing.<wing> (balance.json's wing id); an unknown or empty wing, or an
// unknown context, → music.menu.
int musicFor(MusicContext context, std::string_view wing = {});

constexpr int kCrossfadeMs = 1500;   // one track into the next
constexpr float kStingDuckDb = -12.f; // music under a sting, for the sting's length (stings never loop)

// True when the wanted track is the one already playing (then nothing changes).
bool sameTrack(int playingCue, int wantedCue);

} // namespace rrsfx
