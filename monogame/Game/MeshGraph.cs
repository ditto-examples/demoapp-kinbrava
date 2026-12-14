using System.Text.Json;
using DittoSDK.Transport;
using Microsoft.Xna.Framework;

namespace RuneRaid;

// The Presence viewer's rules, ported from the Apple viewer (RRNet MeshGraph/MeshGraphModel.swift),
// itself a port of Ditto Edge Studio's presence viewer. Pure: no drawing, no Ditto calls, so
// `--check-mesh-graph` can test it. Positions are y-up with the local peer at (0, 0), as in Swift.

/// Transport of one link (Swift `MeshLinkType`, with the synthetic cloud link).
internal enum MeshLink { Bluetooth, Lan, P2PWiFi, WebSocket, Multicast, Cloud, Other }

internal static class MeshLinkStyle
{
    public static MeshLink From(DittoConnectionType type) => type switch
    {
        DittoConnectionType.Bluetooth => MeshLink.Bluetooth,
        DittoConnectionType.AccessPoint => MeshLink.Lan,
        DittoConnectionType.P2PWiFi => MeshLink.P2PWiFi,
        DittoConnectionType.WebSocket => MeshLink.WebSocket,
        DittoConnectionType.Multicast => MeshLink.Multicast,
        _ => MeshLink.Other,
    };

    /// Swift's `rawValue`: parallel links between one pair are ordered by it.
    public static string Raw(MeshLink type) => type switch
    {
        MeshLink.Bluetooth => "bluetooth", MeshLink.Lan => "lan", MeshLink.P2PWiFi => "p2pWiFi",
        MeshLink.WebSocket => "webSocket", MeshLink.Multicast => "multicast", MeshLink.Cloud => "cloud", _ => "other",
    };

    /// Line colour per transport (Swift `MeshColors.line`, Edge Studio's colours).
    public static Color Color(MeshLink type) => type switch
    {
        MeshLink.Bluetooth => new(10, 133, 255),
        MeshLink.Lan => new(51, 199, 89),
        MeshLink.P2PWiFi => new(199, 26, 56),
        MeshLink.WebSocket => new(255, 148, 0),
        MeshLink.Multicast => new(255, 214, 10),
        MeshLink.Cloud => new(176, 82, 222),
        _ => new(143, 143, 143),
    };

    /// Dash pattern per transport (Swift `MeshColors.dash`; <see cref="MeshLines.Dash"/> for the real ones).
    public static float[] Dash(MeshLink type) => type switch
    {
        MeshLink.Lan => MeshLines.Dash(DittoConnectionType.AccessPoint),
        MeshLink.Bluetooth => MeshLines.Dash(DittoConnectionType.Bluetooth),
        MeshLink.P2PWiFi => MeshLines.Dash(DittoConnectionType.P2PWiFi),
        MeshLink.WebSocket => MeshLines.Dash(DittoConnectionType.WebSocket),
        MeshLink.Multicast => MeshLines.Dash(DittoConnectionType.Multicast),
        MeshLink.Cloud => [20, 8],
        _ => [4, 6],
    };

    public static string Label(MeshLink type) => type switch
    {
        MeshLink.Bluetooth => "Bluetooth", MeshLink.Lan => "LAN", MeshLink.P2PWiFi => "P2P Wi-Fi",
        MeshLink.WebSocket => "WebSocket", MeshLink.Multicast => "Multicast", MeshLink.Cloud => "Cloud", _ => "Other",
    };
}

