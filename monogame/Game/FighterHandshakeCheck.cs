using System.Net;
using System.Net.Sockets;
using System.Text.Json.Nodes;
using DittoSDK.DataStreams;
using Runeraid.V1;

namespace RuneRaid;

internal static class FighterHandshakeCheck
{
    const string Tournament = "handshake-check", Match = "r1m0";

    // A real called bracket supplies the fighter and spectator roles to the normal EventSession.
    static JsonObject Bracket(Profile fighter, Profile watcher, string hostKey)
    {
        var entrants = new JsonObject();
        string[] players = [EventSession.PlayerId(fighter), "02", EventSession.PlayerId(watcher), "04"];
        foreach (string id in players)
            entrants[id] = new JsonObject { ["name"] = id, ["heroClass"] = "mage", ["portraitId"] = 1L };
        var matches = new JsonObject();
        for (int i = 0; i < 2; i++)
            matches[$"r1m{i}"] = new JsonObject
            {
                ["round"] = 1L, ["index"] = (long)i, ["status"] = i == 0 ? "called" : "pending",
                ["teamA"] = players[2 * i], ["teamB"] = players[2 * i + 1], ["feedsMatch"] = "r2m0"
            };
        matches["r2m0"] = new JsonObject { ["round"] = 2L, ["index"] = 0L, ["status"] = "pending" };
        var rules = JsonNode.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Assets", "balance.json")))!["version"];
        return new JsonObject
        {
            ["_id"] = new JsonObject { ["eventId"] = "dev", ["tournamentId"] = Tournament },
            ["v"] = 1L, ["format"] = "1v1", ["rules"] = rules!.DeepClone(), ["protocol"] = 13L,
            ["hostPeerKey"] = hostKey, ["hostName"] = "Test booth", ["status"] = "running",
            ["seed"] = 1L, ["createdAt"] = 1L, ["startedAt"] = 1L, ["entrants"] = entrants, ["matches"] = matches
        };
    }

