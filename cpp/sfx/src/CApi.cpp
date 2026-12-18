// The C API (include/rrsfx.h): copy in, copy out, no rules of its own.
#include "rrsfx.h"

#include "rrsfx/Director.h"
#include "rrsfx/Raid.h"
#include "rrsfx/Rules.h"
#include "rrsfx/Sfx.h"

#include <algorithm>
#include <deque>

#include <new>

struct rrsfx_limiter {
    rrsfx::Limiter limiter;
};

struct rrsfx_raid_phone {
    rrsfx::PhoneRaid phone;
};

struct rrsfx_stings {
    rrsfx::ResultStings stings;
};

struct rrsfx_director {
    rrsfx::Director director;
    std::deque<rrsfx::Command> out; // drained from the Director, waiting for the caller's next drain
    std::vector<rrsfx::Command> drained; // reused for each drain, so an idle drain allocates nothing
};

namespace {
using namespace rrsfx;

static_assert(static_cast<int>(Category::Music) == RRSFX_CATEGORY_MUSIC && static_cast<int>(Category::Sting) == RRSFX_CATEGORY_STING &&
                  static_cast<int>(Category::Effect) == RRSFX_CATEGORY_EFFECT && static_cast<int>(Category::Ui) == RRSFX_CATEGORY_UI,
              "RRSFX_CATEGORY_* follow rrsfx::Category");
static_assert(static_cast<int>(MusicContext::Menu) == RRSFX_MUSIC_MENU &&
                  static_cast<int>(MusicContext::RaidWing) == RRSFX_MUSIC_RAID_WING &&
                  static_cast<int>(MusicContext::Arena) == RRSFX_MUSIC_ARENA &&
                  static_cast<int>(MusicContext::TourneyLobby) == RRSFX_MUSIC_TOURNEY_LOBBY &&
                  static_cast<int>(MusicContext::TourneyMatch) == RRSFX_MUSIC_TOURNEY_MATCH &&
                  static_cast<int>(MusicContext::Champion) == RRSFX_MUSIC_CHAMPION,
              "RRSFX_MUSIC_* follow rrsfx::MusicContext");
#define RRSFX_SAME(K, C) static_cast<int>(RaidKind::K) == RRSFX_RAID_##C
static_assert(RRSFX_SAME(OwnCast, OWN_CAST) && RRSFX_SAME(CastHit, CAST_HIT) && RRSFX_SAME(CastHeal, CAST_HEAL) &&
                  RRSFX_SAME(CastBlocked, CAST_BLOCKED) && RRSFX_SAME(CastNoPower, CAST_NO_POWER) &&
                  RRSFX_SAME(CastKill, CAST_KILL) && RRSFX_SAME(Targeted, TARGETED) && RRSFX_SAME(HitOnMe, HIT_ON_ME) &&
                  RRSFX_SAME(MonsterAbility, MONSTER_ABILITY) && RRSFX_SAME(MonsterDeath, MONSTER_DEATH) &&
                  RRSFX_SAME(BossEnter, BOSS_ENTER) && RRSFX_SAME(RoomCleared, ROOM_CLEARED) && RRSFX_SAME(Enrage, ENRAGE) &&
                  RRSFX_SAME(LootPickup, LOOT_PICKUP) && RRSFX_SAME(KnockedOut, KNOCKED_OUT) &&
                  RRSFX_SAME(RunStart, RUN_START) && RRSFX_SAME(RunWon, RUN_WON) && RRSFX_SAME(RunLost, RUN_LOST) &&
                  RRSFX_SAME(DoorChosen, DOOR_CHOSEN),
              "RRSFX_RAID_* follow rrsfx::RaidKind");
#undef RRSFX_SAME
#define RRSFX_HOST(T, C) static_cast<int>(HostType::T) == RRSFX_HOST_##C
static_assert(RRSFX_HOST(RoomStarted, ROOM_STARTED) && RRSFX_HOST(CastLanded, CAST_LANDED) &&
                  RRSFX_HOST(MonsterDied, MONSTER_DIED) && RRSFX_HOST(MonsterAttack, MONSTER_ATTACK) &&
                  RRSFX_HOST(AbilityTelegraph, ABILITY_TELEGRAPH) && RRSFX_HOST(AbilityLanded, ABILITY_LANDED) &&
                  RRSFX_HOST(AbilityInterrupted, ABILITY_INTERRUPTED) && RRSFX_HOST(Healed, HEALED) &&
                  RRSFX_HOST(HeroDown, HERO_DOWN) && RRSFX_HOST(ItemUsed, ITEM_USED) && RRSFX_HOST(LootClaimed, LOOT_CLAIMED) &&
                  RRSFX_HOST(RoomCleared, ROOM_CLEARED) && RRSFX_HOST(Enraged, ENRAGED) && RRSFX_HOST(PhaseTwo, PHASE_TWO) &&
                  RRSFX_HOST(MonsterRecovered, MONSTER_RECOVERED) && RRSFX_HOST(RaidWon, RAID_WON) &&
                  RRSFX_HOST(RaidLost, RAID_LOST) && RRSFX_RAID_MAX_CUES == kMaxRaidCues,
              "RRSFX_HOST_* follow rrsfx::HostType");
#undef RRSFX_HOST
static_assert(RRSFX_PROTO_CAST_OK == kCastOk && RRSFX_PROTO_CAST_NO_POWER == kCastNoPower &&
                  RRSFX_PROTO_PHASE_LOBBY == kPhaseLobby && RRSFX_PROTO_PHASE_ROOM == kPhaseRoom &&
                  RRSFX_PROTO_PHASE_DOORS == kPhaseDoors && RRSFX_PROTO_PHASE_BOSS == kPhaseBoss &&
                  RRSFX_PROTO_PHASE_RESULTS == kPhaseResults && RRSFX_PROTO_ROOM_KIND_BOSS == kRoomKindBoss &&
                  RRSFX_PROTO_OUTCOME_DEFEAT == kOutcomeDefeat && RRSFX_PROTO_OUTCOME_ENDED == kOutcomeEnded &&
                  RRSFX_PROTO_OUTCOME_VICTORY == kOutcomeVictory && RRSFX_PROTO_LIFE_UP == kLifeUp &&
                  RRSFX_PROTO_LIFE_UNCONSCIOUS == kLifeUnconscious && RRSFX_PROTO_LIFE_DEAD == kLifeDead &&
                  RRSFX_KILL_MATCH_MS == kKillMatchMs && RRSFX_MAX_MONSTERS == kMaxMonsters,
              "RRSFX_PROTO_* and the PhoneRaid numbers: one source, rrsfx/Raid.h");
static_assert(RRSFX_CROSSFADE_MS == kCrossfadeMs, "one source: rrsfx/Sfx.h"); // RRSFX_STING_DUCK_DB: CApiTests (a float)
static_assert(static_cast<int>(Op::Start) == RRSFX_OP_START && static_cast<int>(Op::Gain) == RRSFX_OP_GAIN &&
                  static_cast<int>(Op::Stop) == RRSFX_OP_STOP && static_cast<int>(Op::StopAll) == RRSFX_OP_STOP_ALL,
              "RRSFX_OP_* follow rrsfx::Op");
static_assert(RRSFX_DUCK_RAMP_MS == kDuckRampMs, "one source: rrsfx/Director.h");
static_assert(RRSFX_MAX_VOICES == kMaxVoices && RRSFX_MAX_PER_CUE == kMaxPerCue && RRSFX_MIN_GAP_MS == kMinGapMs,
              "one source: rrsfx/Sfx.h");

int32_t copyOut(const Plays& p, rrsfx_play* out, int32_t cap) {
    for (int i = 0; out != nullptr && i < p.count && i < cap; ++i) {
        out[i].cue = p.items[i].cue;
        out[i].gain_db = p.items[i].gainDb;
    }
    return p.count;
}

int32_t copyOut(const RaidMoments& m, rrsfx_raid_cue* out, int32_t cap) {
    for (int i = 0; out != nullptr && i < m.count && i < cap; ++i) {
        out[i].kind = m.items[i].kind;
        out[i].element = m.items[i].element;
        out[i].weakness = m.items[i].weakness;
    }
    return m.count;
}
} // namespace

