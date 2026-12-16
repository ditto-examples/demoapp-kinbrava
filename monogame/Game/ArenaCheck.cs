using System.Net;
using System.Net.Sockets;
using System.Text.Json.Nodes;
using Runeraid.V1;

namespace RuneRaid;

internal static class ArenaCheck
{
    public static async Task Run(bool finish = false, bool checkStores = true)
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-arena-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        try
        {
            await CheckAwardRecovery();
            await CheckProvisionalAward();
            if (checkStores) await CheckOfflineStores();
            using var listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start(); int port = ((IPEndPoint)listener.LocalEndpoint).Port; listener.Stop();
            using var a = new ArenaSession(new() { Class = HeroClass.Mage, Name = "Mage" }, Path.Combine(folder.FullName, "a"), port: port);
            using var b = new ArenaSession(new() { Class = HeroClass.Cleric, Name = "Cleric" }, Path.Combine(folder.FullName, "b"), connect: $"127.0.0.1:{port}");
            a.Choose("");
            bool joined = false, landed = false, defended = false;
            int? winner = null, otherWinner = null;
            uint cast = 0;
            long next = 0;
            string Diagnostic() => $"Arena {a.MatchId}/{b.MatchId}, status {a.Status}/{b.Status}, casts {cast}, " +
                $"landed {landed}, defended {defended}, winners {winner}/{otherWinner}, records {a.ResultPublished}/{b.ResultPublished}";
            using var matchDeadline = new CancellationTokenSource(TimeSpan.FromSeconds(finish ? 220 : 60));
            var stage = new CheckStage("discovering the Arena listing", Diagnostic, overall: matchDeadline.Token);
            bool fighting = false, awaitingPublication = false;
            while (true)
            {
                stage.CheckTime();
                if (!joined && a.MatchId.Length > 0 && b.Listings.Any(l => l.Id == a.MatchId))
                {
                    stage.Next("Arena connection, countdown and first private hand");
                    b.Choose(a.MatchId); joined = true;
                }
                while (a.Messages.TryDequeue(out var e))
                {
                    if (e.TourneyState is { Hand.Count: > 0 } state && Environment.TickCount64 >= next)
                    {
                        if (!fighting)
                        {
                            stage.Next(finish ? "both Arena peers finishing the match" : "defender-resolved Arena damage",
                                finish ? 220 : 60);
                            fighting = true;
                        }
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
                if (finish && !awaitingPublication && winner.HasValue && otherWinner.HasValue)
                {
                    stage.Next("publishing both Arena records");
                    awaitingPublication = true;
                }
                if (finish && winner.HasValue && otherWinner.HasValue && a.ResultPublished && b.ResultPublished)
                {
                    if (!landed || !defended || winner == otherWinner && winner != -1) throw new InvalidDataException("Peers disagree on result");
                    Console.WriteLine("Both Arena peers confirmed the result and saved their records"); return;
                }
                if (!finish && landed && defended) { Console.WriteLine("Arena lobby, peer clock, private hands and defender-resolved damage passed"); return; }
                await Task.Delay(30);
            }
        }
        finally { folder.Delete(true); }
    }
    static async Task CheckOfflineStores()
    {
        var profile = new Profile { Name = "Store keeper", Transport = "none" };
        var rules = EventRpc.Shared;
        var award = await rules.Call(new() { ["action"] = "code" }, CancellationToken.None);
        string code = (string)award["code"]!, hash = (string)award["hash"]!;
        var result = new JsonObject
        {
            ["_id"] = new JsonObject { ["matchId"] = "OLD1", ["heroId"] = profile.HeroId },
            ["v"] = 1L, ["playedAtMs"] = 1234L, ["deviceCode"] = "DESK",
            ["characterName"] = profile.Name, ["classId"] = "mage", ["portraitId"] = 1L,
            ["opponent"] = new JsonObject { ["heroId"] = "other", ["deviceCode"] = "OTHR",
                ["characterName"] = "Opponent", ["classId"] = "rogue", ["portraitId"] = 2L },
            ["outcome"] = "win", ["hpLeft"] = 40L, ["damageDealt"] = 75L, ["hasBots"] = false, ["codeHash"] = hash
        };
        async Task Write(DittoSDK.Ditto db, string collection, JsonObject document)
        {
            using var saved = await db.Store.ExecuteAsync($"INSERT INTO {collection} DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
                new() { ["doc"] = Documents.Value(document)! });
        }
        using (var old = MeshSession.OpenStore(Path.Combine(Profile.Folder, "arena")))
        {
            await Write(old, "arenaResults", result);
            await Write(old, "claims", new() { ["_id"] = new JsonObject { ["codeHash"] = hash, ["hostCode"] = "DESK" },
                ["v"] = 1L, ["kind"] = "arena", ["recordId"] = "OLD1", ["claimedAtMs"] = 1235L });
        }
        using (var main = MeshSession.OpenStore(MeshSession.StoreFolder))
        {
            var provisional = result.DeepClone().AsObject();
            provisional["codeHash"] = null; provisional["outcome"] = "draw";
            await Write(main, "arenaResults", provisional);
        }
        var next = result.DeepClone().AsObject();
        next["_id"]!["matchId"] = "NEW1"; next["codeHash"] = null;
        ArenaOutbox.Stage(profile, "NEW1", null, next, new() { ["_id"] = new JsonObject { ["eventId"] = "dev", ["matchId"] = "NEW1" }, ["status"] = "done" });
        using (var arena = new ArenaSession(profile))
        {
            var open = new CheckStage("opening Arena with the migrated records", () => $"Arena status: {arena.Status}", 20);
            await open.Until(() => arena.Status.StartsWith("Choose an opponent", StringComparison.Ordinal));
        }
        using (var claims = new EventSession(profile, "claims"))
        {
            claims.Queue("lookup", new() { ["method"] = "code", ["query"] = code });
            var lookup = new CheckStage("offline lookup of the migrated claim", () =>
                $"Claims rows: {claims.View?.AsArray().Count}, first state: {claims.View?.AsArray().FirstOrDefault()?["state"]}", 20);
            await lookup.Until(() => claims.View?.AsArray().FirstOrDefault()?["state"]?.ToString() == "CLAIMED");
        }
        profile.EventEnabled = true;
        profile.EventName = "Another event";
        using (var board = new EventSession(profile, "leaderboard"))
        {
            var ranking = new CheckStage("offline leaderboard showing both Arena wins", () =>
                $"Arena ranking rows: {board.View?["arena"]?.AsArray().Count}, first wins: {board.View?["arena"]?.AsArray().FirstOrDefault()?["wins"]}", 20);
            await ranking.Until(() => board.View?["arena"] is JsonArray { Count: 0 });
            board.AllTime = true;
            await ranking.Until(() => (int?)board.View?["arena"]?.AsArray().FirstOrDefault()?["wins"] == 2);
            var unchanged = board.View;
            await Task.Delay(1100); // More than three intervals of the former full-store poll.
            if (!ReferenceEquals(board.View, unchanged)) throw new InvalidDataException("Idle leaderboard recomputed unchanged records");
            board.AllTime = false;
            await ranking.Until(() => board.View?["arena"] is JsonArray { Count: 0 });
        }
        Console.WriteLine("Offline leaderboard and claims recovered the prior Arena award and saw the new Arena result");
    }
    static async Task CheckAwardRecovery()
    {
        var profile = new Profile();
        profile.Save();
        var prize = new PrizeCode("TEST", "RR-SAMPLE", "sample-hash", profile.HeroId);
        var result = new JsonObject { ["codeHash"] = prize.Hash };
        var match = new JsonObject { ["status"] = "done" };
        ArenaOutbox.Stage(profile, prize.RunId, prize, result, match);

        // The last good backup predates the award. The ready outbox still owns its cleartext.
        File.WriteAllText(Path.Combine(Profile.Folder, "desktop.json"), "{");
        var backup = Profile.Load();
        if (backup.DeviceId != profile.DeviceId || backup.Prizes.Single() != prize || Profile.Load().Prizes.Single() != prize)
            throw new InvalidDataException("Backup recovery lost a queued Arena prize");

        // A process interruption after journalling, before copying the prize into the profile.
        var ready = Directory.GetFiles(Path.Combine(Profile.Folder, "arena-outbox"), "*.json", SearchOption.AllDirectories).Single();
        File.Move(ready, Path.ChangeExtension(ready, ".pending"));
        var otherProfile = new Profile();
        ArenaOutbox.RestorePrizes(otherProfile);
        if (otherProfile.Prizes.Count != 0) throw new InvalidDataException("Award restored onto another device");
        var restarted = new Profile { DeviceId = profile.DeviceId, HeroId = Guid.NewGuid().ToString() };
        ArenaOutbox.RestorePrizes(restarted);
        if (restarted.Prizes.Single() != prize) throw new InvalidDataException("Lost the original hero's Arena prize");

        var attempts = new List<string>();
        Task Write(string collection, JsonObject doc)
        {
            attempts.Add(collection);
            var expected = collection == "arenaResults" ? result : match;
            if (!JsonNode.DeepEquals(expected, doc)) throw new InvalidDataException("Arena result changed on retry");
            if (attempts.Count == 2) throw new IOException("simulated second write failure");
            return Task.CompletedTask;
        }
        if (await ArenaOutbox.Publish(restarted, Write) || !await ArenaOutbox.Publish(restarted, Write))
            throw new InvalidDataException("Interrupted Arena award did not recover");
        await ArenaOutbox.Publish(restarted, Write);
        if (!attempts.SequenceEqual(new[] { "arenaResults", "arenaMatches", "arenaResults", "arenaMatches" }))
            throw new InvalidDataException("Arena award replay did not finish exactly once");
        Console.WriteLine("Interrupted Arena reward restored its original prize and retried both documents");
    }

    static async Task CheckProvisionalAward()
    {
        var profile = new Profile();
        var prize = new PrizeCode("LATE", "RR-LATE", "confirmed-hash", profile.HeroId);
        var id = new JsonObject { ["matchId"] = prize.RunId, ["heroId"] = profile.HeroId };
        var provisional = new JsonObject { ["_id"] = id.DeepClone(), ["outcome"] = "draw", ["codeHash"] = null };
        var confirmed = new JsonObject { ["_id"] = id.DeepClone(), ["outcome"] = "win", ["codeHash"] = prize.Hash };
        var match = new JsonObject { ["_id"] = prize.RunId, ["confirmed"] = false };
        ArenaOutbox.Stage(profile, prize.RunId, null, provisional, match, confirmed: false);
        JsonObject? attendance = null;
        var sent = await ArenaOutbox.Publish(profile, (collection, doc) =>
        {
            if (collection == "arenaMatches") throw new IOException("simulated interrupted provisional write");
            attendance = doc;
            return Task.CompletedTask;
        });
        if (sent || profile.Prizes.Count != 0 || !JsonNode.DeepEquals(attendance, provisional))
            throw new InvalidDataException("Unconfirmed Arena attendance awarded a prize or failed to publish");

        match["confirmed"] = true;
        ArenaOutbox.Stage(profile, prize.RunId, prize, confirmed, match);
        var reloaded = Profile.Load();
        // Delayed duplicates cannot downgrade the queued result or mint a second prize.
        ArenaOutbox.Stage(reloaded, prize.RunId, null, provisional, new(), confirmed: false);
        ArenaOutbox.Stage(reloaded, prize.RunId, prize with { Code = "unexpected" }, confirmed, match);
        int writes = 0;
        sent = await ArenaOutbox.Publish(reloaded, (collection, doc) =>
        {
            writes++;
            if (!JsonNode.DeepEquals(doc, collection == "arenaResults" ? confirmed : match))
                throw new InvalidDataException("A stale provisional Arena result overwrote the confirmed result");
            return Task.CompletedTask;
        });
        if (!sent || writes != 2 || reloaded.Prizes.Single() != prize)
            throw new InvalidDataException("The late Arena confirmation failed to replace provisional attendance");
        Console.WriteLine("Late Arena confirmation replaced no-code attendance and retained one prize");
    }

}
