using System.Net;
using System.Net.Sockets;
using System.Text.Json.Nodes;
using DittoSDK;
using Runeraid.V1;

namespace RuneRaid;

internal static class BoothCheck
{
    public static async Task Run(int count)
    {
        using var workflow = new CancellationTokenSource(TimeSpan.FromMinutes(5));
        CheckSpectatorCadence();
        CheckFighterRebind();
        CheckPendingLinks();
        var recent = new RecentCastIds();
        for (ulong i = 0; i <= 64; i++) if (!recent.Remember(i)) throw new InvalidDataException("Distinct cast was refused");
        if (recent.Remember(1) || !recent.Remember(0)) throw new InvalidDataException("Wrong cast history window");
        recent.Clear();
        if (!recent.Remember(64)) throw new InvalidDataException("Cast ID did not reset for a new session");
        var dir = Directory.CreateTempSubdirectory("kinbrava-tournament-");
        var phones = new List<EventSession>();
        TournamentBooth? booth = null;
        try
        {
            if (count == 2) await FighterHandshakeCheck.Run(dir.FullName, workflow.Token);
            using var socket = new TcpListener(IPAddress.Loopback, 0);
            socket.Start(); var port = ((IPEndPoint)socket.LocalEndpoint).Port; socket.Stop();
            var hostProfile = new Profile();
            string hostStore = Path.Combine(dir.FullName, "host");
            const string formerPeer = "former-booth-peer";
            Ditto? hostDitto = null;
            async Task WriteBeforeRestart(Ditto ditto, JsonObject doc)
            {
                // Simulate a saved bracket advertised by a previous process. Reopening the native store may also rotate the key.
                if ((string?)doc["status"] == "running" && doc.ContainsKey("champion"))
                    doc["hostPeerKey"] = formerPeer;
                await TournamentBooth.WriteDocument(ditto, doc);
                Volatile.Write(ref hostDitto, ditto);
            }
            booth = new(hostProfile, hostStore, port, WriteBeforeRestart);
            var format = count == 2 ? "1v1" : "2v2";
            booth.Action("open", new() { ["format"] = format });
            var profiles = Enumerable.Range(0, count).Select(i => new Profile { Name = $"Hero {i + 1}", Class = (HeroClass)(i + 1) }).ToArray();
            string connect = $"127.0.0.1:{port}";
            for (int i = 0; i < count; i++)
                phones.Add(new EventSession(profiles[i], "tournament", Path.Combine(dir.FullName, i.ToString()), connect));
            var catalog = new Catalog(Path.Combine(AppContext.BaseDirectory, "Assets", "balance.json"));
            uint? mySlot = null;
            var register = new bool[count]; var hands = new bool[count];
            bool sawFirstCast = false;
            bool started = false, called = false, live = false, cast = false, acknowledged = false, forfeit = false, corrected = false;
            var stage = new CheckStage($"{format} registration", () =>
                $"{Describe(booth)}; guests [{string.Join(" | ", phones.Select(p => $"{p.View?["status"]} {p.Message}"))}], " +
                $"registered [{string.Join(',', register)}], hands [{string.Join(',', hands)}], " +
                $"cast {cast}, first reply {sawFirstCast}, acknowledged {acknowledged}", overall: workflow.Token);
            string last = "";
            while (true)
            {
                stage.CheckTime();
                var v = booth.View;
                var id = (string?)v?["id"];
                string progress = $"{v?["status"]} {v?["phase"]} {v?["board"]?["countLine"]} {booth.Status} {string.Join("|", phones.Select(p => p.Message))}";
                if (progress != last) { Console.WriteLine(progress); last = progress; }
                for (int i = 0; i < count; i++)
                {
                    var phone = phones[i];
                    if (id != null && phone.SelectedId == "" && phone.View?["lobby"]?.AsArray().Any(x => (string?)x?["tournamentId"] == id) == true) phone.Select(id);
                    if (!register[i])
                    {
                        var mine = phone.View?["mine"];
                        if (count == 4 && i == 0 && (bool?)mine?["canCreateTeam"] == true)
                        { phone.Queue("create"); register[i] = true; }
                        else if (count == 4 && i == 1 && (bool?)mine?["canPickTeam"] == true &&
                                 (string?)phones[0].View?["mine"]?["teamCode"] is { Length: > 0 } code &&
                                 // JOIN is evaluated against this fighter's replica of the captain's entry.
                                 phone.View?["board"]?["rows"]?.AsArray().Any(row =>
                                     (string?)row?["playerId"] == EventSession.PlayerId(profiles[0])) == true)
                        { phone.Queue("join", new() { ["team"] = code }); register[i] = true; }
                        else if ((count == 2 || i >= 2) && (bool?)mine?[count == 2 ? "canRegister" : "canPlaySolo"] == true)
                        { phone.Queue(count == 2 ? "register" : "solo"); register[i] = true; }
                    }
                    while (phone.Packets.TryDequeue(out var e))
                    {
                        if (i == 0 && e.TourneyWelcome is { Role: TourneyRole.Fighter } seat) mySlot = seat.Slot;
                        if (e.TourneyState is { Hand.Count: > 0 } state)
                        {
                            hands[i] = true;
                            if (!cast && i == 0 && mySlot is uint caster)
                            {
                                uint card = state.Hand.FirstOrDefault(c => catalog.IsAttack(c) && 1000 * catalog.Cost(c) <= state.PowerMilli);
                                if (card > 0)
                                {
                                    uint opponent = caster < count / 2 ? (uint)(count / 2) : 0;
                                    var move = new Envelope { TourneyCast = new() { CardId = card, CastId = 42, TargetSlot = opponent } };
                                    phone.Send(move);
                                    phone.Send(move.Clone());
                                    phone.Send(new() { TourneyCast = new() { CastId = 43 } });
                                    cast = true;
                                }
                            }
                        }
                        if (e.TourneyCastResult is { CastId: 42 } result)
                        {
                            if (sawFirstCast || result.Status != TourneyCastStatus.TourneyCastOk) throw new InvalidDataException(result.ToString());
                            sawFirstCast = true;
                        }
                        if (e.TourneyCastResult is { CastId: 43 }) acknowledged = sawFirstCast;
                    }
                }
                if (!started && (bool?)v?["board"]?["canStart"] == true && v["board"]!["rows"]!.AsArray().Count == count)
                {
                    string store = Path.Combine(dir.FullName, "0");
                    stage.Next("saved hero selection reaching the booth from the menu");
                    // A displayed registration implies the initial write completed on this live host.
                    var host = Volatile.Read(ref hostDitto) ?? throw new InvalidDataException("Missing registration writer on the booth");
                    var original = await OwnEntry(host, profiles[0], id!);
                    phones[0].Dispose();
                    profiles[0].SelectHero(new(Guid.NewGuid().ToString(), "New hero", HeroClass.Cleric, 11));
                    using (var menu = new MenuMesh(profiles[0], storage: store, connect: connect))
                        await stage.Until(() => ShowsHero(booth, profiles[0]));
                    stage.Next("renamed hero reaching the booth from Tournament");
                    profiles[0].Name = "Renamed hero";
                    phones[0] = new EventSession(profiles[0], "tournament", store, connect);
                    phones[0].Select(id!);
                    await stage.Until(() => ShowsHero(booth, profiles[0]));
                    var updated = await OwnEntry(host, profiles[0], id!);
                    if ((string?)updated["heroId"] != profiles[0].HeroId || (int?)updated["portraitId"] != 11 ||
                        (string?)updated["heroClass"] != "cleric" || (string?)updated["name"] != "Renamed hero")
                        throw new InvalidDataException("Saved hero did not reach registration");
                    foreach (var key in new[] { "_id", "registeredAt", "teamCode", "teamCreator", "teamAt", "withdrawn" })
                        if (!JsonNode.DeepEquals(original[key], updated[key]))
                            throw new InvalidDataException($"Changing hero modified {key}");
                    if (count == 4)
                    {
                        string? teamCode = (string?)updated["teamCode"];
                        if (string.IsNullOrEmpty(teamCode))
                            throw new InvalidDataException("The 2v2 captain needs a team code");
                        stage.Next("both partners seeing their team");
                        await stage.Until(() => phones.Take(2).All(phone =>
                            (string?)phone.View?["mine"]?["teamState"] == "TEAM" &&
                            (string?)phone.View?["mine"]?["teamCode"] == teamCode));
                    }
                    stage.Next("frozen bracket reaching its fighter");
                    booth.Action("start"); started = true;
                }
                if (!called && (string?)v?["status"] == "running" && (string?)phones[0].View?["status"] == "running")
                {
                    stage.Next("reopening the fighter after its bracket froze");
                    string store = Path.Combine(dir.FullName, "0");
                    phones[0].Dispose();
                    profiles[0].Name = "After the freeze";
                    phones[0] = new EventSession(profiles[0], "tournament", store, connect);
                    phones[0].Select(id!);
                    await stage.Until(() => (string?)phones[0].View?["status"] == "running");
                    stage.Next("reading the frozen entry from the fighter's own store");
                    phones[0].Dispose();
                    using (var local = MeshSession.Open(store))
                    {
                        var frozenEntry = await OwnEntry(local, profiles[0], id!);
                        if ((string?)frozenEntry["name"] != "Renamed hero") throw new InvalidDataException("A frozen entry changed");
                    }
                    stage.Next("ready fighters at the called match");
                    phones[0] = new EventSession(profiles[0], "tournament", store, connect);
                    phones[0].Select(id!);
                    booth.Action("next"); called = true;
                }
                if (!live && (string?)v?["phase"] == "called" && booth.AllReady) {
                    stage.Next("private hands, duplicate cast handling and fighter ping");
                    booth.Action("live"); live = true;
                }
                if (!forfeit && acknowledged && hands.All(x => x) && booth.Pings(EventSession.PlayerId(profiles[0])).Length > 0)
                {
                    stage.Next("forfeit recorded in the bracket");
                    booth.Action("forfeit", new() { ["side"] = 1 }); forfeit = true;
                }
                if ((string?)v?["status"] == "done" && !corrected)
                {
                    stage.Next("corrected final reopening the bracket");
                    string final = v["corrections"]!.AsObject().First().Key;
                    booth.Action("correct", new() { ["match"] = final, ["side"] = -1 }); corrected = true;
                }
                if (corrected && (string?)v?["status"] == "running") {
                    if ((string?)v["hostPeerKey"] != formerPeer) throw new InvalidDataException("Correction did not simulate an old peer key");
                    string owned = (string)v["id"]!;
                    stage.Next("closing the booth before recovery");
                    booth.Dispose(); booth = null;
                    stage.CheckTime();
                    await CheckRestartAndCancel(hostProfile, hostStore, port, owned, formerPeer, workflow.Token);
                    await CheckRegistrationRestart(hostProfile, hostStore, port, formerPeer, workflow.Token);
                    Console.WriteLine($"{format} registration hero updates, frozen roster, bracket, fighter links, private hands, forfeit, correction, restart and cancellation recovery passed");
                    return;
                }
                await Task.Delay(45);
            }
        }
        finally { foreach (var p in phones) p.Dispose(); booth?.Dispose(); dir.Delete(true); }
    }