extern "C" {

int32_t rrsfx_cue_count(void) {
    int n = 0;
    catalog(&n);
    return n;
}

bool rrsfx_cue_at(int32_t index, rrsfx_cue* out) {
    const Cue* c = cueAt(index);
    if (c == nullptr || out == nullptr) return false;
    out->id = c->id;
    out->category = static_cast<int32_t>(c->category);
    out->gain_db = c->gainDb;
    out->loop = c->loop;
    out->duration_ms = c->durationMs;
    return true;
}

int32_t rrsfx_cue_index(const char* id) { return id != nullptr ? cueIndex(id) : -1; }

int32_t rrsfx_map_fx(int32_t kind, int32_t element, bool weakness, bool pop_only, rrsfx_play* out, int32_t cap) {
    FxEvent ev;
    ev.kind = kind;
    ev.element = element;
    ev.weakness = weakness;
    ev.popOnly = pop_only;
    return copyOut(mapFx(ev), out, cap);
}

int32_t rrsfx_map_raid(int32_t kind, int32_t element, bool weakness, rrsfx_play* out, int32_t cap) {
    RaidCue c;
    c.kind = kind;
    c.element = element;
    c.weakness = weakness;
    return copyOut(mapRaid(c), out, cap);
}

int32_t rrsfx_host_type(const char* name) { return name != nullptr ? hostType(name) : -1; }

int32_t rrsfx_raid_host(const rrsfx_host_event* e, rrsfx_raid_cue* out, int32_t cap) {
    if (e == nullptr) return 0;
    HostEvent h;
    h.type = e->type;
    h.element = e->element;
    h.kills = e->kills;
    h.damage = e->damage;
    h.weakness = e->weakness;
    h.attack = e->attack;
    h.heal = e->heal;
    h.runStart = e->run_start;
    h.boss = e->boss;
    h.protectedHit = e->protected_hit;
    h.caught = e->caught;
    h.causeCast = e->cause_cast;
    h.hits = e->hits;
    return copyOut(hostMoments(h), out, cap);
}

rrsfx_raid_phone* rrsfx_raid_phone_new(void) { return new (std::nothrow) rrsfx_raid_phone(); }

void rrsfx_raid_phone_free(rrsfx_raid_phone* p) { delete p; }

void rrsfx_raid_phone_reset(rrsfx_raid_phone* p) {
    if (p != nullptr) p->phone.reset();
}

int32_t rrsfx_raid_phone_cast(rrsfx_raid_phone* p, int32_t outcome, int32_t element, bool weakness, int32_t damage,
                              int32_t kills, int64_t now_ms, rrsfx_raid_cue* out, int32_t cap) {
    return p != nullptr ? copyOut(p->phone.cast(outcome, element, weakness, damage, kills, now_ms), out, cap) : 0;
}

int32_t rrsfx_raid_phone_hurt(rrsfx_raid_phone* p, int32_t damage, bool protected_hit, rrsfx_raid_cue* out, int32_t cap) {
    return p != nullptr ? copyOut(p->phone.hurt(damage, protected_hit), out, cap) : 0;
}

int32_t rrsfx_raid_phone_targeted(rrsfx_raid_phone* p, rrsfx_raid_cue* out, int32_t cap) {
    return p != nullptr ? copyOut(p->phone.targeted(), out, cap) : 0;
}

int32_t rrsfx_raid_phone_healed(rrsfx_raid_phone* p, bool mine, int32_t amount, rrsfx_raid_cue* out, int32_t cap) {
    return p != nullptr ? copyOut(p->phone.healed(mine, amount), out, cap) : 0;
}

int32_t rrsfx_raid_phone_item(rrsfx_raid_phone* p, bool mine, rrsfx_raid_cue* out, int32_t cap) {
    return p != nullptr ? copyOut(p->phone.item(mine), out, cap) : 0;
}

int32_t rrsfx_raid_phone_phase(rrsfx_raid_phone* p, int32_t phase, int32_t room_index, int32_t room_kind, int32_t outcome,
                               rrsfx_raid_cue* out, int32_t cap) {
    return p != nullptr ? copyOut(p->phone.phase(phase, room_index, room_kind, outcome), out, cap) : 0;
}

int32_t rrsfx_raid_phone_results(rrsfx_raid_phone* p, int32_t room_index, rrsfx_raid_cue* out, int32_t cap) {
    return p != nullptr ? copyOut(p->phone.results(room_index), out, cap) : 0;
}

int32_t rrsfx_raid_phone_state(rrsfx_raid_phone* p, bool enraged, int32_t my_life, const int32_t* monster_hp_pct,
                               int32_t monsters, int64_t now_ms, rrsfx_raid_cue* out, int32_t cap) {
    if (p == nullptr) return 0;
    int hp[kMaxMonsters]; // int32_t -> int without assuming they are one type; no allocation
    const int n = monster_hp_pct == nullptr ? 0 : std::clamp<int32_t>(monsters, 0, kMaxMonsters);
    for (int i = 0; i < n; ++i) hp[i] = monster_hp_pct[i];
    return copyOut(p->phone.state(enraged, my_life, n > 0 ? hp : nullptr, n, now_ms), out, cap);
}

int32_t rrsfx_music_for(int32_t context, const char* wing) {
    const MusicContext ctx =
        context >= RRSFX_MUSIC_MENU && context <= RRSFX_MUSIC_CHAMPION ? static_cast<MusicContext>(context) : MusicContext::Menu;
    return musicFor(ctx, wing != nullptr ? std::string_view(wing) : std::string_view());
}

rrsfx_limiter* rrsfx_limiter_new(void) { return new (std::nothrow) rrsfx_limiter(); }

void rrsfx_limiter_free(rrsfx_limiter* l) { delete l; }

bool rrsfx_limiter_admit(rrsfx_limiter* l, int32_t cue, int64_t now_ms) {
    return l != nullptr && l->limiter.admit(cue, now_ms);
}

void rrsfx_limiter_reset(rrsfx_limiter* l) {
    if (l != nullptr) l->limiter.reset();
}

float rrsfx_gain(int32_t master_pct, int32_t category_pct, float cue_db, bool muted) {
    return linearGain(master_pct, category_pct, cue_db, muted);
}

int32_t rrsfx_element_from(const char* name) { return name != nullptr ? elementFrom(name) : 0; }

int32_t rrsfx_category_pct(int32_t category, int32_t music_pct, int32_t effects_pct) {
    const Category c = category == RRSFX_CATEGORY_MUSIC ? Category::Music
                       : category == RRSFX_CATEGORY_STING ? Category::Sting
                                                          : Category::Effect;
    return categoryPctFor(c, music_pct, effects_pct);
}

rrsfx_director* rrsfx_director_new(void) { return new (std::nothrow) rrsfx_director(); }

void rrsfx_director_free(rrsfx_director* d) { delete d; }

void rrsfx_director_settings(rrsfx_director* d, int32_t master, int32_t music, int32_t effects, bool on, int64_t now_ms) {
    if (d == nullptr) return;
    Settings s;
    s.masterPct = master;
    s.musicPct = music;
    s.effectsPct = effects;
    s.soundOn = on;
    d->director.setSettings(s, now_ms);
}

void rrsfx_director_other_audio(rrsfx_director* d, bool playing, int64_t now_ms) {
    if (d != nullptr) d->director.setOtherAudio(playing, now_ms);
}

void rrsfx_director_music(rrsfx_director* d, int32_t context, const char* wing, int64_t now_ms) {
    if (d == nullptr) return;
    const MusicContext ctx =
        context >= RRSFX_MUSIC_MENU && context <= RRSFX_MUSIC_CHAMPION ? static_cast<MusicContext>(context) : MusicContext::Menu;
    d->director.setMusic(ctx, wing != nullptr ? std::string(wing) : std::string(), now_ms);
}

void rrsfx_director_fx(rrsfx_director* d, int32_t kind, int32_t element, bool weakness, bool pop_only, int64_t now_ms) {
    if (d == nullptr) return;
    FxEvent ev;
    ev.kind = kind;
    ev.element = element;
    ev.weakness = weakness;
    ev.popOnly = pop_only;
    d->director.playFx(ev, now_ms);
}

void rrsfx_director_raid(rrsfx_director* d, int32_t kind, int32_t element, bool weakness, int64_t now_ms) {
    if (d == nullptr) return;
    RaidCue c;
    c.kind = kind;
    c.element = element;
    c.weakness = weakness;
    d->director.playRaid(c, now_ms);
}

void rrsfx_director_cue(rrsfx_director* d, int32_t cue, int64_t now_ms) {
    if (d != nullptr) d->director.playCue(cue, now_ms);
}

void rrsfx_director_tick(rrsfx_director* d, int64_t now_ms) {
    if (d != nullptr) d->director.tick(now_ms);
}

void rrsfx_director_resume(rrsfx_director* d, int64_t now_ms) {
    if (d != nullptr) d->director.resume(now_ms);
}

bool rrsfx_director_busy(const rrsfx_director* d) { return d != nullptr && d->director.busy(); }

int32_t rrsfx_director_drain(rrsfx_director* d, rrsfx_command* out, int32_t cap) {
    if (d == nullptr || out == nullptr || cap <= 0) return 0;
    d->director.drainInto(d->drained);
    for (const Command& c : d->drained) d->out.push_back(c);
    int32_t n = 0;
    while (n < cap && !d->out.empty()) {
        const Command& c = d->out.front();
        out[n].op = static_cast<int32_t>(c.op);
        out[n].voice = c.voice;
        out[n].cue = c.cue;
        out[n].gain = c.gain;
        out[n].loop = c.loop;
        d->out.pop_front();
        ++n;
    }
    return n;
}

// ── Music per screen, stings, SOUND settings ──────────────────────────────────────────────────────────────────────

namespace {
static_assert(static_cast<int>(Screen::Menu) == RRSFX_SCREEN_MENU && static_cast<int>(Screen::Raid) == RRSFX_SCREEN_RAID &&
                  static_cast<int>(Screen::Arena) == RRSFX_SCREEN_ARENA && static_cast<int>(Screen::Tournament) == RRSFX_SCREEN_TOURNAMENT,
    "RRSFX_SCREEN_* must match rrsfx::Screen");
static_assert(static_cast<int>(Booth::Lobby) == RRSFX_BOOTH_LOBBY && static_cast<int>(Booth::Match) == RRSFX_BOOTH_MATCH &&
                  static_cast<int>(Booth::Champion) == RRSFX_BOOTH_CHAMPION,
    "RRSFX_BOOTH_* must match rrsfx::Booth");
static_assert(static_cast<int>(ArenaOutcome::Win) == RRSFX_ARENA_WIN && static_cast<int>(ArenaOutcome::Lose) == RRSFX_ARENA_LOSE &&
                  static_cast<int>(ArenaOutcome::Draw) == RRSFX_ARENA_DRAW,
    "RRSFX_ARENA_* must match rrsfx::ArenaOutcome");
static_assert(static_cast<int>(Word::Section) == RRSFX_WORD_SECTION && static_cast<int>(Word::On) == RRSFX_WORD_ON &&
                  static_cast<int>(Word::Off) == RRSFX_WORD_OFF && static_cast<int>(Word::Master) == RRSFX_WORD_MASTER &&
                  static_cast<int>(Word::Music) == RRSFX_WORD_MUSIC && static_cast<int>(Word::Effects) == RRSFX_WORD_EFFECTS &&
                  static_cast<int>(Word::Footer) == RRSFX_WORD_FOOTER,
    "RRSFX_WORD_* must match rrsfx::Word");
static_assert(kDefaultMaster == RRSFX_DEFAULT_MASTER && kDefaultMusic == RRSFX_DEFAULT_MUSIC &&
                  kDefaultEffects == RRSFX_DEFAULT_EFFECTS && kSliderStep == RRSFX_SLIDER_STEP,
    "RRSFX_DEFAULT_* must match rrsfx::kDefault*");
} // namespace

int32_t rrsfx_music_player(int32_t screen, bool raid_fighting, bool tourney_match) {
    const Screen s = screen >= RRSFX_SCREEN_MENU && screen <= RRSFX_SCREEN_TOURNAMENT ? static_cast<Screen>(screen) : Screen::Menu;
    return static_cast<int32_t>(musicForPlayer(s, raid_fighting, tourney_match));
}

int32_t rrsfx_music_host(bool tournament_mode, int32_t booth, bool raid_running) {
    if (booth < RRSFX_BOOTH_LOBBY || booth > RRSFX_BOOTH_CHAMPION) {
        return static_cast<int32_t>(tournament_mode ? MusicContext::Menu : musicForHost(false, Booth::Lobby, raid_running));
    }
    return static_cast<int32_t>(musicForHost(tournament_mode, static_cast<Booth>(booth), raid_running));
}

int32_t rrsfx_arena_sting(int32_t outcome) {
    if (outcome < RRSFX_ARENA_WIN || outcome > RRSFX_ARENA_DRAW) return -1;
    return arenaSting(static_cast<ArenaOutcome>(outcome));
}

rrsfx_stings* rrsfx_stings_new(void) { return new (std::nothrow) rrsfx_stings(); }

void rrsfx_stings_free(rrsfx_stings* s) { delete s; }

int32_t rrsfx_stings_next(rrsfx_stings* s, const char* tournament, const char* match, bool won) {
    if (s == nullptr) return -1;
    return s->stings.next(std::string_view(tournament != nullptr ? tournament : ""), std::string_view(match != nullptr ? match : ""), won);
}

int32_t rrsfx_slider_step(int32_t value, int32_t delta) { return sliderStep(value, delta); }

bool rrsfx_pct_valid(int32_t value) { return pctValid(value); }

int32_t rrsfx_parse_on(const char* raw) { return raw == nullptr ? -1 : parseOn(raw); }

int32_t rrsfx_parse_pct(const char* raw) { return raw == nullptr ? -1 : parsePct(raw); }

bool rrsfx_sting_audible(bool on, int32_t master, int32_t music) { return stingAudible(on, master, music); }

const char* rrsfx_word(int32_t which) {
    if (which < RRSFX_WORD_SECTION || which > RRSFX_WORD_FOOTER) return "";
    return word(static_cast<Word>(which));
}

int32_t rrsfx_row(const char* name, int32_t pct, char* out, int32_t cap) {
    const std::string text = row(std::string_view(name != nullptr ? name : ""), pct);
    if (out != nullptr && cap > 0) {
        const size_t n = std::min(text.size(), static_cast<size_t>(cap) - 1);
        std::copy_n(text.data(), n, out);
        out[n] = '\0';
    }
    return static_cast<int32_t>(text.size());
}

} // extern "C"
