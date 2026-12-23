using System.Text.Json.Nodes;
using Runeraid.V1;

namespace RuneRaid;

// Player-facing wording, the main menu's layout rules, font size snapping, the host's transport override and the
// defensive reads of synced documents. Headless.
internal static class ShellCheck
{
    static void Expect(bool ok, string what)
    {
        if (!ok) throw new InvalidDataException(what);
    }

    public static void Run()
    {
        Wording();
        Layout();
        Fonts();
        Transports();
        Documents();
        Console.WriteLine("Shell wording, menu layout, font sizes, host transport revert and malformed synced documents passed.");
    }

    static void Wording()
    {
        Expect(PlayerText.JoinRefused(JoinRefusal.TableFull) == "This table is full.", "table full");
        Expect(PlayerText.JoinRefused(JoinRefusal.RaidInProgress) == "This raid has already started. Wait for the next one.", "raid in progress");
        Expect(PlayerText.JoinRefused(JoinRefusal.Tournament) == "This table is running a PvP tournament. The Raid is paused until it ends.", "tournament");
        Expect(PlayerText.JoinRefused(JoinRefusal.Starting) == "This table is starting up. Try again in a moment.", "starting");
        Expect(PlayerText.CastRefused(CastOutcome.NoPower, "Fireball") == "Fireball: not enough power", "no power");
        Expect(PlayerText.CastRefused(CastOutcome.NoTarget, "Heal", "ally") == "Heal: pick a teammate", "teammate");
        Expect(PlayerText.CastRefused(CastOutcome.NoTarget, "Revive", "ally") == "Revive: nobody is knocked down", "revive");
        Expect(PlayerText.CastRefused(CastOutcome.NoTarget, "Fireball", "monster") == "Fireball: no target", "no target");
        Expect(PlayerText.CastRefused(CastOutcome.KnockedDown, "Fireball") == "You're knocked down", "knocked down");
        Expect(PlayerText.CastRefused(CastOutcome.Invalid, null) == "Cast: can't play that now", "invalid");
        Expect(PlayerText.CastRefused(CastOutcome.NoTarget, "Interrupt", interrupt: true) == "Interrupt: nothing to stop", "interrupt");
        Expect(PlayerText.CastRefused(CastOutcome.Invalid, "Interrupt", interrupt: true) == "Interrupt already used this run", "interrupt used");
        Expect(PlayerText.TourneyCastRefused(TourneyCastStatus.TourneyCastNoPower, "Smite") == "Smite: not enough power", "tourney no power");
        Expect(PlayerText.TourneyCastRefused(TourneyCastStatus.TourneyCastNotLive, "Smite") == "Smite: not now", "tourney not live");
        Expect(PlayerText.RaidResult(new PhaseChange { Outcome = RaidOutcome.Victory, Score = 12345 }) == "VICTORY   ·   Score: 12,345", "victory");
        Expect(PlayerText.RaidTitle(RaidOutcome.Ended) == "RAID OVER" && PlayerText.RaidTitle(RaidOutcome.Defeat) == "DEFEAT", "raid titles");
        foreach (var text in new[] { PlayerText.JoinRefused(JoinRefusal.TableFull), PlayerText.TourneyCastRefused(TourneyCastStatus.TourneyCastNotLive, null) })
            Expect(!text.Contains("TableFull") && !text.Contains("NotLive"), "an enum name reached the screen");
    }

    static void Layout()
    {
        // A landscape Mac window is one centred column; only a short wide window splits (PlayerLayout.short).
        Expect(!DesktopGame.HomeSplits(1651, 913), "a landscape Mac window split the menu");
        Expect(!DesktopGame.HomeSplits(1180, 820), "the default window split the menu");
        Expect(DesktopGame.HomeSplits(900, 500), "a phone on its side did not split");
        Expect(!DesktopGame.HomeSplits(400, 300), "a narrow window split");
        Expect(DesktopGame.WindowScale(3000, 2000) == 1f, "the UI scaled past one point per point");
        Expect(DesktopGame.WindowScale(590, 410) == .5f, "small window scale");
    }

    static void Fonts()
    {
        var sizes = new HashSet<float>();
        for (int width = 100; width < 2000; width++) sizes.Add(FontSizes.SnapDown(21.6f * width / 2000f));
        Expect(sizes.Count <= 44, $"{sizes.Count} font sizes for one fitted string");
        Expect(FontSizes.SnapDown(13.99f) == 13.5f && FontSizes.Snap(21.6f) == 21.5f && FontSizes.Snap(.1f) == 1, "font snapping");
    }

