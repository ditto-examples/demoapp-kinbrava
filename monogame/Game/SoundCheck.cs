using System.Globalization;
using System.Runtime.InteropServices;
using Google.Protobuf;
using Microsoft.Xna.Framework;
using NVorbis;
using Runeraid.V1;
using static RuneRaid.SoundNative;

namespace RuneRaid;

/// `--check-sound` (headless, no window, no audio device): the shared sound rules load from rrsfx beside the binary, the
/// C# structs match rrsfx.h, every catalog cue ships as a decodable Ogg, and the proto numbers the phone detector takes
/// are the ones the .NET protobuf tooling generates. Then the player: a headless `SoundPlayer` carries the Director's commands
/// into its log, and, where this machine has an audio device, a short silent pass through MonoGame audio.
internal static unsafe class SoundCheck
{
    public static void Run()
    {
        StructsMatchTheCHeader();
        CatalogHas51Cues();
        EveryCueHasAnOgg();
        MusicFilesShareOneFormatAndLength();
        ProtoNumbersMatchTheCHeader();
        MusicStartsLoopedAndFades();
        SoundOffStopsAll();
        CueStarts();
        RaidMomentStarts();
        HostEventsFromRulesJson();
        PhoneFeedVectors();
        RoomSoundsOnlyAtATable();
        SwitchesParse();
        MissingCueIsSkipped();
        DeviceWhenPresent();
        CorruptMusicIsDropped();
        DesktopGame.CheckSoundRules();
    }

    internal static string Assets => Path.Combine(AppContext.BaseDirectory, "Assets");

    static string G(float gain) => gain.ToString("0.00", CultureInfo.InvariantCulture);

    internal static void Has(SoundPlayer player, string what, string line)
    {
        if (!player.Log.Contains(line))
            throw new InvalidDataException($"{what}: no \"{line}\" in the log:\n  {string.Join("\n  ", player.Log)}");
    }

    static void MusicStartsLoopedAndFades()
    {
        long now = 1000;
        using var player = new SoundPlayer(Assets, device: false, log: true, clock: () => now, echo: false);
        player.Apply(SoundSettings.Default);
        player.Music(MusicMenu, null);
        Has(player, "musicStartsLoopedAndFades", "SOUND start v1 music.menu g=0.00");
        now += CrossfadeMs;
        player.Update();
        var target = rrsfx_gain(DefaultMaster, DefaultMusic, CueAt(rrsfx_cue_index("music.menu")).GainDb, 0);
        Has(player, "musicStartsLoopedAndFades", $"SOUND gain v1 g={G(target)}");
        Console.WriteLine($"musicStartsLoopedAndFades: music.menu starts on v1 at 0.00 and reaches {G(target)} after {CrossfadeMs} ms of Update");
    }

    static void SoundOffStopsAll()
    {
        long now = 1000;
        using var player = new SoundPlayer(Assets, device: false, log: true, clock: () => now, echo: false);
        player.Apply(SoundSettings.Default);
        player.Music(MusicMenu, null);
        player.Apply(SoundSettings.Default with { On = false });
        Has(player, "soundOffStopsAll", "SOUND stopAll v-1 g=0.00");
        int lines = player.Log.Count;
        now += 100;
        player.Cue("ui.tap");
        player.Update();
        if (player.Log.Count != lines) throw new InvalidDataException($"soundOffStopsAll: SOUND OFF still logged \"{player.Log[^1]}\"");
        Console.WriteLine("soundOffStopsAll: SOUND OFF logs one stopAll, then ui.tap starts nothing");
    }

    static void CueStarts()
    {
        long now = 1000;
        using var player = new SoundPlayer(Assets, device: false, log: true, clock: () => now, echo: false);
        player.Apply(SoundSettings.Default);
        player.Cue("ui.tap");
        if (!player.Log.Any(l => l.StartsWith("SOUND start v", StringComparison.Ordinal) && l.Contains(" ui.tap g=", StringComparison.Ordinal)))
            throw new InvalidDataException($"cueStarts: no ui.tap start in {string.Join(" | ", player.Log)}");
        Console.WriteLine($"cueStarts: {player.Log.First(l => l.Contains(" ui.tap "))}");
    }

    static void RaidMomentStarts()
    {
        long now = 1000;
        using var player = new SoundPlayer(Assets, device: false, log: true, clock: () => now, echo: false);
        player.Apply(SoundSettings.Default);
        player.Raid([new RaidCue { Kind = RaidCastHit, Element = ElementFire, Weakness = 1 }]);
        foreach (var id in new[] { "sfx.hit.fire", "sfx.hit.weakness" })
            if (!player.Log.Any(l => l.StartsWith("SOUND start v", StringComparison.Ordinal) && l.Contains($" {id} g=", StringComparison.Ordinal)))
                throw new InvalidDataException($"raidMomentStarts: no {id} start in {string.Join(" | ", player.Log)}");
        Console.WriteLine("raidMomentStarts: CAST_HIT fire with weakness starts sfx.hit.fire and sfx.hit.weakness");
    }

    /// These moments, in order: (kind, element, weakness).
    static void Want(string what, RaidCue[] got, params (int Kind, int Element, bool Weakness)[] expected)
    {
        string Show(IEnumerable<(int, int, bool)> m) => "[" + string.Join(", ", m) + "]";
        var actual = got.Select(c => (c.Kind, c.Element, c.Weakness != 0)).ToArray();
        if (!actual.SequenceEqual(expected))
            throw new InvalidDataException($"{what}: moments {Show(actual)}, expected {Show(expected)}");
    }

