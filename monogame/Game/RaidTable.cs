using DittoSDK.Transport;
using System.Text.Json;
using DittoSDK;
using DittoSDK.DataStreams;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal sealed class RaidTable : Session
{
    sealed record Seat(string Id, string Peer, Hello Hero, bool LocalBot = false, string Skill = "")
    {
        public Hello NextHero { get; set; } = Hero;
        public bool BotThisRun { get; set; }
        public string RunHash { get; set; } = "";
        public Difficulty? Vote { get; set; }
        public RecentCastIds CastIds { get; } = new();
        public long LastSeen { get; set; }
        public string Name { get; set; } = "";
        public string DeviceCode { get; set; } = "";
    }
    readonly HashSet<(string Player, string Hash)> usedHashes = [];
    internal sealed record Reticle(string Name, uint Card, float X, float Y);
    readonly Dictionary<int, Reticle> reticles = [];
    public IReadOnlyDictionary<int, Reticle> Reticles => reticles;
    readonly HashSet<int> away = [];
    int botCount;
    internal void AddBot(HeroClass cls, string skill = "good")
    {
        if (game != null || seats.Count >= 4) return;
        string id = $"bot-{Code}-{++botCount}";
        seats.Add(new(id, id, new() { HeroClass = cls, HeroId = id, BotMode = true }, true, skill)
            { Name = $"Bot {cls}", DeviceCode = Code });
    }
    // Each seat's bot skill ("" for a phone), in seat order.
    internal IReadOnlyList<string> BotSkills => seats.Select(s => s.LocalBot ? s.Skill : "").ToArray();
    volatile bool republish;
    // NEW CODE: players already seated stay connected; a phone joining from now on needs the new code.
    internal void NewCode()
    {
        string next;
        do next = MakeJoinCode();
        while (next == Code);
        Code = next;
        republish = true;
    }
    // Letters only, as Swift's makeJoinCode: phones and the bot CODE fields accept no digits.
    static string MakeJoinCode()
    {
        const string alphabet = "ACDEFHJKMNPRTUVWXY";
        return string.Concat(Enumerable.Range(0, 4).Select(_ => alphabet[Random.Shared.Next(alphabet.Length)]));
    }
    internal void RemoveBot()
    {
        if (game == null && seats.FindLastIndex(s => s.LocalBot) is int n && n >= 0)
        {
            seats.RemoveAt(n);
            Reseat(n);
        }
    }
    // Lobby slots are list indexes: after a removal, tell every phone that moved down its new slot.
    void Reseat(int from)
    {
        reticles.Clear(); away.Clear();
        for (int i = from; i < seats.Count; i++)
            if (!seats[i].LocalBot)
                Transmit(seats[i].Peer, "rr_ctrl", new() { Welcome = new() { Slot = (uint)i, PlayerCount = (uint)seats.Count } });
        PublishLobby();
    }
    internal bool HasBot => seats.Any(s => s.LocalBot);
    public int StoredRecords { get; private set; }
    volatile BoothStreams? hub;
    volatile Dictionary<string, (string Name, string Code)> visiblePeers = [];
    readonly List<Seat> seats = [];
    readonly CancellationTokenSource stop = new();
    readonly Task worker;
    RulesSession? game;
    // The room's sound moments, moved from the running RaidSession by Poll; DesktopGame plays them (never seat 0's Messages).
    internal readonly System.Collections.Concurrent.ConcurrentQueue<SoundNative.HostEvent> RoomSounds = new();
    PhaseChange? lastPhase;
    uint acceptedSlot;
    bool disposed;
    long lastPing;
    readonly string storage;
    readonly Profile profile;
    readonly string records = Path.Combine(Profile.Folder, "booth-records");
    string difficulty = "normal";
    public string Difficulty
    {
        get => difficulty;
        set
        {
            if (difficulty == value) return;
            difficulty = value;
            if (game == null) PublishLobby();
        }
    }
    public bool Office { get; set; }
    public string Code { get; private set; }
    public bool Playing => game != null;
    internal override bool HoldsSeat => Playing;
    internal Task Stopped => worker;
    public IReadOnlyList<string> Players => seats.Select(s => NameOf(s)).ToArray();

    static string NameOf(Seat seat) => seat.Name.Length > 0 ? seat.Name : seat.Hero.HeroClass.ToString();

    public RaidTable(Profile profile, string? storage = null)
    {
        this.profile = profile;
        this.storage = storage ?? Path.Combine(Profile.Folder, "mesh");
        Office = Environment.GetEnvironmentVariable("RR_DITTO_OFFICE") == "1";
        var difficulty = Environment.GetEnvironmentVariable("RR_DIFFICULTY");
        if (difficulty is "easy" or "normal" or "hard" or "vote") Difficulty = difficulty;
        Code = Environment.GetEnvironmentVariable("RR_HOST_CODE") is { Length: 4 } value ? value.ToUpperInvariant() : MakeJoinCode();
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
                    ["eventName"] = profile.SharedEventName,
                    ["tableLabel"] = profile.SharedTableLabel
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
                    visiblePeers = ditto.Presence.Graph.RemotePeers.ToDictionary(peer => peer.PeerKey,
                        peer => (peer.PeerMetadata.GetValueOrDefault("name")?.ToString() ?? "",
                            peer.PeerMetadata.GetValueOrDefault("code")?.ToString() ?? ""));
                    if (republish)
                    {
                        republish = false;
                        ditto.Presence.SetPeerMetadataJsonString(JsonSerializer.Serialize(new { role = "host", code = Code, table = Code }));
                        advertisedAt = 0;
                    }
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
        if (h.ProtocolVersion != 14 || h.PlayerId.IsEmpty || h.HeroClass == HeroClass.Unspecified || !Enum.IsDefined(h.HeroClass)) return;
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
            // A delayed Hello on the other topic must not replace a fresh hash with a spent one.
            if (!h.BotMode && h.HeroId == previous.NextHero.HeroId &&
                (h.CodeHash.Length == 0 || usedHashes.Contains((id, h.CodeHash))))
            {
                h = h.Clone();
                h.CodeHash = previous.NextHero.CodeHash;
            }
            var seat = previous with { Peer = p.Peer, Hero = game == null ? h : previous.Hero, NextHero = h };
            seats[slot] = seat;
            if (game != null && lastPhase?.Phase != Phase.Results)
            {
                bool becameBot = !seat.BotThisRun && h.BotMode;
                seat.BotThisRun |= h.BotMode;
                // Hero identity is frozen, while a phone arriving from another run may rotate
                // its code after this run starts. Never restore an older consumed hash.
                if (becameBot || (seat.Hero.HeroId == h.HeroId && TakeRunHash(seat, h)))
                    game.Send(new() { Slot = (uint)slot, Hello = h });
            }
        }
        seats[slot].LastSeen = Environment.TickCount64;
        if (p.Topic == "rr_ctrl") seats[slot].CastIds.Clear();
        Transmit(p.Peer, "rr_ctrl", new() { Welcome = new() { Slot = (uint)slot, PlayerCount = (uint)seats.Count } });
        Transmit(p.Peer, "rr_ctrl", new() { Phase = lastPhase ?? LobbyPhase() });
    }

    public void Poll()
    {
        foreach (var p in hub?.Drain() ?? [])
        {
            var e = p.Message;
            int slot = seats.FindIndex(s => s.Peer == p.Peer);
            if (slot >= 0) seats[slot].LastSeen = Environment.TickCount64;
            if (e.Hello != null) { Hello(p, e.Hello); continue; }
            if (e.Ping != null) { Transmit(p.Peer, p.Topic, new() { Pong = new() { ClientTimeMs = e.Ping.ClientTimeMs, ResponderTimeMs = (ulong)Environment.TickCount64 } }); continue; }
            if (slot >= 0 && game != null && p.Topic == "rr_live" && e.Aim is { } aim)
            {
                if (aim.CardId == 0 || !float.IsFinite(aim.X) || !float.IsFinite(aim.Y)) reticles.Remove(slot);
                else reticles[slot] = new(NameOf(seats[slot]), aim.CardId, Math.Clamp(aim.X, 0, 1), Math.Clamp(aim.Y, 0, 1));
                continue;
            }
            if (slot >= 0 && e.DifficultyVote != null && p.Topic == "rr_ctrl" && game == null)
            {
                var choice = e.DifficultyVote.Difficulty;
                if (choice != Runeraid.V1.Difficulty.Unspecified && Enum.IsDefined(choice))
                {
                    seats[slot].Vote = choice;
                    PublishLobby();
                }
            }
            if (slot < 0 || p.Topic != "rr_ctrl" || game == null) continue;
            if (e.Cast is { } cast && !seats[slot].CastIds.Remember(cast.CastId)) continue;
            e.Slot = (uint)slot;
            if (e.Cast != null || e.ContinueRoom != null || e.CatchResult != null || e.ItemClaim != null) game.Send(e);
        }
        // Keep a seated hero's last known identity while its radio is away or its peer key changes.
        var visible = visiblePeers;
        foreach (var seat in seats)
        {
            if (seat.LocalBot || !visible.TryGetValue(seat.Peer, out var identity)) continue;
            if (identity.Name.Length > 0) seat.Name = identity.Name;
            if (identity.Code.Length > 0) seat.DeviceCode = identity.Code;
        }
        if (Environment.TickCount64 - lastPing >= 1000)
        {
            lastPing = Environment.TickCount64;
            bool lobbyVoteRemoved = false;
            int removedFrom = -1;
            for (int i = seats.Count - 1; i >= 0; i--)
            {
                var s = seats[i]; if (s.LocalBot) continue;
                bool missing = lastPing - s.LastSeen > 5000;
                if (game == null && missing)
                {
                    lobbyVoteRemoved |= s.Vote.HasValue;
                    seats.RemoveAt(i);
                    removedFrom = i;
                    continue;
                }
                if (hub?.Connected(s.Peer, "rr_live") != true) reticles.Remove(i);
                if (game != null && (missing ? away.Add(i) : away.Remove(i)))
                {
                    var state = new State(); state.Heroes.Add(new HeroState { Slot = (uint)i, Away = missing }); game.Send(new() { Slot = (uint)i, State = state });
                }
            }
            if (removedFrom >= 0) Reseat(removedFrom);
            else if (lobbyVoteRemoved) PublishLobby();
            if (game == null)
            {
                var roster = new State();
                for (int i = 0; i < seats.Count; i++)
                {
                    var seat = seats[i];
                    roster.Heroes.Add(new HeroState {
                        Slot = (uint)i, Name = NameOf(seat), HeroClass = seat.Hero.HeroClass,
                        PortraitId = seat.Hero.PortraitId, Vote = seat.Vote ?? Runeraid.V1.Difficulty.Unspecified,
                        Away = away.Contains(i), Bot = seat.LocalBot || seat.Hero.BotMode
                    });
                }
                foreach (var seat in seats.Where(s => !s.LocalBot)) Transmit(seat.Peer, "rr_live", new() { State = roster });
            }
            foreach (var seat in seats.Where(s => !s.LocalBot))
                foreach (var topic in new[] { "rr_ctrl", "rr_live" }) Transmit(seat.Peer, topic, new() { Ping = new() { ClientTimeMs = (uint)lastPing } });
        }
        if (game == null) return;
        if (game is RaidSession room)
            while (room.RoomSounds.TryDequeue(out var sound)) RoomSounds.Enqueue(sound);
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
        reticles.Clear();
        for (int i = 0; i < seats.Count; i++) seats[i] = seats[i] with { Hero = seats[i].NextHero };
        PublishLobby();
        Messages.Enqueue(new() { Phase = LobbyPhase() });
    }

    void PublishLobby()
    {
        var update = new Envelope { Phase = LobbyPhase() };
        foreach (var seat in seats.Where(s => !s.LocalBot)) Transmit(seat.Peer, "rr_ctrl", update);
    }

    PhaseChange LobbyPhase()
    {
        if (!Enum.TryParse<Difficulty>(Difficulty, true, out var pick))
        {
            var votes = seats.Where(s => s.Vote.HasValue).Select(s => s.Vote!.Value.ToString().ToLowerInvariant());
            pick = Enum.Parse<Difficulty>(GameRules.Call(new { op = "tally", votes }).GetValue<string>(), true);
        }
        return new() { Phase = Phase.Lobby, Difficulty = pick, DifficultySetByHost = Difficulty != "vote", SpecialRun = Office ? "ditto_office" : "" };
    }

    bool TakeRunHash(Seat seat, Hello latest)
    {
        if (seat.BotThisRun || latest.BotMode || latest.CodeHash.Length == 0 || !usedHashes.Add((seat.Id, latest.CodeHash))) return false;
        seat.RunHash = latest.CodeHash;
        return true;
    }

    internal void ContinueRoom(uint roomIndex)
    {
        if (game is RaidSession raid) raid.HostContinue(roomIndex);
    }

    public void EndMatch() => game?.Send(new() { Phase = new() { Phase = Phase.Results } });
    public void StartMatch()
    {
        if (game != null || seats.Count == 0) return;
        acceptedSlot = 0;
        foreach (var seat in seats)
        {
            seat.RunHash = "";
            seat.BotThisRun = seat.Hero.BotMode;
            TakeRunHash(seat, seat.Hero);
        }
        var config = JsonSerializer.Serialize(new
        {
            runId = Guid.NewGuid().ToString(),
            botSlots = seats.Select((s, i) => (s, i)).Where(x => x.s.LocalBot).Select(x => x.i),
            votes = seats.Select(s => s.Vote?.ToString() ?? ""),
            botSkills = seats.Select(s => s.LocalBot ? s.Skill : ""),
            hostCode = Code,
            eventName = profile.SharedEventName,
            tableLabel = profile.SharedTableLabel,
            directory = records,
            difficulty = Difficulty,
            office = Office,
            seats = seats.Select(s => new
            {
                playerId = s.Id,
                heroId = s.Hero.HeroId,
                deviceCode = s.DeviceCode,
                characterName = NameOf(s),
                portraitId = s.Hero.PortraitId,
                isBot = s.Hero.BotMode,
                codeHash = s.RunHash
            })
        });
        game = RulesSession.Create("table", seats.Select(s => s.Hero.HeroClass.ToString().ToLowerInvariant()).ToArray(), config);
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
