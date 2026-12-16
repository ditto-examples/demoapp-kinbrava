using System.Runtime.InteropServices;
using NVorbis;
using Runeraid.V1;
using static RuneRaid.SoundNative;

namespace RuneRaid;

/// `--check-sound` (headless, no window, no audio device): the shared sound rules load from rrsfx beside the binary, the
/// C# structs match rrsfx.h, every catalog cue ships as a decodable Ogg, and the proto numbers the phone detector takes
/// are the ones the .NET protobuf tooling generates.
internal static unsafe class SoundCheck
{
    public static void Run()
    {
        StructsMatchTheCHeader();
        CatalogHas51Cues();
        EveryCueHasAnOgg();
        MusicFilesShareOneFormatAndLength();
        ProtoNumbersMatchTheCHeader();
    }

    static void StructsMatchTheCHeader()
    {
        // The header has no size function: the sizes C gives these layouts on a 64-bit desktop (pointer 8, int32 4,
        // float 4, bool 1, padded to the largest member), then a round trip through the library itself.
        Size<Cue>(24);
        Size<Play>(8);
        Size<Command>(20);
        Size<RaidCue>(12);
        Size<HostEvent>(24);
        var menu = rrsfx_cue_index("music.menu");
        var cue = CueAt(menu);
        if (Marshal.PtrToStringUTF8(cue.Id) != "music.menu" || cue.Category != CategoryMusic || cue.Loop != 1 || cue.DurationMs <= 0)
            throw new InvalidDataException("rrsfx_cue does not read back as the header lays it out");
        var director = rrsfx_director_new();
        try
        {
            rrsfx_director_music(director, MusicMenu, null, 0);
            var commands = stackalloc Command[8];
            int count = rrsfx_director_drain(director, commands, 8);
            if (count < 1 || commands[0].Op != OpStart || commands[0].Cue != menu || commands[0].Loop != 1 || commands[0].Voice < 1)
                throw new InvalidDataException("rrsfx_command does not read back as the header lays it out");
        }
        finally { rrsfx_director_free(director); }
        var landed = new HostEvent { Type = rrsfx_host_type("CastLanded"), Element = ElementIce, Kills = 0, Attack = 1, Weakness = 1 };
        var moments = stackalloc RaidCue[RaidMaxCues];
        if (rrsfx_raid_host(landed, moments, RaidMaxCues) != 1 ||
            moments[0] is not { Kind: RaidCastHit, Element: ElementIce, Weakness: 1 })
            throw new InvalidDataException("rrsfx_host_event / rrsfx_raid_cue do not read back as the header lays them out");
        var started = new HostEvent { Type = rrsfx_host_type("RoomStarted"), RunStart = 1, Boss = 1 };
        if (rrsfx_raid_host(started, moments, RaidMaxCues) != 2 || moments[0].Kind != RaidRunStart || moments[1].Kind != RaidBossEnter)
            throw new InvalidDataException("rrsfx_host_event's flags are out of place");
        // Every other host field in its place: each one alone flips the moment.
        Host("MonsterAttack damage", new HostEvent { Type = HostMonsterAttack, Damage = 5 }, RaidHitOnMe);
        Host("MonsterAttack protected_hit", new HostEvent { Type = HostMonsterAttack, Damage = 5, ProtectedHit = 1 }, RaidCastBlocked);
        Host("MonsterDied cause_card", new HostEvent { Type = HostMonsterDied, CauseCard = 1 });
        Host("MonsterDied splash", new HostEvent { Type = HostMonsterDied }, RaidMonsterDeath);
        Host("Healed caught", new HostEvent { Type = HostHealed, Caught = 1 }, RaidCastHeal);
        Host("Healed missed", new HostEvent { Type = HostHealed });
        Host("CastLanded kills", new HostEvent { Type = HostCastLanded, Attack = 1, Kills = 2, Element = ElementPoison }, RaidCastKill);
        Host("CastLanded heal", new HostEvent { Type = HostCastLanded, Heal = 1 }, RaidCastHeal);
        Host("CastLanded support", new HostEvent { Type = HostCastLanded }, RaidOwnCast);
        var plays = stackalloc Play[2];
        if (rrsfx_map_raid(RaidLootPickup, ElementNone, 0, plays, 2) < 1 || plays[0].Cue < 0 || plays[0].Cue >= rrsfx_cue_count())
            throw new InvalidDataException("rrsfx_play does not read back as the header lays it out");
        if (Row(Word(WordMaster), 80) != "MASTER · 80%")
            throw new InvalidDataException($"rrsfx_row: \"{Row(Word(WordMaster), 80)}\"");
        Console.WriteLine("structsMatchTheCHeader: Cue 24, Play 8, Command 20, RaidCue 12, HostEvent 24 bytes; each reads back from rrsfx");
    }