/// A presence peer copied out of the SDK (Swift `MeshPeer`).
internal sealed record MeshPeer(string Key, string DeviceName, bool ConnectedToServer, string? Os, string? SdkVersion,
    bool? Compatible, int MetadataKeys, int IdentityKeys, string? HeroName, string? ClassId, int? Portrait, string? Code,
    string? Place, bool IsHost, string? Table)
{
    /// Draw the hero (portrait + name) only once the player is in a lobby or a game.
    public bool ShowsHero => !IsHost && HeroName != null && (Place ?? "menu") != "menu";

    /// Hero name in a game, else "#CODE", else the device name (Swift `displayName`).
    public string DisplayName(bool isLocal)
    {
        if (IsHost) return $"HOST · {Table ?? Code ?? "?"}";
        if (ShowsHero && HeroName != null) return HeroName;
        if (Code != null) return isLocal ? $"ME · #{Code}" : $"#{Code}";
        if (isLocal) return "ME";
        return DeviceName.Length == 0 ? Key[..Math.Min(8, Key.Length)] : DeviceName;
    }

    public static MeshPeer Make(string key, string deviceName, IReadOnlyDictionary<string, object?> metadata, bool connectedToServer = false,
        string? os = null, string? sdk = null, bool? compatible = null, int identityKeys = 0)
    {
        string? Text(string k) => metadata.TryGetValue(k, out var v) && Plain(v) is string s && s.Length > 0 ? s : null;
        int? portrait = metadata.TryGetValue("portrait", out var p) ? Number(p) : null;
        // Swift `PresencePlace`: an unknown place reads as none (so as the menu).
        string? place = Text("at") is "menu" or "lobby" or "raid" or "arena" ? Text("at") : null;
        return new(key, deviceName, connectedToServer, os, sdk, compatible, metadata.Count(kv => kv.Value != null), identityKeys,
            Text("name"), Text("class"), portrait, Text("code"), place, Text("role") == "host", Text("table"));
    }

    public static MeshPeer From(DittoPeer peer)
    {
        var metadata = peer.PeerMetadata?.ToDictionary(kv => kv.Key, kv => (object?)kv.Value) ?? [];
        string os = $"{peer.Os}";
        string sdk = $"{peer.DittoSDKVersion}";
        return Make(peer.PeerKey, peer.DeviceName ?? "", metadata, (bool?)peer.IsConnectedToDittoServer == true,
            os.Length == 0 ? null : os, sdk.Length == 0 ? null : sdk, (bool?)peer.IsCompatible,
            peer.IdentityServiceMetadata?.Count(kv => kv.Value != null) ?? 0);
    }

    static object? Plain(object? v) => v is JsonElement e ? e.ValueKind switch
    {
        JsonValueKind.String => e.GetString(),
        JsonValueKind.Number => e.GetDouble(),
        _ => null,
    } : v;

    static int? Number(object? v) => Plain(v) switch
    {
        int i => i, long l => (int)l, double d => (int)d, float f => (int)f, short s => s, byte b => b, uint u => (int)u, ulong u => (int)u,
        string s when int.TryParse(s, out int n) => n,
        _ => null,
    };
}

/// One deduplicated edge (Edge Studio `PresenceEdge`).
internal sealed record MeshEdge(string Id, string Pair, string From, string To, MeshLink Type);

internal static class MeshEdges
{
    public static string PairKey(string a, string b) => string.CompareOrdinal(a, b) <= 0 ? $"{a}_{b}" : $"{b}_{a}";

    /// Every link, deduplicated by (sorted pair, type), in the order first seen.
    public static List<MeshEdge> Aggregate(IEnumerable<(string From, string To, MeshLink Type)> links)
    {
        var seen = new HashSet<string>();
        var edges = new List<MeshEdge>();
        foreach (var (from, to, type) in links)
        {
            if (from.Length == 0 || to.Length == 0) continue;
            string pair = PairKey(from, to), id = $"{pair}_{MeshLinkStyle.Raw(type)}";
            if (seen.Add(id)) edges.Add(new(id, pair, from, to, type));
        }
        return edges;
    }

    /// Every peer in at least one edge: orphans (discovered, no session yet) aren't drawn.
    public static HashSet<string> VisibleKeys(IEnumerable<MeshEdge> edges) => edges.SelectMany(e => new[] { e.From, e.To }).ToHashSet();

    /// Remote peers this device has a direct connection to (the detail card's sync section).
    public static HashSet<string> DirectKeys(string local, IEnumerable<MeshEdge> edges) =>
        edges.Where(e => e.From == local || e.To == local).Select(e => e.From == local ? e.To : e.From).ToHashSet();
}

/// Edge Studio `PresenceFocusPlanner`.
internal static class MeshFocusPlanner
{
    public const float ContextPeerAlpha = .08f, ContextLineAlpha = .04f;

    public static List<string> NeighbourKeys(string key, IEnumerable<MeshEdge> edges)
    {
        var n = new HashSet<string>();
        foreach (var e in edges)
        {
            if (e.From == key && e.To != key) n.Add(e.To);
            if (e.To == key && e.From != key) n.Add(e.From);
        }
        return n.OrderBy(k => k, StringComparer.Ordinal).ToList();
    }

    /// Camera scale that fits a layout (larger scale = zoomed out).
    public static float FitScale(float layoutRadius, float maxNodeWidth, Vector2 viewSize, float padding)
    {
        if (layoutRadius <= 0 || viewSize.X <= 0 || viewSize.Y <= 0) return 1;
        float extent = layoutRadius * 2 + maxNodeWidth + padding * 2;
        return MathF.Max(extent / viewSize.X, extent / viewSize.Y);
    }

