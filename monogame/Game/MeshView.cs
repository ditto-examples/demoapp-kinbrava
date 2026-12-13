using System.Text.Json.Nodes;
using DittoSDK.Transport;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using Runeraid.V1;

namespace RuneRaid;

internal sealed record GraphSnapshot(DittoPeer[] Peers, DittoConnection[] Links, IReadOnlyDictionary<string, string> Sync);
internal sealed class MeshViewer : Session
{
    readonly CancellationTokenSource stop = new();
    readonly Task worker;
    public volatile GraphSnapshot? Snapshot;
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
                    Dictionary<string, string> sync = [];
                    try
                    {
                        using var rows = await ditto.Store.ExecuteAsync("SELECT * FROM system:data_sync_info");
                        foreach (var row in rows.Items)
                        {
                            var doc = JsonNode.Parse(row.JsonString());
                            if ((string?)doc?["_id"] is { } key)
                                sync[key] = doc?["documents"]?["sync_session_status"]?.ToString() ?? "";
                        }
                    }
                    catch (DittoSDK.Exceptions.DittoException e)
                    {
                        status = e.Message;
                    }
                    Snapshot = new([graph.LocalPeer, .. graph.RemotePeers.OrderBy(p => p.PeerKey)], graph.GetAllConnectionsByID().Values.ToArray(), sync);
                    await Task.Delay(800, stop.Token);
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
    public override void Send(Envelope e)
    {
    }
    public override void Dispose() => DisposeAsync().AsTask().GetAwaiter().GetResult();
    public override ValueTask DisposeAsync() => SessionShutdown.StopAsync(stop, worker);
}

internal sealed partial class DesktopGame
{
    float meshZoom = 1;
    Vector2 meshPan;
    string peerKey = "";
    bool focusPeer;