    static void HostEventsFromRulesJson()
    {
        static RaidCue[] Rules(string json) => RaidHostSounds.Moments(RaidHostSounds.From(System.Text.Json.Nodes.JsonNode.Parse(json)!.AsObject()));
        Want("RoomStarted run start, boss", Rules("""{"type":"RoomStarted","roomIndex":0,"kind":"boss","wing":"crypt","runStart":true}"""),
            (RaidRunStart, ElementNone, false), (RaidBossEnter, ElementNone, false));
        Want("RoomStarted normal", Rules("""{"type":"RoomStarted","roomIndex":1,"kind":"normal","wing":"crypt","runStart":false}"""));
        Want("CastLanded fire weakness", Rules("""{"type":"CastLanded","byId":"a","cardWireId":201,"element":"fire","attack":true,"weaknessHit":true,"kills":0,"heal":false}"""),
            (RaidCastHit, ElementFire, true));
        Want("CastLanded ice kill", Rules("""{"type":"CastLanded","byId":"a","cardWireId":202,"element":"ice","attack":true,"weaknessHit":false,"kills":1,"heal":false}"""),
            (RaidCastKill, ElementIce, false));
        Want("CastLanded heal", Rules("""{"type":"CastLanded","byId":"a","cardWireId":301,"element":"holy","attack":false,"weaknessHit":false,"kills":0,"heal":true}"""),
            (RaidCastHeal, ElementNone, false));
        Want("MonsterDied card", Rules("""{"type":"MonsterDied","monsterIndex":0,"byId":"a","cause":"card"}"""));
        // A Steam Burst splash kill is in the cast's CastLanded kills (its CAST_KILL): no second death. Poison is no cast's.
        Want("MonsterDied splash", Rules("""{"type":"MonsterDied","monsterIndex":0,"byId":"a","cause":"splash"}"""));
        Want("MonsterDied reflect", Rules("""{"type":"MonsterDied","monsterIndex":0,"byId":"a","cause":"reflect"}"""), (RaidMonsterDeath, ElementNone, false));
        Want("MonsterDied poison", Rules("""{"type":"MonsterDied","monsterIndex":0,"byId":"a","cause":"poison"}"""), (RaidMonsterDeath, ElementNone, false));
        Want("AbilityLanded slam", Rules("""{"type":"AbilityLanded","monsterIndex":0,"abilityWireId":3,"hits":[{"targetId":"a","damage":9}]}"""),
            (RaidMonsterAbility, ElementNone, false));
        Want("AbilityLanded heal", Rules("""{"type":"AbilityLanded","monsterIndex":0,"abilityWireId":4,"hits":[]}"""));
        Want("MonsterAttack blocked", Rules("""{"type":"MonsterAttack","monsterIndex":0,"targetId":"a","damage":0,"blocked":true,"dodged":false,"guardId":null,"knockedDown":false}"""),
            (RaidCastBlocked, ElementNone, false));
        Want("MonsterAttack guarded", Rules("""{"type":"MonsterAttack","monsterIndex":0,"targetId":"a","damage":9,"blocked":false,"dodged":false,"guardId":"b","knockedDown":false}"""),
            (RaidCastBlocked, ElementNone, false));
        Want("MonsterAttack hit", Rules("""{"type":"MonsterAttack","monsterIndex":0,"targetId":"a","damage":9,"blocked":false,"dodged":false,"guardId":null,"knockedDown":false}"""),
            (RaidHitOnMe, ElementNone, false));
        Want("Healed PERFECT", Rules("""{"type":"Healed","fromId":"a","toId":"b","amount":9,"quality":"PERFECT"}"""), (RaidCastHeal, ElementNone, false));
        Want("Healed no catch", Rules("""{"type":"Healed","fromId":"a","toId":"b","amount":9,"quality":null}"""));
        Want("RaidWon", Rules("""{"type":"RaidWon","score":10}"""), (RaidRunWon, ElementNone, false));
        Want("Splash", Rules("""{"type":"Splash","monsterIndex":0,"damage":3,"byId":"a"}"""));
        Console.WriteLine("hostEventsFromRulesJson: RoomStarted → RUN_START + BOSS_ENTER, CastLanded fire weakness → CAST_HIT, MonsterDied card or splash → none, poison → MONSTER_DEATH, AbilityLanded with no hits → none, MonsterAttack blocked or guarded → CAST_BLOCKED, Healed PERFECT → CAST_HEAL");
    }

