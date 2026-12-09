using System.Runtime.InteropServices;
using FontStashSharp;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame : Game
{
    enum Page { Home, Hero, Join, Raid, Arena, Duel, Tournament, Booth, Mesh, Settings, Leaderboard, Claims, Prizes }
    const int Width = 1024, Height = 640;
    static readonly Color Ink = new(17, 19, 29), Panel = new(33, 37, 51), Gold = new(244, 198, 106),
        Muted = new(187, 194, 202), Jade = new(93, 208, 174);
    readonly GraphicsDeviceManager graphics;
    readonly Profile profile = Profile.Load();
    readonly List<(Rectangle Box, Action Press, string Name)> buttons = [];
    readonly Dictionary<string, Texture2D> textures = [];
    readonly string assets = Path.Combine(AppContext.BaseDirectory, "Assets");
    SpriteBatch batch = null!;
    Texture2D pixel = null!;
    FontSystem fonts = null!;
    Catalog catalog = null!;
    DuelEffects fx = null!;
    Page page;
    string field = "", notice = "", outcome = "";
    double noticeUntil;
    KeyboardState keyboard;
    MouseState mouse;
    Session? session;
    MenuMesh? menuMesh;
    readonly MatchCall callAlert = new();
    bool clearPrompt;
    Task? clearingPlayers;
    RulesSession? playerBot;
    void StopPlayerBot() { playerBot?.Dispose(); playerBot = null; }
    void StopMenuMesh() { menuMesh?.Dispose(); menuMesh = null; }
    State? raid;
    PhaseChange? phase;
    RoomResults? results;
    TourneyState? duel;
    uint slot, selected, castId;
    CatchPrompt? prompt;
    long catchStart;
    double nextAim;
    bool aiming;
    uint incomingCard;
    TourneyPhase tournamentPhase;
    bool FighterLocked => page == Page.Tournament && !spectating && tournamentPhase is TourneyPhase.Countdown or TourneyPhase.Live && outcome.Length == 0;
    string[] classes = [];
    readonly List<Rectangle> heroTiles = [];
    Matrix transform;
    AccessibleWindow? accessible;
    readonly List<(string Text, Rectangle Box)> labels = [];
    double nextAccess;
    bool collectLabels;
    void PublishAccessibility()
    {
        var items = new List<AccessibleWindow.Item>();
        Rectangle Screen(Rectangle box)
        {
            var p = Vector2.Transform(new Vector2(box.X, box.Y), transform);
            return new((int)p.X, (int)p.Y, (int)(transform.M11 * box.Width), (int)(transform.M22 * box.Height));
        }
        ulong pageId = ((ulong)page + 1) << 32;
        for (int i = 0; i < buttons.Count; i++)
        {
            var button = buttons[i]; items.Add(new(pageId + (uint)i + 1, button.Name, Screen(button.Box), i));
        }
        for (int i = 0; i < labels.Count; i++)
        {
            var label = labels[i];
            if (buttons.Any(b => b.Box.Contains(label.Box.Center))) continue;
            items.Add(new(pageId + 0x10000 + (uint)i, label.Text, Screen(label.Box), -1, label.Text == notice));
        }
        accessible!.Publish(page.ToString(), items.ToArray(), focus, IsActive, Window.ClientBounds);
    }
    Point pointer;
    double clock;
    bool editing;
    int focus = -1;
    uint draggedCard;
    GamePadState pad;
    HeroProfile? editingHero;
    string stageId = "colosseum";
    string[] stages = [];
    MonsterAnimation boss = null!;

    bool reducedFx;
    double nextEffectsCheck;
    void RefreshEffects()
    {
        string mode = Environment.GetEnvironmentVariable("RR_EFFECTS") ?? profile.EffectsChoice;
        reducedFx = mode == "reduced" || DesktopPower.ReduceMotion() || (mode == "auto" && DesktopPower.Saving());
        fx.Configure(reducedFx);
        nextEffectsCheck = clock + 5;
    }

    public DesktopGame()
    {
        graphics = new(this) { PreferredBackBufferWidth = Width, PreferredBackBufferHeight = Height };
        Window.AllowUserResizing = true;
        Window.Title = "Kinbrava Mesh";
        IsMouseVisible = true;
        Window.TextInput += (_, e) =>
        {
            if (!editing || char.IsControl(e.Character)) return;
            if (page == Page.Join && field.Length < 4 && char.IsAsciiLetterOrDigit(e.Character))
                field += char.ToUpperInvariant(e.Character);
            else if ((page is Page.Hero or Page.Tournament or Page.Claims or Page.Mesh or Page.Settings) && field.Length < 32) field += e.Character;
        };
    }

    protected override void LoadContent()
    {
        boss = new(Path.Combine(assets, "monster_362.json"));
        batch = new(GraphicsDevice);
        fonts = new();
        fonts.AddFont(File.ReadAllBytes(Path.Combine(assets, "PixelifySans-Regular.ttf")));
        pixel = new(GraphicsDevice, 1, 1);
        pixel.SetData(new[] { Color.White });
        catalog = new(Path.Combine(assets, "balance.json"));
        stages = System.Text.Json.Nodes.JsonNode.Parse(File.ReadAllText(Path.Combine(assets, "arenas.json")))!["items"]!.AsArray()
            .Select(a => (string)a!["id"]!).ToArray();
        accessible = new(Window.Handle);
        fx = new();
        RefreshEffects();
        if (profile.RecoveryNotice != null) Notify(profile.RecoveryNotice);
    }

    protected override void UnloadContent()
    {
        StopPlayerBot();
        StopMenuMesh();
        callAlert.Dispose();
        accessible?.Dispose();
        CloseScanner();
        events?.Dispose();
        session?.Dispose();
        fx.Dispose();
        foreach (var t in textures.Values) t.Dispose();
        fonts.Dispose();
        pixel.Dispose();
        batch.Dispose();
    }

    void Home()
    {
        StopPlayerBot();
        StopMenuMesh();
        if (page == Page.Hero && editingHero != null)
        {
            profile.HeroId = editingHero.Id; profile.Name = editingHero.Name; profile.Class = editingHero.Class; profile.Portrait = editingHero.Portrait;
        }
        clearPrompt = false; incomingCard = 0; aiming = false; tournamentPhase = TourneyPhase.Unspecified;
        editingHero = null; focus = -1; draggedCard = 0; listOffset = 0; stageId = stages.Length == 0 ? "colosseum" : stages[Random.Shared.Next(stages.Length)];
        CloseScanner();
        events?.Dispose(); events = null;
        session?.Dispose();
        session = null;
        raid = null; phase = null; results = null; duel = null; prompt = null;
        outcome = notice = "";
        editing = false; slot = selected = 0;
        fx.Reset();
        page = Page.Home;
    }

    void Start(Page target, Func<Session> open)
    {
        Home();
        try { session = open(); page = target; }
        catch (Exception e) { Notify(e.Message); }
    }

    void Local(bool isRaid, int count)
    {
        classes = new[] { profile.ClassId }.Concat(new[] { "warrior", "mage", "cleric", "rogue" }
            .Where(c => c != profile.ClassId)).Take(count).ToArray();
        Start(isRaid ? Page.Raid : Page.Duel, () => new RulesSession(isRaid ? "raid" : "duel", classes));
    }

    void Join()
    {
        if (field.Length != 4) { Notify("Enter a four-character table code"); return; }
        profile.Code = field; profile.Save();
        Start(Page.Raid, () => new MeshSession(profile));
    }

    void SaveHero()
    {
        if (string.IsNullOrWhiteSpace(field)) { Notify("Enter a hero name"); return; }
        profile.Name = field.Trim();
        editingHero = null; profile.Save(); Home();
    }

    void Notify(string message) { notice = message; noticeUntil = clock + 4; }

    protected override void Update(GameTime time)
    {
        if (clearingPlayers == null && menuMesh == null && events == null && (session == null || session is RulesSession) && MeshSession.HasConfiguration)
            menuMesh = new MenuMesh(profile);
        clock = time.TotalGameTime.TotalSeconds;
        if (clearingPlayers is { IsCompleted: true } cleared)
        {
            clearingPlayers = null;
            try { cleared.GetAwaiter().GetResult(); profile.ClearPlayers(); Notify("Players cleared"); }
            catch (Exception ex) { Notify(ex.GetBaseException().Message); }
        }
        if (clock >= nextEffectsCheck) RefreshEffects();
        callAlert.Update();
        while (accessible != null && accessible.Actions.TryDequeue(out var act))
        {
            int button = accessible.FindButton(act.Id);
            if (button < 0 || button >= buttons.Count || act.Id >> 32 != (uint)page + 1) continue;
            focus = button;
            if (act.Click) buttons[button].Press();
        }
        var keys = Keyboard.GetState();
        var next = Mouse.GetState();
        var view = GraphicsDevice.Viewport;
        float scale = Math.Min((float)view.Width / Width, (float)view.Height / Height);
        transform = Matrix.CreateScale(scale) * Matrix.CreateTranslation((view.Width - Width * scale) / 2, (view.Height - Height * scale) / 2, 0);
        pointer = Vector2.Transform(new Vector2(next.X, next.Y), Matrix.Invert(transform)).ToPoint();
        bool Key(Keys k) => keys.IsKeyDown(k) && keyboard.IsKeyUp(k);
        var nextPad = GamePad.GetState(PlayerIndex.One);
        bool Pad(Buttons k) => nextPad.IsButtonDown(k) && pad.IsButtonUp(k);
        if (buttons.Count > 0 && (Key(Keys.Tab) || Key(Keys.Down) || Key(Keys.Up) || Pad(Buttons.DPadDown) || Pad(Buttons.DPadUp) || Pad(Buttons.DPadLeft) || Pad(Buttons.DPadRight)))
        {
            int direction = Key(Keys.Up) || Pad(Buttons.DPadUp) || Pad(Buttons.DPadLeft) || keys.IsKeyDown(Keys.LeftShift) ? -1 : 1;
            focus = (focus + direction + buttons.Count) % buttons.Count;
        }
        else if (focus >= 0 && focus < buttons.Count && (Key(Keys.Enter) || Pad(Buttons.A))) buttons[focus].Press();
        else if (Key(Keys.Escape) || Pad(Buttons.B)) { if (page == Page.Home) Exit(); else if (clearingPlayers == null && !FighterLocked) Home(); }
        else if (Key(Keys.Back) && editing && field.Length != 0) field = field[..^1];
        else if (Key(Keys.Enter) && page == Page.Join) Join();
        else if (Key(Keys.Enter) && page == Page.Hero) SaveHero();
        else if (Key(Keys.F11)) graphics.ToggleFullScreen();
        else if (next.LeftButton == ButtonState.Pressed && mouse.LeftButton == ButtonState.Released)
        {
            focus = -1;
            for (int i = buttons.Count - 1; i >= 0; i--)
                if (buttons[i].Box.Contains(pointer)) { buttons[i].Press(); break; }
        }
        if (draggedCard != 0 && next.LeftButton == ButtonState.Released && mouse.LeftButton == ButtonState.Pressed)
        {
            if (pointer.Y < 440) foreach (var target in targets) if (target.Box.Contains(pointer)) { selected = draggedCard; CastAt(target.Slot, target.Hero); break; }
            draggedCard = 0;
        }
        pad = nextPad;
        if (page == Page.Mesh)
        {
            meshZoom = Math.Clamp(meshZoom * MathF.Pow(1.12f, (next.ScrollWheelValue - mouse.ScrollWheelValue) / 120f), .3f, 3f);
            if (next.RightButton == ButtonState.Pressed && mouse.RightButton == ButtonState.Pressed) meshPan += new Vector2(next.X - mouse.X, next.Y - mouse.Y) / scale;
        }
        if (clock >= nextAim && (selected != 0 || aiming) && (session != null || events != null))
        {
            nextAim = clock + .067; aiming = selected != 0;
            if (page == Page.Arena) session?.Send(new() { ArenaAim = new() { CardId = selected, Progress = aiming ? 100u : 0 } });
            else if (page == Page.Tournament && !spectating)
            {
                var target = targets.FindIndex(t => t.Box.Contains(pointer));
                events?.Send(new() { TourneyAim = new() { CardId = target < 0 ? 0 : selected, TargetSlot = (uint)Math.Max(0, target), Progress = 100 } });
            }
            else if (page == Page.Raid && session is MeshSession) session.Send(new() { Aim = new() { CardId = selected, X = Math.Clamp(pointer.X / (float)Width, 0, 1), Y = Math.Clamp(pointer.Y / (float)Height, 0, 1) } });
        }
        ReadScanner();
        if (events != null)
        {
            while (events.Packets.TryDequeue(out var packet)) ReceiveEvent(packet);
            if (page == Page.Tournament && IsActive && events.View?["ladder"]?["up"]?["matchId"] is { } called)
                callAlert.Play(events.SelectedId, called.ToString());
            if (currentMatch.Length > 0 && events.View is { } tournament)
            {
                var verdict = tournament["verdicts"]?[currentMatch];
                if (verdict?["winner"] is { } winningTeam)
                {
                    tournamentPhase = TourneyPhase.Finished;
                    outcome = spectating ? "Match finished" : (int)winningTeam == (classes.Length == 4 ? slot / 2 : slot) ? "Victory" : "Defeat";
                }
                else if (Text(tournament, "status") == "cancelled" || Text(verdict, "status") == "pending")
                {
                    tournamentPhase = TourneyPhase.Replay;
                    outcome = Text(tournament, "status") == "cancelled" ? "Tournament cancelled" : "Replay";
                }
            }
            if (next.ScrollWheelValue != mouse.ScrollWheelValue)
                listOffset = Math.Max(0, listOffset + Math.Sign(mouse.ScrollWheelValue - next.ScrollWheelValue));
        }
        if (session != null)
        {
            if (session is RaidTable table) table.Poll();
            while (session.Messages.TryDequeue(out var e)) Receive(e);
            var hand = raid?.Hand ?? duel?.Hand;
            if (hand != null) for (int i = 0; i < Math.Min(hand.Count, 9); i++)
                if (Key(Keys.D1 + i)) selected = hand[i];
            if (prompt != null && Environment.TickCount64 - catchStart >= prompt.WindowMs) prompt = null;
        }
        if (playerBot != null && outcome.Length == 0)
            while (playerBot.Messages.TryDequeue(out var move))
            {
                move.Slot = slot;
                if (events != null) { if (!spectating) events.Send(move); }
                else session?.Send(move);
            }
        fx.Step((float)time.ElapsedGameTime.TotalSeconds);
        mouse = next; keyboard = keys;
        base.Update(time);
    }

    void Receive(Envelope e)
    {
        if (e.ArenaAim is { } aim) incomingCard = aim.CardId;
        if (e.TourneyMatch is { } matchPhase) tournamentPhase = matchPhase.Phase;
        if (e.Hurt is { } hurt) Notify(hurt.Blocked ? "Blocked" : hurt.Dodged ? "Dodged" : $"Hit for {hurt.Damage}");
        if (e.Healed is { } heal) Notify($"Healed for {heal.Amount}");
        if (e.Targeted is { } target) Notify($"Incoming attack   ·   {target.Damage} damage");
        if (e.ItemAwarded is { } item) Notify(catalog.Name(item.ItemType) + " claimed");
        if (e.Welcome != null) slot = e.Welcome.Slot;
        if (e.JoinRefused != null) Notify(e.JoinRefused.Reason.ToString());
        if (e.State is { } state)
        {
            raid = state;
            boss.Observe(raid.Monsters.FirstOrDefault(m => m.Id == boss.Monster), Environment.TickCount64);
        }
        if (e.Phase != null) { phase = e.Phase; if (phase.Phase == Phase.Lobby) { raid = null; outcome = ""; selected = 0; prompt = null; } results = null; if (phase.Phase == Phase.Results) outcome = $"{phase.Outcome}   ·   {phase.Score} points"; }
        if (e.RoomResults != null) results = e.RoomResults;
        if (e.CatchPrompt != null) { prompt = e.CatchPrompt; catchStart = Environment.TickCount64; }
        if (e.CastResult != null && e.CastResult.Outcome != CastOutcome.Ok) Notify(e.CastResult.Outcome.ToString());
        if (e.TourneyState != null) duel = e.TourneyState;
        if (e.TourneyCastResult is { } cast && (int)cast.Status != 1) Notify(cast.Status.ToString().Replace("TourneyCast", ""));
        if (session is ArenaSession && e.TourneyMatch is { Phase: TourneyPhase.Finished, Outcome: null })
            outcome = "No result · Connection lost";
        if (e.TourneyMatch?.Outcome is { } end)
        {
            int winner = classes.Length == 4 ? end.WinnerTeam : end.WinnerSlot;
            outcome = winner < 0 ? "Draw" : winner == 0 ? "Victory" : "Defeat";
        }
        if (profile.AutoPlay && (session is MeshSession or ArenaSession || (events != null && !spectating && currentMatch.Length > 0)))
        {
            playerBot ??= new RulesSession("player-bot", [profile.ClassId]);
            var observed = e.Clone();
            observed.Slot = slot;
            playerBot.Send(observed);
        }
        fx.Push(e, catalog);
    }

    protected override void Draw(GameTime time)
    {
        GraphicsDevice.Clear(Ink); buttons.Clear(); targets.Clear(); labels.Clear();
        collectLabels = accessible != null && clock >= nextAccess;
        batch.Begin(samplerState: SamplerState.PointClamp, transformMatrix: transform);
        switch (page)
        {
            case Page.Home: DrawHome(); break;
            case Page.Hero: DrawHero(); break;
            case Page.Join: DrawJoin(); break;
            case Page.Raid: DrawRaid(); break;
            case Page.Duel: DrawDuel(); break;
            case Page.Arena: DrawArena(); break;
            case Page.Tournament: DrawTournament(); break;
            case Page.Booth: DrawBooth(); break;
            case Page.Mesh: DrawMesh(); break;
            case Page.Settings: DrawSettings(); break;
            case Page.Leaderboard: DrawLeaderboard(); break;
            case Page.Claims: DrawClaims(); break;
            case Page.Prizes: DrawPrizes(); break;
        }
        if (clock < noticeUntil)
        {
            Fill(new(16, 594, 992, 38), Ink);
            Label(notice, 28, 598, 20, Gold);
        }
        if (focus >= 0 && focus < buttons.Count)
        {
            var r = buttons[focus].Box; Fill(new(r.Left, r.Top, r.Width, 3), Jade); Fill(new(r.Left, r.Bottom - 3, r.Width, 3), Jade);
            Fill(new(r.Left, r.Top, 3, r.Height), Jade); Fill(new(r.Right - 3, r.Top, 3, r.Height), Jade);
        }
        if (collectLabels) { PublishAccessibility(); nextAccess = clock + .15; }
        batch.End();
        base.Draw(time);
    }

    void Fill(Rectangle box, Color color) => batch.Draw(pixel, box, color);
    void Label(string text, float x, float y, int size = 22, Color? color = null)
    {
        var font = fonts.GetFont(size);
        batch.DrawString(font, text, new Vector2(x, y), color ?? Color.White);
        if (collectLabels && !string.IsNullOrWhiteSpace(text))
        {
            var dimensions = font.MeasureString(text);
            labels.Add((text, new((int)x, (int)y, (int)dimensions.X, (int)dimensions.Y)));
        }
    }
    void Art(string id, Rectangle box, bool crop = false, Rectangle? source = null)
    {
        if (!textures.TryGetValue(id, out var texture))
        {
            var file = Path.Combine(assets, id + ".png");
            if (!File.Exists(file)) return;
            using var stream = File.OpenRead(file);
            texture = Texture2D.FromStream(GraphicsDevice, stream);
            textures[id] = texture;
        }
        if (source != null) { batch.Draw(texture, box, source, Color.White); return; }
        if (crop)
        {
            float factor = Math.Max((float)box.Width / texture.Width, (float)box.Height / texture.Height);
            int w = Math.Max(1, (int)(box.Width / factor)), h = Math.Max(1, (int)(box.Height / factor));
            batch.Draw(texture, box, new Rectangle((texture.Width - w) / 2, (texture.Height - h) / 2, w, h), Color.White);
        }
        else
        {
            float factor = Math.Min((float)box.Width / texture.Width, (float)box.Height / texture.Height);
            int w = (int)(texture.Width * factor), h = (int)(texture.Height * factor);
            batch.Draw(texture, new Rectangle(box.Center.X - w / 2, box.Center.Y - h / 2, w, h), Color.White);
        }
    }
    void Button(Rectangle box, string text, Action click, bool accent = false)
    {
        Fill(box, accent || box.Contains(pointer) ? Gold : Muted * .75f);
        Fill(new(box.X + 2, box.Y + 2, box.Width - 4, box.Height - 4), box.Contains(pointer) ? new Color(57, 57, 70) : Panel);
        Label(text, box.X + 14, box.Y + (box.Height - 26) / 2, 22, accent ? Gold : Color.White);
        buttons.Add((box, click, text));
    }

    void Header(string title)
    {
        Fill(new(0, 0, Width, 72), Ink * .94f);
        Label(title, 30, 16, 32);
        if (!FighterLocked) Button(new(892, 14, 104, 42), "Back", Home);
    }

    void DrawHome()
    {
        Art("background_menu", new(0, 0, Width, Height), true);
        Fill(new(0, 0, 490, Height), Ink * .94f);
        Art("wordmark", new(32, 28, 400, 94));
        Label(profile.Name, 42, 140, 32, Gold);
        Label(profile.Class.ToString(), 42, 178, 22, Muted);
        Button(new(42, 231, 390, 49), "Join a Raid table", () => { field = profile.Code; editing = true; page = Page.Join; }, true);
        Button(new(42, 290, 390, 49), "Raid with bots", () => Local(true, 4));
        Button(new(42, 349, 190, 49), "1v1 duel", () => Local(false, 2));
        Button(new(242, 349, 190, 49), "2v2 duel", () => Local(false, 4));
        Button(new(42, 408, 390, 49), "Hero", () => { editingHero = new(profile.HeroId, profile.Name, profile.Class, profile.Portrait); field = profile.Name; editing = true; page = Page.Hero; });
        Button(new(42, 467, 390, 49), "System configuration", () => { settingField = ""; page = Page.Settings; });
        Button(new(42, 526, 390, 49), "Host a Raid table", () => Start(Page.Raid, () => new RaidTable(profile)));
        Art($"portrait_{profile.Portrait:00}", new(590, 94, 350, 350));
        Button(new(543, 418, 435, 48), "Find an Arena opponent", () => Start(Page.Arena, () => new ArenaSession(profile)));
        Button(new(543, 477, 211, 48), "Tournament", () => EventPage(Page.Tournament, "tournament"));
        Button(new(767, 477, 211, 48), "Host tournament", () => { Start(Page.Booth, () => new TournamentBooth(profile)); staffAsk = null; correction = ""; });
        Button(new(543, 537, 211, 48), "Leaderboard", () => EventPage(Page.Leaderboard, "leaderboard"));
        Button(new(767, 537, 211, 48), "Prize claims", () => EventPage(Page.Claims, "claims"));
        Button(new(543, 593, 435, 36), "My prize codes", () => { listOffset = 0; shownCode = ""; qr = null; page = Page.Prizes; });
    }

    void DrawHero()
    {
        Header("Hero");
        Art($"portrait_{profile.Portrait:00}", new(42, 122, 295, 295));
        Button(new(42, 444, 135, 46), "Previous", () => profile.Portrait = (profile.Portrait + 22) % 24 + 1);
        Button(new(187, 444, 150, 46), "Next", () => profile.Portrait = profile.Portrait % 24 + 1);
        Label("Name", 392, 120, 20, Muted); Label(field + "_", 392, 156, 32);
        int i = 0;
        foreach (var cls in Enum.GetValues<HeroClass>().Where(c => c != HeroClass.Unspecified))
            Button(new(392 + 210 * (i % 2), 238 + 64 * (i++ / 2), 194, 50), cls.ToString(), () => profile.Class = cls, profile.Class == cls);
        Button(new(392, 371, 196, 44), "Switch hero", () =>
        {
            if (profile.Heroes.Count == 0) return;
            int index = profile.Heroes.FindIndex(h => h.Id == profile.HeroId);
            profile.SelectHero(profile.Heroes[(index + 1) % profile.Heroes.Count]); field = profile.Name;
        });
        Button(new(604, 371, 192, 44), "New hero", () =>
        {
            profile.HeroId = Guid.NewGuid().ToString(); field = ""; profile.Name = "Adventurer";
            profile.Class = HeroClass.Warrior; profile.Portrait = 1;
        });
        Button(new(392, 444, 404, 48), "Save hero", SaveHero, true);
    }

    void DrawJoin()
    {
        Art("background_menu", new(0, 0, Width, Height), true); Header("Join a Raid");
        Fill(new(302, 174, 420, 272), Ink * .96f);
        Label("Table code", 336, 209, 26, Muted); Label(field.PadRight(4, '_'), 336, 253, 48, Gold);
        Button(new(336, 356, 352, 54), "Join table", Join, true);
    }
}