    /// Zoom in to at least 1.25×, never past the fit, within the [0.5, 4.0] camera range.
    public static float FocusCameraScale(float fitScale, float currentScale) =>
        MathF.Min(4, MathF.Max(.5f, MathF.Max(fitScale, MathF.Min(currentScale, .8f))));
}

internal sealed record MeshSearchMatch(string Key, string Name, string Detail, bool IsLocal);

/// Edge Studio `PresencePeerSearch`, also matching hero name, device code and device name.
internal static class MeshSearch
{
    public const string CloudKey = "ditto-cloud-node", CloudName = "Ditto Cloud";

    public static List<MeshSearchMatch> Candidates(MeshPeer? local, IEnumerable<MeshPeer> remotes)
    {
        var seen = new HashSet<string>();
        var result = new List<MeshSearchMatch>();
        void Add(MeshSearchMatch m) { if (m.Key.Length > 0 && seen.Add(m.Key)) result.Add(m); }
        static string Detail(MeshPeer p) => string.Join(" ", new[] { p.Code == null ? null : "#" + p.Code, p.HeroName, p.DeviceName }.Where(s => s != null));
        foreach (var p in remotes) Add(new(p.Key, p.DisplayName(false), Detail(p), false));
        if (local?.ConnectedToServer == true) Add(new(CloudKey, CloudName, "", false));
        if (local != null) Add(new(local.Key, local.DisplayName(true), Detail(local), true));
        return result;
    }

    public static List<MeshSearchMatch> Matches(IEnumerable<MeshSearchMatch> candidates, string query)
    {
        string needle = query.Trim().ToLowerInvariant();
        if (needle.Length == 0) return [];
        if (needle.StartsWith('#') && needle.Length > 1) needle = needle[1..];
        return candidates.Where(c => c.Name.ToLowerInvariant().Contains(needle) || c.Detail.ToLowerInvariant().Contains(needle)
            || c.Key.ToLowerInvariant().Contains(needle)).ToList();
    }

    public static bool IsActive(string query) => query.Trim().Length > 0;

    public static string TruncatedKey(string key) => key.Length > 24 ? key[..24] + "…" : key;
}

/// BFS ring layout: Edge Studio `NetworkLayoutEngine`, as in the Apple viewer's `MeshLayoutEngine`
/// (kept in lockstep with it and the Kotlin `PresenceGraphLayout.kt`).
internal static class MeshLayoutEngine
{
    public sealed record Result(Dictionary<string, Vector2> Positions, Dictionary<int, List<string>> Rings, Dictionary<int, float> Radii);

    // Edge Studio's pills are ~22 pt tall; hero nodes are bigger, so the rings start wider.
    public const float BaseRadius = 150, RadiusIncrement = 120, PeerDiameter = 80, PeerSpacing = 24, ExpandedNodeFootprint = 130;
    /// Full mesh always: Edge Studio's EXPANDED_RADIUS_SCALE.
    public const float ExpandedRadiusScale = 1.75f;
    const int MaxVisualRings = 32;

    public static Result Calculate(string localPeer, IEnumerable<string> allPeers, IEnumerable<(string From, string To)> connections,
        float radiusScale = 1, IReadOnlyDictionary<string, float>? footprints = null)
    {
        var graph = new Dictionary<string, SortedSet<string>>();
        foreach (var (from, to) in connections)
        {
            Neighbours(graph, from).Add(to);
            Neighbours(graph, to).Add(from);
        }
        var (bfs, parent) = Bfs(localPeer, graph, allPeers);
        bool expanded = radiusScale > 1;
        if (expanded && bfs.TryGetValue(1, out var ring1) && ring1.Count > 1) bfs[1] = SortRing1(ring1, graph);
        var rings = expanded ? Pack(bfs, radiusScale, footprints) : bfs;
        var radii = RingRadii(rings, radiusScale, footprints);
        return new(Positions(rings, radii, localPeer, parent, graph, expanded), rings, radii);
    }

    static SortedSet<string> Neighbours(Dictionary<string, SortedSet<string>> graph, string key)
    {
        if (!graph.TryGetValue(key, out var set)) graph[key] = set = new(StringComparer.Ordinal);
        return set;
    }

