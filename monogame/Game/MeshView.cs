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
                DesktopMesh.Configure(ditto, profile, Environment.GetEnvironmentVariable("RR_TCP_CONNECT")); DesktopMesh.Player(ditto, profile, "menu");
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
                    catch (DittoSDK.Exceptions.DittoException e) { status = e.Message; }
                    Snapshot = new([graph.LocalPeer, .. graph.RemotePeers.OrderBy(p => p.PeerKey)], graph.GetAllConnectionsByID().Values.ToArray(), sync);
                    await Task.Delay(800, stop.Token);
                }
            }
            catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
            catch (Exception e) { status = e.Message; }
        });
    }
    public override void Send(Envelope e) { }
    public override void Dispose() { stop.Cancel(); worker.GetAwaiter().GetResult(); stop.Dispose(); }
}

internal sealed partial class DesktopGame
{
    float meshZoom = 1;
    Vector2 meshPan;
    string peerKey = "", settingField = "";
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
            var mesh = (MeshViewer)game.session!;
            if (!SpinWait.SpinUntil(() => mesh.Snapshot != null, TimeSpan.FromSeconds(20)))
                throw new InvalidOperationException("Presence Viewer could not read the local peer. " + mesh.Status);
            game.Draw(new Microsoft.Xna.Framework.GameTime());
            if (mesh.Snapshot!.Peers.Length == 0 || string.IsNullOrEmpty(mesh.Snapshot.Peers[0].PeerKey))
                throw new InvalidDataException("Presence Viewer has no local peer.");
            Console.WriteLine("Presence Viewer opened the database and rendered the local peer.");
        }
        finally { folder.Delete(true); }
    }

    void DrawSettings()
    {
        Header("System configuration");
        Label("Network", 35, 99, 24, Muted);
        int x = 35;
        foreach (var (mode, name) in new[] { ("all", "All"), ("lan", "Local network"), ("ble", "Bluetooth"), ("p2p", "Peer Wi-Fi") })
        { Button(new(x, 142, 222, 45), name, () => { profile.Transport = mode; profile.SavePreferences(); StopMenuMesh(); }, mode == profile.Transport); x += 237; }
        Button(new(35, 218, 458, 48), $"Effects   ·   {profile.EffectsChoice}   ({(reducedFx ? "reduced" : "full")})",
            () => { profile.Effects = profile.EffectsChoice switch { "auto" => "full", "full" => "reduced", _ => "auto" }; RefreshEffects(); profile.SavePreferences(); });
        Button(new(505, 218, 218, 48), "Presence Viewer", OpenPresence);
        Button(new(731, 218, 232, 48), "My prize codes", () => { shownCode = ""; qr = null; EventPage(Page.Prizes, "prizes"); });
        Button(new(35, 292, 458, 45), "Event   ·   " + profile.EventName, () => { settingField = "event"; field = profile.EventName; editing = true; });
        Button(new(505, 292, 458, 45), "Table   ·   " + profile.TableLabel, () => { settingField = "table"; field = profile.TableLabel; editing = true; });
        Button(new(35, 525, 458, 45), "Clear players from device", () => clearPrompt = true);
        Button(new(505, 525, 458, 45), profile.BotMode ? "Player   ·   Bot" : "Player   ·   Human",
            () => { profile.BotMode = !profile.BotMode; profile.SavePreferences(); });
        if (settingField == "")
        {
            Button(new(35, 362, 294, 45), "Host a Raid table", () => Start(Page.Raid, () => new RaidTable(profile)));
            Button(new(345, 362, 294, 45), "Host tournament", () => { Start(Page.Booth, () => new TournamentBooth(profile)); staffAsk = null; correction = ""; });
            Button(new(655, 362, 308, 45), "Prize claims", () => EventPage(Page.Claims, "claims"));
            Button(new(35, 429, 294, 45), "Raid with bots", () => Local(true, 4));
            Button(new(345, 429, 294, 45), "1v1 duel", () => Local(false, 2));
            Button(new(655, 429, 308, 45), "2v2 duel", () => Local(false, 4));
        }
        if (settingField != "")
        {
            Label(field + "_", 36, 370, 25, Gold);
            Button(new(35, 421, 458, 45), "Save label", () => { if (settingField == "event") profile.EventName = field.Trim(); else profile.TableLabel = field.Trim(); profile.SavePreferences(); settingField = ""; editing = false; });
        }
        if (clearPrompt || clearingPlayers != null)
        {
            buttons.Clear(); Fill(new(106, 185, 812, 225), Ink);
            Label(clearingPlayers != null ? "Clearing players…" : "Remove this device’s heroes and prize codes?", 129, 213, 26);
            if (clearingPlayers == null)
            {
                Button(new(135, 315, 288, 47), "Keep", () => clearPrompt = false);
                Button(new(445, 315, 431, 47), "Clear players", () =>
                {
                    clearPrompt = false; StopMenuMesh(); clearingPlayers = Task.Run(() => EventRelay.WithdrawEntries(profile));
                });
            }
        }
    }

    void DrawMesh()
    {
        Header("Mesh graph");
        if (session is not MeshViewer mesh) return;
        if (mesh.Snapshot is not { } graph) { Label(mesh.Status, 35, 128); return; }
        var points = new Dictionary<string, Vector2>(); var center = new Vector2(477, 340) + meshPan;
        var peers = graph.Peers;
        for (int i = 0; i < peers.Length; i++)
        {
            float angle = (i - 1) * MathF.Tau / Math.Max(1, peers.Length - 1);
            points[peers[i].PeerKey] = i == 0 ? center : center + new Vector2(MathF.Cos(angle) * 325, MathF.Sin(angle) * 164) * meshZoom;
        }
        foreach (var edge in graph.Links)
        {
            if (!points.TryGetValue(edge.PeerKey1, out var a) || !points.TryGetValue(edge.PeerKey2, out var b)) continue;
            if (focusPeer && peerKey != "" && peerKey != edge.PeerKey1 && peerKey != edge.PeerKey2) continue;
            var delta = b - a;
            batch.Draw(pixel, a, null, edge.ConnectionType.ToString().Contains("Bluetooth") ? Gold : Jade, MathF.Atan2(delta.Y, delta.X), Vector2.Zero, new Vector2(delta.Length(), 2), Microsoft.Xna.Framework.Graphics.SpriteEffects.None, 0);
        }
        foreach (var p in peers)
        {
            string Meta(string k) => p.PeerMetadata.GetValueOrDefault(k)?.ToString() ?? "";
            var point = points[p.PeerKey]; var box = new Rectangle((int)point.X - 78, (int)point.Y - 22, 156, 50);
            string code = Meta("code"), name = Meta("name"); string title = Meta("role") == "host" ? "Host " + Meta("table") : Meta("at") != "menu" && name != "" ? name : code != "" ? "#" + code : p.DeviceName;
            if (focusPeer && peerKey != "" && p.PeerKey != peerKey && !graph.Links.Any(l => (l.PeerKey1 == p.PeerKey && l.PeerKey2 == peerKey) || (l.PeerKey2 == p.PeerKey && l.PeerKey1 == peerKey))) continue;
            bool found = field != "" && new[] { title, code, p.DeviceName, p.PeerKey }.Any(x => x.Contains(field, StringComparison.OrdinalIgnoreCase));
            Button(box, title, () => peerKey = p.PeerKey, found || peerKey == p.PeerKey);
            if (Meta("at") != "menu" && name != "" && int.TryParse(Meta("portrait"), out int n)) Art($"portrait_{n:00}", new(box.Center.X - 18, box.Top - 38, 36, 36));
        }
        Fill(new(0, 73, Width, 57), Ink); Label($"Search   {field}_", 32, 83, 22);
        Button(new(636, 82, 165, 38), "Reset view", () => { meshPan = Vector2.Zero; meshZoom = 1; focusPeer = false; peerKey = ""; field = ""; });
        Button(new(817, 82, 175, 38), focusPeer ? "Full mesh" : "Focus peer", () => focusPeer = !focusPeer);
        if (peers.FirstOrDefault(p => p.PeerKey == peerKey) is { PeerKey: not null } selectedPeer)
        {
            Fill(new(14, 534, 994, 90), Panel);
            Label($"{selectedPeer.DeviceName}   ·   {selectedPeer.Os}   ·   Ditto {selectedPeer.DittoSDKVersion}", 34, 541, 22, Gold);
            Label(peerKey + "   " + graph.Sync.GetValueOrDefault(peerKey), 34, 583, 16);
        }
    }
}
