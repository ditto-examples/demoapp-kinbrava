using System.Collections.Concurrent;
using System.Text.Json;
using System.Text.Json.Nodes;
using DittoSDK;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal sealed class TournamentBooth : Session
{
    internal sealed record Seat(int Slot, string PlayerId, string Name, string HeroClass, string PortraitId, bool Bot, int Team);
    internal sealed record Guest(string Peer, string Id, TourneyRole Role, int Slot)
    {
        public long? PingSentAt { get; set; }
    }
    readonly ConcurrentQueue<JsonObject> actions = new();
    readonly ConcurrentQueue<JsonObject> cancellations = new();
    readonly Func<Ditto, JsonObject, Task> writeDocument;
    readonly SpectatorSnapshots spectatorSnapshots = new();
    readonly PendingLinks pendingLinks = new();
    readonly Dictionary<string, Guest> guests = [];
    readonly HashSet<int> ready = [];
    readonly Dictionary<int, RecentCastIds> castIds = [];
    readonly Dictionary<int, TourneyAimLine> aims = [];
    readonly CancellationTokenSource stop = new();
    readonly Profile profile;
    readonly Task worker;
    readonly string storage;
    readonly int port;
    BoothStreams? hub;
    RulesSession? match;
    JsonNode? view;
    public JsonNode? View => Volatile.Read(ref view);
    public volatile bool NeedsResume, AllReady;
    bool first = true, finishing, resuming;
    long countdown, clockPing;
    string current = "", phase = "", stage = "";
    Seat[] seats = [];
    string[] arenas;
    HashSet<string> entrants = [];
    internal sealed record PingSample(long Time, int Milliseconds);
    readonly ConcurrentDictionary<string, PingSample[]> pings = new();
    public PingSample[] Pings(string player) => pings.GetValueOrDefault(player) ?? [];
    public int Watchers { get; private set; }
    void RecordPing(string player, long now, int milliseconds)
    {
        var current = Pings(player);
        pings[player] = [.. current.Where(p => p.Time / 1000 < now / 1000 && p.Time / 1000 > now / 1000 - 60), new(now, milliseconds)];
    }
    TourneyOutcome? completion;
    JsonObject? pending;
    long retryAt;
    int attempts;
    public TournamentBooth(Profile profile, string? storage = null, int port = 0, Func<Ditto, JsonObject, Task>? writeDocument = null)
    {
        this.writeDocument = writeDocument ?? WriteDocument;
        this.profile = profile; this.storage = storage ?? Path.Combine(Profile.Folder, "mesh"); this.port = port;
        arenas = JsonNode.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Assets", "arenas.json")))!["items"]!.AsArray().Select(v => (string)v!["id"]!).ToArray();
        worker = Task.Run(Run);
    }

    public void Action(string action, JsonObject? args = null)
    {
        var cmd = args ?? new(); cmd["action"] = "booth/" + action;
        if (!cmd.ContainsKey("id")) cmd["id"] = (string?)View?["id"] ?? "";
        if (!cmd.ContainsKey("match")) cmd["match"] = (string?)View?["current"] ?? "";
        if (action == "cancel") cancellations.Enqueue(cmd);
        else actions.Enqueue(cmd);
    }
    public override void Send(Envelope e) { }
    public override void Dispose() => DisposeAsync().AsTask().GetAwaiter().GetResult();
    public override ValueTask DisposeAsync() => SessionShutdown.StopAsync(stop, worker);
    void StopFight() { match?.Dispose(); match = null; countdown = 0; aims.Clear(); spectatorSnapshots.Reset(); }

    internal static async Task WriteDocument(Ditto ditto, JsonObject document)
    {
        using var result = await ditto.Store.ExecuteAsync("INSERT INTO tournaments DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
            new() { ["doc"] = Documents.Value(document)! });
    }

    async Task Run()
    {
        try
        {
            using var ditto = MeshSession.Open(storage);
            using var relay = new EventRelay(ditto, "tournaments", "tournamentEntries");
            DesktopMesh.Configure(ditto, profile, listen: port, loopback: true);
            ditto.Presence.SetPeerMetadataJsonString(JsonSerializer.Serialize(new { role = "host", code = profile.DeviceId[..4].ToUpperInvariant(), table = profile.SharedTableLabel }));
            using var streams = new BoothStreams(ditto); hub = streams;
            var rules = EventRpc.Shared;
            using var ts = ditto.Sync.RegisterSubscription("SELECT * FROM tournaments WHERE _id.eventId = 'dev'", new Dictionary<string, object>());
            using var es = ditto.Sync.RegisterSubscription("SELECT * FROM tournamentEntries", new Dictionary<string, object>());
            ditto.Sync.Start();
            string ownershipPath = Path.Combine(storage, "booth-owner.json");
            var ownership = File.Exists(ownershipPath) ? JsonNode.Parse(File.ReadAllText(ownershipPath))!.AsObject() : new JsonObject();
            void Remember(string id, JsonObject? opening = null)
            {
                var record = new JsonObject { ["id"] = id, ["opening"] = opening?.DeepClone() };
                string temp = ownershipPath + ".tmp";
                File.WriteAllText(temp, record.ToJsonString());
                File.Move(temp, ownershipPath, true);
                ownership = record;
            }
            string peerKey = ditto.Presence.Graph.LocalPeer.PeerKey;
            long lastRead = -1000;
            while (!stop.IsCancellationRequested)
            {
                long now = Environment.TickCount64;
                Tick(now);
                if (now - lastRead >= 300 || !cancellations.IsEmpty || (pending == null && !actions.IsEmpty) || (pending != null && now >= retryAt))
                {
                    var q = new JsonObject { ["action"] = "booth/view", ["hero"] = new JsonObject { ["peerKey"] = ditto.Presence.Graph.LocalPeer.PeerKey, ["name"] = profile.Name, ["eventName"] = profile.SharedEventName, ["tableLabel"] = profile.SharedTableLabel } };
                    foreach (var (collection, field) in new[] { ("tournaments", "tournaments"), ("tournamentEntries", "entries") })
                    {
                        using var rows = await ditto.Store.ExecuteAsync($"SELECT * FROM {collection}");
                        q[field] = new JsonArray(rows.Items.Select(row => JsonNode.Parse(row.JsonString())).ToArray());
                    }
                    string owned = (string?)ownership["id"] ?? "";
                    q["ownedTournament"] = owned;
                    var model = await rules.Call(q, stop.Token);
                    string modelId = (string?)model["id"] ?? "";
                    // An opening is recorded locally before its first store write, so a crash cannot orphan it.
                    if (ownership["opening"] is JsonObject opening)
                    {
                        bool stored = q["tournaments"]!.AsArray().Any(doc => (string?)doc?["_id"]?["tournamentId"] == owned);
                        if (stored) Remember(owned);
                        else if (pending == null) pending = opening.DeepClone().AsObject();
                    }
                    if (modelId.Length > 0 && owned.Length == 0) Remember(modelId);
                    Refresh(model, now);
                    if (pending == null && modelId.Length > 0 && (string?)model["status"] == "registration" &&
                        (string?)model["hostPeerKey"] != peerKey && (bool?)model["compatible"] == true)
                    {
                        var adoption = q.DeepClone().AsObject();
                        adoption["action"] = "booth/adoptRegistration"; adoption["id"] = modelId;
                        pending = (await rules.Call(adoption, stop.Token)).AsObject();
                        retryAt = now; attempts = 0;
                    }
                    // A confirmed cancellation can replace a failed write for that same tournament.
                    // The replacement is validated by the shared rules before dropping the old document.
                    if (cancellations.TryDequeue(out var next) || (pending == null && actions.TryDequeue(out next)))
                    {
                        try
                        {
                            var action = (string)next["action"]!;
                            if (pending != null && (string?)pending["_id"]?["tournamentId"] != (string?)next["id"])
                                throw new InvalidOperationException("The tournament changed");
                            if (NeedsResume && action is not ("booth/resume" or "booth/cancel")) throw new InvalidOperationException("Resume the tournament first");
                            if (action == "booth/live" && !AllReady) throw new InvalidOperationException("Waiting for fighters");
                            foreach (var pair in next) q[pair.Key] = pair.Value?.DeepClone();
                            var document = (JsonObject)await rules.Call(q, stop.Token);
                            if (action == "booth/open") Remember((string)document["_id"]!["tournamentId"]!, document);
                            pending = document;
                            resuming = action == "booth/resume";
                            if (action is "booth/cancel" or "booth/restart" or "booth/forfeit") { StopFight(); completion = null; finishing = true; }
                            if (action == "booth/forfeit") { int team = (int)next["side"]!; completion = new() { End = TourneyEnd.Forfeit, WinnerSlot = seats.Length == 2 ? 1 - team : 0, WinnerTeam = seats.Length == 4 ? 1 - team : 0 }; }
                            attempts = 0; retryAt = now;
                        }
                        catch (InvalidOperationException e) { status = e.Message; if (pending == null) finishing = false; }
                    }
                    if (pending != null && now >= retryAt)
                    {
                        try
                        {
                            await writeDocument(ditto, pending);
                            if (completion != null) Broadcast(new()
                            {
                                TourneyMatch = new()
                                {
                                    MatchId = current,
                                    Phase = completion.WinnerSlot < 0 || completion.WinnerTeam < 0 ? TourneyPhase.Replay : TourneyPhase.Finished,
                                    Outcome = completion
                                }
                            });
                            if (resuming) NeedsResume = false;
                            if ((string?)pending["status"] == "registration" && ownership["opening"] != null) Remember((string)ownership["id"]!);
                            resuming = false; completion = null; pending = null; status = ""; finishing = false;
                            lastRead = -1000; continue;
                        }
                        catch (Exception e) when (!stop.IsCancellationRequested) { retryAt = now + Math.Min(5000, 1000L << Math.Min(attempts++, 3)); status = "Saving tournament: " + e.Message; }
                    }
                    lastRead = now;
                }
                await Task.Delay(20, stop.Token);
            }
        }
        catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
        catch (Exception e) { status = e.Message; }
        finally { StopFight(); }
    }

    void Refresh(JsonNode model, long now)
    {
        var id = (string?)model["current"] ?? "";
        var nextPhase = (string?)model["phase"] ?? "";
        if (first && model["id"] != null) { NeedsResume = (string?)model["status"] == "running"; first = false; }
        if (model["id"] == null) NeedsResume = false;
        entrants = model["entrants"]?.AsArray().Select(v => v!.ToString()).ToHashSet() ?? [];
        var nextSeats = model["seats"]?.Deserialize<Seat[]>(JsonSerializerOptions.Web) ?? [];
        Volatile.Write(ref view, model);
        if (current != id || phase != nextPhase)
        {
            StopFight();
            if (current != id) castIds.Clear();
            if (current != id || nextPhase == "called") ready.Clear();
            seats = nextSeats;
            current = id; phase = nextPhase;
            stage = arenas[(int)((uint)((int?)model["stageSeed"] ?? 0) % arenas.Length)];
            if (NeedsResume) return;
            foreach (var g in guests.Values.ToArray()) Welcome(g.Peer, g.Id, g.Role == TourneyRole.Spectator);
            if (phase == "live" && !NeedsResume) countdown = now + 3000;
            if (current != "") Broadcast(MatchMessage());
        }
    }

    Envelope MatchMessage()
    {
        var m = new TourneyMatch
        {
            MatchId = current,
            StageId = stage,
            Phase = phase == "called" ? TourneyPhase.Called : countdown > 0 ? TourneyPhase.Countdown : TourneyPhase.Live,
            MsLeft = (uint)Math.Max(0, countdown - Environment.TickCount64)
        };
        foreach (var seat in seats)
        {
            byte[] id;
            try { id = Convert.FromHexString(seat.PlayerId); } catch (FormatException) { id = System.Text.Encoding.UTF8.GetBytes(seat.PlayerId); }
            m.Seats.Add(new TourneySeat
            {
                Slot = (uint)seat.Slot,
                PlayerId = ByteString.CopyFrom(id),
                HeroClass = seat.HeroClass,
                Bot = seat.Bot,
                Ready = seat.Bot || ready.Contains(seat.Slot),
                Team = seats.Length == 4 ? (uint)seat.Team : 0
            });
        }
        return new() { TourneyMatch = m };
    }
    void Welcome(string peer, string player, bool watch)
    {
        var s = seats.FirstOrDefault(s => s.PlayerId == player && !s.Bot);
        var role = s != null ? TourneyRole.Fighter : !entrants.Contains(player) ? TourneyRole.None :
            watch && current != "" ? TourneyRole.Spectator : TourneyRole.Linked;
        bool bluetooth = (Environment.GetEnvironmentVariable("RR_TRANSPORTS") ?? profile.Transport) == "ble";
        int watchCap = int.TryParse(Environment.GetEnvironmentVariable("RR_TOURNEY_WATCH_CAP"), out int chosen) && chosen is >= 0 and <= 40 ? chosen : bluetooth ? 0 : 4;
        int cap = role == TourneyRole.Spectator ? watchCap : bluetooth ? 0 : 16;
        bool full = (role is TourneyRole.Linked or TourneyRole.Spectator) && guests.Values.Count(g => g.Peer != peer && g.Id != player && g.Role == role) >= cap;
        if (full) role = TourneyRole.None;
        BindGuest(guests, ready, new(peer, player, role, s?.Slot ?? -1));
        hub!.Transmit(peer, "rr_ctrl", new()
        {
            TourneyWelcome = new()
            {
                Role = role,
                Full = full,
                Slot = (uint)(s?.Slot ?? 0),
                MatchId = role is TourneyRole.Fighter or TourneyRole.Spectator ? current : "",
                Team = seats.Length == 4 ? (uint)(s?.Team ?? 0) : 0
            }
        });
        if (current != "" && role is TourneyRole.Fighter or TourneyRole.Spectator) hub.Transmit(peer, "rr_ctrl", MatchMessage());
    }
    internal static void BindGuest(Dictionary<string, Guest> guests, HashSet<int> ready, Guest guest)
    {
        if (guest.Role == TourneyRole.None) { DisconnectGuest(guests, ready, guest.Peer); return; }
        // The player keeps their seat when their peer key changes. The old link may close much later.
        var old = guests.Values.FirstOrDefault(g => g.Id == guest.Id && g.Peer != guest.Peer);
        if (old != null) guests.Remove(old.Peer);
        if (guests.TryGetValue(guest.Peer, out var previous))
        {
            if (previous.Id == guest.Id) guest.PingSentAt = previous.PingSentAt;
            else DisconnectGuest(guests, ready, guest.Peer);
        }
        guests[guest.Peer] = guest;
    }
    internal static void DisconnectGuest(Dictionary<string, Guest> guests, HashSet<int> ready, string peer)
    {
        if (guests.Remove(peer, out var guest) && guest.Slot >= 0) ready.Remove(guest.Slot);
    }
    void Broadcast(Envelope packet)
    {
        foreach (var g in guests.Values.Where(g => g.Role is TourneyRole.Fighter or TourneyRole.Spectator)) hub!.Transmit(g.Peer, "rr_ctrl", packet);
        Messages.Enqueue(packet);
    }
    void ReceiveHello(BoothStreams.Packet packet, TourneyHello hello, long now)
    {
        if (packet.Topic != "rr_ctrl" || hello.ProtocolVersion != 14 || (string?)View?["id"] != hello.TournamentId) return;
        string peer = packet.Peer, player = Convert.ToHexStringLower(hello.PlayerId.Span);
        var streams = hub!;
        void WelcomeHello()
        {
            Welcome(peer, player, hello.Watch);
            if (guests.TryGetValue(peer, out var fighter) && fighter.Role == TourneyRole.Fighter)
                castIds.Remove(fighter.Slot);
        }
        if (!hello.Watch && LinkTournament == hello.TournamentId && !entrants.Contains(player) &&
            !guests.ContainsKey(peer) && !seats.Any(s => !s.Bot && s.PlayerId == player))
        {
            // The control stream and the replicated entry document can arrive in either order.
            pendingLinks.Hold(peer, player, hello.TournamentId, now, () => streams.WithOpenStream(packet),
                accepted => streams.WithOpenStream(packet, () =>
                {
                    if (accepted) WelcomeHello();
                    else streams.Transmit(peer, packet.Topic, new() { TourneyWelcome = new() { Role = TourneyRole.None } });
                }));
            return;
        }
        pendingLinks.Forget(peer, player);
        if (NeedsResume) streams.Transmit(peer, packet.Topic, new() { TourneyWelcome = new() { Role = TourneyRole.None, Full = true } });
        else WelcomeHello();
    }

    void Tick(long now)
    {
        foreach (var g in guests.Values.Where(g => !hub!.Connected(g.Peer, "rr_ctrl")).ToArray())
            DisconnectGuest(guests, ready, g.Peer);
        foreach (var p in hub!.Drain())
        {
            var e = p.Message;
            if (e.Ping != null) { hub.Transmit(p.Peer, p.Topic, new() { Pong = new() { ClientTimeMs = e.Ping.ClientTimeMs, ResponderTimeMs = (ulong)now } }); continue; }
            if (e.Pong != null)
            {
                if (p.Topic == "rr_ctrl" && guests.TryGetValue(p.Peer, out var guest) &&
                    guest.PingSentAt is long sent && (uint)sent == e.Pong.ClientTimeMs)
                    RecordPing(guest.Id, now, (int)(now - sent));
                continue;
            }
            if (e.TourneyHello is { } hello)
            {
                ReceiveHello(p, hello, now);
                continue;
            }
            if (!guests.TryGetValue(p.Peer, out var g) || g.Role != TourneyRole.Fighter) continue;
            if (e.TourneyReady?.MatchId == current && p.Topic == "rr_ctrl" && phase == "called" && !NeedsResume && !finishing && pending == null)
            {
                if (ready.Add(g.Slot)) Broadcast(MatchMessage());
                else hub.Transmit(p.Peer, "rr_ctrl", MatchMessage());
            }
            if (e.TourneyCast is { } cast && p.Topic == "rr_ctrl" && match != null && !finishing)
            {
                if (!castIds.TryGetValue(g.Slot, out var recent)) castIds[g.Slot] = recent = new();
                if (!recent.Remember(cast.CastId)) continue;
                e.Slot = (uint)g.Slot;
                match.Send(e);
            }
            if (e.TourneyAim is { } a && p.Topic == "rr_live") aims[g.Slot] = new() { Slot = (uint)g.Slot, CardId = a.CardId, TargetSlot = a.TargetSlot, Progress = a.Progress };
        }
        pendingLinks.Settle(LinkTournament, entrants, now);
        AllReady = seats.Length > 0 && seats.All(s => s.Bot || ready.Contains(s.Slot));
        if (now - clockPing >= 1000)
        {
            clockPing = now;
            Watchers = guests.Values.Count(g => g.Role == TourneyRole.Spectator);
            foreach (var (id, samples) in pings)
                if (samples.Length > 0 && now - samples[^1].Time > 60_000) pings.TryRemove(id, out _);
            foreach (var g in guests.Values)
            {
                if (g.Role == TourneyRole.Linked && phase == "live") continue;
                g.PingSentAt = now;
                hub.Transmit(g.Peer, "rr_ctrl", new() { Ping = new() { ClientTimeMs = (uint)now } });
            }
            if (countdown > 0) Broadcast(MatchMessage());
        }
        if (countdown > 0 && now >= countdown && !finishing)
        {
            countdown = 0; match = RulesSession.Create("booth", seats.Select(s => s.HeroClass).ToArray(), matchId: current,
                botSeats: string.Join(",", seats.Where(s => s.Bot).Select(s => s.Slot))); Broadcast(MatchMessage());
        }
        Envelope? newestPublicState = null;
        while (match != null && match.Messages.TryDequeue(out var e))
        {
            if (e.TourneyState is { } state)
            {
                state.Aims.AddRange(aims.Values.Where(a => a.CardId != 0));
                foreach (var g in guests.Values.Where(g => g.Slot == (int)e.Slot && g.Role == TourneyRole.Fighter)) hub.Transmit(g.Peer, "rr_live", e);
                if (e.Slot == 0)
                {
                    var publicView = e.Clone();
                    publicView.TourneyState.Hand.Clear();
                    publicView.TourneyState.BlockedCards.Clear();
                    publicView.TourneyState.PowerMilli = 0;
                    newestPublicState = publicView;
                    Messages.Enqueue(publicView);
                }
            }
            else if (e.TourneyCastResult != null)
            { foreach (var g in guests.Values.Where(g => g.Role == TourneyRole.Fighter && g.Slot == (int)e.Slot)) hub.Transmit(g.Peer, "rr_ctrl", e); }
            else if (e.TourneyMatch?.Outcome is { } result)
            {
                completion = result; finishing = true;
                Action("result", new() { ["side"] = seats.Length == 4 ? result.WinnerTeam : result.WinnerSlot }); StopFight();
            }
            else Broadcast(e);
        }
        if (newestPublicState != null && match != null && spectatorSnapshots.CanSend(now))
            foreach (var guest in guests.Values.Where(g => g.Role == TourneyRole.Spectator))
                hub.Transmit(guest.Peer, "rr_live", newestPublicState);
    }

    string? LinkTournament => !NeedsResume && (string?)View?["status"] is "registration" or "running" ? (string?)View?["id"] : null;

    internal sealed class PendingLinks
    {
        sealed record Link(string Player, string Tournament, long Since, Func<bool> Open, Action<bool> Reply);
        readonly Dictionary<string, Link> waiting = [];

        internal void Hold(string peer, string player, string tournament, long now, Func<bool> open, Action<bool> reply)
        {
            // Repeated hellos on an open stream keep the original deadline. A replaced stream starts its own wait.
            if (waiting.TryGetValue(peer, out var previous) && previous.Player == player &&
                previous.Tournament == tournament && previous.Open()) return;
            Forget(peer, player);
            waiting[peer] = new(player, tournament, now, open, reply);
        }

        internal void Forget(string peer, string player)
        {
            waiting.Remove(peer);
            foreach (var (other, link) in waiting)
                if (link.Player == player) waiting.Remove(other);
        }

        internal void Settle(string? tournament, HashSet<string> entrants, long now)
        {
            foreach (var (peer, link) in waiting)
            {
                if (!link.Open()) { waiting.Remove(peer); continue; }
                bool sameTournament = tournament == link.Tournament;
                bool accepted = sameTournament && entrants.Contains(link.Player);
                if (sameTournament && !accepted && now - link.Since < 10_000) continue;
                waiting.Remove(peer);
                link.Reply(accepted);
            }
        }
    }

    // Fighters and the local booth keep their own cadence. A delayed tick sends only the newest public snapshot.
    internal sealed class SpectatorSnapshots
    {
        long? lastSent;
        internal bool CanSend(long now)
        {
            if (lastSent is long previous && now - previous < 200) return false;
            lastSent = now;
            return true;
        }
        internal void Reset() => lastSent = null;
    }
}