    static void PhoneFeedVectors()
    {
        const int fire = ElementFire, ice = ElementIce;
        var me = ByteString.CopyFromUtf8("me");
        using var feed = new RaidPhoneSounds();
        long now = 0;
        Func<uint, int?> element = _ => fire;
        RaidCue[] F(Envelope e) => feed.Feed(e, 0, me, element, now);
        static Envelope S(bool enraged, HeroLife life, params uint[] hp)
        {
            var s = new State { Enraged = enraged };
            s.Heroes.Add(new HeroState { Slot = 0, Life = life });
            foreach (var h in hp) s.Monsters.Add(new MonsterState { HpPct = h });
            return new Envelope { State = s };
        }
        static Envelope P(Phase phase, uint index, RoomKind kind) => new() { Phase = new PhaseChange { Phase = phase, RoomIndex = index, RoomKind = kind } };
        static Envelope End(RaidOutcome outcome, uint index) => new() { Phase = new PhaseChange { Phase = Phase.Results, RoomIndex = index, Outcome = outcome } };
        static Envelope Res(uint index) => new() { RoomResults = new RoomResults { RoomIndex = index } };
        var welcome = new Envelope { Welcome = new Welcome { Slot = 0, PlayerCount = 4 } };

        // stateEdgesPlayOnce
        Want("stateEdgesPlayOnce prime", F(S(false, HeroLife.Up, 100, 100)));
        Want("stateEdgesPlayOnce edges", F(S(true, HeroLife.Unconscious, 0, 100)),
            (RaidEnrage, ElementNone, false), (RaidKnockedOut, ElementNone, false), (RaidMonsterDeath, ElementNone, false));
        Want("stateEdgesPlayOnce again", F(S(true, HeroLife.Unconscious, 0, 100)));

        // myCastKillCreditsTheDeath (a Welcome resets, as a new detector)
        Want("welcome", F(welcome));
        now = 0; Want("myCastKill prime", F(S(false, HeroLife.Up, 100, 100)));
        now = 10; Want("myCastKill cast", F(new Envelope { CastResult = new CastResult { CastId = 1, Outcome = CastOutcome.Ok, Damage = 40, Kills = 1, Kill = true } }),
            (RaidCastKill, fire, false));
        now = 100; Want("myCastKill the death", F(S(false, HeroLife.Up, 0, 100)));

        // phaseRunStartAndBoss
        F(welcome); now = 0;
        Want("phaseRunStartAndBoss room 0", F(P(Phase.Room, 0, RoomKind.Normal)), (RaidRunStart, ElementNone, false));
        Want("phaseRunStartAndBoss room 0 again", F(P(Phase.Room, 0, RoomKind.Normal)));
        Want("phaseRunStartAndBoss state", F(S(false, HeroLife.Up, 100)));
        Want("phaseRunStartAndBoss boss 3", F(P(Phase.Boss, 3, RoomKind.Boss)), (RaidBossEnter, ElementNone, false));
        Want("phaseRunStartAndBoss an older index", F(P(Phase.Room, 0, RoomKind.Normal)));

        // reconnectStateBeforePhase: a Welcome from the same host resets too
        F(welcome);
        Want("reconnectStateBeforePhase state", F(S(false, HeroLife.Up, 100)));
        Want("reconnectStateBeforePhase boss 4", F(P(Phase.Boss, 4, RoomKind.Boss)));
        Want("reconnectStateBeforePhase room 5", F(P(Phase.Room, 5, RoomKind.Normal)));
        Want("reconnectStateBeforePhase boss 6", F(P(Phase.Boss, 6, RoomKind.Boss)), (RaidBossEnter, ElementNone, false));

        // normalRunPlaysEveryResult: every clear and the sting, the first room's clear included, State or not
        F(welcome);
        Want("normalRun lobby", F(P(Phase.Lobby, 0, RoomKind.Unspecified)));
        Want("normalRun state", F(S(false, HeroLife.Up, 100)));
        Want("normalRun room 0", F(P(Phase.Room, 0, RoomKind.Normal)), (RaidRunStart, ElementNone, false));
        Want("normalRun results 0", F(Res(0)), (RaidRoomCleared, ElementNone, false));
        Want("normalRun results 0 again", F(Res(0)));
        Want("normalRun room 1", F(P(Phase.Room, 1, RoomKind.Normal)));
        Want("normalRun results 1", F(Res(1)), (RaidRoomCleared, ElementNone, false));
        Want("normalRun boss 2", F(P(Phase.Boss, 2, RoomKind.Boss)), (RaidBossEnter, ElementNone, false));
        Want("normalRun results 2", F(Res(2)), (RaidRoomCleared, ElementNone, false));
        Want("normalRun victory", F(End(RaidOutcome.Victory, 2)), (RaidRunWon, ElementNone, false));
        F(welcome); // a fast run: room 0 clears and the party falls in room 1 before any State
        Want("fastRun lobby", F(P(Phase.Lobby, 0, RoomKind.Unspecified)));
        Want("fastRun room 0", F(P(Phase.Room, 0, RoomKind.Normal)), (RaidRunStart, ElementNone, false));
        Want("fastRun results 0", F(Res(0)), (RaidRoomCleared, ElementNone, false));
        Want("fastRun room 1", F(P(Phase.Room, 1, RoomKind.Normal)));
        Want("fastRun defeat", F(End(RaidOutcome.Defeat, 1)), (RaidRunLost, ElementNone, false));

        // hostOrderWithoutLobby: a MonoGame host sends Welcome then ROOM 0, no LOBBY (R21)
        F(welcome);
        Want("hostOrder room 0", F(P(Phase.Room, 0, RoomKind.Normal)), (RaidRunStart, ElementNone, false));
        Want("hostOrder results 0", F(Res(0)), (RaidRoomCleared, ElementNone, false));

        // reconnectReplaysNoResults: the host replays PhaseChange and the open RoomResults after the Welcome
        F(welcome); // while room 2's results are open
        Want("reconnect state first", F(S(false, HeroLife.Up, 0)));
        Want("reconnect replayed room 2", F(P(Phase.Room, 2, RoomKind.Normal)));
        Want("reconnect replayed results 2", F(Res(2)));
        Want("reconnect room 3", F(P(Phase.Room, 3, RoomKind.Normal)));
        Want("reconnect results 3", F(Res(3)), (RaidRoomCleared, ElementNone, false));
        F(welcome); // while room 0's results are open
        Want("reconnect room 0 state", F(S(false, HeroLife.Up, 0)));
        Want("reconnect replayed room 0", F(P(Phase.Room, 0, RoomKind.Normal)), (RaidRunStart, ElementNone, false)); // ruling R10
        Want("reconnect replayed results 0", F(Res(0)), (RaidRoomCleared, ElementNone, false)); // ruling R21
        F(welcome); // into the run's results
        Want("reconnect results state", F(S(false, HeroLife.Up, 0)));
        Want("reconnect replayed victory", F(End(RaidOutcome.Victory, 4)));
        Want("reconnect replayed results 4", F(Res(4)));
        F(welcome); // mid-room, then the party really falls
        Want("reconnect mid-room state", F(S(false, HeroLife.Up, 100)));
        Want("reconnect mid-room room 2", F(P(Phase.Room, 2, RoomKind.Normal)));
        Want("reconnect mid-room defeat", F(End(RaidOutcome.Defeat, 2)), (RaidRunLost, ElementNone, false));

        // The translation (Swift RaidSoundFeed): guard_slot is slot + 1; a guard that is me is a hit on me.
        Hurt Hit(uint guard) => new() { Damage = 9, GuardSlot = guard };
        Want("Hurt guarded by another", feed.Feed(new Envelope { Hurt = Hit(2) }, 0, me, element, now), (RaidCastBlocked, ElementNone, false));
        Want("Hurt guarded by me", feed.Feed(new Envelope { Hurt = Hit(1) }, 0, me, element, now), (RaidHitOnMe, ElementNone, false));
        Want("Hurt dodged", feed.Feed(new Envelope { Hurt = new Hurt { Dodged = true } }, 0, me, element, now), (RaidCastBlocked, ElementNone, false));
        Want("Targeted", F(new Envelope { Targeted = new Targeted { MonsterIndex = 0 } }), (RaidTargeted, ElementNone, false));
        Want("Healed from me", F(new Envelope { Healed = new Healed { FromSlot = 0, ToSlot = 2, Amount = 5 } }), (RaidCastHeal, ElementNone, false));
        Want("Healed to me", feed.Feed(new Envelope { Healed = new Healed { FromSlot = 1, ToSlot = 2, Amount = 5 } }, 2, me, element, now), (RaidCastHeal, ElementNone, false));
        Want("Healed others", F(new Envelope { Healed = new Healed { FromSlot = 1, ToSlot = 2, Amount = 5 } }));
        Want("ItemAwarded mine", F(new Envelope { ItemAwarded = new ItemAwarded { PlayerId = me } }), (RaidLootPickup, ElementNone, false));
        Want("ItemAwarded others", F(new Envelope { ItemAwarded = new ItemAwarded { PlayerId = ByteString.CopyFromUtf8("you") } }));
        Want("CastResult interrupt (no element)", feed.Feed(new Envelope { CastResult = new CastResult { Outcome = CastOutcome.NoPower } }, 0, me, _ => null, now));
        Want("CastResult ice weakness", feed.Feed(new Envelope { CastResult = new CastResult { Outcome = CastOutcome.Ok, Damage = 9, Weakness = true } }, 0, me, _ => ice, now),
            (RaidCastHit, ice, true));
        // An absent hero's life is 0, not a knock-out.
        F(welcome);
        F(S(false, HeroLife.Up, 100));
        Want("my hero absent", F(new Envelope { State = new State() }));
        Console.WriteLine("phoneFeedVectors: stateEdgesPlayOnce, myCastKillCreditsTheDeath, phaseRunStartAndBoss, reconnectStateBeforePhase, normalRunPlaysEveryResult, hostOrderWithoutLobby, reconnectReplaysNoResults from Envelopes; guard, heal, loot, interrupt and absent-hero translation as Swift RaidSoundFeed");
    }

