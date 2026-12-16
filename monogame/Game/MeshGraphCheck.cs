using Microsoft.Xna.Framework;

namespace RuneRaid;

/// The Presence viewer's rules match the Apple viewer (RRNet MeshGraphModel.swift) and the Kotlin
/// twin's tests (android/core PresenceGraphTest.kt): BFS rings, ring radii, packing, peer names,
/// edges, search and focus.
internal static class MeshGraphCheck
{
    public static void Run()
    {
        // Ring 1 of the expanded layout seats 12, so 16 direct peers need a second ring.
        var peers = Enumerable.Range(1, 16).Select(i => $"p{i}").ToList();
        var edges = peers.Select(p => ("local", p)).ToList();
        var compact = MeshLayoutEngine.Calculate("local", peers.Append("local"), edges);
        Same(compact.Positions["local"], Vector2.Zero, "compact local");
        Expect(compact.Rings[1].Count == 16, "compact ring 1 holds all 16 direct peers");
        var expanded = MeshLayoutEngine.Calculate("local", peers.Append("local"), edges, MeshLayoutEngine.ExpandedRadiusScale);
        Same(expanded.Positions["local"], Vector2.Zero, "expanded local");
        Expect(expanded.Rings.Keys.Max() >= 2, "16 peers pack across more than one ring");
        foreach (var p in peers) Expect(expanded.Positions[p].Length() >= MeshLayoutEngine.BaseRadius, $"{p} sits outside the base radius");

        // Disconnected peers go on an outer ring.
        var orphan = MeshLayoutEngine.Calculate("local", ["local", "near", "orphan"], [("local", "near")]);
        Expect(orphan.Rings[1].SequenceEqual(["near"]) && orphan.Rings[2].SequenceEqual(["orphan"]), "an orphan sits on the outer ring");

        // Ring sizes (Apple MeshLayoutEngine): base 150 × 1.75 expanded, 150 + 120 for compact ring 2.
        (string, string)[] links = [("me", "a"), ("me", "b"), ("a", "c")];
        Near(MeshLayoutEngine.Calculate("me", ["me", "a", "b", "c"], links, MeshLayoutEngine.ExpandedRadiusScale).Radii[1], 150 * 1.75f, "expanded ring 1 radius");
        Near(MeshLayoutEngine.Calculate("me", ["me", "a", "b", "c"], links).Radii[2], 270, "compact ring 2 radius");
        // The first peer of ring 1 sits straight above the local peer (y-up).
        Same(MeshLayoutEngine.Calculate("me", ["me", "a"], [("me", "a")], MeshLayoutEngine.ExpandedRadiusScale).Positions["a"], new(0, 262.5f), "a lone peer above");
        // Wide footprints push a crowded ring out (chord floor: 8 nodes 200 wide + 24 spacing).
        var wide = Enumerable.Range(0, 8).ToDictionary(i => $"w{i}", _ => 200f);
        var crowded = MeshLayoutEngine.Calculate("me", wide.Keys.Append("me"), wide.Keys.Select(k => ("me", k)), 1, wide);
        Near(crowded.Radii[1], 224 / (2 * MathF.Sin(MathF.PI / 8)), "crowded ring radius");
        // Ring-1 peers linked to each other sit side by side (b–c–a, not a, b, c).
        var path = MeshLayoutEngine.Calculate("me", ["me", "a", "b", "c"], [("me", "a"), ("me", "b"), ("me", "c"), ("a", "c"), ("c", "b")], MeshLayoutEngine.ExpandedRadiusScale);
        Expect(path.Rings[1].SequenceEqual(["b", "c", "a"]), $"ring 1 order {string.Join(",", path.Rings[1])}");
        // Compact ring 2 (focus mode) puts a child behind its parent.
        var behind = MeshLayoutEngine.Calculate("me", ["me", "a", "c"], [("me", "a"), ("a", "c")]);
        Near(MathF.Atan2(behind.Positions["c"].Y, behind.Positions["c"].X), MathF.Atan2(behind.Positions["a"].Y, behind.Positions["a"].X), "child behind parent");

        // Names and looks (Swift MeshPeer.displayName / showsHero).
        var local = Peer("local", code: "K7Q2", name: "Bryn", at: "lobby", server: true);
        var host = Peer("host", code: "H1A1", role: "host", table: "LABX");
        var menu = Peer("menu", code: "M2B2", name: "Rook", at: "menu");
        Expect(local.ShowsHero && local.DisplayName(true) == "Bryn", "a lobby player shows the hero");
        Expect(host.DisplayName(false) == "HOST · LABX" && !host.ShowsHero, "the host is a HOST pill");
        Expect(menu.DisplayName(false) == "#M2B2" && !menu.ShowsHero, "a menu player is a #CODE pill");
        Expect(Peer("x", code: "ABCD").DisplayName(true) == "ME · #ABCD", "the local pill");
        Expect(Peer("abcdefghijk").DisplayName(false) == "Device-abcdefghijk", "a device name");
        Expect(!Peer("x", name: "Vex", at: "booth").ShowsHero, "an unknown place reads as the menu");
        Expect(Peer("x", code: "ABCD").Portrait == null && Peer("x", portrait: 3).Portrait == 3, "portrait id");

        // Edges: deduplicated by pair and type; orphans aren't drawn.
        var graph = MeshEdges.Aggregate([("local", "host", MeshLink.Lan), ("host", "menu", MeshLink.Bluetooth),
            ("menu", "host", MeshLink.Bluetooth), ("host", "menu", MeshLink.P2PWiFi)]);
        Expect(graph.Count == 3, "duplicate links are merged");
        Expect(MeshEdges.VisibleKeys(graph).SetEquals(["local", "host", "menu"]), "visible keys");
        Expect(MeshEdges.DirectKeys("local", graph).SetEquals(["host"]), "direct keys");

        // Search and focus (Swift MeshSearch / MeshFocusPlanner).
        var me = Peer("local", code: "ABCD", name: "MeHero", at: "menu");
        var p1 = Peer("p1", code: "EFGH", name: "Kestrel", at: "raid");
        var p2 = Peer("p2", code: "IJKL", name: "Rook", at: "arena");
        var candidates = MeshSearch.Candidates(me, [p1, p2]);
        Expect(candidates[^1].IsLocal, "the local peer is the last candidate");
        Expect(MeshSearch.Candidates(local, [host]).Any(c => c.Key == MeshSearch.CloudKey), "the cloud is a candidate when connected");
        Expect(!MeshSearch.IsActive("   ") && MeshSearch.Matches(candidates, "   ").Count == 0, "a blank search is off");
        Expect(MeshSearch.Matches(candidates, "no-such-peer").Count == 0, "no matches");
        Expect(MeshSearch.Matches(candidates, "#efgh").Select(m => m.Key).SequenceEqual(["p1"]), "#code search");
        Expect(MeshSearch.Matches(candidates, "rook").Select(m => m.Key).SequenceEqual(["p2"]), "hero search");
        Expect(MeshSearch.TruncatedKey(new string('k', 30)) == new string('k', 24) + "…" && MeshSearch.TruncatedKey("short") == "short", "truncated key");
        var chain = MeshEdges.Aggregate([("local", "p1", MeshLink.Lan), ("p1", "p2", MeshLink.P2PWiFi)]);
        Expect(MeshFocusPlanner.NeighbourKeys("p1", chain).SequenceEqual(["local", "p2"]), "focus neighbours");
        Near(MeshFocusPlanner.FitScale(300, 80, new(1000, 800), 88), (600 + 80 + 176) / 800f, "focus fit scale");
        Near(MeshFocusPlanner.FocusCameraScale(.6f, 2), .8f, "focus zooms in to 1.25×");
        Near(MeshFocusPlanner.FocusCameraScale(1.5f, 2), 1.5f, "focus never zooms past the fit");
        Near(MeshFocusPlanner.FocusCameraScale(9, 2), 4, "focus camera range");
        Console.WriteLine("Mesh graph layout, names, edges, search and focus match the Apple viewer.");
    }

    static MeshPeer Peer(string key, string? code = null, string? name = null, string? at = null, string? role = null,
        string? table = null, int? portrait = null, bool server = false)
    {
        var metadata = new Dictionary<string, object?>();
        if (code != null) metadata["code"] = code;
        if (name != null) metadata["name"] = name;
        if (at != null) metadata["at"] = at;
        if (role != null) metadata["role"] = role;
        if (table != null) metadata["table"] = table;
        if (portrait != null) metadata["portrait"] = (long)portrait;
        return MeshPeer.Make(key, "Device-" + key, metadata, server);
    }

    static void Expect(bool ok, string what)
    {
        if (!ok) throw new InvalidDataException("Mesh graph: " + what);
    }

    static void Near(float actual, float expected, string what)
    {
        if (MathF.Abs(actual - expected) > .01f) throw new InvalidDataException($"Mesh graph: {what}: {actual}, expected {expected}");
    }

    static void Same(Vector2 actual, Vector2 expected, string what)
    {
        if (Vector2.Distance(actual, expected) > .01f) throw new InvalidDataException($"Mesh graph: {what}: {actual}, expected {expected}");
    }
}
