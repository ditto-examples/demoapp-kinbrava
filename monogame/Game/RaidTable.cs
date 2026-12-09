using System.Collections.Concurrent;
using DittoSDK.Transport;
using System.Text.Json;
using DittoSDK;
using DittoSDK.DataStreams;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal sealed class RaidTable : Session
{
    sealed record Seat(string Id, string Peer, Hello Hero, bool LocalBot = false);
    readonly Dictionary<string, Difficulty> votes = [];
    readonly Dictionary<string, long> seen = [];
    readonly HashSet<int> away = [];
    int botCount;
    internal void AddBot(HeroClass cls)
    {
        if (game != null || seats.Count >= 4) return;
        string id = $"bot-{Code}-{++botCount}";
        seats.Add(new(id, id, new() { HeroClass = cls, HeroId = id, BotMode = true }, true));
        identities[id] = ($"Bot {cls}", Code);
    }
    internal void RemoveBot()
    {
        if (game == null && seats.FindLastIndex(s => s.LocalBot) is int n && n >= 0) seats.RemoveAt(n);
    }
    internal bool HasBot => seats.Any(s => s.LocalBot);
    public int StoredRecords { get; private set; }
    volatile BoothStreams? hub;
    readonly ConcurrentDictionary<string, (string Name, string Code)> identities = new();
    readonly List<Seat> seats = [];
    readonly CancellationTokenSource stop = new();
    readonly Task worker;
    RulesSession? game;
    PhaseChange? lastPhase;
    uint acceptedSlot;
    bool disposed;
    long lastPing;
    readonly string storage;
    readonly Profile profile;
    readonly string records = Path.Combine(Profile.Folder, "booth-records");
    public string Difficulty { get; set; } = "normal";
    public bool Office { get; set; }
    public string Code { get; }
    public bool Playing => game != null;
    internal Task Stopped => worker;
    public IReadOnlyList<string> Players => seats.Select(s => NameOf(s)).ToArray();

    string NameOf(Seat seat) => identities.TryGetValue(seat.Peer, out var id) && id.Name.Length > 0 ? id.Name : seat.Hero.HeroClass.ToString();

    public RaidTable(Profile profile, string? storage = null)
    {
        this.profile = profile;
        this.storage = storage ?? Path.Combine(Profile.Folder, "mesh");
        Office = Environment.GetEnvironmentVariable("RR_DITTO_OFFICE") == "1";
        var difficulty = Environment.GetEnvironmentVariable("RR_DIFFICULTY");
        if (difficulty is "easy" or "normal" or "hard" or "vote") Difficulty = difficulty;
        Code = Environment.GetEnvironmentVariable("RR_HOST_CODE") is { Length: 4 } value ? value.ToUpperInvariant() : profile.DeviceId[..4].ToUpperInvariant();
        var tableNo = 1 + (int)(Convert.ToUInt32(profile.DeviceId[..8], 16) % 9999);
        worker = Task.Run(() => Serve(tableNo, stop.Token));
    }

    async Task Serve(int tableNo, CancellationToken token)
    {
        try
        {
            using var ditto = MeshSession.Open(storage);
            using var relay = new EventRelay(ditto);
            using var opened = new BoothStreams(ditto);
            hub = opened;
            ushort.TryParse(Environment.GetEnvironmentVariable("RR_TCP_LISTEN"), out var port);
            DesktopMesh.Configure(ditto, profile, listen: port, loopback: Environment.GetEnvironmentVariable("RR_TCP_LISTEN_LOCAL") == "1");
            ditto.Presence.SetPeerMetadataJsonString(JsonSerializer.Serialize(new { role = "host", code = Code, table = Code }));
            ditto.Sync.Start();
            const string query = "INSERT INTO tables DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE";
            async Task Advertise(string state)
            {
                var doc = new Dictionary<string, object>
                {
                    ["_id"] = new { eventId = "dev", tableNo },
                    ["hostPeerKey"] = ditto.Presence.Graph.LocalPeer.PeerKey,
                    ["joinCode"] = Code,
                    ["status"] = state,
                    ["updatedAt"] = DateTime.UtcNow.ToString("O"),
                    ["eventName"] = profile.EventName,
                    ["tableLabel"] = profile.TableLabel
                };
                using var result = await ditto.Store.ExecuteAsync(query, new() { ["doc"] = doc });
            }
            using var sub = ditto.Sync.RegisterSubscription("SELECT * FROM tables WHERE _id.eventId = :eventId", new Dictionary<string, object> { { "eventId", "dev" } });
            try
            {
                var advertisedAt = 0L;
                Directory.CreateDirectory(records);
                while (!token.IsCancellationRequested)
                {
                    foreach (var peer in ditto.Presence.Graph.RemotePeers)
                        identities[peer.PeerKey] = (peer.PeerMetadata.GetValueOrDefault("name")?.ToString() ?? "", peer.PeerMetadata.GetValueOrDefault("code")?.ToString() ?? "");
                    if (advertisedAt == 0 || Environment.TickCount64 - advertisedAt > 60_000)
                    {
                        await Advertise("open");
                        advertisedAt = Environment.TickCount64;
                    }
                    foreach (var file in Directory.GetFiles(records, "*.json"))
                    {
                        var doc = Documents.Value(System.Text.Json.Nodes.JsonNode.Parse(await File.ReadAllTextAsync(file, token)))!;
                        try
                        {
                            using var write = await ditto.Store.ExecuteAsync("INSERT INTO runs DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE", new() { ["doc"] = doc });
                            File.Delete(file); StoredRecords++;
                        }
                        catch (Exception e) { status = "Saving run: " + e.Message; break; }
                    }
                    status = "Registration open";
                    await Task.Delay(500, token);
                }
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { }
            finally
            {
                hub = null;
                await Advertise("closed");
            }
        }
        catch (Exception e) { status = e.Message; }
    }

    void Transmit(string peer, string topic, Envelope e) => hub?.Transmit(peer, topic, e);

    void Hello(BoothStreams.Packet p, Hello h)
    {
        if (h.ProtocolVersion != 13 || h.PlayerId.IsEmpty || h.HeroClass == HeroClass.Unspecified || !Enum.IsDefined(h.HeroClass)) return;
        seen[p.Peer] = Environment.TickCount64;
        var id = Convert.ToHexStringLower(h.PlayerId.Span);
        int slot = seats.FindIndex(s => s.Id == id);
        if (slot < 0)
        {
            if (game != null || seats.Count >= 4)
            {
                Transmit(p.Peer, "rr_ctrl", new() { JoinRefused = new() { Reason = game != null ? JoinRefusal.RaidInProgress : JoinRefusal.TableFull } });
                return;
            }
            slot = seats.Count;
            seats.Add(new(id, p.Peer, h));
        }
        else
        {
            var previous = seats[slot];
            seats[slot] = previous with { Peer = p.Peer, Hero = game == null ? h : previous.Hero };
        }
        Transmit(p.Peer, "rr_ctrl", new() { Welcome = new() { Slot = (uint)slot, PlayerCount = (uint)seats.Count } });
        Transmit(p.Peer, "rr_ctrl", new() { Phase = lastPhase ?? LobbyPhase() });
    }

    public void Poll()
    {
        foreach (var p in hub?.Drain() ?? [])
        {
            var e = p.Message;
            seen[p.Peer] = Environment.TickCount64;
            if (e.Hello != null) { Hello(p, e.Hello); continue; }
            if (e.Ping != null) { Transmit(p.Peer, p.Topic, new() { Pong = new() { ClientTimeMs = e.Ping.ClientTimeMs, ResponderTimeMs = (ulong)Environment.TickCount64 } }); continue; }
            int slot = seats.FindIndex(s => s.Peer == p.Peer);
            if (slot >= 0 && e.DifficultyVote != null && game == null)
            {
                votes[p.Peer] = e.DifficultyVote.Difficulty;
                foreach (var s in seats.Where(s => !s.LocalBot)) Transmit(s.Peer, "rr_ctrl", new() { Phase = LobbyPhase() });
            }
            if (slot < 0 || p.Topic != "rr_ctrl" || game == null) continue;
            e.Slot = (uint)slot;
            if (e.Cast != null || e.ContinueRoom != null || e.CatchResult != null || e.ItemClaim != null) game.Send(e);
        }
        if (Environment.TickCount64 - lastPing >= 1000)
        {
            lastPing = Environment.TickCount64;
            for (int i = seats.Count - 1; i >= 0; i--)
            {
                var s = seats[i]; if (s.LocalBot) continue;
                bool missing = lastPing - seen.GetValueOrDefault(s.Peer) > 5000;
                if (game == null && missing) { seats.RemoveAt(i); continue; }
                if (game != null && (missing ? away.Add(i) : away.Remove(i)))
                {
                    var state = new State(); state.Heroes.Add(new HeroState { Slot = (uint)i, Away = missing }); game.Send(new() { Slot = (uint)i, State = state });
                }
            }
            foreach (var seat in seats.Where(s => !s.LocalBot))
                foreach (var topic in new[] { "rr_ctrl", "rr_live" }) Transmit(seat.Peer, topic, new() { Ping = new() { ClientTimeMs = (uint)lastPing } });
        }
        if (game == null) return;
        while (game.Messages.TryDequeue(out var msg))
        {
            if (msg.Slot >= seats.Count) continue;
            if (msg.Phase != null) lastPhase = msg.Phase;
            if (msg.State != null)
                foreach (var h in msg.State.Heroes) { h.PortraitId = seats[(int)h.Slot].Hero.PortraitId; h.Name = NameOf(seats[(int)h.Slot]); }
            Transmit(seats[(int)msg.Slot].Peer, msg.State != null ? "rr_live" : "rr_ctrl", msg);
            if (msg.Slot == acceptedSlot) Messages.Enqueue(msg);
        }
    }

    public void BackToLobby()
    {
        if (lastPhase?.Phase != Phase.Results) return;
        game?.Dispose(); game = null; away.Clear(); lastPhase = null;
        foreach (var s in seats.Where(s => !s.LocalBot)) Transmit(s.Peer, "rr_ctrl", new() { Phase = LobbyPhase() });
        Messages.Enqueue(new() { Phase = LobbyPhase() });
    }

    PhaseChange LobbyPhase()
    {
        var pick = Enum.TryParse<Difficulty>(Difficulty, true, out var fixedPick) ? fixedPick : votes.Values.GroupBy(v => v).OrderByDescending(g => g.Count()).ThenBy(g => g.Key).Select(g => g.Key).FirstOrDefault(Runeraid.V1.Difficulty.Normal);
        return new() { Phase = Phase.Lobby, Difficulty = pick, DifficultySetByHost = Difficulty != "vote" };
    }

    public void EndMatch() => game?.Send(new() { Phase = new() { Phase = Phase.Results } });
    public void StartMatch()
    {
        if (game != null || seats.Count == 0) return;
        acceptedSlot = 0;
        var config = JsonSerializer.Serialize(new
        {
            runId = Guid.NewGuid().ToString(),
            botSlots = seats.Select((s, i) => (s, i)).Where(x => x.s.LocalBot).Select(x => x.i),
            votes = seats.Select(s => votes.GetValueOrDefault(s.Peer).ToString()),
            hostCode = Code,
            eventName = profile.EventName,
            tableLabel = profile.TableLabel,
            directory = records,
            difficulty = Difficulty,
            office = Office,
            seats = seats.Select(s => new
            {
                playerId = s.Id,
                heroId = s.Hero.HeroId,
                deviceCode = identities.GetValueOrDefault(s.Peer).Code ?? "",
                characterName = NameOf(s),
                portraitId = s.Hero.PortraitId,
                isBot = s.Hero.BotMode,
                codeHash = s.Hero.CodeHash
            })
        });
        game = new("table", seats.Select(s => s.Hero.HeroClass.ToString().ToLowerInvariant()).ToArray(), config);
    }
    public override void Send(Envelope message) { }
    public override void Dispose()
    {
        if (disposed) return;
        disposed = true;
        game?.Dispose();
        stop.Cancel();
        worker.GetAwaiter().GetResult(); stop.Dispose();
    }
}