    public static async Task Run(string directory, CancellationToken overall)
    {
        using var socket = new TcpListener(IPAddress.Loopback, 0);
        socket.Start();
        int port = ((IPEndPoint)socket.LocalEndpoint).Port;
        socket.Stop();
        string connect = $"127.0.0.1:{port}";
        var profile = new Profile();
        var spectator = new Profile();
        using var db = MeshSession.Open(Path.Combine(directory, "handshake-host"));
        DesktopMesh.Configure(db, new Profile(), listen: port, loopback: true);
        using var events = new EventRelay(db);
        using var booth = new BoothStreams(db);
        db.Sync.Start();
        await TournamentBooth.WriteDocument(db, Bracket(profile, spectator, db.Presence.Graph.LocalPeer.PeerKey));
        using var fighter = new EventSession(profile, "tournament", Path.Combine(directory, "handshake-fighter"), connect);
        using var watcher = new EventSession(spectator, "tournament", Path.Combine(directory, "handshake-watcher"), connect);
        fighter.Select(Tournament);
        watcher.Watch();
        watcher.Select(Tournament);
        string? fighterPeer = null, watcherPeer = null;
        DittoDataStream? firstStream = null;
        int hellos = 0, ready = 0, fighterPings = 0, watcherHellos = 0;

        void Welcome(string peer, TourneyRole role, string match) =>
            booth.Transmit(peer, "rr_ctrl", new() { TourneyWelcome = new() { Role = role, MatchId = match, Slot = 0 } });
        void Phase(TourneyPhase phase, bool acknowledged = false, string match = Match)
        {
            var packet = new TourneyMatch { MatchId = match, Phase = phase };
            packet.Seats.Add(new TourneySeat { Slot = 0, PlayerId = profile.Hello.Hello.PlayerId, Ready = acknowledged });
            packet.Seats.Add(new TourneySeat { Slot = 1, PlayerId = Google.Protobuf.ByteString.CopyFrom([2]), Ready = true });
            booth.Transmit(fighterPeer!, "rr_ctrl", new() { TourneyMatch = packet });
        }
        void Pump()
        {
            foreach (var p in booth.Drain())
            {
                if (p.Message.Ping is { } ping)
                {
                    booth.Transmit(p.Peer, p.Topic, new() { Pong = new() { ClientTimeMs = ping.ClientTimeMs } });
                    if (p.Peer == fighterPeer && p.Topic == "rr_ctrl") fighterPings++;
                }
                if (p.Topic != "rr_ctrl") continue;
                if (p.Message.TourneyHello is { } hello)
                {
                    if (hello.PlayerId.Equals(profile.Hello.Hello.PlayerId))
                    {
                        firstStream ??= p.Stream;
                        if (firstStream != p.Stream || hello.Watch || hello.TournamentId != Tournament)
                            throw new InvalidDataException("Fighter switched control streams or roles during the handshake");
                        fighterPeer = p.Peer;
                        hellos++;
                    }
                    else if (hello.PlayerId.Equals(spectator.Hello.Hello.PlayerId) && hello.Watch)
                    {
                        watcherPeer = p.Peer;
                        watcherHellos++;
                        Welcome(p.Peer, TourneyRole.Spectator, Match);
                    }
                }
                if (p.Message.TourneyReady is { } r)
                {
                    if (p.Peer == watcherPeer || p.Peer != fighterPeer || r.MatchId != Match)
                        throw new InvalidDataException("Unexpected READY sender or match");
                    ready++;
                }
            }
        }
        var stage = new CheckStage("connecting fighter and spectator", () =>
            $"fighter={fighter.View?["status"]} watcher={watcher.View?["status"]} HELLO={hellos}/{watcherHellos} READY={ready} pings={fighterPings}",
            45, overall);
        async Task Until(Func<bool> reached) =>
            await stage.Until(() => { Pump(); return reached(); });
        async Task Quiet(string name)
        {
            stage.Next(name, 8);
            int expectedReady = ready, expectedHellos = hellos;
            long end = Environment.TickCount64 + 3200;
            await Until(() =>
            {
                if (ready != expectedReady || hellos != expectedHellos)
                    throw new InvalidDataException($"Unexpected retry during {name}");
                return Environment.TickCount64 >= end;
            });
        }

        await Until(() => hellos > 0 && watcherHellos > 0);
        stage.Next("active fighter retry after a lost welcome", 10);
        int seen = hellos;
        await Until(() => hellos > seen && fighterPings > 0);
        foreach (var role in new[] { TourneyRole.Linked, TourneyRole.Fighter })
        {
            stage.Next($"fighter retry after {role} welcome for another match", 10);
            seen = hellos;
            Welcome(fighterPeer!, role, "other-match");
            await Until(() => hellos > seen);
            if (ready != 0) throw new InvalidDataException("READY preceded a matching fighter welcome");
        }

        stage.Next("first READY after a matching welcome", 10);
        Welcome(fighterPeer!, TourneyRole.Fighter, Match);
        Phase(TourneyPhase.Called);
        await Until(() => ready > 0);
        stage.Next("replacement for a lost READY", 10);
        int previous = ready;
        await Until(() => ready > previous);
        stage.Next("READY after an unrelated acknowledgement", 10);
        Phase(TourneyPhase.Called, true, "other-match");
        previous = ready;
        await Until(() => ready > previous);
        Phase(TourneyPhase.Called, true);
        Phase(TourneyPhase.Called); // A delayed unready snapshot cannot revoke this acknowledgement.
        await Quiet("acknowledged fighter");

        foreach (var stop in new[] { TourneyPhase.Countdown, TourneyPhase.Live, TourneyPhase.Finished, TourneyPhase.Replay })
        {
            stage.Next($"new call before {stop}", 10);
            Welcome(fighterPeer!, TourneyRole.Fighter, Match);
            Phase(TourneyPhase.Called);
            previous = ready;
            await Until(() => ready > previous);
            Phase(stop);
            Phase(TourneyPhase.Called); // A fresh welcome distinguishes a restart using the same match id.
            await Quiet(stop.ToString());
        }
        Console.WriteLine("A called fighter recovered missing HELLO and READY exchanges on a healthy stream; acknowledgements, phase changes and spectator role passed");
    }
}
