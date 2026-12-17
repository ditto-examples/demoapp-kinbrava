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
/* mapped (ui.ready); no source until the rules have doors */
static const int32_t RRSFX_RAID_DOOR_CHOSEN = 18;

/* One Raid moment, as the detectors hand it on (rrsfx::RaidCue). */
typedef struct rrsfx_raid_cue {
    int32_t kind;    /* RRSFX_RAID_* */
    int32_t element; /* RRFX_ELEMENT_* */
    bool weakness;
} rrsfx_raid_cue;

/* The host's Raid moments (rrsfx::HostType): the types of the rules' drainEvents "type" strings that have a moment. */
static const int32_t RRSFX_HOST_ROOM_STARTED = 0;
static const int32_t RRSFX_HOST_CAST_LANDED = 1;
static const int32_t RRSFX_HOST_MONSTER_DIED = 2;
static const int32_t RRSFX_HOST_MONSTER_ATTACK = 3;
static const int32_t RRSFX_HOST_ABILITY_TELEGRAPH = 4;
static const int32_t RRSFX_HOST_ABILITY_LANDED = 5;
static const int32_t RRSFX_HOST_ABILITY_INTERRUPTED = 6;
static const int32_t RRSFX_HOST_HEALED = 7;
static const int32_t RRSFX_HOST_HERO_DOWN = 8;
static const int32_t RRSFX_HOST_ITEM_USED = 9;
static const int32_t RRSFX_HOST_LOOT_CLAIMED = 10;
static const int32_t RRSFX_HOST_ROOM_CLEARED = 11;
static const int32_t RRSFX_HOST_ENRAGED = 12;
static const int32_t RRSFX_HOST_PHASE_TWO = 13;
static const int32_t RRSFX_HOST_MONSTER_RECOVERED = 14;
static const int32_t RRSFX_HOST_RAID_WON = 15;
static const int32_t RRSFX_HOST_RAID_LOST = 16;
/* The most moments one event can make (rrsfx::kMaxRaidCues). */
static const int32_t RRSFX_RAID_MAX_CUES = 8;

/* One rules event as the host reads it from the drained JSON (rrsfx::HostEvent); each type reads only its fields:
 * RoomStarted run_start, boss; CastLanded element, weakness, kills, attack, heal; MonsterDied cause_cast (a death the
 * cast's CastLanded kills already count: every cause but "poison"); MonsterAttack damage, protected_hit; AbilityLanded
 * hits (the heroes it struck: the event's "hits" array length; 0 = a heal or a fizzled charge, no moment); Healed caught. */
typedef struct rrsfx_host_event {
    int32_t type; /* RRSFX_HOST_* */
    int32_t element;
    int32_t kills;
    int32_t damage;
    bool weakness, attack, heal, run_start, boss, protected_hit, caught, cause_cast;
    int32_t hits;
} rrsfx_host_event;

/* The phone's Raid moments (rrsfx::PhoneRaid): one phone's feedback messages and State edges -> cues for its own hero.
 * Messages always play; the first State after a reset only primes the State edges, so a rejoin plays nothing stale.
 * Each function copies up to cap moments into out and returns how many there are (0..8; may exceed cap); NULL p is 0.
 * Takes the proto enum numbers (proto/runeraid/v1/messages.proto) below. Not thread-safe: one per phone. */
