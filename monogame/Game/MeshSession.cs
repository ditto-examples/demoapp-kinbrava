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
    internal override bool HoldsSeat => !worker.IsCompleted;
    int disposed;
    readonly LatencyLog latency = new("player");
    readonly System.Collections.Concurrent.ConcurrentQueue<TransportMode> transportChanges = new();
    readonly HostTransports hostTransports = new();
    public volatile int LastRtt;
    int received;
    long sampleTime = Environment.TickCount64;
    internal volatile int MessagesPerSecond;
    internal volatile int[] PingSamples = [];
    RaidPrizeWatch? prizeWatch;
    internal RaidPrizeView? ResultPrize => Volatile.Read(ref prizeWatch)?.View;
    internal volatile string TableCode = "";
    internal volatile string HostRoute = "", EventLabel = "";
    internal bool ControlOpen { get { lock (gate) return links.ContainsKey("rr_ctrl"); } }
    readonly System.Collections.Concurrent.ConcurrentQueue<PhaseChange> phases = new();
    readonly Dictionary<string, DittoDataStream> links = [];
    readonly Dictionary<string, uint> sequences = [];
    volatile bool findAnotherHost;

    public MeshSession(Profile profile, bool nearest = false)
    {
        status = nearest ? "Looking for a nearby table" : "Looking for table " + profile.Code;
        worker = Task.Run(() => Run(profile, stop.Token, nearest));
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

    internal static bool HasConfiguration
    {
        get
        {
            try { return DesktopDittoSettings.Current.Configured; }
            catch (IOException) { return false; }
            catch (UnauthorizedAccessException) { return false; }
        }
    }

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
        var settings = DesktopDittoSettings.Current;
        bool server = settings.UseServer;
        if (!settings.Configured)
            throw new InvalidOperationException("Missing Ditto client settings. Build with the mobile ditto.properties file or set RR_DITTO_PROPERTIES.");
        Directory.CreateDirectory(folder);
        var config = new DittoConfig(settings.DatabaseId, server ? new DittoConfigConnect.Server(new Uri(settings.ConnectUrl)) : new DittoConfigConnect.SmallPeersOnly(), folder)
        {
            SystemParameters = new() { ["ngn_data_streams_enabled"] = true, ["ngn_sync_enabled"] = false }
        };
        var ditto = Ditto.Open(config);
        try
        {
            if (server) ditto.Auth.ExpirationHandler = (endpoint, _) => endpoint.Auth.LoginAsync(settings.DevelopmentToken, DittoSDK.Auth.DittoAuthenticationProvider.Development);
            else ditto.SetOfflineOnlyLicenseToken(settings.OfflineLicense);
            return ditto;
        }
        catch { ditto.Dispose(); throw; }
    }

    async Task Run(Profile profile, CancellationToken token, bool nearest)
    {
        try
        {
            using var ditto = Open(Path.Combine(Profile.Folder, "mesh"));
            using var relay = new EventRelay(ditto);
            using var prizes = new RaidPrizeWatch(ditto);
            Volatile.Write(ref prizeWatch, prizes);
            var rules = EventRpc.Shared;
            if (profile.NextCode.Length == 0) await profile.GenerateCode(rules, token);
            DesktopMesh.Player(ditto, profile, "raid");
            DesktopMesh.Configure(ditto, profile, Environment.GetEnvironmentVariable("RR_TCP_CONNECT"));
            ditto.Sync.Start();
            var hello = profile.Hello;
            string query = "SELECT * FROM tables WHERE _id.eventId = :eventId AND status = 'open'";
            Dictionary<string, object> args = new() { ["eventId"] = "dev" };
            if (!nearest) { query += " AND joinCode = :code"; args["code"] = profile.Code; }
            using var sub = ditto.Sync.RegisterSubscription(query, args);
            var retryAt = new Dictionary<string, long>();
            while (!token.IsCancellationRequested)
            {
                using var result = await ditto.Store.ExecuteAsync(query, args);
                var graph = ditto.Presence.Graph;
                var peers = graph.RemotePeers.Select(p => p.PeerKey).ToHashSet();
                var local = graph.LocalPeer;
                var direct = local.Connections.Select(c => c.PeerKey1 == local.PeerKey ? c.PeerKey2 : c.PeerKey1).ToHashSet();
                var table = PickTable(result.Items.Select(r => r.JsonString()), peers, direct, retryAt, nearest, Environment.TickCount64);
                var peer = table?.Host;
                if (table != null && peer != null)
                {
                    TableCode = table.Code;
                    EventLabel = table.Label;
                    // Both topics serve the same match. A failure on one reconnects just that topic.
                    using var session = CancellationTokenSource.CreateLinkedTokenSource(token);
                    try
                    {
                        findAnotherHost = false;
                        var ctrl = Link(ditto, peer, "rr_ctrl", hello, session.Token, profile);
                        var live = Link(ditto, peer, "rr_live", hello, session.Token, profile);
                        try
                        {
                            while (!token.IsCancellationRequested && ditto.Presence.Graph.RemotePeers.Any(p => p.PeerKey == peer))
                            {
                                if (nearest && findAnotherHost)
                                {
                                    retryAt[peer] = Environment.TickCount64 + 30_000;
                                    break;
                                }
                                while (transportChanges.TryDequeue(out var mode)) DesktopMesh.Configure(ditto, profile, Environment.GetEnvironmentVariable("RR_TCP_CONNECT"), overrideMode: hostTransports.Apply(mode));
                                RevertTransportsWithoutHost(ditto, profile);
                                while (phases.TryDequeue(out var phase))
                                {
                                    var previous = profile.NextHash;
                                    await profile.NotePhase(phase, rules, token);
                                    prizes.Select(phase.Phase == Phase.Results && !profile.AutoPlay
                                        ? profile.Prizes.LastOrDefault(p => p.RunId == phase.RunId && p.HeroId == profile.HeroId)
                                        : null);
                                    if (previous != profile.NextHash) SendOn("rr_ctrl", profile.Hello);
                                }
                                await Task.Delay(100, session.Token);
                            }
                        }
                        finally { session.Cancel(); await Task.WhenAll(ctrl, live); }
                    }
                    finally { session.Cancel(); }
                }
                RevertTransportsWithoutHost(ditto, profile);
                await Task.Delay(500, token);
            }
        }
        catch (OperationCanceledException) when (token.IsCancellationRequested) { }
        catch (Exception error) { status = error.Message; }
    }

    // TableClient.swift `checkHostReachable`: after a table-wide switch, 8 s without the host's rr_ctrl puts this
    // player's own transports back, so a mode it can't use doesn't strand it.
    void RevertTransportsWithoutHost(Ditto ditto, Profile profile)
    {
        if (!hostTransports.ShouldRevert(ControlOpen, Environment.TickCount64)) return;
        Console.Error.WriteLine($"Host unreachable for {HostTransports.RevertAfterMs / 1000} s after a table switch; transports back to this player's own setting");
        DesktopMesh.Configure(ditto, profile, Environment.GetEnvironmentVariable("RR_TCP_CONNECT"),
            overrideMode: Environment.GetEnvironmentVariable("RR_TRANSPORTS") ?? profile.Transport);
    }

    internal sealed record TableListing(string Host, string Code, string Updated, string Label);

    // TableClient.swift `repickTable`: a row without a string host and a four-letter code, or from a host out of reach, is
    // skipped. Nearest: hosts that turned us away recently last, then direct links; then the newest.
    internal static TableListing? PickTable(IEnumerable<string> rows, IReadOnlySet<string> peers, IReadOnlySet<string> direct,
        IReadOnlyDictionary<string, long> retryAt, bool nearest, long now) =>
        rows.Select(SafeJson.Parse)
            .Select(doc => (doc, host: SafeJson.String(doc, "hostPeerKey"), code: SafeJson.String(doc, "joinCode")))
            .Where(t => t.host != null && t.code?.Length == 4 && peers.Contains(t.host))
            .Where(t => !nearest || retryAt.GetValueOrDefault(t.host!) <= now)
            .Select(t => new TableListing(t.host!, t.code!, SafeJson.String(t.doc, "updatedAt") ?? "",
                string.Join(" · ", new[] { SafeJson.String(t.doc, "tableLabel"), SafeJson.String(t.doc, "eventName") }.Where(s => !string.IsNullOrWhiteSpace(s)))))
            .OrderByDescending(t => nearest && direct.Contains(t.Host))
            .ThenByDescending(t => t.Updated, StringComparer.Ordinal)
            .FirstOrDefault();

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
                        if (!live && profile != null && e.JoinRefused != null) findAnotherHost = true;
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

    public override void Dispose() => DisposeAsync().AsTask().GetAwaiter().GetResult();

    public override async ValueTask DisposeAsync()
    {
        if (Interlocked.Exchange(ref disposed, 1) != 0) return;
        try { await SessionShutdown.StopAsync(stop, worker).ConfigureAwait(false); }
        finally { latency.Dispose(); }
    }
}
