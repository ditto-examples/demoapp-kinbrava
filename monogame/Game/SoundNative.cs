using System.Runtime.InteropServices;

namespace RuneRaid;

// The sound rules' C API (cpp/sfx/include/rrsfx.h), every function of the header. Native C bool is one byte: bool
// fields, parameters and results are byte here, as in DuelEffects. No rule lives in C#; callers ask these.
//
// Struct layouts, field by field against the header (the header has no size function; SoundCheck pins the sizes):
//   rrsfx_cue         { const char* id; int32 category; float gain_db; bool loop; int32 duration_ms; }  → Cue, 24 bytes on 64-bit
//   rrsfx_play        { int32 cue; float gain_db; }                                                    → Play, 8 bytes
//   rrsfx_command     { int32 op, voice, cue; float gain; bool loop; }                                 → Command, 20 bytes
//   rrsfx_raid_cue    { int32 kind, element; bool weakness; }                                          → RaidCue, 12 bytes
//   rrsfx_host_event  { int32 type, element, kills, damage; bool weakness, attack, heal, run_start, boss,
//                       protected_hit, caught, cause_cast; int32 hits; }                               → HostEvent, 28 bytes
internal static unsafe partial class SoundNative
{
    const string Lib = "rrsfx";

    [StructLayout(LayoutKind.Sequential)]
    internal struct Cue { public nint Id; public int Category; public float GainDb; public byte Loop; public int DurationMs; }
    [StructLayout(LayoutKind.Sequential)]
    internal struct Play { public int Cue; public float GainDb; }
    [StructLayout(LayoutKind.Sequential)]
    internal struct Command { public int Op, Voice, Cue; public float Gain; public byte Loop; }
    [StructLayout(LayoutKind.Sequential)]
    internal struct RaidCue { public int Kind, Element; public byte Weakness; }
    [StructLayout(LayoutKind.Sequential)]
    internal struct HostEvent
    {
        public int Type, Element, Kills, Damage;
        public byte Weakness, Attack, Heal, RunStart, Boss, ProtectedHit, Caught, CauseCast;
        public int Hits;
    }

    // Cue categories (RRSFX_CATEGORY_*).
    internal const int CategoryMusic = 0, CategorySting = 1, CategoryEffect = 2, CategoryUi = 3;
    // Music contexts (RRSFX_MUSIC_*).
    internal const int MusicMenu = 0, MusicRaidWing = 1, MusicArena = 2, MusicTourneyLobby = 3, MusicTourneyMatch = 4, MusicChampion = 5;
    // Raid moments (RRSFX_RAID_*).
    internal const int RaidOwnCast = 0, RaidCastHit = 1, RaidCastHeal = 2, RaidCastBlocked = 3, RaidCastNoPower = 4,
        RaidCastKill = 5, RaidTargeted = 6, RaidHitOnMe = 7, RaidMonsterAbility = 8, RaidMonsterDeath = 9,
        RaidBossEnter = 10, RaidRoomCleared = 11, RaidEnrage = 12, RaidLootPickup = 13, RaidKnockedOut = 14,
        RaidRunStart = 15, RaidRunWon = 16, RaidRunLost = 17, RaidDoorChosen = 18;
    // Host event types (RRSFX_HOST_*).
    internal const int HostRoomStarted = 0, HostCastLanded = 1, HostMonsterDied = 2, HostMonsterAttack = 3,
        HostAbilityTelegraph = 4, HostAbilityLanded = 5, HostAbilityInterrupted = 6, HostHealed = 7, HostHeroDown = 8,
        HostItemUsed = 9, HostLootClaimed = 10, HostRoomCleared = 11, HostEnraged = 12, HostPhaseTwo = 13,
        HostMonsterRecovered = 14, HostRaidWon = 15, HostRaidLost = 16;
    internal const int RaidMaxCues = 8;
    // The proto enum numbers the phone detector takes (RRSFX_PROTO_*). SoundCheck pins them to Runeraid.V1's enums and to
    // the detector's behaviour, so neither side can drift alone.
    internal const int ProtoCastOk = 1, ProtoCastNoPower = 2;
    internal const int ProtoPhaseLobby = 1, ProtoPhaseRoom = 2, ProtoPhaseDoors = 3, ProtoPhaseBoss = 4, ProtoPhaseResults = 5;
    internal const int ProtoRoomKindBoss = 4;
    internal const int ProtoOutcomeDefeat = 1, ProtoOutcomeEnded = 2, ProtoOutcomeVictory = 3;
    internal const int ProtoLifeUp = 1, ProtoLifeUnconscious = 2, ProtoLifeDead = 3;
    // Elements (RRFX_ELEMENT_*, cpp/fx/include/rrfx.h).
    internal const int ElementNone = 0, ElementPhysical = 1, ElementFire = 2, ElementIce = 3, ElementHoly = 4, ElementPoison = 5;
    internal const int KillMatchMs = 500, MaxMonsters = 16;
    internal const int CrossfadeMs = 1500;
    internal const float StingDuckDb = -12.0f;
    internal const int MaxVoices = 6, MaxPerCue = 3, MinGapMs = 40;
    // Director commands (RRSFX_OP_*).
    internal const int OpStart = 0, OpGain = 1, OpStop = 2, OpStopAll = 3;
    internal const int DuckRampMs = 200;
    // Screens, booth, Arena outcomes, SOUND defaults and words (rrsfx/Rules.h).
    internal const int ScreenMenu = 0, ScreenRaid = 1, ScreenArena = 2, ScreenTournament = 3;
    internal const int BoothLobby = 0, BoothMatch = 1, BoothChampion = 2;
    internal const int ArenaWin = 0, ArenaLose = 1, ArenaDraw = 2;
    internal const int DefaultMaster = 80, DefaultMusic = 60, DefaultEffects = 80, SliderStep = 10;
    internal const int WordSection = 0, WordOn = 1, WordOff = 2, WordMaster = 3, WordMusic = 4, WordEffects = 5, WordFooter = 6;