    static (Dictionary<int, List<string>>, Dictionary<string, string>) Bfs(string local, Dictionary<string, SortedSet<string>> graph, IEnumerable<string> allPeers)
    {
        var rings = new Dictionary<int, List<string>> { [0] = [local] };
        var parent = new Dictionary<string, string>();
        var visited = new HashSet<string> { local };
        var queue = new Queue<(string, int)>();
        queue.Enqueue((local, 0));
        while (queue.Count > 0)
        {
            var (current, ring) = queue.Dequeue();
            if (!graph.TryGetValue(current, out var neighbours)) continue;
            foreach (var n in neighbours)
            {
                if (!visited.Add(n)) continue;
                parent[n] = current;
                if (!rings.TryGetValue(ring + 1, out var list)) rings[ring + 1] = list = [];
                list.Add(n);
                queue.Enqueue((n, ring + 1));
            }
        }
        var disconnected = allPeers.Where(p => !visited.Contains(p)).Distinct().OrderBy(p => p, StringComparer.Ordinal).ToList();
        if (disconnected.Count > 0) rings[rings.Keys.Max() + 1] = disconnected;
        return (rings, parent);
    }

    /// Flatten BFS layers in hop order and spread them over balanced visual rings.
    static Dictionary<int, List<string>> Pack(Dictionary<int, List<string>> bfs, float radiusScale, IReadOnlyDictionary<string, float>? footprints)
    {
        var packed = new Dictionary<int, List<string>> { [0] = bfs.GetValueOrDefault(0) ?? [] };
        var ordered = bfs.Keys.Where(k => k > 0).Order().SelectMany(k => bfs[k]).ToList();
        if (ordered.Count == 0) return packed;
        var capacities = Capacities(ordered, radiusScale, footprints);
        var counts = Distribute(ordered.Count, capacities);
        int offset = 0;
        for (int i = 0; i < counts.Length; i++)
        {
            if (counts[i] <= 0) continue;
            packed[i + 1] = ordered.GetRange(offset, counts[i]);
            offset += counts[i];
        }
        return packed;
    }

    static List<int> Capacities(List<string> peers, float radiusScale, IReadOnlyDictionary<string, float>? footprints)
    {
        var capacities = new List<int>();
        int seated = 0, ring = 1;
        while (seated < peers.Count && ring <= MaxVisualRings)
        {
            int c = PeersPerRing(ring, radiusScale, peers, footprints);
            capacities.Add(c);
            seated += c;
            ring++;
        }
        if (seated < peers.Count && capacities.Count > 0) capacities[^1] += peers.Count - seated;
        return capacities;
    }

    /// Largest-remainder split of `total` in proportion to `capacities`.
    static int[] Distribute(int total, List<int> capacities)
    {
        var counts = new int[capacities.Count];
        int sum = capacities.Sum();
        if (sum <= 0 || total <= 0) return counts;
        var exact = capacities.Select(c => (double)total * c / sum).ToArray();
        for (int i = 0; i < counts.Length; i++) counts[i] = (int)Math.Floor(exact[i]);
        var byRemainder = Enumerable.Range(0, exact.Length)
            .OrderByDescending(i => exact[i] - Math.Floor(exact[i])).ThenBy(i => i).ToArray();
        int remaining = total - counts.Sum();
        bool progressed = true;
        while (remaining > 0 && progressed)
        {
            progressed = false;
            foreach (int i in byRemainder)
                if (remaining > 0 && counts[i] < capacities[i]) { counts[i]++; remaining--; progressed = true; }
        }
        return counts;
    }

    static int PeersPerRing(int ring, float radiusScale, List<string> peers, IReadOnlyDictionary<string, float>? footprints)
    {
        double radius = (BaseRadius + (ring - 1) * RadiusIncrement) * radiusScale;
        double widest = peers.Aggregate(0f, (m, p) => MathF.Max(m, footprints?.GetValueOrDefault(p) ?? 0));
        double footprint = Math.Max(ExpandedNodeFootprint, widest + PeerSpacing);
        int capacity = Math.Max(1, (int)(2 * Math.PI * radius / footprint));
        while (capacity > 1 && 2 * radius * Math.Sin(Math.PI / capacity) < footprint) capacity--;
        return capacity;
    }

    /// Ring radii, grown (arc and chord floors) when a ring is crowded.
    static Dictionary<int, float> RingRadii(Dictionary<int, List<string>> rings, float radiusScale, IReadOnlyDictionary<string, float>? footprints)
    {
        var radii = new Dictionary<int, float> { [0] = 0 };
        float Size(string p) => MathF.Max(PeerDiameter, footprints?.GetValueOrDefault(p) ?? 0);
        foreach (int ring in rings.Keys.Where(r => r > 0).Order())
        {
            var peers = rings[ring];
            float baseRadius = (BaseRadius + (ring - 1) * RadiusIncrement) * radiusScale;
            float minimum = peers.Sum(p => Size(p) + PeerSpacing) / (2 * MathF.PI);
            if (peers.Count > 1)
            {
                float widest = peers.Max(Size) + PeerSpacing;
                minimum = MathF.Max(minimum, widest / (2 * MathF.Sin(MathF.PI / peers.Count)));
            }
            radii[ring] = MathF.Max(baseRadius, minimum);
        }
        return radii;
    }

