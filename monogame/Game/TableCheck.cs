using System.Net;
using System.Net.Sockets;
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
        using var player = new MeshSession(profile);
        using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(65));
        bool cast = false, accepted = false, ended = false;
        try
        {
            while (!deadline.IsCancellationRequested)
            {
                table.Poll();
                if (table.Players.Count > 0 && !table.Playing) table.StartMatch();
                while (player.Messages.TryDequeue(out var e))
                {
                    if (e.State is { Hand.Count: > 0 } state && !cast)
                    {
                        var card = state.Hand.First();
                        player.Send(new() { Cast = new() { CastId = 1, CardId = card, Target = new() { MonsterIndex = 0 } } });
                        cast = true;
                    }
                    if (e.CastResult is { CastId: 1, Outcome: CastOutcome.Ok })
                    {
                        accepted = true; table.EndMatch(); continue;
                    }
                    if (e.Phase?.Phase == Phase.Results) ended = true;
                    if (e.CastResult is { } refused) throw new InvalidDataException(refused.ToString());
                }
                if (accepted && ended && table.StoredRecords > 0 && profile.Prizes.Count == 1)
                {
                    var code = profile.Prizes[0].Code;
                    var qr = PrizeQr.Encode(code);
                    int width = qr.Width * 4, height = qr.Height * 4;
                    var rgb = new byte[width * height * 3];
                    for (int y = 0; y < height; y++)
                        for (int x = 0; x < width; x++)
                            if (!qr[x / 4, y / 4]) Array.Fill(rgb, (byte)255, (y * width + x) * 3, 3);
                    if (PrizeQr.Decode(rgb, width, height) != code) throw new InvalidDataException("Prize QR did not round trip");
                    using var stats = new EventSession(profile, "claims", Path.Combine(folder.FullName, "booth-query"), $"127.0.0.1:{port}");
                    stats.Queue("lookup", new() { ["method"] = "code", ["query"] = profile.Prizes[0].Code });
                    bool marked = false;
                    while (!deadline.IsCancellationRequested)
                    {
                        var row = stats.View?.AsArray().FirstOrDefault();
                        if (row?["state"]?.ToString() == "CLAIMED") { Console.WriteLine("Raid lookup, streams, seat, hand, authoritative cast, run record and prize claim passed"); return; }
                        if (!marked && row?["state"]?.ToString() == "UNCLAIMED")
                        {
                            stats.Queue("claim", new() { ["record"] = row["record"]!.ToString(), ["hash"] = row["hash"]!.ToString(), ["method"] = "code", ["query"] = profile.Prizes[0].Code }); marked = true;
                        }
                        await Task.Delay(100);
                    }
                    throw new TimeoutException($"Claim: {stats.Message}, {stats.View}");
                }
                await Task.Delay(25);
            }
            throw new TimeoutException($"Table: {table.Status}. Player: {player.Status}. Seats: {table.Players.Count}. Cast: {cast}.");
        }
        finally
        {
            player.Dispose();
            table.Dispose();
            await Task.WhenAll(player.Stopped, table.Stopped);
            folder.Delete(true);
        }
    }
}