    // Catalog, mapping and gain.
    [LibraryImport(Lib)] internal static partial int rrsfx_cue_count();
    [LibraryImport(Lib)] internal static partial byte rrsfx_cue_at(int index, out Cue cue);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial int rrsfx_cue_index(string? id);
    [LibraryImport(Lib)] internal static partial int rrsfx_map_fx(int kind, int element, byte weakness, byte popOnly, Play* output, int cap);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial int rrsfx_element_from(string? name);
    [LibraryImport(Lib)] internal static partial int rrsfx_map_raid(int kind, int element, byte weakness, Play* output, int cap);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial int rrsfx_host_type(string? name);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_host(in HostEvent e, RaidCue* output, int cap);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial int rrsfx_music_for(int context, string? wing);
    [LibraryImport(Lib)] internal static partial nint rrsfx_limiter_new();
    [LibraryImport(Lib)] internal static partial void rrsfx_limiter_free(nint limiter);
    [LibraryImport(Lib)] internal static partial byte rrsfx_limiter_admit(nint limiter, int cue, long nowMs);
    [LibraryImport(Lib)] internal static partial void rrsfx_limiter_reset(nint limiter);
    [LibraryImport(Lib)] internal static partial float rrsfx_gain(int masterPct, int categoryPct, float cueDb, byte muted);
    [LibraryImport(Lib)] internal static partial int rrsfx_category_pct(int category, int musicPct, int effectsPct);

    // The phone's Raid moments.
    [LibraryImport(Lib)] internal static partial nint rrsfx_raid_phone_new();
    [LibraryImport(Lib)] internal static partial void rrsfx_raid_phone_free(nint phone);
    [LibraryImport(Lib)] internal static partial void rrsfx_raid_phone_reset(nint phone);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_phone_cast(nint phone, int outcome, int element, byte weakness, int damage, int kills, long nowMs, RaidCue* output, int cap);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_phone_hurt(nint phone, int damage, byte protectedHit, RaidCue* output, int cap);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_phone_targeted(nint phone, RaidCue* output, int cap);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_phone_healed(nint phone, byte mine, int amount, RaidCue* output, int cap);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_phone_item(nint phone, byte mine, RaidCue* output, int cap);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_phone_phase(nint phone, int phase, int roomIndex, int roomKind, int outcome, RaidCue* output, int cap);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_phone_results(nint phone, int roomIndex, RaidCue* output, int cap);
    [LibraryImport(Lib)] internal static partial int rrsfx_raid_phone_state(nint phone, byte enraged, int myLife, int* monsterHpPct, int monsters, long nowMs, RaidCue* output, int cap);