    static string Describe(TournamentBooth? booth)
    {
        var view = booth?.View;
        return $"booth {booth?.Status}, tournament {view?["id"]}, status {view?["status"]}, " +
               $"phase {view?["phase"]}, roster {view?["board"]?["countLine"]}, ready {booth?.AllReady}";
    }

    static bool ShowsHero(TournamentBooth booth, Profile profile) =>
        booth.View?["board"]?["rows"]?.AsArray().Any(row =>
            (string?)row?["playerId"] == EventSession.PlayerId(profile) &&
            (string?)row?["name"] == profile.Name && (string?)row?["classId"] == profile.ClassId) == true;

    static async Task<JsonNode> OwnEntry(Ditto ditto, Profile profile, string tournament)
    {
        using var rows = await ditto.Store.ExecuteAsync(
            "SELECT * FROM tournamentEntries WHERE _id.playerId = :player AND _id.tournamentId = :tournament",
            new() { ["player"] = EventSession.PlayerId(profile), ["tournament"] = tournament });
        return JsonNode.Parse(rows.Items.Single().JsonString())!;
    }

    static void CheckPendingLinks()
    {
        var pending = new TournamentBooth.PendingLinks();
        var open = new HashSet<string>();
        var answers = new List<(string Stream, bool Accepted)>();
        void Hold(string peer, string stream, long now)
        {
            open.Add(stream);
            pending.Hold(peer, "player", "round", now, () => open.Contains(stream), accepted => answers.Add((stream, accepted)));
        }
        void Expect(params (string, bool)[] expected)
        {
            if (!answers.SequenceEqual(expected)) throw new InvalidDataException($"Unexpected waiting link replies: {string.Join(", ", answers)}");
            answers.Clear();
        }

        Hold("phone", "first", 0);
        pending.Settle("round", [], 2_000);
        Expect();
        pending.Settle("round", ["player"], 2_010);
        pending.Settle("round", ["player"], 12_500);
        Expect(("first", true));

        Hold("phone", "timeout", 20_000);
        Hold("phone", "timeout", 25_000);
        pending.Settle("round", [], 29_999);
        Expect();
        pending.Settle("round", [], 30_000);
        Expect(("timeout", false));

        Hold("phone", "old-stream", 40_000);
        open.Remove("old-stream");
        Hold("phone", "new-stream", 49_000);
        pending.Settle("round", [], 50_000);
        Expect();
        Hold("new-peer", "other-peer", 51_000);
        pending.Settle("round", ["player"], 51_010);
        Expect(("other-peer", true));

        Hold("phone", "closed", 60_000);
        open.Remove("closed");
        pending.Settle("round", ["player"], 60_100);
        Expect();
        Hold("phone", "old-tournament", 70_000);
        pending.Settle("next-round", ["player"], 70_010);
        Expect(("old-tournament", false));
        Hold("phone", "now-a-fighter", 80_000);
        pending.Forget("new-peer", "player");
        pending.Settle("round", ["player"], 80_010);
        Expect();
    }