static const int32_t RRSFX_PROTO_CAST_OK = 1;          /* CastOutcome */
static const int32_t RRSFX_PROTO_CAST_NO_POWER = 2;
static const int32_t RRSFX_PROTO_PHASE_LOBBY = 1;      /* Phase */
static const int32_t RRSFX_PROTO_PHASE_ROOM = 2;
static const int32_t RRSFX_PROTO_PHASE_DOORS = 3;
static const int32_t RRSFX_PROTO_PHASE_BOSS = 4;
static const int32_t RRSFX_PROTO_PHASE_RESULTS = 5;
static const int32_t RRSFX_PROTO_ROOM_KIND_BOSS = 4;   /* RoomKind */
static const int32_t RRSFX_PROTO_OUTCOME_DEFEAT = 1;   /* RaidOutcome */
static const int32_t RRSFX_PROTO_OUTCOME_ENDED = 2;
static const int32_t RRSFX_PROTO_OUTCOME_VICTORY = 3;
static const int32_t RRSFX_PROTO_LIFE_UP = 1;          /* HeroLife */
static const int32_t RRSFX_PROTO_LIFE_UNCONSCIOUS = 2;
static const int32_t RRSFX_PROTO_LIFE_DEAD = 3;
/* A death seen in State up to this long before my CastResult kill was that kill (rrsfx::kKillMatchMs). */
static const int32_t RRSFX_KILL_MATCH_MS = 500;
/* State monsters beyond this are ignored (rrsfx::kMaxMonsters). */
static const int32_t RRSFX_MAX_MONSTERS = 16;

typedef struct rrsfx_raid_phone rrsfx_raid_phone;

rrsfx_raid_phone* rrsfx_raid_phone_new(void); /* NULL if out of memory */
void rrsfx_raid_phone_free(rrsfx_raid_phone* p);
void rrsfx_raid_phone_reset(rrsfx_raid_phone* p);
/* CastResult: outcome RRSFX_PROTO_CAST_*, element RRFX_ELEMENT_* (the card's). */
int32_t rrsfx_raid_phone_cast(rrsfx_raid_phone* p, int32_t outcome, int32_t element, bool weakness, int32_t damage,
                              int32_t kills, int64_t now_ms, rrsfx_raid_cue* out, int32_t cap);
/* Hurt: protected_hit = dodged, blocked, or a guard that isn't me took it. */
int32_t rrsfx_raid_phone_hurt(rrsfx_raid_phone* p, int32_t damage, bool protected_hit, rrsfx_raid_cue* out, int32_t cap);
int32_t rrsfx_raid_phone_targeted(rrsfx_raid_phone* p, rrsfx_raid_cue* out, int32_t cap);
/* Healed: mine = I sent or got it. */
int32_t rrsfx_raid_phone_healed(rrsfx_raid_phone* p, bool mine, int32_t amount, rrsfx_raid_cue* out, int32_t cap);
/* ItemAwarded: mine = awarded to me. */
int32_t rrsfx_raid_phone_item(rrsfx_raid_phone* p, bool mine, rrsfx_raid_cue* out, int32_t cap);
/* PhaseChange: phase RRSFX_PROTO_PHASE_*, room_kind RoomKind, outcome RRSFX_PROTO_OUTCOME_* (RESULTS only). */
int32_t rrsfx_raid_phone_phase(rrsfx_raid_phone* p, int32_t phase, int32_t room_index, int32_t room_kind, int32_t outcome,
                               rrsfx_raid_cue* out, int32_t cap);
/* RoomResults: ROOM_CLEARED only for a room whose start this connection saw (after an earlier room, or room 0); a
 * reconnect's replayed results of a room above 0 play nothing. A RESULTS phase plays its sting only after a ROOM/BOSS phase. */
int32_t rrsfx_raid_phone_results(rrsfx_raid_phone* p, int32_t room_index, rrsfx_raid_cue* out, int32_t cap);
/* State: my hero's life RRSFX_PROTO_LIFE_*, one hp_pct per monster (NULL is 0 monsters; beyond 16 ignored). */
int32_t rrsfx_raid_phone_state(rrsfx_raid_phone* p, bool enraged, int32_t my_life, const int32_t* monster_hp_pct,
                               int32_t monsters, int64_t now_ms, rrsfx_raid_cue* out, int32_t cap);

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
/* An element's number by its lowercase name ("fire"); NULL, "", "none" or an unknown name is 0 (RRFX_ELEMENT_NONE). */
int32_t rrsfx_element_from(const char* name);
int32_t rrsfx_map_raid(int32_t kind, int32_t element, bool weakness, rrsfx_play* out, int32_t cap);
/* The HostType number for a rules event "type" string; -1 for NULL or any type with no moment. */
int32_t rrsfx_host_type(const char* name);
/* The Raid moments for one rules event: copies up to cap into out and returns how many there are (0..8; may exceed
 * cap). NULL e, or an unknown type, is 0. */