    /// A table's room (a RaidSession with a table configuration, as RaidTable starts it) queues its rules events' host
    /// moments for the host to play; a practice room queues none (its player path plays its hero's moments).
    static void RoomSoundsOnlyAtATable()
    {
        static (bool RunStart, bool Landed, int Count, long Ms) Watch(RaidSession session, int forMs)
        {
            bool runStart = false, landed = false;
            int count = 0;
            var clock = System.Diagnostics.Stopwatch.StartNew();
            try
            {
                while (!(runStart && landed) && clock.ElapsedMilliseconds < forMs)
                {
                    while (session.RoomSounds.TryDequeue(out var e))
                    {
                        count++;
                        runStart |= e.Type == HostRoomStarted && e.RunStart != 0;
                        landed |= e.Type == HostCastLanded;
                    }
                    while (session.Messages.TryDequeue(out _)) { }
                    Thread.Sleep(50);
                }
            }
            finally { session.Dispose(); }
            return (runStart, landed, count, clock.ElapsedMilliseconds);
        }
        var folder = Directory.CreateTempSubdirectory("rr-sound-table-");
        try
        {
            var config = new System.Text.Json.Nodes.JsonObject
            {
                ["runId"] = "sound-check", ["directory"] = folder.FullName, ["difficulty"] = "vote", ["office"] = false,
                ["botSlots"] = new System.Text.Json.Nodes.JsonArray(0, 1),
                ["votes"] = new System.Text.Json.Nodes.JsonArray("", ""),
                ["botSkills"] = new System.Text.Json.Nodes.JsonArray("good", "good"),
                ["seats"] = new System.Text.Json.Nodes.JsonArray(
                    new System.Text.Json.Nodes.JsonObject { ["playerId"] = "seat-0", ["isBot"] = true },
                    new System.Text.Json.Nodes.JsonObject { ["playerId"] = "seat-1", ["isBot"] = true }),
            };
            var table = Watch(new RaidSession(["mage", "warrior"], config.ToJsonString()), 8000);
            if (!table.RunStart || !table.Landed)
                throw new InvalidDataException($"roomSoundsOnlyAtATable: a table room made RoomStarted with runStart {table.RunStart}, a CastLanded {table.Landed} after {table.Ms} ms");
            var practice = Watch(new RaidSession(["mage", "warrior", "cleric", "rogue"], null), 1500);
            if (practice.Count != 0)
                throw new InvalidDataException($"roomSoundsOnlyAtATable: a practice room queued {practice.Count} room moments");
            Console.WriteLine($"roomSoundsOnlyAtATable: a table room's bots made a RoomStarted (runStart) and a CastLanded within {table.Ms} ms; a practice room queued none in {practice.Ms} ms");
        }
        finally { folder.Delete(recursive: true); }
    }

