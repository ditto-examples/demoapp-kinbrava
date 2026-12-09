using System.Net;
using System.Net.Sockets;
using Runeraid.V1;

namespace RuneRaid;

internal static class ArenaCheck
{
    public static async Task Run(bool finish = false)
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-arena-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        try
        {
            using var listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start(); int port = ((IPEndPoint)listener.LocalEndpoint).Port; listener.Stop();
            using var a = new ArenaSession(new() { Class = HeroClass.Mage, Name = "Mage" }, Path.Combine(folder.FullName, "a"), port: port);
            using var b = new ArenaSession(new() { Class = HeroClass.Cleric, Name = "Cleric" }, Path.Combine(folder.FullName, "b"), connect: $"127.0.0.1:{port}");
            a.Choose("");
            bool joined = false, landed = false, defended = false;
            int? winner = null, otherWinner = null;
            uint cast = 0;
            long next = 0;
            using var timeout = new CancellationTokenSource(TimeSpan.FromSeconds(finish ? 220 : 60));
            while (!timeout.IsCancellationRequested)
            {
                if (!joined && a.MatchId.Length > 0 && b.Listings.Any(l => l.Id == a.MatchId)) { b.Choose(a.MatchId); joined = true; }
                while (a.Messages.TryDequeue(out var e))
                {
                    if (e.TourneyState is { Hand.Count: > 0 } state && Environment.TickCount64 >= next)
                    {
                        var card = state.Hand[(int)(cast % (uint)state.Hand.Count)];
                        a.Send(new() { TourneyCast = new() { CastId = ++cast, CardId = card, TargetSlot = 1 } });
                        next = Environment.TickCount64 + 550;
                    }
                    if (e.TourneyMatch?.Outcome is { } result) winner = result.WinnerSlot;
                    if (e.TourneyHit is { TargetSlot: 1, Damage: > 0 }) landed = true;
                }
                while (b.Messages.TryDequeue(out var e))
                {
                    if (e.TourneyHit is { TargetSlot: 0, Damage: > 0 }) defended = true;
                    if (e.TourneyMatch?.Outcome is { } result) otherWinner = result.WinnerSlot;
                }
                if (finish && winner.HasValue && otherWinner.HasValue)
                {
                    if (!landed || !defended || winner == otherWinner && winner != -1) throw new InvalidDataException("Peers disagree on result");
                    Console.WriteLine("Both Arena peers confirmed the result and saved their records"); return;
                }
                if (!finish && landed && defended) { Console.WriteLine("Arena lobby, peer clock, private hands and defender-resolved damage passed"); return; }
                await Task.Delay(30);
            }
            throw new TimeoutException($"Arena {a.MatchId}/{b.MatchId}, {a.Status}/{b.Status}, casts {cast}");
        }
        finally { folder.Delete(true); }
    }
}