    static void CheckFighterRebind()
    {
        var guests = new Dictionary<string, TournamentBooth.Guest>();
        var ready = new HashSet<int>();
        TournamentBooth.BindGuest(guests, ready, new("old-peer", "fighter", TourneyRole.Fighter, 0));
        ready.Add(0);
        TournamentBooth.BindGuest(guests, ready, new("new-peer", "fighter", TourneyRole.Fighter, 0));
        if (guests.ContainsKey("old-peer") || !ready.Contains(0))
            throw new InvalidDataException("Fighter rebind did not transfer exclusive ownership of the ready seat");
        ready.Add(0); // The new link also sent READY before the old link closed.
        TournamentBooth.DisconnectGuest(guests, ready, "old-peer");
        if (guests.Count != 1 || !guests.ContainsKey("new-peer") || !ready.Contains(0))
            throw new InvalidDataException("Closing the replaced peer removed the active fighter's readiness");
        TournamentBooth.DisconnectGuest(guests, ready, "new-peer");
        if (ready.Count != 0 || guests.Count != 0)
            throw new InvalidDataException("The active fighter's slot stayed ready after disconnect");
    }

    static void CheckSpectatorCadence()
    {
        var clock = new TournamentBooth.SpectatorSnapshots();
        var sends = Enumerable.Range(0, 20).Select(i => (long)i * 50).Where(clock.CanSend).ToArray();
        if (!sends.SequenceEqual(new long[] { 0, 200, 400, 600, 800 }) || !clock.CanSend(1850) || clock.CanSend(1850))
            throw new InvalidDataException("Spectator state exceeded 5 Hz or replayed a backlog");
        clock.Reset();
        if (!clock.CanSend(1851)) throw new InvalidDataException("New match missed its first spectator state");
    }

