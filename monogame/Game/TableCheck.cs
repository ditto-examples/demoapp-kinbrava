using System.Net;
using System.Net.Sockets;
using System.Text.Json.Nodes;
using Runeraid.V1;

namespace RuneRaid;

internal static class TableCheck
{
    internal static async Task Host()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-booth-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        using var table = new RaidTable(new());
        try
        {
            using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(110));
            while (!deadline.IsCancellationRequested)
            {
                table.Poll();
                if (table.Players.Count > 0 && !table.Playing) table.StartMatch();
                while (table.Messages.TryDequeue(out var packet))
                    if (packet.CastResult?.Outcome == CastOutcome.Ok)
                    {
                        Console.WriteLine($"Accepted remote cast from {table.Players[0]} at {table.Code}");
                        await Task.Delay(700); return;
                    }
                await Task.Delay(25);
            }
            throw new TimeoutException($"Host {table.Code}, {table.Status}, seats {table.Players.Count}");
        }
        finally { table.Dispose(); await table.Stopped; folder.Delete(true); }
    }

    internal static async Task Play(string code)
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-guest-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        using var player = new MeshSession(new() { Code = code, Name = "Desktop Mage", Class = HeroClass.Mage });
        try
        {
            using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(70));
            uint slot = 0; bool welcomed = false, cast = false;
            while (!deadline.IsCancellationRequested)
            {
                while (player.Messages.TryDequeue(out var e))
                {
                    if (e.Welcome is { } welcome) { slot = welcome.Slot; welcomed = true; }
                    if (e.State is { Hand.Count: > 0 } state && welcomed && !cast)
                    {
                        player.Send(new() { Slot = slot, Cast = new() { CastId = 1, CardId = state.Hand[0], Target = new() { MonsterIndex = 0 } } });
                        cast = true;
                    }
                    if (e.CastResult is { CastId: 1, Outcome: CastOutcome.Ok }) { Console.WriteLine($"Joined {code}, received a private hand and cast as seat {slot}"); return; }
                    if (e.JoinRefused != null || e.CastResult != null) throw new InvalidDataException(e.ToString());
                }
                await Task.Delay(20);
            }
            throw new TimeoutException($"Table {code}, {player.Status}, welcome {welcomed}, cast {cast}");
        }
        finally { player.Dispose(); await player.Stopped; folder.Delete(true); }
    }

    public static async Task Run()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-table-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        using var socket = new TcpListener(IPAddress.Loopback, 0);
        socket.Start();
        var port = ((IPEndPoint)socket.LocalEndpoint).Port;
        socket.Stop();
        Environment.SetEnvironmentVariable("RR_TCP_LISTEN", port.ToString());
        Environment.SetEnvironmentVariable("RR_TCP_LISTEN_LOCAL", "1");
        Environment.SetEnvironmentVariable("RR_TCP_CONNECT", $"127.0.0.1:{port}");
        using var table = new RaidTable(new Profile(), Path.Combine(folder.FullName, "booth"));
        var profile = new Profile { Code = table.Code, Class = HeroClass.Mage };
        var player = new MeshSession(profile);
        using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(100));

        async Task<Envelope> WaitForMessage(Func<Envelope, bool> accept, string step)
        {
            while (!deadline.IsCancellationRequested)
            {
                table.Poll();
                while (player.Messages.TryDequeue(out var packet))
                    if (accept(packet)) return packet;
                await Task.Delay(20);
            }
            throw new TimeoutException($"{step}: {player.Status}, {table.Status}");
        }

        async Task WaitForHost(Func<bool> ready, string step)
        {
            while (!deadline.IsCancellationRequested)
            {
                table.Poll();
                if (ready()) return;
                await Task.Delay(20);
            }
            throw new TimeoutException(step);
        }

        try
        {
            await WaitForMessage(e => e.Welcome != null, "first join");
            table.Difficulty = "vote";
            await WaitForMessage(e => e.Phase is { Phase: Phase.Lobby, DifficultySetByHost: false }, "vote mode broadcast");
            player.Send(new() { DifficultyVote = new() { Difficulty = Difficulty.Hard } });
            await WaitForMessage(e => e.Phase?.Difficulty == Difficulty.Hard, "count active vote");
            player.Dispose();
            await WaitForHost(() => table.Players.Count == 0, "remove departed voter");
            if (table.Code.Any(c => !"ACDEFHJKMNPRTUVWXY".Contains(c)) || table.Code.Length != 4)
                throw new InvalidDataException($"Join code {table.Code} is not four code letters");
            table.AddBot(HeroClass.Cleric);
            if (table.Players.Single() != "Bot Cleric") throw new InvalidDataException("Lost local bot identity");
            player = new MeshSession(profile);
            if ((await WaitForMessage(e => e.Welcome != null, "join behind a bot")).Welcome.Slot != 1)
                throw new InvalidDataException("The phone was not seated behind the bot");
            table.RemoveBot();
            // The phone moved down to slot 0 and must be told so.
            await WaitForMessage(e => e.Welcome is { Slot: 0, PlayerCount: 1 }, "re-welcome after a lobby removal");
            await WaitForMessage(e => e.Phase is { Phase: Phase.Lobby, Difficulty: Difficulty.Normal }, "discard departed vote");
            table.Difficulty = "easy";
            await WaitForMessage(e => e.Phase is { Difficulty: Difficulty.Easy, DifficultySetByHost: true }, "fixed difficulty broadcast");

            for (int round = 1; round <= 3; round++)
            {
                table.StartMatch();
                var hand = (await WaitForMessage(e => e.State is { Hand.Count: > 0 }, "private hand")).State.Hand;
                uint card = hand[0];
                async Task Aim(uint id, bool visible)
                {
                    // Unreliable aim packets are normally repeated by the game while dragging.
                    long retry = 0;
                    await WaitForHost(() =>
                    {
                        if (Environment.TickCount64 >= retry)
                        {
                            player.Send(new() { Aim = new() { CardId = id, X = .25f, Y = .75f } });
                            retry = Environment.TickCount64 + 70;
                        }
                        return visible ? table.Reticles.TryGetValue(0, out var aim) && aim.Card == card && aim.X == .25f && aim.Y == .75f
                            : table.Reticles.Count == 0;
                    }, "host aim reticle");
                }
                await Aim(card, true);
                await Aim(0, false);
                var move = new Envelope { Cast = new() { CastId = (uint)round, CardId = card, Target = new() { MonsterIndex = 0 } } };
                player.Send(move);
                player.Send(move.Clone());
                uint barrier = (uint)(100 + round);
                player.Send(new() { Cast = new() { CastId = barrier } });
                var cast = (await WaitForMessage(e => e.CastResult != null, "authoritative cast")).CastResult;
                if (cast.Outcome != CastOutcome.Ok || cast.CastId != (uint)round) throw new InvalidDataException(cast.ToString());
                if ((await WaitForMessage(e => e.CastResult != null, "next distinct cast")).CastResult.CastId != barrier)
                    throw new InvalidDataException("Raid host processed one cast twice");
                await WaitForHost(() => profile.Prizes.Count == round, "player retained this run's code");
                table.EndMatch();
                await WaitForMessage(e => e.Phase?.Phase == Phase.Results, "raid results");
                if (round == 1)
                {
                    var localPrize = profile.Prizes.Single();
                    await WaitForHost(() => player.ResultPrize is { Registered: true } prize && prize.Prize == localPrize,
                        "final results show the current registered prize");
                }
                // Leave the first Results up for the refreshed Hello. After the second, start immediately
                // so a new hash may arrive while the following raid is underway.
                if (round == 1) await WaitForMessage(e => e.Welcome != null, "next claim hash received by the host");
                table.BackToLobby();
            }
            await WaitForHost(() => table.StoredRecords == 3, "persist all three raids");
            if (profile.Prizes.Select(p => p.Hash).Distinct().Count() != 3) throw new InvalidDataException("Duplicate prize hash");

            using var stats = new EventSession(profile, "claims", Path.Combine(folder.FullName, "booth-query"), $"127.0.0.1:{port}");
            using var wallet = new EventSession(profile, "prizes", Path.Combine(folder.FullName, "wallet-peer"), $"127.0.0.1:{port}");
            foreach (var prize in profile.Prizes)
            {
                string? WalletClaim() => (string?)wallet.View?[prize.RunId]?[prize.Hash]?["claim"]?["state"];
                await WaitForHost(() => WalletClaim() == "UNCLAIMED", "sync unclaimed wallet prize");
                var qr = PrizeQr.Encode(prize.Code);
                int width = qr.Width * 4, height = qr.Height * 4;
                var rgb = new byte[width * height * 3];
                for (int y = 0; y < height; y++)
                    for (int x = 0; x < width; x++)
                        if (!qr[x / 4, y / 4]) Array.Fill(rgb, (byte)255, (y * width + x) * 3, 3);
                if (PrizeQr.Decode(rgb, width, height) != prize.Code) throw new InvalidDataException("Prize QR did not round trip");
                stats.Queue("lookup", new() { ["method"] = "code", ["query"] = prize.Code });
                bool marked = false;
                await WaitForHost(() =>
                {
                    var row = stats.View?.AsArray().FirstOrDefault();
                    if (row?["record"]?.ToString() != prize.RunId || row["hash"]?.ToString() != prize.Hash) return false;
                    if (!marked && row["state"]?.ToString() == "UNCLAIMED")
                    {
                        stats.Queue("claim", new() { ["record"] = prize.RunId, ["hash"] = prize.Hash, ["method"] = "code", ["query"] = prize.Code });
                        marked = true;
                    }
                    return marked && row["state"]?.ToString() == "CLAIMED";
                }, "redeem prize for " + prize.RunId);
                await WaitForHost(() => WalletClaim() == "CLAIMED", "wallet observed remote prize redemption");
            }
            Console.WriteLine("Raid lobby votes, aim reticle, authoritative casts and three independently redeemable run prizes passed");
            table.StartMatch();
            var abandoned = (await WaitForMessage(e => e.Phase?.Phase == Phase.Room, "start interrupted raid")).Phase.RunId;
            await WaitForHost(() => profile.CurrentRun == abandoned, "player saved interrupted run identity");
            // Leave before the Results phase would have rotated the player's code.
            player.Dispose();
            table.Dispose();
            await CheckInterruptedPlayer(folder.FullName, port, profile, deadline.Token);
        }
        finally
        {
            player.Dispose();
            table.Dispose();
            await Task.WhenAll(player.Stopped, table.Stopped);
            folder.Delete(true);
        }
    }

    static async Task CheckInterruptedPlayer(string folder, int port, Profile profile, CancellationToken token)
    {
        string abandonedHash = profile.NextHash;
        using var booth = new RaidTable(new Profile(), Path.Combine(folder, "next-booth"));
        using var ditto = MeshSession.Open(Path.Combine(folder, "returning-player"));
        using var relay = new EventRelay(ditto);
        DesktopMesh.Configure(ditto, profile, $"127.0.0.1:{port}");
        DesktopMesh.Player(ditto, profile, "raid");
        ditto.Sync.Start();
        string? boothPeer = null;
        while (boothPeer == null)
        {
            boothPeer = ditto.Presence.Graph.RemotePeers.FirstOrDefault(p =>
                p.PeerMetadata?.GetValueOrDefault("code")?.ToString() == booth.Code).PeerKey;
            if (boothPeer == null) await Task.Delay(40, token);
        }
        // Control when the phone's phase handler runs, so the old Hello seats it at
        // the new host before the phone rotates its hash. Both topics are real Ditto streams.
        var previousHello = profile.Hello;
        using var phone = new MeshSession(ditto, boothPeer, previousHello, false);
        var rules = EventRpc.Shared;
        async Task<Envelope> Read(Func<Envelope, bool> accept)
        {
            while (true)
            {
                token.ThrowIfCancellationRequested();
                booth.Poll();
                while (phone.Messages.TryDequeue(out var packet))
                    if (accept(packet)) return packet;
                await Task.Delay(20, token);
            }
        }
        async Task Refresh(Envelope hello)
        {
            phone.Send(hello);
            await Read(e => e.Welcome != null);
        }
        await Read(e => e.Welcome != null);
        while (booth.Players.SingleOrDefault() != profile.Name)
        {
            booth.Poll();
            await Task.Delay(20, token);
        }
        ditto.Presence.SetPeerMetadataJsonString("{}");
        for (int round = 0; round < 3; round++)
        {
            booth.StartMatch();
            var phase = (await Read(e => e.Phase?.Phase == Phase.Room)).Phase;
            await profile.NotePhase(phase, rules, token);
            string expectedHash = profile.NextHash;
            if (expectedHash == abandonedHash) throw new InvalidDataException("The returning player reused its interrupted run's hash.");
            await Refresh(profile.Hello);
            if (round == 0) await Refresh(previousHello); // Delayed duplicate must not overwrite the replacement.
            if (round == 1)
            {
                profile.BotMode = true;
                await Refresh(profile.Hello);
                profile.BotMode = false;
                await Refresh(profile.Hello);
            }
            booth.EndMatch();
            var end = (await Read(e => e.Phase is { Phase: Phase.Results } f && f.RunId == phase.RunId)).Phase;
            await profile.NotePhase(end, rules, token);
            await Refresh(profile.Hello);
            booth.BackToLobby();

            JsonNode? row = null;
            while (row == null)
            {
                booth.Poll();
                using var records = await ditto.Store.ExecuteAsync("SELECT * FROM runs WHERE _id.runId = :run", new() { ["run"] = phase.RunId });
                row = records.Items.Select(r => JsonNode.Parse(r.JsonString())?["players"]?[profile.HeroId]).FirstOrDefault();
                if (row == null) await Task.Delay(50, token);
            }
            bool bot = round == 1;
            if ((string?)row["characterName"] != profile.Name || (string?)row["deviceCode"] != profile.DeviceId[..4].ToUpperInvariant())
                throw new InvalidDataException("An already seated hero lost its last known name or device code");
            if ((bool?)row["isBot"] != bot || (string?)row["codeHash"] != (bot ? null : expectedHash))
                throw new InvalidDataException($"Incorrect bot/prize eligibility in returning player's round {round + 1}.");
        }
        Console.WriteLine("Interrupted run hash, delayed Hello, sticky bot eligibility and clean following human run passed");
    }
}