    static void Host(string what, HostEvent e, params int[] kinds)
    {
        var moments = stackalloc RaidCue[RaidMaxCues];
        int count = rrsfx_raid_host(e, moments, RaidMaxCues);
        if (count != kinds.Length) throw new InvalidDataException($"rrsfx_raid_host {what}: {count} moments, expected {kinds.Length}");
        for (int i = 0; i < count; i++)
            if (moments[i].Kind != kinds[i] || (kinds[i] == RaidCastKill && moments[i].Element != e.Element))
                throw new InvalidDataException($"rrsfx_raid_host {what}: moment {i} is kind {moments[i].Kind}, expected {kinds[i]}");
    }

    static void Size<T>(int expected) where T : unmanaged
    {
        if (sizeof(T) != expected || Marshal.SizeOf<T>() != expected)
            throw new InvalidDataException($"{typeof(T).Name}: {sizeof(T)} bytes, rrsfx.h lays out {expected}");
    }

    static void CatalogHas51Cues()
    {
        if (rrsfx_cue_count() != 51 || CueIds.Count != 51) throw new InvalidDataException($"catalog has {rrsfx_cue_count()} cues, expected 51");
        if (CueIds.Distinct().Count() != 51) throw new InvalidDataException("catalog has a repeated cue id");
        for (int i = 0; i < CueIds.Count; i++)
            if (rrsfx_cue_index(CueIds[i]) != i) throw new InvalidDataException($"rrsfx_cue_index(\"{CueIds[i]}\") != {i}");
        Console.WriteLine("catalogHas51Cues: 51 cues, ids unique, rrsfx_cue_index round-trips");
    }

    static string OggPath(string id) => Path.Combine(AppContext.BaseDirectory, "Assets", "Sound", id + ".ogg");

    static void EveryCueHasAnOgg()
    {
        var buffer = new float[4096];
        foreach (var id in CueIds)
        {
            var path = OggPath(id);
            if (!File.Exists(path)) throw new InvalidDataException($"missing {path}");
            try
            {
                using var reader = new VorbisReader(path);
                if (reader.Channels < 1 || reader.SampleRate <= 0 || reader.ReadSamples(buffer, 0, buffer.Length) <= 0)
                    throw new InvalidDataException($"{id}.ogg decodes no samples");
            }
            catch (Exception e) when (e is not InvalidDataException)
            {
                throw new InvalidDataException($"{id}.ogg does not open with NVorbis: {e.Message}", e);
            }
        }
        Console.WriteLine($"everyCueHasAnOgg: {CueIds.Count} Assets/Sound/<id>.ogg files open and decode with NVorbis");
    }

    static void MusicFilesShareOneFormatAndLength()
    {
        int music = 0, rate = 0, channels = 0;
        for (int i = 0; i < CueIds.Count; i++)
        {
            var cue = CueAt(i);
            if (cue.Category != CategoryMusic) continue;
            using var reader = new VorbisReader(OggPath(CueIds[i]));
            if (music++ == 0) (rate, channels) = (reader.SampleRate, reader.Channels);
            else if (reader.SampleRate != rate || reader.Channels != channels)
                throw new InvalidDataException($"{CueIds[i]}.ogg is {reader.SampleRate} Hz × {reader.Channels}, the first track {rate} Hz × {channels}");
            var drift = Math.Abs(reader.TotalTime.TotalMilliseconds - cue.DurationMs);
            if (drift > 50)
                throw new InvalidDataException($"{CueIds[i]}.ogg lasts {reader.TotalTime.TotalMilliseconds:0} ms, the catalog {cue.DurationMs} ms");
        }
        if (music == 0) throw new InvalidDataException("catalog has no music");
        Console.WriteLine($"musicFilesShareOneFormatAndLength: {music} tracks, {rate} Hz × {channels}, each within 50 ms of the catalog");
    }

