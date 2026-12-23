using System.Collections.Concurrent;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading.Channels;
using DittoSDK;
using DittoSDK.Exceptions;
using DittoSDK.Store;
using Runeraid.V1;

namespace RuneRaid;

internal sealed class EventSession : IDisposable, IAsyncDisposable
{
    readonly Profile profile;
    readonly string mode, storage;
    readonly string? connect;
    readonly JsonNode? prizeIds;
    readonly ConcurrentQueue<JsonObject> commands = new();
    readonly CancellationTokenSource stop = new();
    readonly Task worker;
    int disposed;
    string selectedId = "", message = "";
    JsonNode? view;
    JsonObject lookup = new() { ["method"] = "name", ["query"] = "" };
    volatile bool watch;
    readonly Channel<bool> changes = Channel.CreateBounded<bool>(new BoundedChannelOptions(1) { SingleReader = true });
    volatile bool allTime;
    internal bool AllTime
    {
        get => allTime;
        set
        {
            if (value == allTime) return;
            allTime = value;
            changes.Writer.TryWrite(true);
        }
    }
    MeshSession? link;
    // Match packets go to the screen as the link receives them; the documents refresh on their own cadence.
    internal readonly LinkInbox Inbox = new();
    public bool TryReceive(out Envelope packet) => Inbox.TryReceive(out packet);
    public bool Watching => watch;
    public void Watch() { watch = true; changes.Writer.TryWrite(true); }
    // Swift's TournamentClient.stopWatching: say hello as an idle entrant again, so the spectator link is dropped.
    public void StopWatching() { watch = false; changes.Writer.TryWrite(true); }
    public void Send(Envelope e) => Volatile.Read(ref link)?.Send(e);
    public JsonNode? View => Volatile.Read(ref view);
    public string Message => Volatile.Read(ref message);
    public string SelectedId => Volatile.Read(ref selectedId);
    internal static string PlayerId(Profile p) => Convert.ToHexStringLower(p.Hello.Hello.PlayerId.Span);
    public EventSession(Profile profile, string mode, string? storage = null, string? connect = null)
    {
        this.profile = profile; this.mode = mode; this.storage = storage ?? Path.Combine(Profile.Folder, "mesh"); this.connect = connect ?? Environment.GetEnvironmentVariable("RR_TCP_CONNECT");
        if (mode == "prizes")
            prizeIds = JsonSerializer.SerializeToNode(profile.PrizesForHero().Select(p => new { record = p.RunId, hash = p.Hash }));
        worker = Task.Run(() => Work(stop.Token));
    }
    public void Select(string id) => Queue("select", new() { ["id"] = id });
    public void Queue(string action, JsonObject? values = null)
    {
        var command = values ?? new();
        command["action"] = action;
        commands.Enqueue(command);
        changes.Writer.TryWrite(true);
    }