    static void SwitchesParse()
    {
        var env = new Dictionary<string, string> { ["RR_SOUND"] = "OFF", ["RR_MUSIC"] = "150" };
        var lines = new List<string>();
        var s = SoundSettings.Default.WithSwitches(k => env.GetValueOrDefault(k), lines.Add);
        if (s.On || s.Music != DefaultMusic || s.Master != DefaultMaster || s.Effects != DefaultEffects)
            throw new InvalidDataException($"switchesParse: {s}");
        if (lines is not ["sound switch ignored: RR_MUSIC=150"])
            throw new InvalidDataException($"switchesParse: logged [{string.Join(" | ", lines)}]");
        var on = SoundSettings.Default.WithSwitches(k => k switch { "RR_SOUND" => "On", "RR_SFX" => "30", "RR_MUSIC" => "0", _ => null }, lines.Add);
        if (!on.On || on.Effects != 30 || on.Music != 0 || lines.Count != 1) throw new InvalidDataException($"switchesParse: {on}");
        var stepped = SoundSettings.Default.Stepped(0, SliderStep).Stepped(1, -SliderStep).Stepped(2, SliderStep);
        if (stepped != new SoundSettings(true, 90, 50, 90) || SoundSettings.Default.Stepped(0, 30).Master != 100 || SoundSettings.Default.Stepped(1, -70).Music != 0)
            throw new InvalidDataException($"switchesParse: stepped {stepped}");
        if (!SoundSettings.Default.StingAudible || (SoundSettings.Default with { Music = 0 }).StingAudible)
            throw new InvalidDataException("switchesParse: stingAudible");
        Console.WriteLine("switchesParse: RR_SOUND=OFF turns sound off, RR_MUSIC=150 logs one line and keeps 60; steps and stingAudible from rrsfx");
    }

    static void MissingCueIsSkipped()
    {
        var copy = Directory.CreateTempSubdirectory("rr-sound-assets-");
        try
        {
            var sound = Directory.CreateDirectory(Path.Combine(copy.FullName, "Sound"));
            foreach (var file in Directory.GetFiles(Path.Combine(Assets, "Sound"), "*.ogg"))
                if (Path.GetFileName(file) != "ui.tap.ogg") LinkOrCopy(Path.Combine(sound.FullName, Path.GetFileName(file)), file);
            long now = 1000;
            using var player = new SoundPlayer(copy.FullName, device: false, log: true, clock: () => now, echo: false);
            if (player.Log.Count(l => l.Contains("ui.tap", StringComparison.Ordinal)) != 1 || !player.Log[0].Contains("ui.tap", StringComparison.Ordinal))
                throw new InvalidDataException($"missingCueIsSkipped: construction logged [{string.Join(" | ", player.Log)}]");
            player.Apply(SoundSettings.Default);
            player.Cue("ui.tap");
            now += 100;
            player.Cue("ui.back");
            if (!player.Log.Any(l => l.StartsWith("SOUND start v", StringComparison.Ordinal) && l.Contains(" ui.back g=", StringComparison.Ordinal)))
                throw new InvalidDataException($"missingCueIsSkipped: ui.back did not start: {string.Join(" | ", player.Log)}");
            Console.WriteLine($"missingCueIsSkipped: \"{player.Log[0]}\" once at construction; ui.tap is skipped, ui.back starts");
        }
        finally { copy.Delete(recursive: true); }
    }

    /// A symbolic link to `target` at `link`; a copy where links need a privilege (Windows without Developer Mode).
    static void LinkOrCopy(string link, string target)
    {
        try { File.CreateSymbolicLink(link, target); }
        catch (Exception e) when (e is UnauthorizedAccessException or IOException) { File.Copy(target, link); }
    }