    static void ProtoNumbersMatchTheCHeader()
    {
        // The re-declared constants against the generated enums.
        Same("CastOutcome.Ok", (int)CastOutcome.Ok, ProtoCastOk);
        Same("CastOutcome.NoPower", (int)CastOutcome.NoPower, ProtoCastNoPower);
        Same("Phase.Lobby", (int)Phase.Lobby, ProtoPhaseLobby);
        Same("Phase.Room", (int)Phase.Room, ProtoPhaseRoom);
        Same("Phase.Doors", (int)Phase.Doors, ProtoPhaseDoors);
        Same("Phase.Boss", (int)Phase.Boss, ProtoPhaseBoss);
        Same("Phase.Results", (int)Phase.Results, ProtoPhaseResults);
        Same("RoomKind.Boss", (int)RoomKind.Boss, ProtoRoomKindBoss);
        Same("RaidOutcome.Defeat", (int)RaidOutcome.Defeat, ProtoOutcomeDefeat);
        Same("RaidOutcome.Ended", (int)RaidOutcome.Ended, ProtoOutcomeEnded);
        Same("RaidOutcome.Victory", (int)RaidOutcome.Victory, ProtoOutcomeVictory);
        Same("HeroLife.Up", (int)HeroLife.Up, ProtoLifeUp);
        Same("HeroLife.Unconscious", (int)HeroLife.Unconscious, ProtoLifeUnconscious);
        Same("HeroLife.Dead", (int)HeroLife.Dead, ProtoLifeDead);

        // The generated enums against the library's behaviour, not the re-declaration.
        Same("Element.Unspecified", (int)Element.Unspecified, rrsfx_element_from("none"));
        Same("Element.Physical", (int)Element.Physical, rrsfx_element_from("physical"));
        Same("Element.Fire", (int)Element.Fire, rrsfx_element_from("fire"));
        Same("Element.Ice", (int)Element.Ice, rrsfx_element_from("ice"));
        Same("Element.Holy", (int)Element.Holy, rrsfx_element_from("holy"));
        Same("Element.Poison", (int)Element.Poison, rrsfx_element_from("poison"));

        var phone = rrsfx_raid_phone_new();
        try
        {
            Moments("CastOutcome.Ok", rrsfx_raid_phone_cast(phone, (int)CastOutcome.Ok, (int)Element.Fire, 0, 10, 0, 0, M, 8), (RaidCastHit, (int)Element.Fire));
            Moments("CastOutcome.NoPower", rrsfx_raid_phone_cast(phone, (int)CastOutcome.NoPower, (int)Element.Fire, 0, 0, 0, 0, M, 8), (RaidCastNoPower, -1));
            Moments("Phase.Room index 0", PhaseEdge(phone, Phase.Room, 0, RoomKind.Normal, RaidOutcome.Unspecified), (RaidRunStart, -1));
            Moments("Phase.Doors", PhaseEdge(phone, Phase.Doors, 1, RoomKind.Normal, RaidOutcome.Unspecified));
            Moments("Phase.Boss", PhaseEdge(phone, Phase.Boss, 1, RoomKind.Normal, RaidOutcome.Unspecified), (RaidBossEnter, -1));
            Moments("RoomKind.Boss", PhaseEdge(phone, Phase.Room, 2, RoomKind.Boss, RaidOutcome.Unspecified), (RaidBossEnter, -1));
            Moments("first State primes", StateEdge(phone, HeroLife.Up));
            Moments("HeroLife.Up → Unconscious", StateEdge(phone, HeroLife.Unconscious), (RaidKnockedOut, -1));
            Moments("HeroLife.Unconscious → Dead", StateEdge(phone, HeroLife.Dead));
            Moments("RaidOutcome.Victory", PhaseEdge(phone, Phase.Results, 2, RoomKind.Boss, RaidOutcome.Victory), (RaidRunWon, -1));

            // Phase.Lobby resets: room 0 starts a run again (without the reset it would be an older room).
            Moments("Phase.Lobby", PhaseEdge(phone, Phase.Lobby, 0, RoomKind.Unspecified, RaidOutcome.Unspecified));
            Moments("Phase.Room after Lobby", PhaseEdge(phone, Phase.Room, 0, RoomKind.Normal, RaidOutcome.Unspecified), (RaidRunStart, -1));
            Moments("primed again", StateEdge(phone, HeroLife.Up));
            Moments("HeroLife.Up → Dead", StateEdge(phone, HeroLife.Dead));
            Moments("RaidOutcome.Defeat", PhaseEdge(phone, Phase.Results, 0, RoomKind.Normal, RaidOutcome.Defeat), (RaidRunLost, -1));

            rrsfx_raid_phone_reset(phone);
            PhaseEdge(phone, Phase.Room, 0, RoomKind.Normal, RaidOutcome.Unspecified);
            StateEdge(phone, HeroLife.Up);
            Moments("RaidOutcome.Ended", PhaseEdge(phone, Phase.Results, 0, RoomKind.Normal, RaidOutcome.Ended));
        }
        finally { rrsfx_raid_phone_free(phone); }
        Console.WriteLine("protoNumbersMatchTheCHeader: CastOutcome, Phase, RoomKind.Boss, RaidOutcome, HeroLife and Element match rrsfx.h and drive rrsfx_raid_phone_* as the proto means them");
    }

    static readonly RaidCue* M = (RaidCue*)NativeMemory.AllocZeroed((nuint)(sizeof(RaidCue) * 8));

    static int PhaseEdge(nint phone, Phase phase, int roomIndex, RoomKind kind, RaidOutcome outcome) =>
        rrsfx_raid_phone_phase(phone, (int)phase, roomIndex, (int)kind, (int)outcome, M, 8);

    static int StateEdge(nint phone, HeroLife life) => rrsfx_raid_phone_state(phone, 0, (int)life, null, 0, 0, M, 8);

    static void Same(string what, int generated, int expected)
    {
        if (generated != expected) throw new InvalidDataException($"{what} is {generated}, rrsfx expects {expected}");
    }

    /// The moments a call returned (count, then M) are exactly these kinds; element -1 = not checked.
    static void Moments(string what, int count, params (int Kind, int Element)[] expected)
    {
        if (count != expected.Length) throw new InvalidDataException($"{what}: {count} moments, expected {expected.Length}");
        for (int i = 0; i < count; i++)
            if (M[i].Kind != expected[i].Kind || (expected[i].Element >= 0 && M[i].Element != expected[i].Element))
                throw new InvalidDataException($"{what}: moment {i} is kind {M[i].Kind} element {M[i].Element}, expected {expected[i].Kind}");
    }
}