    static async Task CheckRestartAndCancel(Profile host, string store, int port, string owned, string formerPeer, CancellationToken overall)
    {
        int rejectResultWrites = 0, cancelAttempts = 0;
        var rejectForfeit = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        async Task Write(Ditto ditto, JsonObject doc)
        {
            if (Volatile.Read(ref rejectResultWrites) > 0 && doc["matches"] != null)
            {
                rejectForfeit.TrySetResult();
                throw new IOException("Injected unavailable result write");
            }
            if ((string?)doc["status"] == "cancelled" && Interlocked.Increment(ref cancelAttempts) == 1)
                throw new IOException("Injected unavailable cancellation write");
            await TournamentBooth.WriteDocument(ditto, doc);
        }
        using var restored = new TournamentBooth(host, store, port, Write);
        var stage = new CheckStage("reopened booth offering resume", () =>
            $"{Describe(restored)}, needs resume {restored.NeedsResume}, cancellation attempts {Volatile.Read(ref cancelAttempts)}", overall: overall);
        await stage.Until(() => restored.NeedsResume && (string?)restored.View?["id"] == owned);
        if ((string?)restored.View?["hostPeerKey"] != formerPeer)
            throw new InvalidDataException("Booth wrote its new peer key before staff resumed");
        stage.Next("resumed booth advertising its new peer key");
        restored.Action("resume");
        await stage.Until(() => !restored.NeedsResume && (string?)restored.View?["hostPeerKey"] is string key && key != formerPeer);
        stage.Next("resumed booth calling a match");
        restored.Action("next");
        await stage.Until(() => (string?)restored.View?["phase"] == "called");
        stage.Next("injected forfeit write failure");
        Interlocked.Exchange(ref rejectResultWrites, 1);
        restored.Action("forfeit", new() { ["side"] = 1 });
        await stage.Until(() => rejectForfeit.Task.IsCompleted);
        stage.Next("successful cancellation after a failed cancellation write");
        restored.Action("live"); // A queued non-cancellation must not hold up the escape.
        restored.Action("cancel", new() { ["id"] = "different-tournament" });
        restored.Action("cancel");
        await stage.Until(() => Volatile.Read(ref cancelAttempts) >= 2 && restored.View?["id"] == null);
        while (restored.Messages.TryDequeue(out var packet))
            if (packet.TourneyMatch?.Outcome != null) throw new InvalidDataException("Cancelled forfeit was broadcast");
    }

    static async Task CheckRegistrationRestart(Profile profile, string store, int port, string oldPeer, CancellationToken overall)
    {
        string id;
        using (var booth = new TournamentBooth(profile, store, port))
        {
            booth.Action("open", new() { ["format"] = "1v1" });
            var stage = new CheckStage("opening the next registration", () => Describe(booth), overall: overall);
            await stage.Until(() => (string?)booth.View?["status"] == "registration");
            id = (string)booth.View!["id"]!;
        }
        using (var old = MeshSession.Open(store))
        {
            await TournamentBooth.WriteDocument(old, new()
            {
                ["_id"] = new JsonObject { ["eventId"] = "dev", ["tournamentId"] = id },
                ["hostPeerKey"] = oldPeer
            });
        }
        using var reopened = new TournamentBooth(profile, store, port);
        var adoption = new CheckStage("re-adopting the registration under a new peer key", () => Describe(reopened), overall: overall);
        await adoption.Until(() => (string?)reopened.View?["id"] == id && reopened.View?["hostPeerKey"] is { } key && key.ToString() != oldPeer);
        if (reopened.NeedsResume || (string?)reopened.View?["status"] != "registration")
            throw new InvalidDataException("Registration did not reopen under the same tournament ID");
    }
}