    async Task Work(CancellationToken token)
    {
        try
        {
            var rules = EventRpc.Shared;
            var hero = new RegistrationHero(profile);
            using var ditto = MeshSession.Open(storage);
            using var relay = new EventRelay(ditto, mode == "tournament" ? ["tournaments", "tournamentEntries"] : ["runs", "arenaResults", "claims"]);
            DesktopMesh.Player(ditto, profile, "lobby"); DesktopMesh.Configure(ditto, profile, connect);
            ditto.Sync.Start();
            var subs = new List<IDisposable>();
            var collections = mode == "tournament" ? new[] { "tournaments", "tournamentEntries" } : new[] { "runs", "arenaResults", "claims" };
            // Tournament links and presence still need their periodic handshake tick.
            // Record screens wake on writes and filter changes. Only the worker reads the store.
            bool observeRecords = mode != "tournament";
            var dirty = new ConcurrentDictionary<string, bool>();
            var observers = new List<DittoStoreObserver>();
            var snapshots = new Dictionary<string, JsonArray>();
            void Invalidate(string name)
            {
                dirty[name] = true;
                changes.Writer.TryWrite(true);
            }

            string linkKey = "";
            Envelope? greeting = null;
            // Swift's TourneyCorrectionNotice: the booth's change to my last result, kept until my next match is up.
            JsonNode? before = null;
            string beforeId = "", notice = "";
            try
            {
                foreach (var name in collections)
                {
                    string query = $"SELECT * FROM {name}";
                    subs.Add(ditto.Sync.RegisterSubscription(query, new Dictionary<string, object>()));
                    if (observeRecords)
                    {
                        observers.Add(ditto.Store.RegisterObserver(query, result =>
                        {
                            result.Dispose();
                            Invalidate(name);
                        }));
                        Invalidate(name);
                    }
                }
                while (!token.IsCancellationRequested)
                {
                    if (observeRecords) await changes.Reader.ReadAsync(token);
                    var request = new JsonObject
                    {
                        ["event"] = mode == "leaderboard" && AllTime ? "" : profile.SharedEventName,
                        ["player"] = PlayerId(profile),
                        ["hostCode"] = profile.DeviceId[..4].ToUpperInvariant(),
                        ["peers"] = JsonSerializer.SerializeToNode(ditto.Presence.Graph.RemotePeers.Select(p => p.PeerKey)),
                        ["hero"] = JsonSerializer.SerializeToNode(new
                        {
                            heroId = profile.HeroId,
                            name = profile.Name,
                            heroClass = profile.ClassId,
                            portraitId = profile.Portrait,
                            peerKey = ditto.Presence.Graph.LocalPeer.PeerKey,
                            deviceCode = profile.DeviceId[..4].ToUpperInvariant()
                        })
                    };
                    bool readFailed = false;
                    foreach (var name in collections)
                    {
                        string key = name switch { "tournamentEntries" => "entries", "arenaResults" => "arena", _ => name };
                        if (!observeRecords || dirty.TryRemove(name, out _))
                        {
                            try
                            {
                                using var records = await ditto.Store.ExecuteAsync($"SELECT * FROM {name}");
                                var docs = new JsonArray(records.Items.Select(item => JsonNode.Parse(item.JsonString())).ToArray());
                                if (observeRecords) snapshots[key] = docs;
                                else request[key] = docs;
                            }
                            catch (DittoException e) when (observeRecords && !token.IsCancellationRequested)
                            {
                                message = e.Message;
                                Invalidate(name);
                                readFailed = true;
                                await Task.Delay(350, token);
                                break;
                            }
                        }
                        if (observeRecords) request[key] = snapshots[key].DeepClone();
                    }
                    if (readFailed) continue;
                    if (mode == "tournament" && await hero.Reconcile(ditto, rules, request, token)) continue;
                    bool wrote = false;
                    while (commands.TryDequeue(out var cmd))
                    {
                        string action = cmd["action"]!.ToString();
                        if (action == "select") { Volatile.Write(ref selectedId, cmd["id"]!.ToString()); continue; }
                        if (action == "lookup") { lookup = cmd; continue; }
                        try
                        {
                            var command = (JsonObject)request.DeepClone();
                            command["action"] = action;
                            command["id"] = SelectedId;
                            foreach (var pair in cmd) command[pair.Key] = pair.Value?.DeepClone();
                            var doc = await rules.Call(command, token);
                            var collection = action == "claim" ? "claims" : "tournamentEntries";
                            using var update = await ditto.Store.ExecuteAsync($"INSERT INTO {collection} DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
                                new() { ["doc"] = Documents.Value(doc)! });
                            message = "";
                            if (observeRecords) Invalidate(collection);
                            wrote = true;
                            break;
                        }
                        catch (Exception e) when (!token.IsCancellationRequested) { message = e.Message; }
                    }
                    if (wrote) continue;
                    request["action"] = mode == "tournament" ? "view" : mode == "leaderboard" ? "rank" : mode == "prizes" ? "prizeStatuses" : "lookup";
                    if (prizeIds != null) request["codes"] = prizeIds.DeepClone();
                    request["id"] = SelectedId;
                    if (mode == "tournament" && beforeId == SelectedId) request["before"] = before?.DeepClone();
                    if (mode == "claims")
                        foreach (var pair in lookup) if (pair.Key != "action") request[pair.Key] = pair.Value?.DeepClone();
                    try
                    {
                        var next = await rules.Call(request, token);
                        if (mode == "tournament" && next is JsonObject shown)
                        {
                            string selected = (string?)request["id"] ?? "";
                            if (selected != beforeId || shown["ladder"] == null || shown["ladder"]?["up"] != null) notice = "";
                            if ((string?)shown["correction"] is { Length: > 0 } line) notice = line;
                            shown["correctionNotice"] = notice.Length > 0 ? notice : null;
                            before = shown["bracket"]?.DeepClone();
                            beforeId = selected;
                        }
                        Volatile.Write(ref view, next);
                        if (mode == "tournament")
                        {
                            var up = (string?)next["ladder"]?["up"]?["matchId"];
                            bool watching = watch && (bool?)next["ladder"]?["canWatch"] == true && up == null;
                            bool idle = !watching && up == null;
                            bool entrant = (string?)next["mine"]?["state"] == "REGISTERED" || next["ladder"]?["state"]?.ToString() is "IN" or "OUT";
                            string host = (string?)next["host"] ?? "";
                            string key = host != "" && (entrant || up != null || watching) ? $"{SelectedId}/{host}/{up}/{watching}/{idle}" : "";
                            if (linkKey != key)
                            {
                                Inbox.Attach(null, called: false, watching: false);
                                if (link != null) { link.Dispose(); await link.Stopped; }
                                link = null;
                                linkKey = key;
                                greeting = new()
                                {
                                    TourneyHello = new()
                                    {
                                        PlayerId = profile.Hello.Hello.PlayerId,
                                        HeroId = profile.HeroId,
                                        TournamentId = SelectedId,
                                        ProtocolVersion = 14,
                                        Watch = watching
                                    }
                                };
                                if (key.Length > 0) link = new(ditto, host, greeting, idle, fighterMatch: up);
                                Inbox.Attach(link, called: up != null, watching);
                            }
                            if (link != null && greeting != null && Inbox.RetryDue(Environment.TickCount64))
                                link.Send(greeting.Clone());
                        }
                    }
                    catch (InvalidOperationException e) { message = e.Message; Volatile.Write(ref view, null); }
                    if (!observeRecords) await Task.Delay(350, token);
                }
            }
            finally
            {
                foreach (var observer in observers) { observer.Cancel(); observer.Dispose(); }
                Inbox.Attach(null, called: false, watching: false);
                if (link != null) { link.Dispose(); await link.Stopped; }
                foreach (var sub in subs) sub.Dispose();
            }
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        catch (Exception e) { message = e.Message; }
    }

    public void Dispose() => DisposeAsync().AsTask().GetAwaiter().GetResult();

    public ValueTask DisposeAsync() => Interlocked.Exchange(ref disposed, 1) == 0
        ? SessionShutdown.StopAsync(stop, worker) : ValueTask.CompletedTask;
}

// The tournament link's messages, read by the screen every frame. A refused hello (role NONE) is said again after
// 15 s while watching and 30 s otherwise, as Swift's TourneyMatchClient; a called fighter never retries.
internal sealed class LinkInbox
{
    readonly Lock gate = new();
    Session? link;
    bool called, watching;
    long retryAt;

    internal void Attach(Session? next, bool called, bool watching)
    {
        lock (gate) { link = next; this.called = called; this.watching = watching; retryAt = 0; }
    }

    internal bool TryReceive(out Envelope packet)
    {
        lock (gate)
        {
            packet = null!;
            if (link == null || !link.Messages.TryDequeue(out var e)) return false;
            if (!called && e.TourneyWelcome is { } welcome)
                retryAt = welcome.Role == TourneyRole.None ? Environment.TickCount64 + (watching ? 15_000 : 30_000) : 0;
            packet = e;
            return true;
        }
    }

    internal bool RetryDue(long now)
    {
        lock (gate)
        {
            if (retryAt <= 0 || now < retryAt) return false;
            retryAt = now + (watching ? 15_000 : 30_000);
            return true;
        }
    }
}