    // The Director.
    [LibraryImport(Lib)] internal static partial nint rrsfx_director_new();
    [LibraryImport(Lib)] internal static partial void rrsfx_director_free(nint director);
    [LibraryImport(Lib)] internal static partial void rrsfx_director_settings(nint director, int master, int music, int effects, byte on, long nowMs);
    [LibraryImport(Lib)] internal static partial void rrsfx_director_other_audio(nint director, byte playing, long nowMs);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial void rrsfx_director_music(nint director, int context, string? wing, long nowMs);
    [LibraryImport(Lib)] internal static partial void rrsfx_director_fx(nint director, int kind, int element, byte weakness, byte popOnly, long nowMs);
    [LibraryImport(Lib)] internal static partial void rrsfx_director_raid(nint director, int kind, int element, byte weakness, long nowMs);
    [LibraryImport(Lib)] internal static partial void rrsfx_director_cue(nint director, int cue, long nowMs);
    [LibraryImport(Lib)] internal static partial void rrsfx_director_tick(nint director, long nowMs);
    [LibraryImport(Lib)] internal static partial void rrsfx_director_resume(nint director, long nowMs);
    [LibraryImport(Lib)] internal static partial byte rrsfx_director_busy(nint director);
    [LibraryImport(Lib)] internal static partial int rrsfx_director_drain(nint director, Command* output, int cap);

    // Music per screen, stings and SOUND settings.
    [LibraryImport(Lib)] internal static partial int rrsfx_music_player(int screen, byte raidFighting, byte tourneyMatch);
    [LibraryImport(Lib)] internal static partial int rrsfx_music_host(byte tournamentMode, int booth, byte raidRunning);
    [LibraryImport(Lib)] internal static partial int rrsfx_arena_sting(int outcome);
    [LibraryImport(Lib)] internal static partial nint rrsfx_stings_new();
    [LibraryImport(Lib)] internal static partial void rrsfx_stings_free(nint stings);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial int rrsfx_stings_next(nint stings, string? tournament, string? match, byte won);
    [LibraryImport(Lib)] internal static partial int rrsfx_slider_step(int value, int delta);
    [LibraryImport(Lib)] internal static partial byte rrsfx_pct_valid(int value);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial int rrsfx_parse_on(string? raw);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial int rrsfx_parse_pct(string? raw);
    [LibraryImport(Lib)] internal static partial byte rrsfx_sting_audible(byte on, int master, int music);
    [LibraryImport(Lib)] internal static partial nint rrsfx_word(int which);
    [LibraryImport(Lib, StringMarshalling = StringMarshalling.Utf8)] internal static partial int rrsfx_row(string? name, int pct, byte* output, int cap);

    static string[]? cueIds;

    /// The catalog's cue ids, in catalog order (index = the cue number every rrsfx function takes).
    internal static IReadOnlyList<string> CueIds => cueIds ??= LoadCueIds();

    static string[] LoadCueIds()
    {
        var ids = new string[rrsfx_cue_count()];
        for (int i = 0; i < ids.Length; i++)
        {
            if (rrsfx_cue_at(i, out var cue) == 0) throw new InvalidDataException($"rrsfx_cue_at({i}) failed");
            ids[i] = Marshal.PtrToStringUTF8(cue.Id) ?? throw new InvalidDataException($"cue {i} has no id");
        }
        return ids;
    }

    internal static Cue CueAt(int index) =>
        rrsfx_cue_at(index, out var cue) != 0 ? cue : throw new ArgumentOutOfRangeException(nameof(index));

    /// A SOUND word (RRSFX_WORD_*).
    internal static string Word(int which) => Marshal.PtrToStringUTF8(rrsfx_word(which)) ?? "";

    /// "MASTER · 80%".
    internal static string Row(string name, int pct)
    {
        int length = rrsfx_row(name, pct, null, 0);
        var buffer = stackalloc byte[length + 1];
        rrsfx_row(name, pct, buffer, length + 1);
        return Marshal.PtrToStringUTF8((nint)buffer, length);
    }

    internal static byte B(bool value) => value ? (byte)1 : (byte)0;
}
