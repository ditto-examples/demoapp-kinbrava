using System.Collections.Concurrent;
using System.Diagnostics;
using System.Text.Json;
using System.Text.Json.Nodes;
using DittoSDK;
using Runeraid.V1;

namespace RuneRaid;

internal sealed class EventRpc : IDisposable
{
    readonly Process rules = Process.Start(RulesCommand.Create(["events"]))!;
    public EventRpc()
    {
        rules.ErrorDataReceived += (_, e) => { if (e.Data != null) Console.Error.WriteLine(e.Data); };
        rules.BeginErrorReadLine();
    }
    public async Task<JsonNode> Call(JsonObject request, CancellationToken token)
    {
        await rules.StandardInput.WriteLineAsync(request.ToJsonString().AsMemory(), token);
        await rules.StandardInput.FlushAsync(token);
        var line = await rules.StandardOutput.ReadLineAsync(token) ?? throw new EndOfStreamException("Event rules stopped");
        var result = JsonNode.Parse(line)!;
        if (result["error"] is { } error) throw new InvalidOperationException(error.ToString());
        return result["value"] ?? throw new InvalidDataException("Missing result from event rules");
    }
    public void Dispose()
    {
        rules.StandardInput.Close();
        if (!rules.WaitForExit(1000)) rules.Kill(entireProcessTree: true);
        rules.Dispose();
    }
}

internal sealed class EventSession : IDisposable
{
    readonly Profile profile;
    readonly string mode, storage;
    readonly string? connect;
    readonly ConcurrentQueue<JsonObject> commands = new();
    readonly CancellationTokenSource stop = new();
    readonly Task worker;
    int disposed;
    string selectedId = "", message = "";
    JsonNode? view;
    JsonObject lookup = new() { ["method"] = "name", ["query"] = "" };
    volatile bool watch;
    MeshSession? link;
    public ConcurrentQueue<Envelope> Packets { get; } = new();
    public void Watch() => watch = true;
    public void Send(Envelope e) => Volatile.Read(ref link)?.Send(e);
    public JsonNode? View => Volatile.Read(ref view);
    public string Message => Volatile.Read(ref message);
    public string SelectedId => Volatile.Read(ref selectedId);
    internal static string PlayerId(Profile p) => Convert.ToHexStringLower(p.Hello.Hello.PlayerId.Span);
    public EventSession(Profile profile, string mode, string? storage = null, string? connect = null)
    {
        this.profile = profile; this.mode = mode; this.storage = storage ?? Path.Combine(Profile.Folder, "mesh"); this.connect = connect ?? Environment.GetEnvironmentVariable("RR_TCP_CONNECT");
        worker = Task.Run(() => Work(stop.Token));
    }
    public void Select(string id) => Queue("select", new() { ["id"] = id });
    public void Queue(string action, JsonObject? values = null)
    {
        var command = values ?? new();
        command["action"] = action;
        commands.Enqueue(command);
    }

    async Task Work(CancellationToken token)
    {
        try
        {
            using var rules = new EventRpc();
            var hero = new RegistrationHero(profile);
            using var ditto = MeshSession.Open(storage);
            using var relay = new EventRelay(ditto, mode == "tournament" ? ["tournaments", "tournamentEntries"] : ["runs", "arenaResults", "claims"]);
            DesktopMesh.Player(ditto, profile, "lobby"); DesktopMesh.Configure(ditto, profile, connect);
            ditto.Sync.Start();
            var subs = new List<IDisposable>();
            var collections = mode == "tournament" ? new[] { "tournaments", "tournamentEntries" } : new[] { "runs", "arenaResults", "claims" };
            string linkKey = "";
            Envelope? greeting = null;
            long retryHello = 0;
            try
            {
                foreach (var name in collections)
                    subs.Add(ditto.Sync.RegisterSubscription($"SELECT * FROM {name}", new Dictionary<string, object>()));
                while (!token.IsCancellationRequested)
                {
                    var request = new JsonObject
                    {
                        ["event"] = profile.EventName,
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
                    foreach (var name in collections)
                    {
                        using var records = await ditto.Store.ExecuteAsync($"SELECT * FROM {name}");
                        var docs = new JsonArray();
                        foreach (var result in records.Items) docs.Add(JsonNode.Parse(result.JsonString()));
                        request[name switch { "tournamentEntries" => "entries", "arenaResults" => "arena", _ => name }] = docs;
                    }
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
                            wrote = true;
                            break;
                        }
                        catch (Exception e) when (!token.IsCancellationRequested) { message = e.Message; }
                    }
                    if (wrote) continue;
                    request["action"] = mode == "tournament" ? "view" : mode == "leaderboard" ? "rank" : "lookup";
                    request["id"] = SelectedId;
                    if (mode == "claims")
                        foreach (var pair in lookup) if (pair.Key != "action") request[pair.Key] = pair.Value?.DeepClone();
                    try
                    {
                        var next = await rules.Call(request, token);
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
                                if (link != null) { link.Dispose(); await link.Stopped; }
                                link = null;
                                retryHello = 0;
                                linkKey = key;
                                greeting = new()
                                {
                                    TourneyHello = new()
                                    {
                                        PlayerId = profile.Hello.Hello.PlayerId,
                                        HeroId = profile.HeroId,
                                        TournamentId = SelectedId,
                                        ProtocolVersion = 13,
                                        Watch = watching
                                    }
                                };
                                if (key.Length > 0) link = new(ditto, host, greeting, idle);
                            }
                            while (link != null && link.Messages.TryDequeue(out var e))
                            {
                                if (e.TourneyWelcome is { } welcome) retryHello = welcome.Role == TourneyRole.None ? Environment.TickCount64 + (watching ? 15_000 : 30_000) : 0;
                                if (e.TourneyWelcome is { Role: TourneyRole.Fighter } w && w.MatchId == up)
                                    link.Send(new() { TourneyReady = new() { MatchId = w.MatchId } });
                                Packets.Enqueue(e);
                            }
                            if (link != null && greeting != null && retryHello > 0 && Environment.TickCount64 >= retryHello)
                            {
                                retryHello = Environment.TickCount64 + (watching ? 15_000 : 30_000);
                                link.Send(greeting.Clone());
                            }
                        }
                    }
                    catch (InvalidOperationException e) { message = e.Message; Volatile.Write(ref view, null); }
                    await Task.Delay(350, token);
                }
            }
            finally { if (link != null) { link.Dispose(); await link.Stopped; } foreach (var sub in subs) sub.Dispose(); }
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        catch (Exception e) { message = e.Message; }
    }

    public void Dispose()
    {
        if (Interlocked.Exchange(ref disposed, 1) != 0) return;
        stop.Cancel();
        worker.GetAwaiter().GetResult();
        stop.Dispose();
    }
}