int32_t rrsfx_raid_host(const rrsfx_host_event* e, rrsfx_raid_cue* out, int32_t cap);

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

/* ── The Director (rrsfx::Director): every playback decision, as commands for a thin player ─────────────────────
 * A player feeds it what happened (settings, other audio, a music context, an effect event, a cue) with its own ms
 * clock, ticks it (~30 Hz) while busy, and carries out the drained commands in order:
 * START: play cue on the new voice at gain (loop for music; music starts at 0 and fades in through GAIN);
 * GAIN: set voice's gain; STOP: stop voice; STOP_ALL: stop every voice. Voice ids start at 1 and only grow.
 * Not thread-safe: one per player, used from one thread. Every function is a no-op for NULL. */
static const int32_t RRSFX_OP_START = 0;
static const int32_t RRSFX_OP_GAIN = 1;
static const int32_t RRSFX_OP_STOP = 2;
static const int32_t RRSFX_OP_STOP_ALL = 3;
static const int32_t RRSFX_DUCK_RAMP_MS = 200; /* music ramps down under a sting, and back, over this long */

typedef struct rrsfx_command {
    int32_t op;    /* RRSFX_OP_* */
    int32_t voice; /* -1 for STOP_ALL */
    int32_t cue;   /* START only, else -1 */
    float gain;    /* linear */
    bool loop;
} rrsfx_command;

typedef struct rrsfx_director rrsfx_director;

rrsfx_director* rrsfx_director_new(void); /* NULL if out of memory */
void rrsfx_director_free(rrsfx_director* d);
/* Sliders 0..100; on = SOUND ON. Defaults before the first call: 80, 60, 80, on. */
void rrsfx_director_settings(rrsfx_director* d, int32_t master, int32_t music, int32_t effects, bool on, int64_t now_ms);
/* Other audio playing (the user's music): the game's music is silenced, effects keep playing. */
void rrsfx_director_other_audio(rrsfx_director* d, bool playing, int64_t now_ms);
/* RRSFX_MUSIC_*; wing for RAID_WING (NULL or unknown → the menu track). The same track again changes nothing. */
void rrsfx_director_music(rrsfx_director* d, int32_t context, const char* wing, int64_t now_ms);
/* One rrfx effect event (rrfx_event's kind, element, flags). */
void rrsfx_director_fx(rrsfx_director* d, int32_t kind, int32_t element, bool weakness, bool pop_only, int64_t now_ms);
/* One Raid moment (RRSFX_RAID_*, element RRFX_ELEMENT_*): its cues play like rrsfx_director_cue's; an unknown kind plays
 * nothing. */
void rrsfx_director_raid(rrsfx_director* d, int32_t kind, int32_t element, bool weakness, int64_t now_ms);
/* A Ui, Effect or Sting cue by index; a Music cue or a bad index does nothing. */
void rrsfx_director_cue(rrsfx_director* d, int32_t cue, int64_t now_ms);
void rrsfx_director_tick(rrsfx_director* d, int64_t now_ms);
/* The player lost every voice (engine restarted): start the current track again, fading in. */
void rrsfx_director_resume(rrsfx_director* d, int64_t now_ms);
bool rrsfx_director_busy(const rrsfx_director* d); /* a fade or duck runs: keep ticking */
/* Copies up to cap pending commands into out, removes what it copied and returns how many; the rest waits. */
int32_t rrsfx_director_drain(rrsfx_director* d, rrsfx_command* out, int32_t cap);

/* ── Music per screen, result stings and SOUND settings rules (rrsfx/Rules.h) ───────────────────────────────────── */

