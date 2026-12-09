/* rrsfx: the sound rules, as a C API (C99 and C++), for Swift (the RRSfx SwiftPM target) and any C caller.
 * A thin copy-in, copy-out layer over cpp/sfx/rrsfx/Sfx.h; every rule and number lives there. No audio I/O: a player
 * asks which cue plays and how loud, and plays the file named by the cue id (<id>.m4a / .caf on Apple, .ogg on Android).
 *
 * Enumerations are int32_t constants (RRSFX_*); an unknown value plays nothing (a mapping) or falls back as documented.
 * Every function is safe with NULL or out-of-range input. Cue id strings point into static storage. A limiter is not
 * thread-safe: one per player, used from one thread. */
#ifndef RRSFX_H
#define RRSFX_H

#include <stdbool.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Cue categories (rrsfx::Category): which slider a cue follows (rrsfx_category_pct). */
static const int32_t RRSFX_CATEGORY_MUSIC = 0;
static const int32_t RRSFX_CATEGORY_STING = 1;
static const int32_t RRSFX_CATEGORY_EFFECT = 2;
static const int32_t RRSFX_CATEGORY_UI = 3;

/* Music contexts (rrsfx::MusicContext). The Raid lobby and results use MENU. */
static const int32_t RRSFX_MUSIC_MENU = 0;
static const int32_t RRSFX_MUSIC_RAID_WING = 1;
static const int32_t RRSFX_MUSIC_ARENA = 2;
static const int32_t RRSFX_MUSIC_TOURNEY_LOBBY = 3;
static const int32_t RRSFX_MUSIC_TOURNEY_MATCH = 4;
static const int32_t RRSFX_MUSIC_CHAMPION = 5;

/* Raid moments (rrsfx::RaidKind). Phones: their own hero's; host: the room's. */
static const int32_t RRSFX_RAID_OWN_CAST = 0;
static const int32_t RRSFX_RAID_CAST_HIT = 1;
static const int32_t RRSFX_RAID_CAST_HEAL = 2;
static const int32_t RRSFX_RAID_CAST_BLOCKED = 3;
static const int32_t RRSFX_RAID_CAST_NO_POWER = 4;
static const int32_t RRSFX_RAID_CAST_KILL = 5;
static const int32_t RRSFX_RAID_TARGETED = 6;
static const int32_t RRSFX_RAID_HIT_ON_ME = 7;
static const int32_t RRSFX_RAID_MONSTER_ABILITY = 8;
static const int32_t RRSFX_RAID_MONSTER_DEATH = 9;
static const int32_t RRSFX_RAID_BOSS_ENTER = 10;
static const int32_t RRSFX_RAID_ROOM_CLEARED = 11;
static const int32_t RRSFX_RAID_ENRAGE = 12;
static const int32_t RRSFX_RAID_LOOT_PICKUP = 13;
static const int32_t RRSFX_RAID_KNOCKED_OUT = 14;
static const int32_t RRSFX_RAID_RUN_START = 15;
static const int32_t RRSFX_RAID_RUN_WON = 16;
static const int32_t RRSFX_RAID_RUN_LOST = 17;
static const int32_t RRSFX_RAID_DOOR_CHOSEN = 18;

/* Music timing, in ms and dB (rrsfx::kCrossfadeMs, kStingDuckDb). */
static const int32_t RRSFX_CROSSFADE_MS = 1500;
static const float RRSFX_STING_DUCK_DB = -12.0f;

/* The voice limiter's rules (rrsfx::kMaxVoices, kMaxPerCue, kMinGapMs). */
static const int32_t RRSFX_MAX_VOICES = 6;
static const int32_t RRSFX_MAX_PER_CUE = 3;
static const int32_t RRSFX_MIN_GAP_MS = 40;

/* A catalog entry (rrsfx::Cue). id is the file name without extension, e.g. "sfx.hit.fire". */
typedef struct rrsfx_cue {
    const char* id;
    int32_t category;   /* RRSFX_CATEGORY_* */
    float gain_db;      /* base gain */
    bool loop;          /* music only */
    int32_t duration_ms;
} rrsfx_cue;

/* One sound to start: a cue index and a gain in dB added to the cue's base gain_db. */
typedef struct rrsfx_play {
    int32_t cue;
    float gain_db;
} rrsfx_play;

typedef struct rrsfx_limiter rrsfx_limiter;

int32_t rrsfx_cue_count(void);
bool rrsfx_cue_at(int32_t index, rrsfx_cue* out);  /* false (out untouched) when out of range or out is NULL */
int32_t rrsfx_cue_index(const char* id);           /* -1 for NULL or an unknown id */

/* The sounds for one rrfx effect event (rrfx_event: kind RRFX_KIND_*, element RRFX_ELEMENT_*) or one Raid moment
 * (RRSFX_RAID_*): copies up to cap into out and returns how many there are (0..2; may exceed cap). An unknown kind → 0;
 * an unknown element on a hit is a physical hit. */
int32_t rrsfx_map_fx(int32_t kind, int32_t element, bool weakness, bool pop_only, rrsfx_play* out, int32_t cap);
int32_t rrsfx_map_raid(int32_t kind, int32_t element, bool weakness, rrsfx_play* out, int32_t cap);

/* The track for a context (RRSFX_MUSIC_*); wing is balance.json's wing id for RAID_WING (NULL or unknown → the menu
 * track; ignored otherwise). An unknown context → the menu track. */
int32_t rrsfx_music_for(int32_t context, const char* wing);

rrsfx_limiter* rrsfx_limiter_new(void);       /* NULL if out of memory */
void rrsfx_limiter_free(rrsfx_limiter* l);     /* NULL is fine */
bool rrsfx_limiter_admit(rrsfx_limiter* l, int32_t cue, int64_t now_ms); /* false for NULL or an unknown cue */
void rrsfx_limiter_reset(rrsfx_limiter* l);

/* Linear gain for master and category sliders (0..100, clamped) and a dB gain (cue base + play): (m/100)² × (c/100)² ×
 * 10^(dB/20); 0 when muted. */
float rrsfx_gain(int32_t master_pct, int32_t category_pct, float cue_db, bool muted);
/* Which slider a category follows: MUSIC and STING the music slider, EFFECT and UI (and any other) the effects one. */
int32_t rrsfx_category_pct(int32_t category, int32_t music_pct, int32_t effects_pct);

#ifdef __cplusplus
}
#endif

#endif /* RRSFX_H */