    static Dictionary<string, Vector2> Positions(Dictionary<int, List<string>> rings, Dictionary<int, float> radii, string local,
        Dictionary<string, string> parentMap, Dictionary<string, SortedSet<string>> graph, bool expanded)
    {
        var positions = new Dictionary<string, Vector2> { [local] = Vector2.Zero };
        foreach (int ring in rings.Keys.Where(r => r > 0).Order())
        {
            if (!rings.TryGetValue(ring, out var peers) || !radii.TryGetValue(ring, out float radius) || peers.Count == 0) continue;
            if (expanded || ring == 1)
            {
                var ordered = ring == 1 ? SortRing1(peers, graph) : peers;
                var angles = OptimalAngles(ordered.Count, ring);
                for (int i = 0; i < ordered.Count; i++)
                    positions[ordered[i]] = new(radius * MathF.Cos(angles[i]), radius * MathF.Sin(angles[i]));
                continue;
            }
            // Compact ring 2+ (used by focus mode): children sit behind their BFS parent.
            var byParent = new SortedDictionary<string, List<string>>(StringComparer.Ordinal);
            foreach (var key in peers)
            {
                string p = parentMap.GetValueOrDefault(key) ?? local;
                if (!byParent.TryGetValue(p, out var list)) byParent[p] = list = [];
                list.Add(key);
            }
            var parentAngles = byParent.Keys.Where(positions.ContainsKey).Select(k => MathF.Atan2(positions[k].Y, positions[k].X)).Order().ToList();
            foreach (var (parentKey, children) in byParent)
            {
                var p = positions.GetValueOrDefault(parentKey);
                float angle = MathF.Atan2(p.Y, p.X);
                float halfGap = MathF.PI / 3;
                int idx = parentAngles.IndexOf(angle);
                if (parentAngles.Count > 1 && idx >= 0)
                {
                    float prev = parentAngles[(idx + parentAngles.Count - 1) % parentAngles.Count];
                    float next = parentAngles[(idx + 1) % parentAngles.Count];
                    float left = angle - prev, right = next - angle;
                    if (left < 0) left += 2 * MathF.PI;
                    if (right < 0) right += 2 * MathF.PI;
                    halfGap = MathF.Min(MathF.Min(left, right) * .8f, MathF.PI / 3);
                }
                float spread = children.Count > 1 ? MathF.Max(halfGap * 2 / (children.Count - 1), MathF.PI / 12) : 0;
                float start = angle - spread * (children.Count - 1) / 2;
                for (int i = 0; i < children.Count; i++)
                {
                    float a = start + spread * i;
                    positions[children[i]] = new(radius * MathF.Cos(a), radius * MathF.Sin(a));
                }
            }
        }
        return positions;
    }

    /// Greedy double-ended path so ring-1 peers connected to each other sit side by side.
    static List<string> SortRing1(List<string> peers, Dictionary<string, SortedSet<string>> graph)
    {
        if (peers.Count <= 2) return peers;
        var set = peers.ToHashSet();
        var degree = peers.ToDictionary(p => p, p => graph.GetValueOrDefault(p)?.Count(set.Contains) ?? 0);
        if (degree.Values.All(d => d == 0)) return peers;
        string? Best(IEnumerable<string> candidates) =>
            candidates.OrderByDescending(c => degree.GetValueOrDefault(c)).ThenBy(c => c, StringComparer.Ordinal).FirstOrDefault();
        var remaining = new HashSet<string>(set);
        var path = new List<string>();
        string start = Best(peers) ?? peers[0];
        path.Add(start); remaining.Remove(start);
        while (remaining.Count > 0)
        {
            if (Best((graph.GetValueOrDefault(path[^1]) ?? []).Where(remaining.Contains)) is { } next) { path.Add(next); remaining.Remove(next); continue; }
            if (Best((graph.GetValueOrDefault(path[0]) ?? []).Where(remaining.Contains)) is { } prev) { path.Insert(0, prev); remaining.Remove(prev); continue; }
            if (Best(remaining) is not { } fallback) break;
            path.Add(fallback); remaining.Remove(fallback);
        }
        return path;
    }

    /// Even angles from the top; each ring is staggered by half a step so first peers don't stack.
    static float[] OptimalAngles(int count, int ringIndex)
    {
        if (count <= 0) return [];
        float step = 2 * MathF.PI / count, start = MathF.PI / 2 + step * .5f * (ringIndex - 1);
        return Enumerable.Range(0, count).Select(i => start + step * i).ToArray();
    }
}
