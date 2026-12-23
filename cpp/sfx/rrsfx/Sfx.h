#pragma once
// rrsfx: which sound plays for every duel effect, Raid moment and screen, and how loud. Pure rules, no audio I/O;
// the Apple and Cocos players ask it and play files named by cue id. C API for Swift: include/rrsfx.h.
#include <cstdint>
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
enum class Element { None, Physical, Fire, Ice, Holy, Poison, Nature, Shadow };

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

// An element by its lowercase name ("fire"); "none", "" or an unknown name is Element::None. Returns the Element's number.
int elementFrom(std::string_view name);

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

// ── Voice limiting ────────────────────────────────────────────────────────────────────────────────────────────────

constexpr int kMaxVoices = 6;   // effects and UI sounds playing at once
constexpr int kMaxPerCue = 3;   // of one cue at once
constexpr int kMinGapMs = 40;   // a cue started again sooner is dropped, not queued
constexpr int kMaxCatalog = 128; // the limiter's per-cue storage (a test checks the catalog fits)

// Decides whether a sound may start, so a 2v2 flurry or the backlog after a reset doesn't stack into noise. Only
// Effect and Ui cues count; Music and Sting cues are always admitted and never counted. A voice is live from its start
// until start + the cue's durationMs (a clock that goes back before a voice's start ends it: a new player clock). Fixed storage: no allocation. Not thread-safe; one per player.
class Limiter {
public:
    bool admit(int cue, int64_t nowMs);
    void reset();

private:
    struct Voice {
        int cue = -1;
        int64_t startMs = 0, endMs = 0;
    };
    Voice voices_[kMaxVoices];
    int64_t lastStart_[kMaxCatalog];
    bool started_[kMaxCatalog] = {};
};

// ── Gain ──────────────────────────────────────────────────────────────────────────────────────────────────────────

// A slider at p % is amplitude (p/100)² (-12 dB at 50 %), so it sounds the same on both platforms. The linear gain is
// master² × category² × 10^(cueDb/20); 0 when muted or either slider is 0. Percents are clamped to 0..100.
float linearGain(int masterPct, int categoryPct, float cueDb, bool muted);
// Which slider a category follows: Music and Sting the music slider, Effect and Ui the effects slider.
int categoryPctFor(Category category, int musicPct, int effectsPct);

} // namespace rrsfx
