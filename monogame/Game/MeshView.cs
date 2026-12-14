using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using Runeraid.V1;

namespace RuneRaid;

/// Per-peer sync row from `system:data_sync_info` (only for directly connected peers; Swift `MeshSyncStatus`).
internal sealed record MeshSync(long? Commit, double? LastUpdate, string? Status)
{
    /// "Just now", "3 min ago", … or a date (Edge Studio `formattedLastUpdate`).
    public string? LastUpdateText
    {
        get
        {
            if (LastUpdate is not { } t || t <= 0) return null;
            if (t > 100_000_000_000) t /= 1000; // milliseconds or seconds
            var at = DateTimeOffset.FromUnixTimeMilliseconds((long)(t * 1000)).ToLocalTime();
            double elapsed = (DateTimeOffset.Now - at).TotalSeconds;
            return elapsed switch
            {
                < 0 => at.ToString("MMM d, yyyy 'at' h:mm tt"),
                < 60 => "Just now",
                < 3600 => $"{(int)(elapsed / 60)} min ago",
                < 86400 => $"{(int)(elapsed / 3600)} hr ago",
                _ => at.ToString("MMM d, yyyy 'at' h:mm tt"),
            };
        }
    }
}

/// The presence graph copied out of the SDK on the worker (plain values for the draw thread).
internal sealed record GraphSnapshot(MeshPeer Local, MeshPeer[] Remotes, List<MeshEdge> Edges, IReadOnlyDictionary<string, MeshSync> Sync);

internal sealed class MeshViewer : Session
{
    readonly CancellationTokenSource stop = new();
    readonly Task worker;
    public volatile GraphSnapshot? Snapshot;
    /// A fixed graph and no Ditto (the `--check-mesh-view` check).
    internal MeshViewer(GraphSnapshot graph) { Snapshot = graph; worker = Task.CompletedTask; }
    public MeshViewer(Profile profile)
    {
        worker = Task.Run(async () =>
        {
            try
            {
                using var ditto = MeshSession.Open(Path.Combine(Profile.Folder, "mesh"));
                using var relay = new EventRelay(ditto);
                DesktopMesh.Configure(ditto, profile, Environment.GetEnvironmentVariable("RR_TCP_CONNECT"));
                DesktopMesh.Player(ditto, profile, "menu");
                ditto.Sync.Start();
                while (!stop.IsCancellationRequested)
                {
                    var graph = ditto.Presence.Graph;
                    Dictionary<string, MeshSync> sync = [];
                    try
                    {
                        using var rows = await ditto.Store.ExecuteAsync("SELECT * FROM system:data_sync_info");
                        foreach (var row in rows.Items)
                        {
                            var doc = JsonNode.Parse(row.JsonString());
                            if ((string?)doc?["_id"] is not { } key) continue;
                            var documents = doc?["documents"];
                            sync[key] = new(Long(documents?["synced_up_to_local_commit_id"]), Double(documents?["last_update_received_time"]),
                                documents?["sync_session_status"]?.ToString());
                        }
                    }
                    catch (DittoSDK.Exceptions.DittoException e)
                    {
                        status = e.Message;
                    }
                    // Edges from the local peer AND every remote: some transports are advertised by one side only.
                    var peers = new[] { graph.LocalPeer }.Concat(graph.RemotePeers.OrderBy(p => p.PeerKey, StringComparer.Ordinal)).ToArray();
                    var edges = MeshEdges.Aggregate(peers.SelectMany(p => p.Connections ?? [])
                        .Select(c => (c.PeerKey1 ?? "", c.PeerKey2 ?? "", MeshLinkStyle.From(c.ConnectionType))));
                    Snapshot = new(MeshPeer.From(peers[0]), peers.Skip(1).Select(MeshPeer.From).ToArray(), edges, sync);
                    await Task.Delay(500, stop.Token);
                }
            }
            catch (OperationCanceledException) when (stop.IsCancellationRequested)
            {
            }
            catch (Exception e)
            {
                status = e.Message;
            }
        });
    }
    static long? Long(JsonNode? n) { try { return n?.GetValue<long>(); } catch { return double.TryParse(n?.ToString(), out var d) ? (long)d : null; } }
    static double? Double(JsonNode? n) => double.TryParse(n?.ToString(), System.Globalization.NumberStyles.Float, System.Globalization.CultureInfo.InvariantCulture, out var d) ? d : null;
    public override void Send(Envelope e)
    {
    }
    public override void Dispose() => DisposeAsync().AsTask().GetAwaiter().GetResult();
    public override ValueTask DisposeAsync() => SessionShutdown.StopAsync(stop, worker);
}

/// The Presence viewer, drawn like the Apple viewer (RRNet MeshGraphView / MeshGraphScene /
/// MeshGraphNodes): the BFS ring layout always in the full-mesh scale, heroes as portrait cards and
/// everyone else as pills, the MESH top bar with search, the CONNECTIONS legend, the icon toolbar,
/// focus mode with its banner, and the peer card. Scene units are the Swift scene's (a 1000 × 800
/// aspect-fill scene under a camera), y up, the local peer at (0, 0).
internal sealed partial class DesktopGame
{
    /// One eased value (SpriteKit actions: ease in, out or both).
    struct MeshTween
    {
        float from, to;
        double start, duration;
        int ease; // 0 in-out, 1 out, 2 in
        public MeshTween(float value) { from = to = value; start = 0; duration = 0; ease = 0; }
        public readonly float Target => to;
        public readonly float At(double now)
        {
            if (duration <= 0 || now >= start + duration) return to;
            float t = (float)Math.Clamp((now - start) / duration, 0, 1);
            t = ease == 1 ? 1 - (1 - t) * (1 - t) : ease == 2 ? t * t : t < .5f ? 2 * t * t : 1 - MathF.Pow(-2 * t + 2, 2) / 2;
            return from + (to - from) * t;
        }
        public void Go(double now, float target, double seconds, int easing = 0)
        {
            from = At(now); to = target; start = now; duration = seconds; ease = easing;
        }
        public void Jump(float value) { from = to = value; duration = 0; }
    }

    sealed class MeshNodeView
    {
        public required string Key;
        public bool Local;
        public string Name = "";
        public bool Hero;
        public int Portrait = 1;
        public string Text = "";
        public Color Fill;
        public float LabelWidth;
        public Vector2 Size;
        public MeshTween X, Y, Alpha = new(0), Grow = new(.5f), Hover = new(1);
        public double Dying = -1;
        public Vector2 At(double now) => new(X.At(now), Y.At(now));
        public void Move(double now, Vector2 to, double seconds, int ease = 0) { X.Go(now, to.X, seconds, ease); Y.Go(now, to.Y, seconds, ease); }
        public void Place(Vector2 to) { X.Jump(to.X); Y.Jump(to.Y); }
    }

    sealed class MeshLineView
    {
        public required string Id, From, To;
        public MeshLink Type;
        public float Offset;
        public bool Outward;
        public MeshTween Alpha = new(0);
    }

    struct MeshMote
    {
        public Vector2 From, To;
        public double Start, Duration;
        public float Size;
        public Color Color;
        public int Kind; // 0 drift, 1 pulse, 2 spin
        public double Period;
    }

    const string CloudLineId = "cloud";
    readonly Dictionary<string, MeshNodeView> meshNodes = [];
    readonly Dictionary<string, MeshLineView> meshLines = [];
    readonly List<Rectangle> meshBlockers = [];
    MeshMote[] meshMotes = [];
    GraphSnapshot? meshShown;
    MeshPeer? meshLocal;
    Dictionary<string, MeshPeer> meshRemotes = [];
    List<MeshEdge> meshEdges = [];
    List<MeshSearchMatch> meshCandidates = [];
    HashSet<string> meshModelKeys = [], meshLastPeerKeys = [], meshLastLineKeys = [];
    bool meshLayoutDirty, meshAutoFit = true, meshControls = true, meshEffects = true, meshCursorHand;
    MeshTween meshScale = new(1), meshCamX = new(0), meshCamY = new(0);
    float? meshPreFocusScale;
    Vector2 meshPreFocusPos;
    string? meshFocus, meshFocusName, meshDetail, meshSearchKey;
    HashSet<string> meshNeighbourhood = [];
    HashSet<string>? meshSearchMatches;
    Rectangle meshCanvas;
    // Pointer: a press on a peer drags it, on the canvas pans; a press that moves under 10 points is a tap.
    MeshNodeView? meshPressed, meshHovered;
    bool meshPanning, meshInteracting, meshDidDrag, meshRelayoutAfter;
    Vector2 meshDown, meshLastPointer;
    double meshActivity, meshMoteClock, meshMoteLast;

