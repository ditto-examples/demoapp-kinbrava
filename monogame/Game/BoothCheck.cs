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
        CheckSpectatorCadence();
        var dir = Directory.CreateTempSubdirectory("kinbrava-tournament-");
        var phones = new List<EventSession>();
        TournamentBooth? booth = null;
        try
        {
            using var socket = new TcpListener(IPAddress.Loopback, 0);
            socket.Start(); var port = ((IPEndPoint)socket.LocalEndpoint).Port; socket.Stop();
            var hostProfile = new Profile();
            string hostStore = Path.Combine(dir.FullName, "host");
            const string formerPeer = "former-booth-peer";
            async Task WriteBeforeRestart(Ditto ditto, JsonObject doc)
            {
                // Simulate a saved bracket advertised by a previous process. Reopening the native store may also rotate the key.
                if ((string?)doc["status"] == "running" && doc.ContainsKey("champion"))
                    doc["hostPeerKey"] = formerPeer;
                await TournamentBooth.WriteDocument(ditto, doc);
            }
            booth = new(hostProfile, hostStore, port, WriteBeforeRestart);
            var format = count == 2 ? "1v1" : "2v2";
            booth.Action("open", new() { ["format"] = format });
            for (int i = 0; i < count; i++) phones.Add(new EventSession(new() { Name = $"Hero {i + 1}", Class = (HeroClass)(i + 1) }, "tournament", Path.Combine(dir.FullName, i.ToString()), $"127.0.0.1:{port}"));
            var catalog = new Catalog(Path.Combine(AppContext.BaseDirectory, "Assets", "balance.json"));
            uint? mySlot = null;
            var register = new bool[count]; var hands = new bool[count];
            bool started = false, called = false, live = false, cast = false, acknowledged = false, forfeit = false, corrected = false;
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(90));
            string last = "";
            while (!timeout.IsCancellationRequested)
            {
                var v = booth.View;
                var id = (string?)v?["id"];
                string progress = $"{v?["status"]} {v?["phase"]} {v?["board"]?["countLine"]} {booth.Status} {string.Join("|", phones.Select(p => p.Message))}";
                if (progress != last) { Console.WriteLine(progress); last = progress; }
                for (int i = 0; i < count; i++)
                {
                    var phone = phones[i];
                    if (id != null && phone.SelectedId == "" && phone.View?["lobby"]?.AsArray().Any(x => (string?)x?["tournamentId"] == id) == true) phone.Select(id);
                    if (!register[i] && (bool?)phone.View?["mine"]?[count == 2 ? "canRegister" : "canPlaySolo"] == true)
                    { phone.Queue(count == 2 ? "register" : "solo"); register[i] = true; }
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
                                    phone.Send(new() { TourneyCast = new() { CardId = card, CastId = 42, TargetSlot = opponent } });
                                    cast = true;
                                }
                            }
                        }
                        if (e.TourneyCastResult is { CastId: 42 } result)
                        {
                            if (result.Status != TourneyCastStatus.TourneyCastOk) throw new InvalidDataException(result.ToString());
                            acknowledged = true;
                        }
                    }
                }
                if (!started && (bool?)v?["board"]?["canStart"] == true && v["board"]!["rows"]!.AsArray().Count == count)
                { booth.Action("start"); started = true; }
                if (!called && (string?)v?["status"] == "running") { booth.Action("next"); called = true; }
                if (!live && (string?)v?["phase"] == "called" && booth.AllReady) { booth.Action("live"); live = true; }
                if (!forfeit && acknowledged && hands.All(x => x)) { booth.Action("forfeit", new() { ["side"] = 1 }); forfeit = true; }
                if ((string?)v?["status"] == "done" && !corrected)
                { string final = v["corrections"]!.AsObject().First().Key; booth.Action("correct", new() { ["match"] = final, ["side"] = -1 }); corrected = true; }
                if (corrected && (string?)v?["status"] == "running") {
                    if ((string?)v["hostPeerKey"] != formerPeer) throw new InvalidDataException("Correction did not simulate an old peer key");
                    string owned = (string)v["id"]!;
                    booth.Dispose(); booth = null;
                    await CheckRestartAndCancel(hostProfile, hostStore, port, owned, formerPeer, timeout.Token);
                    await CheckRegistrationRestart(hostProfile, hostStore, port, formerPeer, timeout.Token);
                    Console.WriteLine($"{format} registration, bracket, fighter links, private hands, forfeit, correction, restart and cancellation recovery passed");
                    return;
                }
                await Task.Delay(45);
            }
            throw new TimeoutException($"Booth: {booth.Status}, view: {booth.View}, guests: {string.Join("; ", phones.Select(p => p.Message))}, registered {string.Join(',', register)}, hands {string.Join(',', hands)}, live {live}");
        }
        finally { foreach (var p in phones) p.Dispose(); booth?.Dispose(); dir.Delete(true); }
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

    static async Task CheckRestartAndCancel(Profile host, string store, int port, string owned, string formerPeer, CancellationToken token)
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
        async Task Until(Func<bool> condition)
        {
            while (!condition()) await Task.Delay(30, token);
        }
        await Until(() => restored.NeedsResume && (string?)restored.View?["id"] == owned);
        if ((string?)restored.View?["hostPeerKey"] != formerPeer)
            throw new InvalidDataException("Booth wrote its new peer key before staff resumed");
        restored.Action("resume");
        await Until(() => !restored.NeedsResume && (string?)restored.View?["hostPeerKey"] is string key && key != formerPeer);
        restored.Action("next");
        await Until(() => (string?)restored.View?["phase"] == "called");
        Interlocked.Exchange(ref rejectResultWrites, 1);
        restored.Action("forfeit", new() { ["side"] = 1 });
        await rejectForfeit.Task.WaitAsync(token);
        restored.Action("live"); // A queued non-cancellation must not hold up the escape.
        restored.Action("cancel", new() { ["id"] = "different-tournament" });
        restored.Action("cancel");
        await Until(() => Volatile.Read(ref cancelAttempts) >= 2 && restored.View?["id"] == null);
        while (restored.Messages.TryDequeue(out var packet))
            if (packet.TourneyMatch?.Outcome != null) throw new InvalidDataException("Cancelled forfeit was broadcast");
    }

    static async Task CheckRegistrationRestart(Profile profile, string store, int port, string oldPeer, CancellationToken token)
    {
        string id;
        using (var booth = new TournamentBooth(profile, store, port))
        {
            booth.Action("open", new() { ["format"] = "1v1" });
            while ((string?)booth.View?["status"] != "registration") await Task.Delay(30, token);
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
        while ((string?)reopened.View?["id"] != id || (string?)reopened.View?["hostPeerKey"] == oldPeer)
            await Task.Delay(30, token);
        if (reopened.NeedsResume || (string?)reopened.View?["status"] != "registration")
            throw new InvalidDataException("Registration did not reopen under the same tournament ID");
    }
}
