using System.Collections.Concurrent;
using System.Text.Json.Nodes;
using DittoSDK;
using DittoSDK.DataStreams;
using DittoSDK.Transport;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal sealed record ArenaListing(string Id, string Name);
internal sealed record ArenaFighter(string Name, string Class, int Portrait);

// Observe the same match documents as the phones. The smaller peer key opens both topics.
internal sealed class ArenaSession : Session
{
    readonly CancellationTokenSource stop = new();
    readonly ConcurrentQueue<string> choices = new();
    readonly ConcurrentQueue<Envelope> inputs = new();
    readonly Task worker;
    readonly Profile profile;
    readonly int version;
    readonly string storage;
    readonly string? connect;
    readonly int port;
    public volatile ArenaListing[] Listings = [];
    public volatile int Seed;
    public volatile ArenaFighter? Opponent;
    public volatile string MatchId = "";
    internal volatile bool ResultPublished;
    // The worker owns the live hero. Publish only the card IDs the bot must skip.
    internal volatile uint[] BotUnavailable = [];
    // The result's prize code, shown once a synced Arena record holds its hash (Swift ClaimCodeCard).
    volatile RaidPrizeView? resultPrize;
    internal RaidPrizeView? ResultPrize { get => resultPrize; set => resultPrize = value; }

    public ArenaSession(Profile profile, string? storage = null, string? connect = null, int port = 0)
    {
        this.profile = profile;
        this.storage = storage ?? MeshSession.StoreFolder;
        this.connect = connect ?? Environment.GetEnvironmentVariable("RR_TCP_CONNECT");
        this.port = port;
        version = (int)JsonNode.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Assets", "balance.json")))!["version"]!;
        worker = Task.Run(Run);
    }

    public void Choose(string id) => choices.Enqueue(id);
    // Waiting for an opponent, counting down or live: Cancel or the result are the ways out (Swift canGoBack).
    internal override bool HoldsSeat => MatchId.Length > 0 && !worker.IsCompleted;
    public override void Send(Envelope e) => inputs.Enqueue(e);
    public override void Dispose() => DisposeAsync().AsTask().GetAwaiter().GetResult();
    public override ValueTask DisposeAsync() => SessionShutdown.StopAsync(stop, worker);

