using DittoSDK.Transport;
using System.Text.Json;
using System.Text.Json.Nodes;
using DittoSDK;
using DittoSDK.DataStreams;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal sealed class MeshSession : Session
{
    readonly CancellationTokenSource stop = new();
    readonly object gate = new();
    readonly Task worker;
    internal Task Stopped => worker;
    int disposed;
    readonly LatencyLog latency = new("player");
    readonly System.Collections.Concurrent.ConcurrentQueue<TransportMode> transportChanges = new();
    public volatile int LastRtt;
    int received;
    long sampleTime = Environment.TickCount64;
    internal volatile int MessagesPerSecond;
    internal volatile int[] PingSamples = [];
    internal volatile string HostRoute = "", EventLabel = "";
    internal bool ControlOpen { get { lock (gate) return links.ContainsKey("rr_ctrl"); } }
    readonly System.Collections.Concurrent.ConcurrentQueue<PhaseChange> phases = new();
    readonly Dictionary<string, DittoDataStream> links = [];
    readonly Dictionary<string, uint> sequences = [];

    public MeshSession(Profile profile)
    {
        status = "Looking for table " + profile.Code;
        worker = Task.Run(() => Run(profile, stop.Token));
    }

    // A tournament entrant keeps the same peer identity that registered its entry.
    internal MeshSession(Ditto ditto, string peer, Envelope hello, bool idle, string? fighterMatch = null)
    {
        status = "Connecting to the booth";
        worker = Task.Run(async () =>
        {
            try
            {
                var ctrl = Link(ditto, peer, "rr_ctrl", hello, stop.Token, fighterMatch: fighterMatch);
                if (idle) await ctrl;
                else await Task.WhenAll(ctrl, Link(ditto, peer, "rr_live", hello, stop.Token));
            }
            catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
            catch (Exception e) { status = e.Message; }
        });
    }

    internal static bool HasConfiguration => !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("RR_DITTO_PROPERTIES")) ||
        !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("DITTO_DATABASE_ID"));

    internal static string StoreFolder => Path.Combine(Profile.Folder, "mesh");

    internal static Ditto Open(string folder)
    {
        var ditto = OpenStore(folder);
        if (folder == StoreFolder)
        {
            try { ArenaStoreMigration.Import(ditto, folder).GetAwaiter().GetResult(); }
            catch (Exception error)
            {
                // Keep the main store usable. The next open retries the legacy import.
                Console.Error.WriteLine("Could not import previous Arena records: " + error.Message);
            }
        }
        return ditto;
    }

    internal static Ditto OpenStore(string folder)
    {
        // Credentials remain in local environment or the developer's ignored properties file.
        var configFile = Environment.GetEnvironmentVariable("RR_DITTO_PROPERTIES");
        var properties = new Dictionary<string, string>();
        if (!string.IsNullOrEmpty(configFile))
            foreach (var line in File.ReadLines(configFile))
            {
                var parts = line.Split('=', 2);
                if (parts.Length == 2) properties[parts[0].Trim()] = parts[1].Trim();
            }
        string Get(string env, string key) =>
            Environment.GetEnvironmentVariable(env) ?? properties.GetValueOrDefault(key) ?? "";
        var id = Get("DITTO_DATABASE_ID", "dittoDatabaseId");
        var license = Get("DITTO_OFFLINE_LICENSE", "dittoOfflineLicense");
        var url = Get("DITTO_CONNECT_URL", "dittoConnectUrl");
        var token = Get("DITTO_DEVELOPMENT_TOKEN", "dittoDevelopmentToken");
        bool server = Environment.GetEnvironmentVariable("RR_USE_SERVER") == "1" || (license.Length == 0 && url.Length != 0);
        if (id.Length == 0 || (server ? token.Length == 0 || url.Length == 0 : license.Length == 0))
            throw new InvalidOperationException(server ? "Ditto Server requires a database ID, connect URL and development token." : "Set DITTO_DATABASE_ID and DITTO_OFFLINE_LICENSE to join a table.");
        Directory.CreateDirectory(folder);
        var config = new DittoConfig(id, server ? new DittoConfigConnect.Server(new Uri(url)) : new DittoConfigConnect.SmallPeersOnly(), folder)
        {
            SystemParameters = new() { ["ngn_data_streams_enabled"] = true, ["ngn_sync_enabled"] = false }
        };
        var ditto = Ditto.Open(config);
        try
        {
            if (server) ditto.Auth.ExpirationHandler = (endpoint, _) => endpoint.Auth.LoginAsync(token, DittoSDK.Auth.DittoAuthenticationProvider.Development);
            else ditto.SetOfflineOnlyLicenseToken(license);
            return ditto;
        }
        catch { ditto.Dispose(); throw; }
    }

    async Task Run(Profile profile, CancellationToken token)
    {
        try
        {
            using var ditto = Open(Path.Combine(Profile.Folder, "mesh"));
            using var relay = new EventRelay(ditto);
            var rules = EventRpc.Shared;
            if (profile.NextCode.Length == 0) await profile.GenerateCode(rules, token);
            DesktopMesh.Player(ditto, profile, "raid");
            DesktopMesh.Configure(ditto, profile, Environment.GetEnvironmentVariable("RR_TCP_CONNECT"));
            ditto.Sync.Start();
            var hello = profile.Hello;
            const string query = "SELECT * FROM tables WHERE _id.eventId = :eventId AND joinCode = :code AND status = 'open'";
            Dictionary<string, object> args = new() { ["eventId"] = "dev", ["code"] = profile.Code };
            using var sub = ditto.Sync.RegisterSubscription(query, args);
            while (!token.IsCancellationRequested)
            {
                using var result = await ditto.Store.ExecuteAsync(query, args);
                var peers = ditto.Presence.Graph.RemotePeers.Select(p => p.PeerKey).ToHashSet();
                var table = result.Items.Select(r => JsonNode.Parse(r.JsonString()))
                    .Where(doc => peers.Contains((string?)doc?["hostPeerKey"] ?? ""))
                    .OrderByDescending(doc => (string?)doc?["updatedAt"], StringComparer.Ordinal)
                    .FirstOrDefault();
                var peer = (string?)table?["hostPeerKey"];
                if (peer != null)
                {
                    EventLabel = string.Join(" · ", new[] { (string?)table?["tableLabel"], (string?)table?["eventName"] }.Where(s => !string.IsNullOrWhiteSpace(s)));
                    // Both topics serve the same match. A failure on one reconnects just that topic.
                    using var session = CancellationTokenSource.CreateLinkedTokenSource(token);
                    try
                    {
                        var ctrl = Link(ditto, peer, "rr_ctrl", hello, session.Token, profile);
                        var live = Link(ditto, peer, "rr_live", hello, session.Token, profile);
                        try
                        {
                            while (!token.IsCancellationRequested && ditto.Presence.Graph.RemotePeers.Any(p => p.PeerKey == peer))
                            {
                                while (transportChanges.TryDequeue(out var mode)) DesktopMesh.Configure(ditto, profile, Environment.GetEnvironmentVariable("RR_TCP_CONNECT"), overrideMode: mode switch { TransportMode.Bluetooth => "ble", TransportMode.P2PWifi => "p2p", TransportMode.Wifi => "lan", _ => "all" });
                                while (phases.TryDequeue(out var phase))
                                {
                                    var previous = profile.NextHash;
                                    await profile.NotePhase(phase, rules, token);
                                    if (previous != profile.NextHash) SendOn("rr_ctrl", profile.Hello);
                                }
                                await Task.Delay(100, session.Token);
                            }
                        }
                        finally { session.Cancel(); await Task.WhenAll(ctrl, live); }
                    }
                    finally { session.Cancel(); }
                }
                await Task.Delay(500, token);
            }
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        catch (Exception error) { status = error.Message; }
    }

    async Task Link(Ditto ditto, string peer, string topic, Envelope hello, CancellationToken token, Profile? profile = null, string? fighterMatch = null)
    {
        bool live = topic == "rr_live";
        var options = new DittoDataStreamConnectOptions
        {
            Timeout = TimeSpan.FromSeconds(4),
            Reliability = live ? DittoDataStreamReliability.Unreliable : DittoDataStreamReliability.Reliable
        };
        while (!token.IsCancellationRequested)
        {
            try
            {
                using var candidate = await ditto.DataStreams.ConnectAsync(peer, topic, options, token);
                long lastReceived = Environment.TickCount64;
                uint? lastSequence = null;
                var fighter = fighterMatch == null ? null : new FighterHandshake(fighterMatch, hello);
                bool opened = false;
                object inboundGate = new();
                using var stream = candidate.Open(inbound =>
                {
                    lock (inboundGate)
                    {
                        Envelope e;
                        try { e = Envelope.Parser.ParseFrom(inbound.Payload); } catch (InvalidProtocolBufferException) { return; }
                        Interlocked.Exchange(ref lastReceived, Environment.TickCount64);
                        if (fighter != null && (e.TourneyWelcome != null || e.TourneyMatch != null))
                        {
                            fighter.Receive(e);
                            if (opened && fighter.Due(Environment.TickCount64) is { } response) SendOn(topic, response);
                        }
                        if (e.Ping != null && (live || hello.ArenaHello == null))
                        {
                            SendOn(topic, new()
                            {
                                Pong = new()
                                {
                                    ClientTimeMs = e.Ping.ClientTimeMs,
                                    ResponderTimeMs = (ulong)Environment.TickCount64
                                }
                            });
                            return;
                        }
                        Interlocked.Increment(ref received);
                        if (e.Pong != null && (live || hello.ArenaHello == null))
                        {
                            if (!live)
                            {
                                LastRtt = unchecked((int)((uint)Environment.TickCount64 - e.Pong.ClientTimeMs));
                                var graph = ditto.Presence.Graph;
                                latency.Record(graph, peer, LastRtt);
                                if (profile != null && LastRtt >= 0)
                                {
                                    long now = Environment.TickCount64, span = now - sampleTime;
                                    if (span >= 900)
                                    {
                                        MessagesPerSecond = (int)(1000L * Interlocked.Exchange(ref received, 0) / span);
                                        sampleTime = now;
                                    }
                                    PingSamples = [.. PingSamples.TakeLast(59), LastRtt];
                                    HostRoute = string.Join(" + ", graph.LocalPeer.Connections
                                        .Where(c => c.PeerKey1 == peer || c.PeerKey2 == peer).Select(c => c.ConnectionType.ToString()).Distinct());
                                }
                            }
                            return;
                        }
                        if (!live && profile != null && e.SetTransports != null) transportChanges.Enqueue(e.SetTransports.Mode);
                        if (live && lastSequence is uint previous && unchecked((int)(e.Seq - previous)) <= 0) return;
                        lastSequence = e.Seq;
                        if (!live && profile != null && e.Phase != null) phases.Enqueue(e.Phase);
                        Messages.Enqueue(e);
                    }
                });
                lock (gate) links[topic] = stream;
                try
                {
                    SendOn(topic, profile?.Hello ?? hello.Clone());
                    lock (inboundGate) opened = true;
                    if (!live) status = "Connected";
                    while (stream.CurrentStatus == DittoDataStreamStatus.Open && Environment.TickCount64 - Interlocked.Read(ref lastReceived) < 10_000)
                    {
                        if (fighter != null)
                        {
                            lock (inboundGate)
                                if (fighter.Due(Environment.TickCount64) is { } retry) SendOn(topic, retry);
                        }
                        if (live || hello.ArenaHello == null) SendOn(topic, new() { Ping = new() { ClientTimeMs = (uint)Environment.TickCount64 } });
                        await Task.Delay(1000, token);
                    }
                }
                finally { lock (gate) links.Remove(topic); }
            }
            catch (OperationCanceledException) when (token.IsCancellationRequested) { return; }
            catch (Exception error) { status = $"Reconnecting {topic}: {error.Message}"; }
            await Task.Delay(750, token);
        }
    }

    void SendOn(string topic, Envelope message)
    {
        lock (gate)
        {
            if (!links.TryGetValue(topic, out var stream) || stream.CurrentStatus != DittoDataStreamStatus.Open) return;
            message.Seq = sequences[topic] = unchecked(sequences.GetValueOrDefault(topic) + 1);
            var bytes = message.ToByteArray();
            DesktopMesh.Send(stream, bytes);
        }
    }

    public override void Send(Envelope message) => SendOn(message.ArenaState != null || message.ArenaAim != null || message.Aim != null || message.DoorHover != null || message.TourneyAim != null ? "rr_live" : "rr_ctrl", message);

    public override void Dispose()
    {
        if (Interlocked.Exchange(ref disposed, 1) != 0) return;
        stop.Cancel();
        worker.GetAwaiter().GetResult(); latency.Dispose(); stop.Dispose();
    }
}