    /// A music file that opens but breaks while streaming (its first 8 KiB, then garbage: NVorbis throws when it seeks back
    /// to loop) never throws out of the player: the track stops, the cue is dropped and logged once.
    static void CorruptMusicIsDropped()
    {
        var copy = Directory.CreateTempSubdirectory("rr-sound-corrupt-");
        try
        {
            var sound = Directory.CreateDirectory(Path.Combine(copy.FullName, "Sound"));
            foreach (var file in Directory.GetFiles(Path.Combine(Assets, "Sound"), "*.ogg"))
                if (Path.GetFileName(file) != "music.menu.ogg") LinkOrCopy(Path.Combine(sound.FullName, Path.GetFileName(file)), file);
            var bytes = File.ReadAllBytes(Path.Combine(Assets, "Sound", "music.menu.ogg"));
            var random = new Random(7);
            for (int i = 8192; i < bytes.Length; i++) bytes[i] = (byte)random.Next(256);
            File.WriteAllBytes(Path.Combine(sound.FullName, "music.menu.ogg"), bytes);
            using var player = new SoundPlayer(copy.FullName, device: true, log: true, echo: false);
            if (!player.HasDevice)
            {
                Console.WriteLine("corruptMusicIsDropped: no audio device: not exercised");
                return;
            }
            player.DeviceVolume = 0;
            player.Apply(SoundSettings.Default);
            try
            {
                player.Music(MusicMenu, null);
                for (var until = Environment.TickCount64 + 300; Environment.TickCount64 < until; Thread.Sleep(5))
                {
                    FrameworkDispatcher.Update();
                    player.Update();
                }
                player.Music(MusicArena, null);
                player.Music(MusicMenu, null); // dropped: starts nothing, logs nothing more
                player.Update();
            }
            catch (Exception e)
            {
                throw new InvalidDataException($"corruptMusicIsDropped: a corrupt music file threw {e.GetType().Name}: {e.Message}", e);
            }
            var problems = player.Log.Where(l => l.Contains("music.menu", StringComparison.Ordinal) && !l.StartsWith("SOUND start", StringComparison.Ordinal)
                && !l.StartsWith("SOUND gain", StringComparison.Ordinal) && !l.StartsWith("SOUND stop", StringComparison.Ordinal)).ToList();
            if (problems.Count != 1)
                throw new InvalidDataException($"corruptMusicIsDropped: logged [{string.Join(" | ", problems)}], expected one line");
            Console.WriteLine($"corruptMusicIsDropped: \"{problems[0]}\" once; nothing thrown, the next start of music.menu is skipped");
        }
        finally { copy.Delete(recursive: true); }
    }

    static void DeviceWhenPresent()
    {
        using var player = new SoundPlayer(Assets, device: true, log: true, echo: false);
        if (!player.HasDevice)
        {
            Console.WriteLine("no audio device: device playback not exercised");
            return;
        }
        player.DeviceVolume = 0; // silent: the voices run, nothing is heard
        player.Apply(SoundSettings.Default);
        player.Cue("ui.tap");
        player.Update();
        player.Music(MusicMenu, null);
        if (player.BuffersNeeded != 0) throw new InvalidDataException("deviceWhenPresent: BufferNeeded before any buffer played");
        var until = Environment.TickCount64 + 200;
        while (player.BuffersNeeded == 0 && Environment.TickCount64 < until)
        {
            FrameworkDispatcher.Update(); // what Game.Tick does each frame: raises BufferNeeded
            player.Update();
            Thread.Sleep(5);
        }
        var needed = player.BuffersNeeded;
        player.Update(); // tops the voice up to 3 buffers
        var queued = player.MusicQueuedSeconds;
        player.Apply(SoundSettings.Default with { On = false });
        if (queued < 1.0) throw new InvalidDataException($"deviceWhenPresent: {queued:0.00} s of music queued, expected at least 1 s");
        if (needed == 0) throw new InvalidDataException("deviceWhenPresent: music started but no BufferNeeded within 200 ms");
        Has(player, "deviceWhenPresent", "SOUND stopAll v-1 g=0.00");
        Console.WriteLine($"deviceWhenPresent: ui.tap played and music.menu streamed silently ({needed} BufferNeeded within 200 ms, {queued:0.00} s queued), then stopAll");
    }

