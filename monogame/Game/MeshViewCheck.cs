using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;

namespace RuneRaid;

/// The Presence viewer behaves like the Apple viewer (RRNet MeshGraphScene / MeshGraphView): BFS
/// rings, the MESH top bar, legend and toolbar, tap to focus, the peer card, search, Escape, drag
/// a peer, pan with the primary button, and wheel zoom. Graphical; `RR_CHECK_PNG=<dir>` also saves
/// the frames it checks.
internal sealed partial class DesktopGame
{
    internal static void CheckMeshView()
    {
        var directory = Directory.CreateTempSubdirectory("kinbrava-mesh-view-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", directory.FullName);
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        Environment.SetEnvironmentVariable("RR_SPLASH", "0");
        string? pngs = Environment.GetEnvironmentVariable("RR_CHECK_PNG");
        try
        {
            using var game = new DesktopGame();
            // No vsync wait: SDL blocks a swap while the display sleeps or the screen is locked.
            game.graphics.SynchronizeWithVerticalRetrace = false;
            game.RunOneFrame();
            game.graphics.PreferredBackBufferWidth = 1400;
            game.graphics.PreferredBackBufferHeight = 900;
            game.graphics.ApplyChanges();
            static Dictionary<string, object?> Meta(params (string, object?)[] pairs) => pairs.ToDictionary(p => p.Item1, p => p.Item2);
            var local = MeshPeer.Make("local", "Mac", Meta(("code", "AAAA"), ("at", "menu")), connectedToServer: true);
            var host = MeshPeer.Make("host", "iPad", Meta(("code", "H1A1"), ("role", "host"), ("table", "LABX")));
            var niok = MeshPeer.Make("niok", "iPhone", Meta(("code", "N10K"), ("name", "Niok"), ("portrait", 3L), ("at", "lobby")));
            var menu = MeshPeer.Make("menu", "Pixel", Meta(("code", "M2B2"), ("at", "menu")));
            var lonely = MeshPeer.Make("lonely", "Fold", Meta(("code", "L0NE")));
            var edges = MeshEdges.Aggregate([("local", "host", MeshLink.Lan), ("local", "host", MeshLink.Bluetooth), ("host", "local", MeshLink.P2PWiFi),
                ("local", "niok", MeshLink.Lan), ("host", "menu", MeshLink.Bluetooth)]);
            var graph = new GraphSnapshot(local, [host, lonely, menu, niok], edges, new Dictionary<string, MeshSync> { ["host"] = new(42, null, "Connected") });
            game.Start(Page.Mesh, () => new MeshViewer(graph));
            if (!SpinWait.SpinUntil(() => { game.CompleteNavigation(); return game.session is MeshViewer; }, TimeSpan.FromSeconds(15)))
                throw new TimeoutException("The Presence viewer did not open");
            game.ResetMesh();
            int shot = 0;
            void Frame(double seconds = 1)
            {
                game.clock += seconds;
                game.nextAccess = 0;
                if (pngs == null) { game.Draw(new GameTime()); return; }
                var view = game.GraphicsDevice.Viewport;
                using var target = new RenderTarget2D(game.GraphicsDevice, view.Width, view.Height);
                game.GraphicsDevice.SetRenderTarget(target);
                game.Draw(new GameTime());
                game.GraphicsDevice.SetRenderTarget(null);
                Directory.CreateDirectory(pngs);
                using var file = File.Create(Path.Combine(pngs, $"mesh-{++shot}.png"));
                target.SaveAsPng(file, view.Width, view.Height);
            }
            void Require(bool ok, string description)
            {
                if (!ok) throw new InvalidDataException("Presence viewer: " + description);
            }
            bool Label(string text) => game.labels.Any(l => l.Text == text);
            bool Button(string name) => game.buttons.Any(b => b.Name == name);
            void Press(string name) => game.buttons.Last(b => b.Name == name).Press();
            Vector2 At(string key) => game.meshNodes[key].At(game.clock);

            game.Draw(new GameTime());
            Frame(2);
            // Nodes: everyone in an edge plus the cloud; the orphan isn't drawn.
            Require(game.meshNodes.Keys.Order().SequenceEqual(["ditto-cloud-node", "host", "local", "menu", "niok"]), "nodes " + string.Join(",", game.meshNodes.Keys));
            Require(At("local") == Vector2.Zero, "the local peer sits in the middle");
            Require(At("host").Length() >= 150 * 1.75f - .1f && At("menu").Length() > At("niok").Length() - .1f, "BFS rings");
            Require(Label("MESH") && Label($"4 peers · this device #{game.profile.DeviceId[..4].ToUpperInvariant()}"), "the top bar");
            Require(Label("Find a hero, #code or device") && Label("CONNECTIONS") && Label("Cloud") && Label("Bluetooth"), "the search prompt and legend");
            Require(Button("Close the mesh graph") && Button("Reset view") && Button("Zoom out") && Button("Zoom in")
                && Button("Hide background effects") && Button("Hide graph controls"), "the toolbar");
            Require(game.meshNodes["niok"].Hero && !game.meshNodes["host"].Hero && game.meshNodes["host"].Name == "HOST · LABX", "hero card and pills");
            Require(game.meshNodes["host"].Size.Y == 26 && game.meshNodes["niok"].Size == new Vector2(62, 90), "node sizes");
            Require(game.meshLines.Values.Count(l => l.From == "local" && l.To == "host" || l.From == "host" && l.To == "local") == 3, "three side-by-side links");
            Require(game.meshLines.Values.Single(l => l.Type == MeshLink.Bluetooth && l.To == "menu").Outward, "a link between two other peers bows outward");

            // Tap a peer: focus mode, its neighbourhood re-laid around it, the rest dimmed.
            game.TapMeshPeer("host");
            Frame();
            Require(game.meshFocus == "host" && Label("FOCUSED ON ") && Label("HOST · LABX"), "tap focuses a peer");
            Require(At("host") == Vector2.Zero && game.meshNodes["niok"].Alpha.At(game.clock) < .1f, "focus re-layout and dimming");
            // In focus a tap opens the card; FOCUS THIS PEER moves the focus.
            game.TapMeshPeer("host");
            Frame();
            Require(game.meshDetail == "host" && Label("table host") && Label("42") && !Button("FOCUS THIS PEER"), "the focused peer's card");
            game.TapMeshPeer("local");
            Frame();
            Require(game.meshDetail == "local" && Label("this device") && !Button("FOCUS THIS PEER"), "this device's card");
            game.TapMeshPeer("menu");
            Frame();
            Require(game.meshDetail == "menu" && Button("FOCUS THIS PEER") && Label("No sync session: not directly connected"), "another peer's card");
            Press("FOCUS THIS PEER");
            Frame();
            Require(game.meshFocus == "menu" && game.meshDetail == null, "FOCUS THIS PEER");
            // Escape: the card, then the search, then focus, then the viewer.
            game.TapMeshPeer("menu");
            Require(game.MeshEscape() && game.meshDetail == null && game.meshFocus == "menu", "Escape closes the card first");
            Require(game.MeshEscape() && game.meshFocus == null && !game.MeshEscape(), "Escape leaves focus, then closes");
            Frame();

            // Search: results list, dimming, Return focuses the first match.
            game.field = "#m2b2";
            Frame();
            Require(Button("Focus #M2B2 in the mesh") && Button("Clear search"), "search results");
            Frame(.5);
            Require(game.meshNodes["host"].Alpha.At(game.clock) < .4f && game.meshNodes["menu"].Alpha.At(game.clock) > .99f, "search dims the rest");
            game.SubmitMeshSearch();
            Frame();
            Require(game.meshFocus == "menu", "Return focuses the first match");
            game.field = "zzz";
            Frame();
            Require(Label("No peers match “zzz”"), "no matches");
            game.field = "";
            game.ClearMeshFocus();
            Frame(2);

            // Pointer: a primary-button drag on the canvas pans, on a peer drags it; a click focuses.
            Vector2 Client(Vector2 screen) => Vector2.Transform(screen, game.transform) / game.clientToBuffer;
            void Pointer(Vector2 screen, bool down, int wheel = 0)
            {
                var c = Client(screen);
                var state = new MouseState((int)c.X, (int)c.Y, game.mouse.ScrollWheelValue + wheel, down ? ButtonState.Pressed : ButtonState.Released,
                    ButtonState.Released, ButtonState.Released, ButtonState.Released, ButtonState.Released);
                game.MeshPointerDown(state);
                game.UpdateMeshPointer(state);
                game.mouse = state;
                game.clock += .02;
            }
            var empty = game.meshCanvas.Center.ToVector2() + new Vector2(game.meshCanvas.Width * .3f, -game.meshCanvas.Height * .3f);
            var camera = new Vector2(game.meshCamX.At(game.clock), game.meshCamY.At(game.clock));
            Pointer(empty, false); Pointer(empty, true); Pointer(empty + new Vector2(60, 40), true); Pointer(empty + new Vector2(60, 40), false);
            Require(!game.meshAutoFit && new Vector2(game.meshCamX.At(game.clock), game.meshCamY.At(game.clock)) != camera && game.meshFocus == null, "primary-button pan");
            var niokAt = game.MeshScreen(At("niok"));
            var before = At("niok");
            Pointer(niokAt, false); Pointer(niokAt, true); Pointer(niokAt + new Vector2(50, 30), true); Pointer(niokAt + new Vector2(50, 30), false);
            Require(Vector2.Distance(At("niok"), before) > 10 && game.meshFocus == null, "dragging a peer moves it without focusing");
            niokAt = game.MeshScreen(At("niok"));
            Pointer(niokAt, true); Pointer(niokAt, false);
            Require(game.meshFocus == "niok", "a click on a peer focuses it");
            game.ClearMeshFocus();
            Frame();
            float scale = game.meshScale.At(game.clock);
            Pointer(empty, false, wheel: 120);
            Require(MathF.Abs(game.meshScale.At(game.clock) - scale * MathF.Exp(.08f)) < .01f, "scroll up zooms out");
            Press("Reset view");
            Frame(2);
            Require(game.meshAutoFit, "Reset view fits again");
            Press("Hide graph controls");
            Frame();
            Require(!Label("CONNECTIONS") && !Button("Zoom in") && Button("Show graph controls"), "hiding the controls");
            // This device in a lobby: its hero card with the gold frame and the YOU tag; the rings re-space.
            ((MeshViewer)game.session!).Snapshot = graph with { Local = MeshPeer.Make("local", "Mac", Meta(("code", "AAAA"), ("name", "Bryn"), ("portrait", 2L), ("at", "lobby")), connectedToServer: true) };
            Frame(2);
            Require(game.meshNodes["local"].Hero && game.meshNodes["local"].Name == "Bryn" && game.meshNodes.ContainsKey("ditto-cloud-node"), "this device's hero card");
            Console.WriteLine("Presence viewer draws the rings, chrome and peer card and handles focus, search, drag, pan and zoom like the Apple viewer.");
        }
        finally
        {
            directory.Delete(true);
        }
    }
}