    static void Transports()
    {
        var watch = new HostTransports();
        Expect(watch.Apply(TransportMode.Bluetooth) == "ble" && watch.SetByHost, "host switch");
        Expect(!watch.ShouldRevert(true, 0), "reverted with the host in reach");
        Expect(!watch.ShouldRevert(false, 1_000), "reverted at once");
        Expect(!watch.ShouldRevert(false, 8_999), "reverted before 8 s");
        Expect(watch.ShouldRevert(false, 9_000), "no revert after 8 s without the host");
        Expect(!watch.SetByHost && !watch.ShouldRevert(false, 30_000), "reverted twice");
        watch.Apply(TransportMode.Wifi);
        Expect(!watch.ShouldRevert(false, 40_000) && !watch.ShouldRevert(true, 47_000) && !watch.ShouldRevert(false, 48_000) &&
            !watch.ShouldRevert(false, 55_999) && watch.ShouldRevert(false, 56_000), "the host's return did not restart the clock");
        Expect(watch.Apply(TransportMode.All) == "all" && !watch.SetByHost, "ALL kept the override");
    }

    static void Documents()
    {
        var peers = new HashSet<string> { "host-a", "host-b" };
        string[] rows =
        [
            """{"hostPeerKey": 7, "joinCode": "ABCD"}""",
            """{"hostPeerKey": "host-a", "joinCode": ["A"], "updatedAt": "9"}""",
            """{"hostPeerKey": "host-a", "joinCode": "ABC"}""",
            """{"hostPeerKey": "host-b", "joinCode": "WXYZ", "updatedAt": 5, "tableLabel": 3, "eventName": "Expo"}""",
            "not json"
        ];
        var table = MeshSession.PickTable(rows, peers, new HashSet<string>(), new Dictionary<string, long>(), true, 0);
        Expect(table is { Host: "host-b", Code: "WXYZ", Updated: "", Label: "Expo" }, "a malformed tables row was picked or broke the pick");

        const int version = 3;
        JsonNode?[] docs =
        [
            JsonNode.Parse("""{"_id": {"matchId": 5}, "status": "lobby", "rules": 3, "players": {"x": {"protocol": 14, "peerKey": "host-a"}}}"""),
            JsonNode.Parse("""{"_id": {"matchId": "BAD1"}, "status": "lobby", "rules": "3", "players": {"x": {"protocol": 14, "peerKey": "host-a"}}}"""),
            JsonNode.Parse("""{"_id": {"matchId": "BAD2"}, "status": "lobby", "rules": 3, "players": {"x": {"protocol": "14", "peerKey": 1}}}"""),
            JsonNode.Parse("""{"_id": {"matchId": "BAD3"}, "status": "lobby", "rules": 3, "players": {"x": 4}}"""),
            JsonNode.Parse("""{"_id": "BAD4", "status": "lobby", "rules": 3, "players": []}"""),
            JsonNode.Parse("""{"_id": {"matchId": "GOOD"}, "status": "lobby", "format": "1v1", "rules": 3, "players": {"x": {"protocol": 14, "peerKey": "host-b", "name": 9}}}"""),
            null
        ];
        var listings = ArenaSession.ParseListings(docs, version, "me", peers);
        Expect(listings is [{ Id: "GOOD", Name: "Hero" }], "a malformed arenaMatches row was listed or broke the list");

        var rival = ArenaSession.Rival(JsonNode.Parse("""{"players": {"me": {}, "a": {"peerKey": 4}, "b": {"peerKey": "p", "name": 1, "portraitId": "x", "protocol": 14}}}"""), "me");
        Expect(rival is { Id: "b", Peer: "p", Fighter: { Name: "?", Class: "warrior", Portrait: 1 }, Protocol: 14 }, "rival defaults");
        Expect(ArenaSession.Rival(JsonNode.Parse("""{"players": {"me": {}, "a": "x"}}"""), "me") == null, "a rival without a peer key");

        var end = ArenaSession.EndOf(JsonNode.Parse("""{"ends": {"them": {"dead": "yes", "hp": 4000, "at": -5, "seq": 2}}}"""), "them");
        Expect(end is { Standing: true, HpPerMille: 1000, AtMs: 0, LogSeq: 2, Hlc: null }, "a malformed end");
        var death = ArenaSession.EndOf(JsonNode.Parse("""{"ends": {"them": {"dead": true, "ms": 77, "counter": 3, "hp": 400}}}"""), "them");
        Expect(death is { Standing: false, HpPerMille: 0, Hlc: { Ms: 77, Counter: 3 } }, "a death end");
        Expect(ArenaSession.EndOf(JsonNode.Parse("""{"ends": {"them": 1}}"""), "them") == null &&
            ArenaSession.EndOf(JsonNode.Parse("""{"ends": 3}"""), "them") == null, "a non-object end");

        var folder = Directory.CreateTempSubdirectory("kinbrava-shell-");
        string? previous = Environment.GetEnvironmentVariable("RR_DESKTOP_DATA");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        try
        {
            var profile = Profile.Load();
            var hero = new RegistrationHero(profile);
            string player = EventSession.PlayerId(profile);
            Expect(!hero.Different(JsonNode.Parse("""{"_id": 5, "withdrawn": "no"}""")), "a malformed entry id");
            Expect(hero.Different(JsonNode.Parse($$"""{"_id": {"playerId": "{{player}}"}, "withdrawn": "no", "heroId": 4, "portraitId": "x"}""")),
                "a malformed own entry did not follow the hero");
        }
        finally
        {
            Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", previous);
            folder.Delete(true);
        }
    }
}