    static void StructsMatchTheCHeader()
    {
        // The header has no size function: the sizes C gives these layouts on a 64-bit desktop (pointer 8, int32 4,
        // float 4, bool 1, padded to the largest member), then a round trip through the library itself.
        Size<Cue>(24);
        Size<Play>(8);
        Size<Command>(20);
        Size<RaidCue>(12);
        Size<HostEvent>(28);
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
        Host("MonsterDied cause_cast", new HostEvent { Type = HostMonsterDied, CauseCast = 1 });
        Host("MonsterDied poison", new HostEvent { Type = HostMonsterDied }, RaidMonsterDeath);
        Host("AbilityLanded hits", new HostEvent { Type = HostAbilityLanded, Hits = 1 }, RaidMonsterAbility);
        Host("AbilityLanded no hits", new HostEvent { Type = HostAbilityLanded });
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
        Console.WriteLine("structsMatchTheCHeader: Cue 24, Play 8, Command 20, RaidCue 12, HostEvent 28 bytes; each reads back from rrsfx");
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
        Same("Element.Nature", (int)Element.Nature, rrsfx_element_from("nature"));
        Same("Element.Shadow", (int)Element.Shadow, rrsfx_element_from("shadow"));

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

/// The game's sound wiring (Task 15): which music each page asks the shared rules for, the result stings, and a duel hit's
/// sound through `rrfx_map`. Every decision is rrsfx's or rrfx's; these pin what the desktop hands them.
internal sealed partial class DesktopGame
{
    internal static void CheckSoundRules()
    {
        MusicPerPage();
        ArenaAndTourneyStings();
        DuelHitPlaysItsSound();
        CardDraws();
        ArenaCountdownReady();
        RaidStateWaitsForASeat();
    }

    static void RaidStateWaitsForASeat()
    {
        bool seated = false;
        var state = new Envelope { State = new State() };
        void Want(string what, Envelope e, bool feeds)
        {
            if (RaidSoundFeeds(ref seated, e) != feeds)
                throw new InvalidDataException($"raidStateWaitsForASeat {what}: fed {!feeds}, expected {feeds}");
        }
        Want("State before a Welcome", state, false);
        Want("a Phase before a Welcome", new Envelope { Phase = new PhaseChange { Phase = Phase.Lobby } }, true);
        Want("the Welcome", new Envelope { Welcome = new Welcome { Slot = 1 } }, true);
        Want("State once seated", state, true);
        Want("JoinRefused", new Envelope { JoinRefused = new JoinRefused { Reason = JoinRefusal.TableFull } }, true);
        Want("State after a refusal", state, false);
        Console.WriteLine("raidStateWaitsForASeat: State feeds my sounds only between a Welcome and a JoinRefused (Swift's guard case .connected); messages always");
    }

    static void CardDraws()
    {
        var last = new HashSet<uint>();
        Google.Protobuf.Collections.RepeatedField<uint> H(params uint[] ids) { var r = new Google.Protobuf.Collections.RepeatedField<uint>(); r.Add(ids); return r; }
        void Want(string what, int got, int want)
        {
            if (got != want) throw new InvalidDataException($"cardDraws {what}: {got} draws, expected {want}");
        }
        // The duel (Swift DuelScene): only when the hands share a card, never for a whole new hand.
        Want("duel first hand", HandDraws(last, H(1, 2, 3), wholeNewHandSilent: true), 0);
        Want("duel one replaced", HandDraws(last, H(1, 2, 4), wholeNewHandSilent: true), 1);
        Want("duel a whole new hand", HandDraws(last, H(5, 6, 7), wholeNewHandSilent: true), 0);
        // The Raid (Swift PlayerView): every card that enters a hand that wasn't empty.
        last.Clear();
        Want("raid first hand", HandDraws(last, H(1, 2, 3), wholeNewHandSilent: false), 0);
        Want("raid two replaced", HandDraws(last, H(1, 8, 9), wholeNewHandSilent: false), 2);
        Want("raid a whole new hand", HandDraws(last, H(5, 6, 7), wholeNewHandSilent: false), 3);
        Console.WriteLine("cardDraws: duel draws only beside a kept card (a whole new hand is silent); Raid draws each card entering a hand that wasn't empty");
    }

    static void ArenaCountdownReady()
    {
        bool counting = false;
        uint match = (uint)ArenaNumbers.MatchMs;
        var steps = new (bool Arena, uint MsLeft, bool Ready)[]
        {
            (true, match + 3000, true), (true, match + 2000, false), (true, match, false), (true, match - 1000, false),
            (true, match + 3000, true), // a new match counts down again
            (false, match + 3000, false),
        };
        for (int i = 0; i < steps.Length; i++)
            if (ArenaCountdownEdge(ref counting, steps[i].Arena, steps[i].MsLeft) != steps[i].Ready)
                throw new InvalidDataException($"arenaCountdownReady step {i}: ui.ready {!steps[i].Ready}, expected {steps[i].Ready}");
        Console.WriteLine("arenaCountdownReady: ui.ready once as an Arena State starts counting down (msLeft above the match), again for the next match");
    }

    static void MusicPerPage()
    {
        void Want(string what, Page page, MusicScene scene, int context, string? wing = null)
        {
            var (got, gotWing) = MusicFor(page, scene);
            if (got != context || gotWing != wing)
                throw new InvalidDataException($"musicPerPage {what}: context {got} wing \"{gotWing}\", expected {context} \"{wing}\"");
        }
        foreach (var menu in new[] { Page.Home, Page.Hero, Page.Join, Page.Mesh, Page.Leaderboard, Page.Claims, Page.Prizes })
            Want(menu.ToString(), menu, new(), SoundNative.MusicMenu);
        Want("Settings keeps the music", Page.Settings, new(), -1);
        Want("Raid hosting, a room running", Page.Raid, new(Hosting: true, RaidRunning: true, Wing: "crypt"), SoundNative.MusicRaidWing, "crypt");
        Want("Raid hosting, results", Page.Raid, new(Hosting: true, RaidRunning: false, Wing: "crypt"), SoundNative.MusicMenu);
        Want("Raid player fighting", Page.Raid, new(RaidFighting: true, Wing: "crypt"), SoundNative.MusicRaidWing, "crypt");
        Want("Raid player lobby", Page.Raid, new(RaidFighting: false, Wing: "crypt"), SoundNative.MusicMenu);
        Want("Arena", Page.Arena, new(), SoundNative.MusicArena);
        Want("Duel", Page.Duel, new(), SoundNative.MusicArena);
        Want("Tournament lobby", Page.Tournament, new(), SoundNative.MusicTourneyLobby);
        Want("Tournament, a live match", Page.Tournament, new(TourneyMatch: true), SoundNative.MusicTourneyMatch);
        Want("Booth done", Page.Booth, new(Booth: SoundNative.BoothChampion), SoundNative.MusicChampion);
        Want("Booth live", Page.Booth, new(Booth: SoundNative.BoothMatch), SoundNative.MusicTourneyMatch);
        Want("Booth registration", Page.Booth, new(Booth: SoundNative.BoothLobby), SoundNative.MusicTourneyLobby);
        // The booth's view through a tournament (Swift TournamentHost.booth: a match from its countdown through its result
        // until NEXT MATCH; the desktop view drops a played match from "current", so its phase reads null until then).
        static System.Text.Json.Nodes.JsonNode? View(string json) => System.Text.Json.Nodes.JsonNode.Parse(json);
        bool shown = false;
        foreach (var (what, view, want) in new (string, System.Text.Json.Nodes.JsonNode?, int)[]
        {
            ("no view", null, SoundNative.BoothLobby),
            ("registration", View("""{"status":"registration"}"""), SoundNative.BoothLobby),
            ("started, nothing called", View("""{"status":"running","phase":null}"""), SoundNative.BoothLobby),
            ("called", View("""{"status":"running","phase":"called"}"""), SoundNative.BoothLobby),
            ("live", View("""{"status":"running","phase":"live"}"""), SoundNative.BoothMatch),
            ("result, before NEXT MATCH", View("""{"status":"running","phase":null}"""), SoundNative.BoothMatch),
            ("NEXT MATCH", View("""{"status":"running","phase":"called"}"""), SoundNative.BoothLobby),
            ("live again", View("""{"status":"running","phase":"live"}"""), SoundNative.BoothMatch),
            ("the final played", View("""{"status":"done","phase":null}"""), SoundNative.BoothChampion),
            ("cancelled", View("""{"status":"cancelled"}"""), SoundNative.BoothLobby),
            ("a new tournament, nothing called", View("""{"status":"running","phase":null}"""), SoundNative.BoothLobby),
        })
            if (BoothMusic(view, ref shown) is var got && got != want)
                throw new InvalidDataException($"musicPerPage booth {what}: {got}, expected {want}");
        Want("Booth, a new tournament before its first call", Page.Booth, new(Booth: BoothMusic(View("""{"status":"running","phase":null}"""), ref shown)), SoundNative.MusicTourneyLobby);
        Console.WriteLine("musicPerPage: menu pages MENU, Settings keeps, Raid host/player RAID_WING crypt or MENU, Arena, Tournament lobby/match, Booth champion/match/lobby");
    }

    static void ArenaAndTourneyStings()
    {
        if (ArenaSting(0) != "sting.victory" || ArenaSting(1) != "sting.defeat" || ArenaSting(-1) != null)
            throw new InvalidDataException($"arenaAndTourneyStings: Arena win {ArenaSting(0)}, lose {ArenaSting(1)}, draw {ArenaSting(-1)}");
        using var stings = new TourneyStings();
        var first = stings.Next("t1", "r1m0", true);
        var again = stings.Next("t1", "r1m0", false);
        var other = stings.Next("t1", "r1m1", false);
        if (first != "sting.victory" || again != null || other != "sting.defeat")
            throw new InvalidDataException($"arenaAndTourneyStings: r1m0 {first}, r1m0 again {again}, r1m1 {other}");
        Console.WriteLine("arenaAndTourneyStings: Arena win sting.victory, lose sting.defeat, draw none; r1m0 twice plays once");
    }

    static void DuelHitPlaysItsSound()
    {
        long now = 1000;
        using var player = new SoundPlayer(SoundCheck.Assets, device: false, log: true, clock: () => now, echo: false);
        player.Apply(SoundSettings.Default);
        var catalog = new Catalog(Path.Combine(SoundCheck.Assets, "balance.json"));
        // rrfx_event { int64 seq; int32 kind, actor, target, element; bool weakness, pop_only; } is 32 bytes on 64-bit.
        if (Marshal.SizeOf<DuelEffects.Event>() != 32) throw new InvalidDataException($"duelHitPlaysItsSound: DuelEffects.Event is {Marshal.SizeOf<DuelEffects.Event>()} bytes, rrfx.h lays out 32");
        using var effects = new DuelEffects(player.Fx);
        const uint firebolt = 201;
        if (catalog.Element(firebolt) != "fire") throw new InvalidDataException($"duelHitPlaysItsSound: card {firebolt} is not fire");
        effects.Push(new Runeraid.V1.Envelope { TourneyHit = new() { CardId = firebolt, CasterSlot = 0, TargetSlot = 1, Damage = 12, Weakness = true } }, catalog);
        foreach (var id in new[] { "sfx.hit.fire", "sfx.hit.weakness" })
            if (!player.Log.Any(l => l.StartsWith("SOUND start v", StringComparison.Ordinal) && l.Contains($" {id} g=", StringComparison.Ordinal)))
                throw new InvalidDataException($"duelHitPlaysItsSound: no {id} start in {string.Join(" | ", player.Log)}");
        if (player.Log.Any(l => l.Contains(" ui.card.cast ", StringComparison.Ordinal)))
            throw new InvalidDataException($"duelHitPlaysItsSound: a hit added a cast click: {string.Join(" | ", player.Log)}");
        Console.WriteLine("duelHitPlaysItsSound: a TourneyHit (fire, weakness) starts sfx.hit.fire and sfx.hit.weakness, and no ui.card.cast");
    }
}