    async Task Run()
    {
        try
        {
            using var ditto = MeshSession.Open(storage);
            using var relay = new EventRelay(ditto);
            DesktopMesh.Player(ditto, profile, "arena");
            DesktopMesh.Configure(ditto, profile, connect, port, true);
            ditto.Sync.Start();
            await ArenaOutbox.Publish(profile, ditto);
            var key = ditto.Presence.Graph.LocalPeer.PeerKey;
            var player = EventSession.PlayerId(profile);
            Dictionary<string, object> entry = new()
            {
                [player] = new
                {
                    name = profile.Name,
                    portraitId = profile.Portrait,
                    peerKey = key,
                    heroClass = profile.ClassId,
                    team = 0,
                    protocol = 14
                }
            };
            const string select = "SELECT * FROM arenaMatches WHERE _id.eventId = :eventId";
            Dictionary<string, object> args = new() { ["eventId"] = "dev" };
            using var sub = ditto.Sync.RegisterSubscription(select, args);
            async Task Write(Dictionary<string, object> doc)
            {
                doc["_id"] = new { eventId = "dev", matchId = MatchId };
                using var result = await ditto.Store.ExecuteAsync("INSERT INTO arenaMatches DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", new() { ["doc"] = doc });
            }
            bool created = false;
            try
            {
                while (!stop.IsCancellationRequested)
                {
                    using var query = await ditto.Store.ExecuteAsync(select, args);
                    var docs = query.Items.Select(row => SafeJson.Parse(row.JsonString())).ToList();
                    var reachable = ditto.Presence.Graph.RemotePeers.Select(peer => peer.PeerKey).ToHashSet();
                    Listings = ParseListings(docs, version, player, reachable);
                    if (MatchId == "" && choices.TryDequeue(out var choice))
                    {
                        created = choice == "";
                        if (created)
                        {
                            MatchId = string.Concat(Enumerable.Range(0, 4).Select(_ => "ACDEFHJKMNPRTUVWXY"[Random.Shared.Next("ACDEFHJKMNPRTUVWXY".Length)]));
                            await Write(new()
                            {
                                ["format"] = "1v1",
                                ["status"] = "lobby",
                                ["seed"] = Random.Shared.Next(1, 1000001),
                                ["rules"] = version,
                                ["createdAt"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                                ["players"] = entry
                            });
                        }
                        else if (Listings.Any(l => l.Id == choice)) { MatchId = choice; await Write(new() { ["players"] = entry }); }
                    }
                    var doc = MatchId == "" ? null : docs.FirstOrDefault(d => MatchIdOf(d) == MatchId);
                    if (Rival(doc, player) is { } rival)
                    {
                        Seed = SafeJson.Int(doc, "seed") ?? 0;
                        if (rival.Protocol != 14 || SafeJson.Int(doc, "rules") != version) { status = "Different game version"; return; }
                        if (created) await Write(new() { ["status"] = "live" });
                        Opponent = rival.Fighter;
                        await Fight(ditto, rival.Peer, (bool)GameRules.Call(new { op = "iConnect", myPeerKey = key, theirPeerKey = rival.Peer }), Write, player, rival.Id);
                        return;
                    }
                    status = MatchId == "" ? "Choose an opponent" : $"Waiting for an opponent   ·   {MatchId}";
                    await Task.Delay(200, stop.Token);
                }
            }
            finally { if (MatchId != "" && created && Opponent == null) await Write(new() { ["status"] = "cancelled" }); }
        }
        catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
        catch (Exception e) { status = e.Message; }
    }

    internal sealed record ArenaRival(string Id, string Peer, ArenaFighter Fighter, int? Protocol);

    static string? MatchIdOf(JsonNode? doc) => SafeJson.String(SafeJson.Object(doc, "_id"), "matchId");

    // Open 1v1 lobbies with one reachable player of this protocol and rules version. Rows of the wrong shape are skipped.
    internal static ArenaListing[] ParseListings(IEnumerable<JsonNode?> docs, int version, string player, IReadOnlySet<string> reachable) =>
        docs.Where(d => MatchIdOf(d) != null && SafeJson.String(d, "status") == "lobby" && (SafeJson.String(d, "format") is null or "1v1") &&
                SafeJson.Int(d, "rules") == version &&
                SafeJson.Object(d, "players") is { Count: 1 } p && !p.ContainsKey(player) && p.First().Value is JsonObject host &&
                SafeJson.Int(host, "protocol") == 14 && SafeJson.String(host, "peerKey") is { } peer && reachable.Contains(peer))
            .Select(d => new ArenaListing(MatchIdOf(d)!, SafeJson.String(SafeJson.Object(d, "players")!.First().Value, "name") ?? "Hero")).ToArray();

    // ArenaClient.swift: the first other player (by id) with a string peer key; Swift's defaults for the rest.
    internal static ArenaRival? Rival(JsonNode? doc, string player) =>
        SafeJson.Object(doc, "players") is { Count: >= 2 } players
            ? players.OrderBy(k => k.Key, StringComparer.Ordinal)
                .Where(k => k.Key != player && k.Value is JsonObject && SafeJson.String(k.Value, "peerKey") != null)
                .Select(k => new ArenaRival(k.Key, SafeJson.String(k.Value, "peerKey")!,
                    new(SafeJson.String(k.Value, "name") ?? "?", SafeJson.String(k.Value, "heroClass") ?? "warrior", SafeJson.Int(k.Value, "portraitId") ?? 1),
                    SafeJson.Int(k.Value, "protocol")))
                .FirstOrDefault()
            : null;

    // The opponent's end from the match document (`ends.<playerId>`), with ArenaClient.swift's defaults and clamps.
    internal static ArenaKo? EndOf(JsonNode? doc, string opponentId)
    {
        if (SafeJson.Object(SafeJson.Object(doc, "ends"), opponentId) is not { } end) return null;
        bool dead = SafeJson.Bool(end, "dead") ?? false;
        static uint Clamp(long? value, long max = uint.MaxValue) => (uint)Math.Clamp(value ?? 0, 0, max);
        return new()
        {
            Standing = !dead,
            Hlc = dead ? new() { Ms = (ulong)Math.Max(0, SafeJson.Long(end, "ms") ?? 0), Counter = Clamp(SafeJson.Long(end, "counter")) } : null,
            HpPerMille = dead ? 0 : Clamp(SafeJson.Long(end, "hp"), 1000),
            AtMs = Clamp(SafeJson.Long(end, "at")),
            LogSeq = Clamp(SafeJson.Long(end, "seq"))
        };
    }

    async Task Fight(Ditto ditto, string peer, bool owner, Func<Dictionary<string, object>, Task> write, string player, string opponentId)
    {
        status = "Connecting to " + Opponent!.Name;
        var hello = new Envelope
        {
            ArenaHello = new()
            {
                MatchId = MatchId,
                PlayerId = profile.Hello.Hello.PlayerId,
                ProtocolVersion = 14,
                HeroClass = profile.Class,
                HeroId = profile.HeroId,
                PortraitId = (uint)profile.Portrait,
                BotMode = profile.AutoPlay,
                Format = (ArenaFormat)1
            }
        };
        using var rules = new PeerArenaRules(MatchId, profile.ClassId, Opponent.Class, owner);
        Session link = owner ? new MeshSession(ditto, peer, hello, false) : new ArenaAcceptor(ditto, peer, hello);
        try
        {
            bool wroteEnd = false, readEnd = false, opponentBot = false;
            string rivalHero = opponentId;
            uint hp = 0, damage = 0;
            long lastRead = 0;
            var records = EventRpc.Shared;
            async Task StageResult(TourneyOutcome? result)
            {
                bool confirmed = result != null;
                var code = profile.AutoPlay || !confirmed ? null : await records.Call(new() { ["action"] = "code" }, CancellationToken.None);
                var me = new { heroId = profile.HeroId, deviceCode = profile.DeviceId[..4].ToUpperInvariant(), characterName = profile.Name, classId = profile.ClassId, portraitId = profile.Portrait };
                var theirPeer = ditto.Presence.Graph.RemotePeers.FirstOrDefault(p => p.PeerKey == peer);
                var them = new { heroId = rivalHero, deviceCode = theirPeer.PeerMetadata?.GetValueOrDefault("code")?.ToString() ?? "", characterName = Opponent.Name, classId = Opponent.Class, portraitId = Opponent.Portrait };
                var outcome = result == null || result.WinnerSlot < 0 ? "draw" : result.WinnerSlot == 0 ? "win" : "lose";
                var dealt = result?.DamageDealt[0] ?? damage;
                var doc = new JsonObject
                {
                    ["_id"] = new JsonObject { ["matchId"] = MatchId, ["heroId"] = me.heroId },
                    ["v"] = 1, ["playedAtMs"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(),
                    ["eventName"] = profile.SharedEventName, ["deviceCode"] = me.deviceCode,
                    ["characterName"] = me.characterName, ["classId"] = me.classId, ["portraitId"] = me.portraitId,
                    ["opponent"] = System.Text.Json.JsonSerializer.SerializeToNode(them),
                    ["outcome"] = outcome, ["hpLeft"] = hp, ["damageDealt"] = dealt,
                    ["hasBots"] = opponentBot || profile.AutoPlay, ["selfBot"] = profile.AutoPlay,
                    ["codeHash"] = (string?)code?["hash"]
                };
                var match = new JsonObject
                {
                    ["_id"] = new JsonObject { ["eventId"] = "dev", ["matchId"] = MatchId },
                    ["status"] = "done",
                    ["results"] = new JsonObject { [player] = new JsonObject { ["outcome"] = outcome, ["confirmed"] = confirmed, ["hpLeft"] = hp, ["damageDealt"] = dealt } }
                };
                var prize = code == null ? null : new PrizeCode(MatchId, (string)code["code"]!, (string)code["hash"]!, profile.HeroId);
                ArenaOutbox.Stage(profile, MatchId, prize, doc, match, confirmed);
                if (prize != null && resultPrize?.Prize != prize) resultPrize = new(prize, false, false, "");
            }
            long nextPublish = 0, nextEndWrite = 0, nextPrizeCheck = 0;
            bool staged = false;
            while (!stop.IsCancellationRequested)
            {
                while (inputs.TryDequeue(out var fromUi)) { if (fromUi.ArenaAim != null) link.Send(fromUi); else rules.Send(fromUi); }
                while (link.Messages.TryDequeue(out var packet))
                {
                    if (packet.ArenaHello is { } friend) { if (friend.HeroId != "") rivalHero = friend.HeroId; opponentBot = friend.BotMode; }
                    if (packet.ArenaKo != null) readEnd = true;
                    if (packet.ArenaAim != null) Messages.Enqueue(packet); else rules.Send(packet);
                }
                if (!readEnd && Environment.TickCount64 - lastRead >= 1000)
                {
                    lastRead = Environment.TickCount64;
                    try
                    {
                        using var rows = await ditto.Store.ExecuteAsync("SELECT * FROM arenaMatches WHERE _id.eventId = 'dev' AND _id.matchId = :id", new() { ["id"] = MatchId });
                        var doc = rows.Items.FirstOrDefault();
                        if (doc != null && EndOf(SafeJson.Parse(doc.JsonString()), opponentId) is { } end)
                        {
                            rules.Send(new() { ArenaKo = end });
                            readEnd = true;
                        }
                    }
                    catch (DittoSDK.Exceptions.DittoException error) { status = error.Message; }
                }
                rules.Poll(Environment.TickCount64);
                while (rules.Messages.TryDequeue(out var e))
                {
                    if (e.TourneyState is { Heroes.Count: > 0 } state)
                    {
                        hp = state.Heroes[0].Hp;
                        if (profile.AutoPlay) BotUnavailable = state.Hand.Where(id => !rules.AcceptsRegen(id)).ToArray();
                    }
                    if (e.TourneyHit is { CasterSlot: 0 } hit) damage += hit.Damage;
                    if (e.TourneyMatch is { Phase: TourneyPhase.Finished } finished)
                    {
                        try
                        {
                            await StageResult(finished.Outcome);
                            staged = true;
                            nextPublish = 0;
                            ResultPublished = false;
                        }
                        finally { Messages.Enqueue(e); }
                        continue;
                    }
                    if (e.TourneyState != null || e.TourneyHit != null || e.TourneyCastResult != null || e.TourneyMatch != null)
                        Messages.Enqueue(e);
                    else link.Send(e);
                    if (e.ArenaKo is { } ko && !wroteEnd && Environment.TickCount64 >= nextEndWrite)
                    {
                        nextEndWrite = Environment.TickCount64 + 1000;
                        try
                        {
                            await write(new()
                            {
                                ["ends"] = new Dictionary<string, object>
                                {
                                    [player] = new
                                    {
                                        dead = !ko.Standing,
                                        ms = ko.Hlc?.Ms ?? 0,
                                        counter = ko.Hlc?.Counter ?? 0,
                                        hp = ko.HpPerMille,
                                        at = ko.AtMs,
                                        seq = ko.LogSeq
                                    }
                                }
                            });
                            wroteEnd = true;
                        }
                        catch (DittoSDK.Exceptions.DittoException error) { status = error.Message; }
                    }
                }
                if (staged && !ResultPublished && Environment.TickCount64 >= nextPublish)
                {
                    ResultPublished = await ArenaOutbox.Publish(profile, ditto);
                    nextPublish = Environment.TickCount64 + 5000;
                }
                if (resultPrize is { } shown && Environment.TickCount64 >= nextPrizeCheck)
                {
                    nextPrizeCheck = Environment.TickCount64 + 1000;
                    try
                    {
                        using var results = await ditto.Store.ExecuteAsync("SELECT * FROM arenaResults WHERE _id.matchId = :id", new() { ["id"] = MatchId });
                        using var claims = await ditto.Store.ExecuteAsync("SELECT * FROM claims WHERE _id.codeHash = :hash", new() { ["hash"] = shown.Prize.Hash });
                        var found = new NativeRecords().Call(new()
                        {
                            ["action"] = "codeStatus", ["record"] = shown.Prize.RunId, ["lookupHash"] = shown.Prize.Hash,
                            ["arena"] = new JsonArray(results.Items.Select(row => JsonNode.Parse(row.JsonString())).ToArray()),
                            ["claims"] = new JsonArray(claims.Items.Select(row => JsonNode.Parse(row.JsonString())).ToArray())
                        });
                        resultPrize = new(shown.Prize, (bool)found["registered"]!, (bool)found["ranked"]!, (string?)found["claim"]?["state"] ?? "");
                    }
                    catch (DittoSDK.Exceptions.DittoException error) { status = error.Message; }
                }
                await Task.Delay(12, stop.Token);
            }
        }
        finally { link.Dispose(); if (link is MeshSession mesh) await mesh.Stopped; }
    }
}

internal sealed class ArenaAcceptor : Session
{
    readonly object gate = new();
    readonly Dictionary<string, DittoDataStream> links = [];
    readonly Dictionary<string, uint> sequence = [];
    readonly List<DittoDataStreamAcceptor> listeners = [];
    bool closed;

    public ArenaAcceptor(Ditto ditto, string peer, Envelope hello)
    {
        try
        {
            foreach (var topic in new[] { "rr_ctrl", "rr_live" })
            {
                bool live = topic == "rr_live";
                listeners.Add(ditto.DataStreams.BindTopic(topic, live ? DittoDataStreamReliability.Unreliable : DittoDataStreamReliability.Reliable, candidate =>
                {
                    if (candidate.PeerKey != peer) return;
                    lock (gate)
                    {
                        if (closed) return;
                        uint? last = null;
                        if (links.Remove(topic, out var old)) old.Dispose();
                        links[topic] = candidate.Open(inbound =>
                        {
                            Envelope e;
                            try { e = Envelope.Parser.ParseFrom(inbound.Payload); } catch (InvalidProtocolBufferException) { return; }
                            lock (gate)
                            {
                                if (closed) return;
                                if (live && last.HasValue && unchecked((int)(e.Seq - last.Value)) <= 0) return;
                                last = e.Seq;
                                if (e.ArenaHello != null)
                                {
                                    if (live || e.ArenaHello.MatchId != hello.ArenaHello.MatchId || e.ArenaHello.ProtocolVersion != 14) return;
                                    Write(topic, hello.Clone());
                                }
                                if (live && e.Ping != null) { Write(topic, new() { Pong = new() { ClientTimeMs = e.Ping.ClientTimeMs, ResponderTimeMs = (ulong)Environment.TickCount64 } }); return; }
                                if (live && e.Pong != null) return;
                                Messages.Enqueue(e);
                            }
                        });
                    }
                }));
            }
        }
        catch { Dispose(); throw; }
    }

    void Write(string topic, Envelope e)
    {
        lock (gate)
        {
            if (!links.TryGetValue(topic, out var link) || link.CurrentStatus != DittoDataStreamStatus.Open) return;
            e.Seq = sequence[topic] = unchecked(sequence.GetValueOrDefault(topic) + 1);
            var data = e.ToByteArray(); DesktopMesh.Send(link, data);
        }
    }
    public override void Send(Envelope e) => Write(e.ArenaState != null || e.ArenaAim != null ? "rr_live" : "rr_ctrl", e);
    public override void Dispose()
    {
        lock (gate) closed = true;
        foreach (var listener in listeners) listener.Dispose();
        foreach (var stream in links.Values) stream.Dispose();
    }
}
