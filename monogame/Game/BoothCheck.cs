using System.Net;
using System.Net.Sockets;
using Runeraid.V1;

namespace RuneRaid;

internal static class BoothCheck
{
    public static async Task Run(int count)
    {
        var dir = Directory.CreateTempSubdirectory("kinbrava-tournament-");
        var phones = new List<EventSession>();
        TournamentBooth? booth = null;
        try
        {
            using var socket = new TcpListener(IPAddress.Loopback, 0);
            socket.Start(); var port = ((IPEndPoint)socket.LocalEndpoint).Port; socket.Stop();
            booth = new(new(), Path.Combine(dir.FullName, "host"), port);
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
                if (corrected && (string?)v?["status"] == "running") { Console.WriteLine($"{format} registration, bracket, fighter links, private hands, forfeit and final correction passed"); return; }
                await Task.Delay(45);
            }
            throw new TimeoutException($"Booth: {booth.Status}, view: {booth.View}, guests: {string.Join("; ", phones.Select(p => p.Message))}, registered {string.Join(',', register)}, hands {string.Join(',', hands)}, live {live}");
        }
        finally { foreach (var p in phones) p.Dispose(); booth?.Dispose(); dir.Delete(true); }
    }
}