    void ResetMesh()
    {
        meshNodes.Clear(); meshLines.Clear(); meshShown = null; meshLocal = null; meshRemotes = []; meshEdges = []; meshCandidates = [];
        meshModelKeys = []; meshLastPeerKeys = []; meshLastLineKeys = [];
        meshLayoutDirty = false; meshAutoFit = true; meshControls = true; meshEffects = true;
        meshScale = new(1); meshCamX = new(0); meshCamY = new(0); meshPreFocusScale = null;
        meshFocus = meshFocusName = meshDetail = null; meshNeighbourhood = []; meshSearchMatches = null; meshSearchKey = null;
        meshPressed = meshHovered = null; meshPanning = meshInteracting = meshDidDrag = meshRelayoutAfter = false;
    }

    internal static void CheckPresence()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-presence-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        try
        {
            using var game = new DesktopGame();
            game.graphics.SynchronizeWithVerticalRetrace = false;
            game.RunOneFrame();
            game.buttons.Single(b => b.Name == "PRESENCE VIEWER").Press();
            if (!SpinWait.SpinUntil(() => { game.CompleteNavigation(); return game.session is MeshViewer; }, TimeSpan.FromSeconds(20)))
                throw new TimeoutException("Presence Viewer did not open after the previous session closed.");
            var mesh = (MeshViewer)game.session!;
            if (!SpinWait.SpinUntil(() => mesh.Snapshot != null, TimeSpan.FromSeconds(20)))
                throw new InvalidOperationException("Presence Viewer could not read the local peer. " + mesh.Status);
            game.Draw(new GameTime());
            if (string.IsNullOrEmpty(mesh.Snapshot!.Local.Key) || !game.meshNodes.ContainsKey(mesh.Snapshot.Local.Key))
                throw new InvalidDataException("Presence Viewer has no local peer.");
            if (!game.buttons.Any(b => b.Name == "Close the mesh graph") || !game.buttons.Any(b => b.Name == "Reset view"))
                throw new InvalidDataException("Presence Viewer has no top bar or toolbar.");
            Console.WriteLine("Presence Viewer opened the database and rendered the local peer.");
        }
        finally
        {
            folder.Delete(true);
        }
    }

    // MARK: Scene ↔ screen

    /// Points per scene unit at camera scale 1: the Swift scene is 1000 × 800, aspect-fill.
    float MeshBase => MathF.Max(meshCanvas.Width / 1000f, meshCanvas.Height / 800f);
    float MeshK => MeshBase / MathF.Max(.01f, meshScale.At(clock));
    Vector2 MeshVisible => new(meshCanvas.Width / MathF.Max(.001f, MeshBase), meshCanvas.Height / MathF.Max(.001f, MeshBase));

    Vector2 MeshScreen(Vector2 scene)
    {
        float k = MeshK;
        var c = meshCanvas.Center.ToVector2();
        return new(c.X + (scene.X - meshCamX.At(clock)) * k, c.Y - (scene.Y - meshCamY.At(clock)) * k);
    }

    Vector2 MeshScene(Vector2 screen)
    {
        float k = MeshK;
        var c = meshCanvas.Center.ToVector2();
        return new(meshCamX.At(clock) + (screen.X - c.X) / k, meshCamY.At(clock) - (screen.Y - c.Y) / k);
    }

    // MARK: Graph updates (Swift updatePresenceGraph)

    static readonly Color MeshLocalPill = new(10, 133, 255), MeshRemotePill = new(51, 158, 89);

    void ApplyMeshGraph(GraphSnapshot graph)
    {
        meshShown = graph;
        NoteMeshActivity();
        var local = graph.Local;
        var visible = MeshEdges.VisibleKeys(graph.Edges);
        var remotes = graph.Remotes.Where(p => visible.Contains(p.Key) && p.Key != local.Key).ToList();
        meshLocal = local;
        meshRemotes = remotes.ToDictionary(p => p.Key);
        meshEdges = graph.Edges;
        meshCandidates = MeshSearch.Candidates(local, remotes);
        var keys = remotes.Select(p => p.Key).Append(local.Key).ToHashSet();
        foreach (var key in meshNodes.Keys.Where(k => !keys.Contains(k) && k != MeshSearch.CloudKey).ToList()) RemoveMeshNode(key);
        UpdateMeshNode(local, true);
        foreach (var p in remotes) UpdateMeshNode(p, false);

        // Only the local device's cloud link is knowable from presence.
        bool cloud = local.ConnectedToServer;
        meshModelKeys = [.. keys];
        if (cloud) meshModelKeys.Add(MeshSearch.CloudKey);
        if (cloud && !meshNodes.ContainsKey(MeshSearch.CloudKey))
        {
            var node = new MeshNodeView { Key = MeshSearch.CloudKey };
            StyleMeshNode(node, MeshSearch.CloudName, false, 1, MeshSearch.CloudName, MeshLinkStyle.Color(MeshLink.Cloud));
            meshNodes[node.Key] = node;
            AppearMeshNode(node);
        }
        else if (!cloud && meshNodes.ContainsKey(MeshSearch.CloudKey)) RemoveMeshNode(MeshSearch.CloudKey);

        UpdateMeshLines(local, cloud);
        var peerKeys = meshNodes.Where(n => n.Value.Dying < 0).Select(n => n.Key).ToHashSet();
        var lineKeys = meshLines.Keys.ToHashSet();
        if (!peerKeys.SetEquals(meshLastPeerKeys) || !lineKeys.SetEquals(meshLastLineKeys) || meshLayoutDirty)
        {
            meshLayoutDirty = false;
            if (meshInteracting) meshRelayoutAfter = true; else RelayoutMesh();
            meshLastPeerKeys = peerKeys;
            meshLastLineKeys = lineKeys;
            if (meshFocus is { } f) { if (meshModelKeys.Contains(f)) EnterMeshFocus(f); else ClearMeshFocus(false); }
        }
        PushMeshSearch();
    }

    void StyleMeshNode(MeshNodeView node, string name, bool hero, int portrait, string text, Color fill)
    {
        var size = node.Size;
        node.Name = name; node.Hero = hero; node.Portrait = portrait; node.Text = text; node.Fill = fill;
        if (hero)
        {
            node.LabelWidth = boldFonts.GetFont(13 * 1.2f).MeasureString(name).X;
            node.Size = new(MathF.Max(62, node.LabelWidth + 8), 90);
        }
        else
        {
            node.LabelWidth = boldFonts.GetFont(12 * 1.2f).MeasureString(text).X;
            node.Size = new(node.LabelWidth + 24, 26);
        }
        if (size != Vector2.Zero && size != node.Size) meshLayoutDirty = true; // a hero appeared: re-space the rings
    }

    void UpdateMeshNode(MeshPeer peer, bool isLocal)
    {
        string name = peer.DisplayName(isLocal);
        bool hero = peer.ShowsHero;
        var fill = peer.IsHost ? MenuGold : isLocal ? MeshLocalPill : MeshRemotePill;
        if (!meshNodes.TryGetValue(peer.Key, out var node))
        {
            node = new MeshNodeView { Key = peer.Key, Local = isLocal };
            StyleMeshNode(node, name, hero, peer.Portrait ?? 1, name, fill);
            meshNodes[peer.Key] = node;
            AppearMeshNode(node);
            return;
        }
        StyleMeshNode(node, name, hero, peer.Portrait ?? 1, name, fill);
        if (node.Dying >= 0)
        {
            // Came back during its removal fade: keep it.
            node.Dying = -1;
            node.Alpha.Go(clock, RestingMeshPeerAlpha(node.Key), .2);
            node.Grow.Jump(1);
            meshLayoutDirty = true;
        }
    }

    void AppearMeshNode(MeshNodeView node)
    {
        node.Place(Vector2.Zero);
        node.Alpha.Jump(0);
        node.Alpha.Go(clock, RestingMeshPeerAlpha(node.Key), .4, 1);
        node.Grow.Jump(.5f);
        node.Grow.Go(clock, 1, .4, 1);
    }

    void RemoveMeshNode(string key)
    {
        if (!meshNodes.TryGetValue(key, out var node) || node.Dying >= 0) return;
        node.Dying = clock;
        node.Alpha.Go(clock, 0, .3, 2);
        node.Grow.Go(clock, .5f, .3, 2);
        node.Move(clock, Vector2.Zero, .3, 2);
        foreach (var id in meshLines.Values.Where(l => l.From == key || l.To == key).Select(l => l.Id).ToList()) meshLines.Remove(id);
    }

    void UpdateMeshLines(MeshPeer local, bool cloud)
    {
        var expected = meshEdges.Select(e => e.Id).ToHashSet();
        string cloudId = CloudLineId + "_" + local.Key;
        if (cloud) expected.Add(cloudId);
        if (expected.SetEquals(meshLines.Keys)) return; // unchanged: no flicker
        meshLines.Clear();
        var byPair = new SortedDictionary<string, List<(string Id, string From, string To, MeshLink Type)>>(StringComparer.Ordinal);
        void Add(string pair, (string, string, string, MeshLink) info)
        {
            if (!byPair.TryGetValue(pair, out var list)) byPair[pair] = list = [];
            list.Add(info);
        }
        foreach (var e in meshEdges) Add(e.Pair, (e.Id, e.From, e.To, e.Type));
        if (cloud) Add(MeshEdges.PairKey(MeshSearch.CloudKey, local.Key), (cloudId, local.Key, MeshSearch.CloudKey, MeshLink.Cloud));
        // Parallel transports between one pair are fanned out side by side.
        foreach (var infos in byPair.Values)
        {
            var sorted = infos.OrderBy(i => MeshLinkStyle.Raw(i.Type), StringComparer.Ordinal).ToList();
            for (int i = 0; i < sorted.Count; i++)
            {
                var c = sorted[i];
                if (!meshNodes.TryGetValue(c.From, out var a) || a.Dying >= 0 || !meshNodes.TryGetValue(c.To, out var b) || b.Dying >= 0) continue;
                var line = new MeshLineView
                {
                    Id = c.Id, From = c.From, To = c.To, Type = c.Type, Offset = MeshLines.Offset(i, sorted.Count),
                    Outward = c.From != local.Key && c.To != local.Key && c.Type != MeshLink.Cloud,
                };
                line.Alpha.Go(clock, RestingMeshLineAlpha(line), .4);
                meshLines[line.Id] = line;
            }
        }
    }

    // MARK: Layout and camera

    Dictionary<string, float> MeshFootprints() => meshNodes.Where(n => n.Value.Dying < 0).ToDictionary(n => n.Key, n => n.Value.Size.X);

    void RelayoutMesh()
    {
        if (meshLocal == null) return;
        var result = MeshLayoutEngine.Calculate(meshLocal.Key, meshNodes.Where(n => n.Value.Dying < 0).Select(n => n.Key),
            meshLines.Values.Select(l => (l.From, l.To)), MeshLayoutEngine.ExpandedRadiusScale, MeshFootprints());
        foreach (var (key, target) in result.Positions)
        {
            if (!meshNodes.TryGetValue(key, out var node) || node.Dying >= 0) continue;
            if (meshFocus != null && meshNeighbourhood.Contains(key)) continue; // focus owns these
            node.Move(clock, target, .5);
        }
        if (meshAutoFit && meshFocus == null) FitMesh(result.Positions);
    }

    /// Zoom so every node is on screen (never closer than 100%), centred on the local peer.
    void FitMesh(Dictionary<string, Vector2> positions)
    {
        float maxX = 0, maxY = 0;
        foreach (var (key, p) in positions)
        {
            var s = meshNodes.TryGetValue(key, out var n) ? n.Size : new Vector2(80);
            maxX = MathF.Max(maxX, MathF.Abs(p.X) + s.X / 2);
            maxY = MathF.Max(maxY, MathF.Abs(p.Y) + s.Y / 2);
        }
        var visible = MeshVisible;
        if (maxX <= 0 || maxY <= 0 || visible.X <= 0 || visible.Y <= 0) return;
        float fit = MathF.Max(maxX / MathF.Max(1, visible.X / 2 - 24), maxY / MathF.Max(1, visible.Y / 2 - 24));
        MoveMeshCamera(Math.Clamp(fit, 1, 4), Vector2.Zero, .4);
    }

    void MoveMeshCamera(float scale, Vector2 position, double seconds)
    {
        meshScale.Go(clock, scale, seconds);
        meshCamX.Go(clock, position.X, seconds);
        meshCamY.Go(clock, position.Y, seconds);
    }

    /// Stop auto-fitting: the user took over the camera.
    void UserMovedMeshCamera()
    {
        meshAutoFit = false;
        meshScale.Jump(meshScale.At(clock));
        meshCamX.Jump(meshCamX.At(clock));
        meshCamY.Jump(meshCamY.At(clock));
    }

    void ZoomMesh(float scale)
    {
        UserMovedMeshCamera();
        meshScale.Jump(Math.Clamp(scale, .5f, 4));
    }

    void ResetMeshView()
    {
        if (meshFocus != null) { MoveMeshCamera(1, Vector2.Zero, .3); return; }
        meshAutoFit = true;
        RelayoutMesh();
    }

    // MARK: Alpha (focus beats search; both dim everything outside their set)

    float RestingMeshLineAlpha(MeshLineView line)
    {
        if (meshFocus is { } f) return line.From == f || line.To == f ? 1 : MeshFocusPlanner.ContextLineAlpha;
        if (meshSearchMatches is { } m) return m.Contains(line.From) || m.Contains(line.To) ? 1 : .2f;
        return 1;
    }

    float RestingMeshPeerAlpha(string key)
    {
        if (meshFocus != null) return meshNeighbourhood.Contains(key) ? 1 : MeshFocusPlanner.ContextPeerAlpha;
        if (meshSearchMatches is { } m) return m.Contains(key) ? 1 : .35f;
        return 1;
    }

    void ReapplyMeshAlpha(double seconds = .2)
    {
        foreach (var line in meshLines.Values) line.Alpha.Go(clock, RestingMeshLineAlpha(line), seconds);
        foreach (var node in meshNodes.Values.Where(n => n.Dying < 0)) node.Alpha.Go(clock, RestingMeshPeerAlpha(node.Key), seconds);
    }

    void PushMeshSearch()
    {
        HashSet<string>? keys = MeshSearch.IsActive(field) ? MeshSearch.Matches(meshCandidates, field).Select(m => m.Key).ToHashSet() : null;
        string? signature = keys == null ? null : field + "|" + string.Join(",", keys.Order());
        if (signature == meshSearchKey) return;
        meshSearchKey = signature;
        meshSearchMatches = keys;
        if (meshFocus == null) ReapplyMeshAlpha();
    }

    // MARK: Focus and detail (Swift handlePeerTap / enterFocusMode / focusPeer)

    bool CanFocusMesh(string key) => meshNodes.TryGetValue(key, out var n) && n.Dying < 0 && key != meshLocal?.Key && meshModelKeys.Contains(key);

    void TapMeshPeer(string key)
    {
        if (!meshModelKeys.Contains(key)) return; // a dying node
        if (meshFocus != null || key == meshLocal?.Key) { ToggleMeshDetail(key); return; }
        EnterMeshFocus(key);
    }

    void TapMeshCanvas()
    {
        if (meshDetail != null) { meshDetail = null; return; }
        if (meshFocus != null) ClearMeshFocus();
    }

    void ToggleMeshDetail(string key) => meshDetail = meshDetail == key ? null : key;

    void EnterMeshFocus(string key)
    {
        if (!CanFocusMesh(key)) return;
        var edges = meshLines.Values.Select(l => new MeshEdge(l.Id, "", l.From, l.To, l.Type)).ToList();
        var focusKeys = MeshFocusPlanner.NeighbourKeys(key, edges).Prepend(key).ToList();
        var layout = MeshLayoutEngine.Calculate(key, focusKeys, edges.Where(e => e.From == key || e.To == key).Select(e => (e.From, e.To)), 1, MeshFootprints());
        meshFocus = key;
        meshFocusName = meshNodes[key].Name;
        meshNeighbourhood = [.. focusKeys];
        foreach (var (k, target) in layout.Positions)
            if (meshNodes.TryGetValue(k, out var node)) node.Move(clock, target, .3);
        ReapplyMeshAlpha(.3);
        if (meshPreFocusScale == null)
        {
            meshPreFocusScale = meshScale.At(clock);
            meshPreFocusPos = new(meshCamX.At(clock), meshCamY.At(clock));
        }
        float fit = MeshFocusPlanner.FitScale(layout.Radii.Values.DefaultIfEmpty(0).Max(),
            meshNodes.Values.Select(n => n.Size.X).DefaultIfEmpty(80).Max(), MeshVisible, 88);
        MoveMeshCamera(MeshFocusPlanner.FocusCameraScale(fit, meshScale.At(clock)), Vector2.Zero, .3);
    }

    void ClearMeshFocus(bool restoreLayout = true)
    {
        if (meshFocus == null) { meshDetail = null; return; }
        meshFocus = meshFocusName = null;
        meshNeighbourhood = [];
        meshDetail = null;
        ReapplyMeshAlpha();
        MoveMeshCamera(meshPreFocusScale ?? 1, meshPreFocusScale == null ? Vector2.Zero : meshPreFocusPos, .3);
        meshPreFocusScale = null;
        if (restoreLayout) RelayoutMesh();
    }

    /// Focus a peer as tapping it would (search results, the card's FOCUS THIS PEER). Re-picking
    /// the focused peer toggles focus off; switching keeps the pre-focus camera.
    void FocusMeshPeer(string key)
    {
        if (meshFocus == key) { ClearMeshFocus(); return; }
        if (!CanFocusMesh(key)) return;
        if (meshFocus != null)
        {
            var (scale, position) = (meshPreFocusScale, meshPreFocusPos);
            ClearMeshFocus();
            (meshPreFocusScale, meshPreFocusPos) = (scale, position);
        }
        EnterMeshFocus(key);
    }

    void FocusMeshSearchResult(string key)
    {
        if (key == meshLocal?.Key) { ToggleMeshDetail(key); return; }
        meshDetail = null;
        FocusMeshPeer(key);
    }

    void SubmitMeshSearch()
    {
        if (MeshSearch.Matches(meshCandidates, field).FirstOrDefault(m => !m.IsLocal) is { } first) FocusMeshSearchResult(first.Key);
    }

    /// Escape: close the card first, then clear the search, then leave focus; false = close the viewer.
    bool MeshEscape()
    {
        if (meshDetail != null) { meshDetail = null; return true; }
        if (MeshSearch.IsActive(field)) { field = ""; return true; }
        if (meshFocus != null) { ClearMeshFocus(); return true; }
        return false;
    }

    // MARK: Input

    void NoteMeshActivity() => meshActivity = clock;

    Vector2 MeshPointer(MouseState state) => Vector2.Transform(new Vector2(state.X, state.Y) * clientToBuffer, Matrix.Invert(transform));

    MeshNodeView? MeshNodeAt(Vector2 screen)
    {
        float k = MeshK;
        foreach (var node in meshNodes.Values.Reverse())
        {
            if (node.Dying >= 0) continue;
            var (min, max) = MeshNodeBounds(node, k);
            if (screen.X >= min.X && screen.X <= max.X && screen.Y >= min.Y && screen.Y <= max.Y) return node;
        }
        return null;
    }

    /// The node's drawn extent on screen (frame, name plate and YOU tag; or the pill).
    (Vector2 Min, Vector2 Max) MeshNodeBounds(MeshNodeView node, float k)
    {
        var c = MeshScreen(node.At(clock));
        float s = k * node.Grow.At(clock) * node.Hover.At(clock);
        if (!node.Hero) return (c - node.Size / 2 * s, c + node.Size / 2 * s);
        float half = MathF.Max(31, node.LabelWidth / 2 + 4);
        return (c + new Vector2(-half, -(node.Local ? 42 : 31)) * s, c + new Vector2(half, 51) * s);
    }

    /// A left press on the canvas (not on an overlay): start a drag, a pan or a tap.
    bool MeshPointerDown(MouseState next)
    {
        if (page != Page.Mesh || openWhenReady != null || next.LeftButton != ButtonState.Pressed || mouse.LeftButton != ButtonState.Released) return false;
        var at = MeshPointer(next);
        if (!meshCanvas.Contains(at) || meshBlockers.Any(b => b.Contains(at))) return false;
        focus = -1;
        NoteMeshActivity();
        meshInteracting = true;
        meshDown = meshLastPointer = at;
        meshDidDrag = false;
        meshPressed = MeshNodeAt(at);
        meshPanning = meshPressed == null;
        return true;
    }

    void UpdateMeshPointer(MouseState next)
    {
        if (page != Page.Mesh)
        {
            if (meshCursorHand) { Mouse.SetCursor(MouseCursor.Arrow); meshCursorHand = false; }
            return;
        }
        var at = MeshPointer(next);
        int wheel = next.ScrollWheelValue - mouse.ScrollWheelValue;
        if (wheel != 0 && meshCanvas.Contains(at) && !meshBlockers.Any(b => b.Contains(at)))
        {
            // Scroll up = zoom out, as in Edge Studio and the Apple viewer.
            NoteMeshActivity();
            ZoomMesh(meshScale.At(clock) * MathF.Exp(wheel / 120f * .08f));
        }
        if (meshInteracting)
        {
            if (next.LeftButton == ButtonState.Pressed)
            {
                if (Vector2.Distance(at, meshDown) > 10) meshDidDrag = true;
                var delta = at - meshLastPointer;
                meshLastPointer = at;
                if (delta != Vector2.Zero) NoteMeshActivity();
                if (meshPressed != null && meshDidDrag)
                    meshPressed.Place(MeshScene(at));
                else if (meshPanning && delta != Vector2.Zero)
                {
                    UserMovedMeshCamera();
                    float k = MeshK;
                    meshCamX.Jump(meshCamX.At(clock) - delta.X / k);
                    meshCamY.Jump(meshCamY.At(clock) + delta.Y / k);
                }
            }
            else
            {
                if (!meshDidDrag)
                {
                    if (meshPressed != null) TapMeshPeer(meshPressed.Key); else TapMeshCanvas();
                }
                meshPressed = null;
                meshPanning = meshInteracting = meshDidDrag = false;
                if (meshRelayoutAfter) { meshRelayoutAfter = false; RelayoutMesh(); }
            }
        }
        // Hover: the peer under the pointer grows to 110 % and the cursor becomes a hand.
        var hovered = meshInteracting || meshBlockers.Any(b => b.Contains(at)) || !meshCanvas.Contains(at) ? null : MeshNodeAt(at);
        if (hovered != meshHovered)
        {
            meshHovered?.Hover.Go(clock, 1, .15, 1);
            hovered?.Hover.Go(clock, 1.1f, .15, 1);
            meshHovered = hovered;
            NoteMeshActivity();
        }
        bool hand = hovered != null;
        if (hand != meshCursorHand) { Mouse.SetCursor(hand ? MouseCursor.Hand : MouseCursor.Arrow); meshCursorHand = hand; }
    }

    // MARK: Drawing

    void DrawMesh()
    {
        const int barHeight = 104;
        meshBlockers.Clear();
        Fill(new(0, 0, menuWidth, menuHeight), LobbyBackground);
        meshCanvas = new(0, barHeight + 1, menuWidth, Math.Max(1, menuHeight - barHeight - 1));
        var mesh = session as MeshViewer;
        if (mesh?.Snapshot is { } graph && graph != meshShown) ApplyMeshGraph(graph);
        // Drop nodes whose removal fade has finished.
        foreach (var key in meshNodes.Where(n => n.Value.Dying >= 0 && clock - n.Value.Dying > .3).Select(n => n.Key).ToList()) meshNodes.Remove(key);
        if (meshShown == null)
        {
            if (mesh != null) MessagePanel(new(ContentLeft, meshCanvas.Y + 16, ContentWidth, 60), mesh.Status.Length > 0 ? mesh.Status : "Starting Ditto…");
            DrawMeshTopBar(barHeight);
            return;
        }
        DrawMeshScene();
        DrawMeshOverlays();
        DrawMeshTopBar(barHeight);
    }

    void DrawMeshScene()
    {
        float k = MeshK;
        double now = clock;
        batch.End();
        var previousClip = GraphicsDevice.ScissorRectangle;
        float scale = transform.M11;
        GraphicsDevice.ScissorRectangle = new((int)(meshCanvas.X * scale), (int)(meshCanvas.Y * scale), (int)(meshCanvas.Width * scale), (int)(meshCanvas.Height * scale));
        batch.Begin(samplerState: SamplerState.LinearClamp, rasterizerState: clipRasterizer, transformMatrix: transform);
        DrawMeshMotes(k);
        // Links: dashed quadratic curves (MeshLines), parallel transports side by side.
        var center = MeshScreen(Vector2.Zero);
        foreach (var line in meshLines.Values)
        {
            if (!meshNodes.TryGetValue(line.From, out var a) || !meshNodes.TryGetValue(line.To, out var b)) continue;
            float alpha = line.Alpha.At(now);
            if (alpha <= .005f) continue;
            var color = MeshLinkStyle.Color(line.Type) * alpha;
            var curve = MeshLines.Curve(MeshScreen(a.At(now)), MeshScreen(b.At(now)), line.Offset * k, line.Outward, center, k);
            DrawLink(curve, MeshLinkStyle.Dash(line.Type), color, k);
            if (line.Type == MeshLink.Cloud && curve.Count > 1)
            {
                int dots = Math.Max(3, (int)(Vector2.Distance(a.At(now), b.At(now)) / 40) - 1);
                for (int i = 0; i < dots; i++)
                {
                    var p = curve[(int)MathF.Round((i + 1f) / (dots + 1) * (curve.Count - 1))];
                    batch.Draw(linkDot, p, null, color * .8f, 0, new Vector2(16), 6 * k / 32, SpriteEffects.None, 0);
                }
            }
        }
        // Node bodies: frames, plates, tags and pills (soft rounded shapes).
        var nodes = meshNodes.Values.ToList();
        foreach (var node in nodes) DrawMeshNodeShapes(node, k, now);
        batch.End();
        batch.Begin(samplerState: SamplerState.PointClamp, rasterizerState: clipRasterizer, transformMatrix: transform);
        foreach (var node in nodes)
        {
            if (!node.Hero || Texture($"portrait_{node.Portrait:00}") is not { } portrait) continue;
            float s = k * node.Grow.At(now) * node.Hover.At(now), size = 56 * s;
            var c = MeshScreen(node.At(now));
            batch.Draw(portrait, c - new Vector2(size / 2), null, Color.White * node.Alpha.At(now), 0, Vector2.Zero,
                new Vector2(size / portrait.Width, size / portrait.Height), SpriteEffects.None, 0);
        }
        batch.End();
        batch.Begin(samplerState: SamplerState.LinearClamp, rasterizerState: clipRasterizer, transformMatrix: transform);
        foreach (var node in nodes) DrawMeshNodeText(node, k, now);
        batch.End();
        GraphicsDevice.ScissorRectangle = previousClip;
        batch.Begin(samplerState: SamplerState.PointClamp, transformMatrix: transform);
        // Peers are buttons too, for the keyboard and screen readers (a click is handled by the canvas).
        foreach (var node in nodes)
        {
            if (node.Dying >= 0 || meshModelKeys.Count == 0) continue;
            var (min, max) = MeshNodeBounds(node, k);
            var box = Rectangle.Intersect(meshCanvas, new((int)min.X, (int)min.Y, (int)(max.X - min.X), (int)(max.Y - min.Y)));
            string key = node.Key;
            if (box.Width > 0 && box.Height > 0) buttons.Add((box, () => TapMeshPeer(key), node.Name));
        }
    }

    void DrawMeshNodeShapes(MeshNodeView node, float k, double now)
    {
        float alpha = node.Alpha.At(now), s = k * node.Grow.At(now) * node.Hover.At(now);
        if (alpha <= .005f) return;
        var c = MeshScreen(node.At(now));
        if (node.Hero)
        {
            float half = (56 + 6) / 2f * s, line = (node.Local ? 3 : 2) * s;
            var frame = node.Local ? MenuGold : PortraitColor(node.Portrait);
            MeshRoundedStroke(c - new Vector2(half), new Vector2(2 * half), 4 * s, LobbyPanel * alpha, frame * alpha, line);
            if (Texture($"portrait_{node.Portrait:00}") == null) MeshSceneText(node.Name[..1], c, 26, s, MenuGold * alpha);
            var plate = new Vector2(node.LabelWidth + 8, 18) * s;
            MeshRounded(c + new Vector2(-plate.X / 2, (28 + 14) * s - plate.Y / 2), plate, 3 * s, LobbyBackground * (.85f * alpha));
            if (node.Local) MeshRounded(c + new Vector2(-15, -(28 + 7) - 7) * s, new Vector2(30, 14) * s, 3 * s, MenuGold * alpha);
        }
        else
        {
            var size = node.Size * s;
            var stroke = node.Local ? MenuGold : node.Fill * .8f;
            MeshRoundedStroke(c - size / 2, size, size.Y / 2, node.Fill * alpha, stroke * alpha, (node.Local ? 2.5f : 2) * s);
        }
    }

    void DrawMeshNodeText(MeshNodeView node, float k, double now)
    {
        float alpha = node.Alpha.At(now), s = k * node.Grow.At(now) * node.Hover.At(now);
        if (alpha <= .005f) return;
        var c = MeshScreen(node.At(now));
        if (node.Hero)
        {
            MeshSceneText(node.Name, c + new Vector2(0, (28 + 14) * s), 13, s, (node.Local ? MenuGold : LobbyText) * alpha);
            if (node.Local) MeshSceneText("YOU", c - new Vector2(0, (28 + 7) * s), 9, s, LobbyBackground * alpha);
        }
        // Dark text on the gold host pill, white on the others.
        else MeshSceneText(node.Text, c, 12, s, (node.Fill == MenuGold ? LobbyBackground : Color.White) * alpha);
    }

    static Color PortraitColor(int id) => (((id - 1) % 4 + 4) % 4) switch
    {
        0 => new(242, 140, 64),
        1 => new(102, 166, 242),
        2 => new(242, 204, 77),
        _ => new(179, 115, 242),
    };

    /// Pixel-font text centred on `center`, `points` in scene units scaled by `scale`.
    void MeshSceneText(string text, Vector2 center, float points, float scale, Color color)
    {
        float px = points * 1.2f * scale;
        if (px < 2 || text.Length == 0) return;
        int size = Math.Max(2, (int)MathF.Round(px));
        var font = boldFonts.GetFont(size);
        var measured = font.MeasureString(text);
        float f = px / size;
        font.DrawText(batch, text, center - measured * f / 2, color, scale: new Vector2(f));
    }

    void DrawMeshMotes(float k)
    {
        if (meshMotes.Length == 0)
        {
            // 160 pixel-art "stars" in the game's purple and gold (Swift MeshBackgroundLayer).
            var random = new Random(7);
            Color[] colors = [MenuMuted * .25f, MenuMuted * .4f, new Color(115, 89, 166) * .4f, new Color(89, 71, 140) * .45f, MenuGold * .3f, MenuGold * .18f];
            meshMotes = new MeshMote[160];
            for (int i = 0; i < meshMotes.Length; i++)
            {
                var at = new Vector2(random.NextSingle() * 1400 - 700, random.NextSingle() * 1400 - 700);
                int roll = random.Next(100);
                meshMotes[i] = new()
                {
                    From = at, To = at, Size = new[] { 3, 4, 4, 5 }[random.Next(4)], Color = colors[random.Next(colors.Length)],
                    Kind = roll < 80 ? 0 : roll < 90 ? 1 : 2, Period = roll < 80 ? 8 + random.NextDouble() * 4 : roll < 90 ? 3 + random.NextDouble() * 2 : 20 + random.NextDouble() * 10,
                    Start = -random.NextDouble() * 8, Duration = 8 + random.NextDouble() * 4,
                };
            }
        }
        // The motes drift only while something happens: they pause after 3 s idle, as on Apple.
        bool frozen = clock - meshActivity > 3;
        if (!frozen && meshEffects) meshMoteClock += Math.Min(.1, Math.Max(0, clock - meshMoteLast));
        meshMoteLast = clock;
        if (!meshEffects) return;
        double t = meshMoteClock;
        var random2 = Random.Shared;
        for (int i = 0; i < meshMotes.Length; i++)
        {
            ref var m = ref meshMotes[i];
            Vector2 p = m.From;
            float size = m.Size, rotation = 0, alpha = 1;
            if (m.Kind == 0)
            {
                if (t >= m.Start + m.Duration)
                {
                    var next = m.To + new Vector2(random2.NextSingle() * 100 - 50, random2.NextSingle() * 80 - 40);
                    if (next.X < -700) next.X += 1400; if (next.X > 700) next.X -= 1400;
                    if (next.Y < -700) next.Y += 1400; if (next.Y > 700) next.Y -= 1400;
                    m.From = Vector2.Distance(next, m.To) > 200 ? next : m.To;
                    m.To = next;
                    m.Start = t;
                    m.Duration = 8 + random2.NextDouble() * 4;
                }
                float u = (float)Math.Clamp((t - m.Start) / m.Duration, 0, 1);
                u = u < .5f ? 2 * u * u : 1 - MathF.Pow(-2 * u + 2, 2) / 2;
                p = Vector2.Lerp(m.From, m.To, u);
            }
            else if (m.Kind == 1)
            {
                float u = (float)(.5 - .5 * Math.Cos(t / m.Period * Math.Tau));
                size *= 1 + .4f * u;
                alpha = 1 - .5f * u;
            }
            else rotation = (float)(t / m.Period * Math.Tau);
            var c = MeshScreen(p);
            if (!meshCanvas.Contains(c)) continue;
            batch.Draw(pixel, c, null, m.Color * alpha, rotation, new Vector2(.5f), new Vector2(size * k), SpriteEffects.None, 0);
        }
    }

    // MARK: Overlays (SwiftUI in MeshGraphView)

    void DrawMeshTopBar(int height)
    {
        Fill(new(0, 0, menuWidth, height), LobbyPanel);
        Fill(new(0, height, menuWidth, 1), MenuGold * .35f);
        Art("presence", new(16, 18, 32, 32));
        MenuText("MESH", new(58, 14, 200, 26), 22, MenuGold, true);
        int count = meshShown == null ? 0 : meshRemotes.Count + 1;
        MenuText($"{count} {(count == 1 ? "peer" : "peers")} · this device #{profile.DeviceId[..4].ToUpperInvariant()}", new(58, 40, menuWidth - 180, 14), 11, MenuMuted);
        var close = new Rectangle(menuWidth - 16 - 88, 14, 88, 38);
        DrawFrame("button_frame", close, 28, 28, 24, 24, .36f, Color.White);
        if (close.Contains(pointer)) RoundedPanel(new(close.X + 7, close.Y + 5, close.Width - 14, close.Height - 10), 4, MenuGold * .20f);
        MenuText("CLOSE", close, 15, MenuGold, true, 0);
        buttons.Add((close, Home, "Close the mesh graph"));
        // Search field: Palette.background, muted stroke, magnifying glass, prompt, clear button.
        var search = new Rectangle(16, 62, menuWidth - 32, 32);
        RoundedPanel(search, 6, MenuMuted * .35f);
        RoundedPanel(new(search.X + 1, search.Y + 1, search.Width - 2, search.Height - 2), 5, LobbyBackground);
        var glass = new Rectangle(search.X + 6, search.Y + 2, 28, 28);
        MeshIcon("magnifyingglass", new(glass.X + 7, glass.Y + 7, 14, 14), MenuMuted);
        buttons.Add((glass, SubmitMeshSearch, "Search"));
        var text = new Rectangle(glass.Right + 6, search.Y, search.Width - 80, search.Height);
        bool active = MeshSearch.IsActive(field);
        if (field.Length == 0) MenuText("Find a hero, #code or device", text, 16, MenuMuted * .7f);
        else
        {
            MenuText(field, text, 16, LobbyText);
            if (clock % 1 < .55)
            {
                float width = fonts.GetFont(16 * 1.2f).MeasureString(field).X;
                Fill(new(text.X + (int)width + 2, search.Y + 8, 2, 16), LobbyText);
            }
        }
        if (active)
        {
            var clear = new Rectangle(search.Right - 32, search.Y + 2, 28, 28);
            MeshIcon("xmark.circle.fill", new(clear.X + 6, clear.Y + 6, 16, 16), MenuMuted);
            buttons.Add((clear, () => field = "", "Clear search"));
        }
        PushMeshSearch();
    }

    void MeshPanel(Rectangle box, int radius, float strokeAlpha = .5f)
    {
        RoundedPanel(box, radius, MenuGold * strokeAlpha);
        RoundedPanel(new(box.X + 1, box.Y + 1, box.Width - 2, box.Height - 2), Math.Max(0, radius - 1), LobbyPanel);
        meshBlockers.Add(box);
    }

    void DrawMeshOverlays()
    {
        bool narrow = meshCanvas.Width < 640;
        if (meshControls) DrawMeshLegend(narrow);
        DrawMeshControls();
        if (meshFocusName is { } focused) DrawMeshFocusBanner(focused);
        if (meshDetail != null) DrawMeshPeerCard();
        if (MeshSearch.IsActive(field)) DrawMeshSearchResults();
    }

    void DrawMeshLegend(bool narrow)
    {
        MeshLink[] types = [MeshLink.Bluetooth, MeshLink.Lan, MeshLink.P2PWiFi, MeshLink.WebSocket, MeshLink.Multicast, MeshLink.Cloud];
        const int row = 14, gap = 6;
        int labelWidth = (int)MathF.Ceiling(types.Max(t => fonts.GetFont(11 * 1.2f).MeasureString(MeshLinkStyle.Label(t)).X));
        int width = Math.Max(10 + 46 + 8 + labelWidth + 10, 10 + (int)boldFonts.GetFont(11 * 1.2f).MeasureString("CONNECTIONS").X + 10);
        int height = 10 + row + types.Length * (gap + row) + 10;
        var box = new Rectangle(meshCanvas.X + 12, meshCanvas.Bottom - 12 - (narrow ? 56 : 0) - height, width, height);
        MeshPanel(box, 8);
        MenuText("CONNECTIONS", new(box.X + 10, box.Y + 10, width - 20, row), 11, MenuGold, true);
        batch.End();
        batch.Begin(samplerState: SamplerState.LinearClamp, transformMatrix: transform);
        for (int i = 0; i < types.Length; i++)
        {
            // The legend shows each line's shape too, so it reads without colour.
            float y = box.Y + 10 + row + gap + i * (gap + row) + row / 2f;
            var color = MeshLinkStyle.Color(types[i]);
            DrawLink([new(box.X + 11.5f, y), new(box.X + 10 + 46 - 1.5f, y)], MeshLinkStyle.Dash(types[i]), color, 1.25f);
            if (types[i] == MeshLink.Cloud) batch.Draw(linkDot, new Vector2(box.X + 10 + 23, y), null, color, 0, new Vector2(16), 6 / 32f, SpriteEffects.None, 0);
        }
        batch.End();
        batch.Begin(samplerState: SamplerState.PointClamp, transformMatrix: transform);
        for (int i = 0; i < types.Length; i++)
            MenuText(MeshLinkStyle.Label(types[i]), new(box.X + 10 + 46 + 8, box.Y + 10 + row + gap + i * (gap + row), labelWidth + 4, row), 11, LobbyText);
    }

    void DrawMeshControls()
    {
        float target = meshScale.Target;
        int percent = target > 0 ? (int)MathF.Round(100 / target) : 100;
        var items = new List<(int Width, string? Symbol, string Label, Action? Act)>
        {
            (34, "scope", "Reset view", ResetMeshView),
        };
        if (meshControls)
        {
            items.Add((34, "minus", "Zoom out", target >= 4 ? null : () => ZoomMesh(MathF.Min(4, target + .1f))));
            items.Add((44, null, $"{percent}%", null));
            items.Add((34, "plus", "Zoom in", target <= .5f ? null : () => ZoomMesh(MathF.Max(.5f, target - .1f))));
        }
        items.Add((5, "|", "", null));
        items.Add((34, meshEffects ? "sparkles" : "sparkle", meshEffects ? "Hide background effects" : "Show background effects", () => meshEffects = !meshEffects));
        items.Add((34, meshControls ? "eye" : "eye.slash", meshControls ? "Hide graph controls" : "Show graph controls", () => meshControls = !meshControls));
        int width = 12 + items.Sum(i => i.Width) + 4 * (items.Count - 1), height = 42;
        var box = new Rectangle(meshCanvas.Right - 12 - width, meshCanvas.Bottom - 12 - height, width, height);
        MeshPanel(box, 8);
        int x = box.X + 6;
        foreach (var (w, symbol, label, act) in items)
        {
            var cell = new Rectangle(x, box.Y + 4, w, 34);
            if (symbol == "|") Fill(new(cell.Center.X, cell.Center.Y - 11, 1, 22), MenuMuted * .4f);
            else if (symbol == null) MenuText(label, cell, 12, LobbyText, true, 0);
            else
            {
                bool disabled = act == null;
                if (!disabled && cell.Contains(pointer)) RoundedPanel(new(cell.X + 2, cell.Y + 2, cell.Width - 4, cell.Height - 4), 4, MenuGold * .15f);
                MeshIcon(symbol, new(cell.Center.X - 8, cell.Center.Y - 8, 16, 16), MenuGold * (disabled ? .35f : 1));
                if (!disabled) buttons.Add((cell, act!, label));
            }
            x += w + 4;
        }
    }

    void DrawMeshFocusBanner(string name)
    {
        var small = fonts.GetFont(12 * 1.2f);
        var bold = boldFonts.GetFont(12 * 1.2f);
        int lead = (int)MathF.Ceiling(small.MeasureString("FOCUSED ON ").X), named = (int)MathF.Ceiling(bold.MeasureString(name).X);
        int width = 12 + lead + named + 8 + 18 + 12, height = 32;
        var box = new Rectangle(meshCanvas.Center.X - width / 2, meshCanvas.Y + 10, width, height);
        RoundedPanel(box, height / 2, MenuGold * .6f);
        RoundedPanel(new(box.X + 1, box.Y + 1, box.Width - 2, box.Height - 2), height / 2 - 1, LobbyPanel);
        meshBlockers.Add(box);
        MenuText("FOCUSED ON ", new(box.X + 12, box.Y, lead + 2, height), 12, MenuMuted);
        MenuText(name, new(box.X + 12 + lead, box.Y, named + 2, height), 12, MenuGold, true);
        var exit = new Rectangle(box.Right - 12 - 22, box.Y + 5, 22, 22);
        MeshIcon("xmark.circle.fill", new(exit.X + 3, exit.Y + 3, 16, 16), MenuMuted);
        buttons.Add((exit, () => ClearMeshFocus(), "Exit focus"));
    }

    void DrawMeshSearchResults()
    {
        var matches = MeshSearch.Matches(meshCandidates, field);
        const int width = 320, rowHeight = 30;
        int x = meshCanvas.Right - 12 - width, y = meshCanvas.Y + 6;
        if (matches.Count == 0)
        {
            var empty = new Rectangle(x, y, width, 36);
            MeshPanel(empty, 8);
            MenuText($"No peers match “{field.Trim()}”", new(x + 10, y, width - 20, 36), 12, MenuMuted);
            return;
        }
        int shown = Math.Min(matches.Count, (224 - 8) / (rowHeight + 1));
        var box = new Rectangle(x, y, width, 8 + shown * (rowHeight + 1) - 1);
        MeshPanel(box, 8);
        for (int i = 0; i < shown; i++)
        {
            var m = matches[i];
            var row = new Rectangle(x + 4, y + 4 + i * (rowHeight + 1), width - 8, rowHeight);
            if (row.Contains(pointer)) RoundedPanel(row, 4, MenuGold * .12f);
            int nameWidth = Math.Min(170, (int)MathF.Ceiling(boldFonts.GetFont(12 * 1.2f).MeasureString(m.Name).X) + 2);
            MenuText(m.Name, new(row.X + 10, row.Y, nameWidth, rowHeight), 12, m.IsLocal ? MenuGold : LobbyText, true);
            if (m.IsLocal) MenuText("(this device)", new(row.X + 18 + nameWidth, row.Y, 80, rowHeight), 11, MenuMuted);
            MenuText(MeshSearch.TruncatedKey(m.Key), new(row.Right - 10 - 110, row.Y, 110, rowHeight), 10, MenuMuted, align: 1);
            string key = m.Key;
            buttons.Add((row, () => FocusMeshSearchResult(key), m.IsLocal ? "Show this device" : $"Focus {m.Name} in the mesh"));
        }
    }

    /// Edge Studio's peer detail card, in the hero card frame (Swift `MeshPeerCard`).
    void DrawMeshPeerCard()
    {
        if (meshLocal == null || meshDetail == null) return;
        string key = meshDetail;
        bool isCloud = key == MeshSearch.CloudKey, isLocal = key == meshLocal.Key;
        var peer = isCloud ? MeshPeer.Make(key, MeshSearch.CloudName, new Dictionary<string, object?>())
            : isLocal ? meshLocal : meshRemotes.GetValueOrDefault(key);
        if (peer == null) { meshDetail = null; return; }
        bool direct = !isLocal && !isCloud && MeshEdges.DirectKeys(meshLocal.Key, meshEdges).Contains(key);
        var sync = isLocal ? null : meshShown?.Sync.GetValueOrDefault(key);
        string title = isCloud ? MeshSearch.CloudName : peer.DisplayName(isLocal);
        string? subtitle = isLocal ? "this device" : peer.IsHost ? "table host" : null;
        bool canFocus = key != meshFocus && !isLocal && CanFocusMesh(key);

        // Rows: (label, value, missing, monospaced) or a divider (null label) or a note (label only).
        var rows = new List<(string? Label, string? Value, string Missing, int Kind)>(); // 0 row, 1 divider, 2 note, 3 small note
        void Row(string label, string? value, string missing = "—", int kind = 0) => rows.Add((label, value, missing, kind));
        void Divider() => rows.Add((null, null, "", 1));
        Divider();
        if (!isCloud)
        {
            Row("Device code", peer.Code == null ? null : "#" + peer.Code, "none");
            Row("Hero", peer.HeroName == null ? null : string.Join(" · ", new[] { peer.HeroName, peer.ClassId == null ? null : char.ToUpperInvariant(peer.ClassId[0]) + peer.ClassId[1..] }.Where(s => s != null)), "not chosen");
            Row("Where", peer.IsHost ? $"Hosting table {peer.Table ?? "?"}" : peer.Place switch
            {
                "menu" => "Main menu", "lobby" => "Raid lobby", "raid" => "In a raid", "arena" => "In the arena", _ => null,
            });
            Row("Device", peer.DeviceName.Length == 0 ? null : peer.DeviceName, "not reported");
            Divider();
        }
        Row("Peer key", peer.Key, "not reported", 4);
        Row("OS", peer.Os, "not yet known");
        Row("Ditto SDK", peer.SdkVersion, "not yet known");
        Row("Cloud link", isCloud ? "—" : peer.ConnectedToServer ? "Connected" : "None");
        Row("Compatible", peer.Compatible is { } ok ? ok ? "Yes" : "No" : null, "not yet known");
        Divider();
        static string? Keys(int n) => n > 0 ? n == 1 ? "1 key" : $"{n} keys" : null;
        Row("Peer metadata", Keys(peer.MetadataKeys));
        Row("Identity metadata", Keys(peer.IdentityKeys));
        Divider();
        if (isLocal)
        {
            rows.Add(("This device", null, "", 2));
            rows.Add(("Sync progress is tracked per remote peer, not for this device.", null, "", 3));
        }
        else if (direct)
        {
            Row("Synced to commit", sync?.Commit?.ToString(), "nothing yet");
            Row("Last update", sync?.LastUpdateText, "never");
        }
        else
        {
            rows.Add(("No sync session: not directly connected", null, "", 2));
            rows.Add(("Commit progress is only tracked for peers this device syncs with directly.", null, "", 3));
        }
        int Height((string? Label, string? Value, string Missing, int Kind) r) => r.Kind switch { 1 => 17, 2 => 20, 3 => 30, 4 => 34, _ => 20 };
        const int width = 360;
        int headerHeight = peer.ShowsHero ? 48 : subtitle != null ? 40 : 26;
        int height = 28 + headerHeight + rows.Sum(Height) + (canFocus ? 17 + 22 : 0) + 36;
        var box = new Rectangle(meshCanvas.Center.X - width / 2, Math.Max(meshCanvas.Y + 8, meshCanvas.Center.Y - height / 2), width, height);
        meshBlockers.Add(box);
        RoundedPanel(box, 10, LobbyBackground);
        DrawFrame("hero_card_frame", box, 42, 42, 51, 47, .5f, Color.White);
        int x = box.X + 30, inner = width - 60, y = box.Y + 28;
        int textLeft = x;
        if (peer.ShowsHero && peer.Portrait is { } id)
        {
            var portrait = new Rectangle(x, y, 48, 48);
            Art($"portrait_{id:00}", portrait);
            var color = PortraitColor(id);
            Fill(new(portrait.X - 1, portrait.Y - 1, 50, 2), color); Fill(new(portrait.X - 1, portrait.Bottom - 1, 50, 2), color);
            Fill(new(portrait.X - 1, portrait.Y - 1, 2, 50), color); Fill(new(portrait.Right - 1, portrait.Y - 1, 2, 50), color);
            textLeft = x + 58;
        }
        var closeCard = new Rectangle(box.X + width - 30 - 22, y, 22, 22);
        int titleTop = y + (headerHeight - (subtitle != null ? 38 : 24)) / 2;
        MenuText(title, new(textLeft, titleTop, closeCard.X - 4 - textLeft, 24), 18, MenuGold, true);
        if (subtitle != null) MenuText(subtitle, new(textLeft, titleTop + 24, inner, 14), 11, MenuMuted);
        MeshIcon("xmark.circle.fill", new(closeCard.X + 3, closeCard.Y + 3, 16, 16), MenuMuted);
        buttons.Add((closeCard, () => meshDetail = null, "Close details"));
        y += headerHeight;
        foreach (var r in rows)
        {
            int h = Height(r);
            switch (r.Kind)
            {
                case 1: Fill(new(x, y + 8, inner, 1), MenuMuted * .3f); break;
                case 2: MenuText(r.Label!, new(x, y, inner, h), 16, MenuMuted); break;
                case 3: DrawMeshWrapped(r.Label!, new(x, y + 2, inner, h - 2), 11, MenuMuted); break;
                default:
                    MenuText(r.Label!, new(x, y + 2, 124, 16), 12, MenuMuted);
                    var valueBox = new Rectangle(x + 130, y + 2, inner - 130, h - 4);
                    var ink = r.Value == null ? MenuMuted : LobbyText;
                    if (r.Kind == 4 && r.Value != null) DrawMeshWrapped(r.Value, valueBox, 11, ink, breakAnywhere: true);
                    else MenuText(MeshMiddleTruncate(r.Value ?? r.Missing, valueBox.Width, 12), valueBox with { Height = 16 }, 12, ink);
                    break;
            }
            y += h;
        }
        if (canFocus)
        {
            Fill(new(x, y + 8, inner, 1), MenuMuted * .3f);
            var focusButton = new Rectangle(x, y + 17, (int)boldFonts.GetFont(16 * 1.2f).MeasureString("FOCUS THIS PEER").X + 4, 22);
            MenuText("FOCUS THIS PEER", focusButton, 16, MenuGold, true);
            buttons.Add((focusButton, () => { meshDetail = null; FocusMeshPeer(key); }, "FOCUS THIS PEER"));
        }
    }

    string MeshMiddleTruncate(string text, int width, float points)
    {
        var font = fonts.GetFont(points * 1.2f);
        if (font.MeasureString(text).X <= width) return text;
        for (int keep = text.Length - 1; keep > 2; keep--)
        {
            string candidate = text[..((keep + 1) / 2)] + "…" + text[^(keep / 2)..];
            if (font.MeasureString(candidate).X <= width) return candidate;
        }
        return "…";
    }

    /// Up to two lines (a long peer key, a note), cut in the middle when it still doesn't fit.
    void DrawMeshWrapped(string text, Rectangle box, float points, Color color, bool breakAnywhere = false)
    {
        var font = fonts.GetFont(points * 1.2f);
        var lines = new List<string>();
        string rest = text;
        while (rest.Length > 0 && lines.Count < 2)
        {
            int take = rest.Length;
            while (take > 1 && font.MeasureString(rest[..take]).X > box.Width) take--;
            if (!breakAnywhere && take < rest.Length && rest.LastIndexOf(' ', take - 1) is int space and > 0) take = space + 1;
            if (lines.Count == 1 && take < rest.Length) { lines.Add(MeshMiddleTruncate(rest, box.Width, points)); rest = ""; break; }
            lines.Add(rest[..take].TrimEnd());
            rest = rest[take..];
        }
        int lineHeight = (int)MathF.Ceiling(points * 1.2f) + 1;
        for (int i = 0; i < lines.Count; i++) MenuText(lines[i], new(box.X, box.Y + i * lineHeight, box.Width, lineHeight), points, color);
    }

    Texture2D? linkStroke, linkDot;

    void EnsureLinkTextures()
    {
        if (linkStroke != null && linkDot != null) return;
        // 1×16 band and 32×32 disc with a soft one-texel edge, premultiplied white.
        linkStroke = new(GraphicsDevice, 1, 16);
        linkStroke.SetData(Enumerable.Range(0, 16).Select(y => Color.White * Math.Clamp((8 - MathF.Abs(y + .5f - 8)) / 1.5f, 0, 1)).ToArray());
        linkDot = new(GraphicsDevice, 32, 32);
        linkDot.SetData(Enumerable.Range(0, 32 * 32).Select(i =>
            Color.White * Math.Clamp((16 - Vector2.Distance(new(i % 32 + .5f, i / 32 + .5f), new(16, 16))) / 1.5f, 0, 1)).ToArray());
    }

    /// A rounded rectangle at sub-point positions with soft corners (needs a linear-filtered batch).
    void MeshRounded(Vector2 position, Vector2 size, float radius, Color color)
    {
        EnsureLinkTextures();
        float r = Math.Clamp(radius, 0, MathF.Min(size.X, size.Y) / 2);
        void Rect(float x, float y, float w, float h)
        {
            if (w > 0 && h > 0) batch.Draw(pixel, new Vector2(x, y), null, color, 0, Vector2.Zero, new Vector2(w, h), SpriteEffects.None, 0);
        }
        Rect(position.X + r, position.Y, size.X - 2 * r, size.Y);
        Rect(position.X, position.Y + r, r, size.Y - 2 * r);
        Rect(position.X + size.X - r, position.Y + r, r, size.Y - 2 * r);
        if (r <= 0) return;
        float scale = r / 16;
        batch.Draw(linkDot, position, new Rectangle(0, 0, 16, 16), color, 0, Vector2.Zero, scale, SpriteEffects.None, 0);
        batch.Draw(linkDot, new Vector2(position.X + size.X - r, position.Y), new Rectangle(16, 0, 16, 16), color, 0, Vector2.Zero, scale, SpriteEffects.None, 0);
        batch.Draw(linkDot, new Vector2(position.X, position.Y + size.Y - r), new Rectangle(0, 16, 16, 16), color, 0, Vector2.Zero, scale, SpriteEffects.None, 0);
        batch.Draw(linkDot, position + size - new Vector2(r), new Rectangle(16, 16, 16, 16), color, 0, Vector2.Zero, scale, SpriteEffects.None, 0);
    }

    /// A filled rounded rectangle with a stroke centred on its edge, as SKShapeNode draws it.
    void MeshRoundedStroke(Vector2 position, Vector2 size, float radius, Color fill, Color stroke, float width)
    {
        float h = width / 2;
        MeshRounded(position - new Vector2(h), size + new Vector2(width), radius + h, stroke);
        MeshRounded(position + new Vector2(h), size - new Vector2(width), MathF.Max(0, radius - h), fill);
    }

    /// An SF Symbol on macOS (the Apple toolbar's icons), a drawn stand-in elsewhere.
    void MeshIcon(string symbol, Rectangle box, Color color)
    {
        if (OperatingSystem.IsMacOS())
        {
            string key = "sf-" + symbol;
            if (!textures.TryGetValue(key, out var glyph) && (glyph = MacDesktop.Symbol(GraphicsDevice, symbol)!) != null) textures[key] = glyph;
            if (glyph != null)
            {
                float scale = Math.Min((float)box.Width / glyph.Width, (float)box.Height / glyph.Height);
                int w = (int)(glyph.Width * scale), h = (int)(glyph.Height * scale);
                batch.Draw(glyph, new Rectangle(box.Center.X - w / 2, box.Center.Y - h / 2, w, h), color);
                return;
            }
        }
        var c = box.Center;
        int half = box.Width / 2;
        switch (symbol)
        {
            case "minus": Fill(new(box.X + 2, c.Y - 1, box.Width - 4, 2), color); break;
            case "plus": Fill(new(box.X + 2, c.Y - 1, box.Width - 4, 2), color); Fill(new(c.X - 1, box.Y + 2, 2, box.Height - 4), color); break;
            case "xmark.circle.fill":
                RoundedPanel(box, half, color);
                for (int i = -3; i <= 3; i++) { Fill(new(c.X + i - 1, c.Y + i - 1, 2, 2), LobbyPanel); Fill(new(c.X + i - 1, c.Y - i - 1, 2, 2), LobbyPanel); }
                break;
            case "magnifyingglass":
                RoundedPanel(new(box.X, box.Y, box.Width * 2 / 3, box.Height * 2 / 3), box.Width / 3, color);
                RoundedPanel(new(box.X + 2, box.Y + 2, box.Width * 2 / 3 - 4, box.Height * 2 / 3 - 4), box.Width / 3 - 2, LobbyBackground);
                for (int i = 0; i < box.Width / 3; i++) Fill(new(box.X + box.Width * 2 / 3 - 2 + i, box.Y + box.Height * 2 / 3 - 2 + i, 2, 2), color);
                break;
            case "eye" or "eye.slash":
                RoundedPanel(new(box.X, c.Y - 4, box.Width, 8), 4, color);
                RoundedPanel(new(c.X - 2, c.Y - 2, 4, 4), 2, LobbyPanel);
                if (symbol == "eye.slash") for (int i = 0; i < box.Width; i++) Fill(new(box.X + i, box.Bottom - i - 1, 2, 2), color);
                break;
            case "sparkles" or "sparkle":
                Fill(new(c.X - 1, box.Y, 2, box.Height), color); Fill(new(box.X, c.Y - 1, box.Width, 2), color);
                if (symbol == "sparkles") Fill(new(box.Right - 4, box.Y, 3, 3), color);
                break;
            default: // scope
                RoundedPanel(box, half, color);
                RoundedPanel(new(box.X + 2, box.Y + 2, box.Width - 4, box.Height - 4), half - 2, LobbyPanel);
                Fill(new(c.X - 1, c.Y - 1, 2, 2), color);
                break;
        }
    }

    /// One link: each dashed run is a soft-edged band with a round dot at both ends (round caps); a
    /// 0-long dash is just the dot.
    void DrawLink(IReadOnlyList<Vector2> curve, float[] dash, Color color, float zoom)
    {
        EnsureLinkTextures();
        float width = MeshLines.Width * zoom;
        foreach (var run in MeshLines.Runs(curve, dash, zoom))
        {
            for (int i = 1; i < run.Count; i++)
            {
                var delta = run[i] - run[i - 1];
                if (delta.LengthSquared() < 1e-6f) continue;
                batch.Draw(linkStroke, run[i - 1], null, color, MathF.Atan2(delta.Y, delta.X), new Vector2(0, 8),
                    new Vector2(delta.Length(), width / 16), SpriteEffects.None, 0);
            }
            foreach (var end in new[] { run[0], run[^1] })
                batch.Draw(linkDot, end, null, color, 0, new Vector2(16, 16), width / 32, SpriteEffects.None, 0);
        }
    }
}