    internal static void CheckPresence()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-presence-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            game.buttons.Single(b => b.Name == "PRESENCE VIEWER").Press();
            if (!SpinWait.SpinUntil(() => { game.CompleteNavigation(); return game.session is MeshViewer; }, TimeSpan.FromSeconds(20)))
                throw new TimeoutException("Presence Viewer did not open after the previous session closed.");
            var mesh = (MeshViewer)game.session!;
            if (!SpinWait.SpinUntil(() => mesh.Snapshot != null, TimeSpan.FromSeconds(20)))
                throw new InvalidOperationException("Presence Viewer could not read the local peer. " + mesh.Status);
            game.Draw(new Microsoft.Xna.Framework.GameTime());
            if (mesh.Snapshot!.Peers.Length == 0 || string.IsNullOrEmpty(mesh.Snapshot.Peers[0].PeerKey))
                throw new InvalidDataException("Presence Viewer has no local peer.");
            Console.WriteLine("Presence Viewer opened the database and rendered the local peer.");
        }
        finally
        {
            folder.Delete(true);
        }
    }

    void DrawMesh()
    {
        int x = ContentLeft, w = ContentWidth;
        var canvas = new Rectangle(x, 118, w, menuHeight - 186);
        Fill(canvas, new Color(22, 17, 34));
        for (int dx = 9; dx < canvas.Width; dx += 41)
            for (int dy = 7; dy < canvas.Height; dy += 39)
            {
                int jitter = (dx * 13 + dy * 7) % 19;
                Fill(new(canvas.X + dx, canvas.Y + dy + jitter % Math.Max(1, canvas.Height - dy), 2, 2), MenuMuted * .22f);
            }
        Header("Presence viewer");
        RoundedPanel(new(x, 66, w, 44), 8, LobbyPanel);
        MenuText("Search   " + field + "_", new(x + 12, 66, w - 24, 44), 16, LobbyText);
        if (session is not MeshViewer mesh) return;
        if (mesh.Snapshot is not { } graph)
        {
            MessagePanel(new(x, 124, w, 60), mesh.Status);
            return;
        }
        var points = new Dictionary<string, Vector2>();
        var center = canvas.Center.ToVector2() + meshPan;
        var peers = graph.Peers;
        for (int i = 0; i < peers.Length; i++)
        {
            float angle = (i - 1) * MathF.Tau / Math.Max(1, peers.Length - 1);
            points[peers[i].PeerKey] = i == 0 ? center : center + new Vector2(MathF.Cos(angle) * Math.Max(64, w / 2 - 78), MathF.Sin(angle) * canvas.Height * .32f) * meshZoom;
        }
        batch.End();
        var previousClip = GraphicsDevice.ScissorRectangle;
        float scale = transform.M11;
        GraphicsDevice.ScissorRectangle = new((int)(canvas.X * scale), (int)(canvas.Y * scale), (int)(canvas.Width * scale), (int)(canvas.Height * scale));
        // Links: soft-edged textures with linear filtering, so lines and dots are smooth.
        batch.Begin(samplerState: Microsoft.Xna.Framework.Graphics.SamplerState.LinearClamp, rasterizerState: clipRasterizer, transformMatrix: transform);
        string localKey = peers[0].PeerKey;
        foreach (var pair in graph.Links.GroupBy(l => string.CompareOrdinal(l.PeerKey1, l.PeerKey2) < 0 ? (l.PeerKey1, l.PeerKey2) : (l.PeerKey2, l.PeerKey1)))
        {
            var links = pair.OrderBy(l => l.ConnectionType).ToArray();
            if (!points.TryGetValue(pair.Key.Item1, out var a) || !points.TryGetValue(pair.Key.Item2, out var b)) continue;
            if (focusPeer && peerKey != "" && peerKey != pair.Key.Item1 && peerKey != pair.Key.Item2) continue;
            bool outward = pair.Key.Item1 != localKey && pair.Key.Item2 != localKey;
            for (int i = 0; i < links.Length; i++)
            {
                var curve = MeshLines.Curve(a, b, MeshLines.Offset(i, links.Length) * meshZoom, outward, center, meshZoom);
                DrawLink(curve, MeshLines.Dash(links[i].ConnectionType), TransportColor(links[i].ConnectionType), meshZoom);
            }
        }
        batch.End();
        batch.Begin(samplerState: Microsoft.Xna.Framework.Graphics.SamplerState.PointClamp, rasterizerState: clipRasterizer, transformMatrix: transform);
        foreach (var p in peers)
        {
            string Meta(string k) => p.PeerMetadata.GetValueOrDefault(k)?.ToString() ?? "";
            var point = points[p.PeerKey];
            var box = new Rectangle((int)point.X - 78, (int)point.Y - 22, 156, 50);
            string code = Meta("code"), name = Meta("name");
            string title = Meta("role") == "host" ? "Host " + Meta("table") : Meta("at") != "menu" && name != "" ? name : code != "" ? "#" + code : p.DeviceName;
            if (focusPeer && peerKey != "" && p.PeerKey != peerKey && !graph.Links.Any(l => (l.PeerKey1 == p.PeerKey && l.PeerKey2 == peerKey) || (l.PeerKey2 == p.PeerKey && l.PeerKey1 == peerKey))) continue;
            bool found = field != "" && new[] { title, code, p.DeviceName, p.PeerKey }.Any(x => x.Contains(field, StringComparison.OrdinalIgnoreCase));
            bool local = p.PeerKey == peers[0].PeerKey;
            Color ink = Meta("role") == "host" ? MenuGold : local ? new Color(10, 132, 255) : new Color(51, 158, 89);
            if (found || peerKey == p.PeerKey)
            {
                var outline = box;
                outline.Inflate(3, 3);
                RoundedPanel(outline, 14, MenuGold);
            }
            RoundedPanel(box, 14, ink);
            MenuText(title, new(box.X + 8, box.Y, box.Width - 16, box.Height), 16, LobbyText, true, 0);
            var hit = Rectangle.Intersect(canvas, box);
            if (hit.Width > 0 && hit.Height > 0) buttons.Add((hit, () => peerKey = p.PeerKey, title));
            if (Meta("at") != "menu" && name != "" && int.TryParse(Meta("portrait"), out int n)) Art($"portrait_{n:00}", new(box.Center.X - 18, box.Top - 38, 36, 36));
        }
        batch.End();
        GraphicsDevice.ScissorRectangle = previousClip;
        batch.Begin(samplerState: Microsoft.Xna.Framework.Graphics.SamplerState.PointClamp, transformMatrix: transform);
        var selectedPeer = peers.FirstOrDefault(p => p.PeerKey == peerKey);
        int legendY = canvas.Bottom - 103;
        if (selectedPeer.PeerKey != null)
        {
            var detail = new Rectangle(x + 8, canvas.Y + 8, w - 16, 58);
            RecordRow(detail, selectedPeer.DeviceName + " · " + selectedPeer.Os + " · Ditto " + selectedPeer.DittoSDKVersion,
                peerKey + "   " + graph.Sync.GetValueOrDefault(peerKey));
            buttons.RemoveAll(b => detail.Intersects(b.Box));
        }
        var legend = new Rectangle(x + 8, legendY, 168, 96);
        buttons.RemoveAll(b => legend.Intersects(b.Box));
        RoundedPanel(legend, 8, LobbyPanel);
        int row = legend.Y + 4;
        batch.End();
        batch.Begin(samplerState: Microsoft.Xna.Framework.Graphics.SamplerState.LinearClamp, transformMatrix: transform);
        foreach (var type in Enum.GetValues<DittoConnectionType>())
        {
            // The legend shows each line's shape too, so it reads without colour.
            float lineY = row + 8.5f;
            DrawLink([new(legend.X + 11, lineY), new(legend.X + 57, lineY)], MeshLines.Dash(type), TransportColor(type), 1);
            row += 17;
        }
        batch.End();
        batch.Begin(samplerState: Microsoft.Xna.Framework.Graphics.SamplerState.PointClamp, transformMatrix: transform);
        row = legend.Y + 4;
        foreach (var type in Enum.GetValues<DittoConnectionType>())
        {
            string name = type switch { DittoConnectionType.AccessPoint => "LAN", DittoConnectionType.P2PWiFi => "P2P Wi-Fi", _ => type.ToString() };
            MenuText(name, new(legend.X + 66, row, 96, 17), 12, LobbyText);
            row += 17;
        }
        int y = menuHeight - 56, toolbarWidth = Math.Min(430, w), cw = (toolbarWidth - 18) / 4;
        x += w - toolbarWidth;
        Button(new(x, y, cw, 42), "−", () => meshZoom = Math.Max(.3f, meshZoom / 1.2f));
        Button(new(x + cw + 6, y, cw, 42), "+", () => meshZoom = Math.Min(3f, meshZoom * 1.2f));
        Button(new(x + 2 * (cw + 6), y, cw, 42), "Reset view", () =>
        {
            meshPan = Vector2.Zero;
            meshZoom = 1;
            focusPeer = false;
            peerKey = "";
            field = "";
        });
        Button(new(x + 3 * (cw + 6), y, cw, 42), focusPeer ? "Full mesh" : "Focus peer", () => focusPeer = !focusPeer);
    }

    Microsoft.Xna.Framework.Graphics.Texture2D? linkStroke, linkDot;

    /// One link: each dashed run is a soft-edged band with a round dot at both ends (round caps); a
    /// 0-long dash is just the dot.
    void DrawLink(IReadOnlyList<Vector2> curve, float[] dash, Color color, float zoom)
    {
        if (linkStroke == null || linkDot == null)
        {
            // 1×16 band and 32×32 disc with a soft one-texel edge, premultiplied white.
            linkStroke = new(GraphicsDevice, 1, 16);
            linkStroke.SetData(Enumerable.Range(0, 16).Select(y => Color.White * Math.Clamp((8 - MathF.Abs(y + .5f - 8)) / 1.5f, 0, 1)).ToArray());
            linkDot = new(GraphicsDevice, 32, 32);
            linkDot.SetData(Enumerable.Range(0, 32 * 32).Select(i =>
                Color.White * Math.Clamp((16 - Vector2.Distance(new(i % 32 + .5f, i / 32 + .5f), new(16, 16))) / 1.5f, 0, 1)).ToArray());
        }
        float width = MeshLines.Width * zoom;
        foreach (var run in MeshLines.Runs(curve, dash, zoom))
        {
            for (int i = 1; i < run.Count; i++)
            {
                var delta = run[i] - run[i - 1];
                if (delta.LengthSquared() < 1e-6f) continue;
                batch.Draw(linkStroke, run[i - 1], null, color, MathF.Atan2(delta.Y, delta.X), new Vector2(0, 8),
                    new Vector2(delta.Length(), width / 16), Microsoft.Xna.Framework.Graphics.SpriteEffects.None, 0);
            }
            foreach (var end in new[] { run[0], run[^1] })
                batch.Draw(linkDot, end, null, color, 0, new Vector2(16, 16), width / 32, Microsoft.Xna.Framework.Graphics.SpriteEffects.None, 0);
        }
    }

    static Color TransportColor(DittoConnectionType type) => type switch
    {
        DittoConnectionType.Bluetooth => new(10, 132, 255),
        DittoConnectionType.AccessPoint => new(51, 199, 89),
        DittoConnectionType.P2PWiFi => new(199, 26, 56),
        DittoConnectionType.WebSocket => new(255, 148, 0),
        DittoConnectionType.Multicast => new(255, 214, 10),
        _ => Color.Gray
    };
}