/* A phone's screen (rrsfx::Screen) and the host's booth screen (rrsfx::Booth). */
static const int32_t RRSFX_SCREEN_MENU = 0;
static const int32_t RRSFX_SCREEN_RAID = 1;
static const int32_t RRSFX_SCREEN_ARENA = 2;
static const int32_t RRSFX_SCREEN_TOURNAMENT = 3;
static const int32_t RRSFX_BOOTH_LOBBY = 0;
static const int32_t RRSFX_BOOTH_MATCH = 1;
static const int32_t RRSFX_BOOTH_CHAMPION = 2;
/* An Arena match's first result (rrsfx::ArenaOutcome). */
static const int32_t RRSFX_ARENA_WIN = 0;
static const int32_t RRSFX_ARENA_LOSE = 1;
static const int32_t RRSFX_ARENA_DRAW = 2;
/* SOUND defaults (percent) and the slider step. */
static const int32_t RRSFX_DEFAULT_MASTER = 80;
static const int32_t RRSFX_DEFAULT_MUSIC = 60;
static const int32_t RRSFX_DEFAULT_EFFECTS = 80;
static const int32_t RRSFX_SLIDER_STEP = 10;
/* The SOUND section's words (rrsfx::Word). */
static const int32_t RRSFX_WORD_SECTION = 0;
static const int32_t RRSFX_WORD_ON = 1;
static const int32_t RRSFX_WORD_OFF = 2;
static const int32_t RRSFX_WORD_MASTER = 3;
static const int32_t RRSFX_WORD_MUSIC = 4;
static const int32_t RRSFX_WORD_EFFECTS = 5;
static const int32_t RRSFX_WORD_FOOTER = 6;

/* The music context (RRSFX_MUSIC_*) a phone's screen plays; the caller adds the wing for RAID_WING. An unknown screen
 * is MENU. */
int32_t rrsfx_music_player(int32_t screen, bool raid_fighting, bool tourney_match);
/* The host's: in PVP TOURNAMENT mode its booth screen (RRSFX_BOOTH_*, unknown → MENU), otherwise RAID_WING while a
 * Raid room runs, else MENU. */
int32_t rrsfx_music_host(bool tournament_mode, int32_t booth, bool raid_running);
/* The cue index of an Arena match's sting (RRSFX_ARENA_*): WIN → sting.victory, LOSE → sting.defeat, DRAW or unknown → -1. */
int32_t rrsfx_arena_sting(int32_t outcome);

/* A tournament phone's result sting, once per tournament and match id. One per phone; not thread-safe. */
typedef struct rrsfx_stings rrsfx_stings;
rrsfx_stings* rrsfx_stings_new(void);
void rrsfx_stings_free(rrsfx_stings* s); /* NULL is fine */
/* The cue index the first time (won → sting.victory, lost → sting.defeat), -1 after, or for a NULL s. NULL ids read as "". */
int32_t rrsfx_stings_next(rrsfx_stings* s, const char* tournament, const char* match, bool won);

/* value + delta clamped to 0..100. */
int32_t rrsfx_slider_step(int32_t value, int32_t delta);
bool rrsfx_pct_valid(int32_t value); /* 0..100 */
/* A launch switch: "on" → 1, "off" → 0 (any case, spaces trimmed), anything else or NULL → -1. */
int32_t rrsfx_parse_on(const char* raw);
/* A launch switch integer: 0..100 (spaces trimmed) → the number, anything else or NULL → -1. */
int32_t rrsfx_parse_pct(const char* raw);
/* A sting will be heard: SOUND on and Master and Music above 0. */
bool rrsfx_sting_audible(bool on, int32_t master, int32_t music);
/* The SOUND words (RRSFX_WORD_*), UTF-8, static storage; "" for an unknown one. */
const char* rrsfx_word(int32_t which);
/* "MASTER · 80%" (UTF-8 middle dot) into out (snprintf semantics): returns the bytes needed without the NUL; writes at
 * most cap bytes, NUL-terminated when cap > 0; out may be NULL with cap 0 to measure. A NULL name reads as "". */
int32_t rrsfx_row(const char* name, int32_t pct, char* out, int32_t cap);

#ifdef __cplusplus
}
#endif

#endif /* RRSFX_H */
