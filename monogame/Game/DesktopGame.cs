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
    static readonly Color Ink = new(17, 19, 29), Panel = new(33, 37, 51), Gold = new(244, 198, 106),
        Muted = new(187, 194, 202), Jade = new(93, 208, 174);
    readonly GraphicsDeviceManager graphics;
    readonly Profile profile = Profile.Load();
    readonly List<(Rectangle Box, Action Press, string Name)> buttons = [];
    readonly Dictionary<string, Texture2D> textures = [];
    readonly string assets = Path.Combine(AppContext.BaseDirectory, "Assets");
    SpriteBatch batch = null!;
    Texture2D pixel = null!;
    FontSystem fonts = null!, boldFonts = null!;
    Texture2D menuScrim = null!;
    Catalog catalog = null!;
    DuelEffects fx = null!;
    readonly bool soundDevice;
    SoundPlayer? sound; // null until LoadContent
    // The saved SOUND with this launch's RR_SOUND / RR_MUSIC / RR_SFX switches (a bad value is logged and ignored).
    SoundSettings Effective => profile.SoundSettings.WithSwitches(soundEnv, Console.WriteLine);
    // Where the switches are read: the process environment; the checks set their own before the first frame.
    internal Func<string, string?> soundEnv = Environment.GetEnvironmentVariable;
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
    readonly SessionShutdown shutdown = new();
    Action? openWhenReady;

    void StopMenuMesh() { shutdown.Retire(menuMesh); menuMesh = null; }

    void OpenAfterShutdown(Page target, Action open)
    {
        page = target;
        openWhenReady = open;
        CompleteNavigation();
    }

    void CompleteNavigation()
    {
        if (!shutdown.Drained.IsCompleted || openWhenReady == null) return;
        var open = openWhenReady;
        openWhenReady = null;
        try { open(); }
        catch (Exception error) { Home(); Notify(error.Message); }
    }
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
    bool FighterLocked => MatchLocked || page == Page.Tournament && !spectating && tournamentPhase is TourneyPhase.Countdown or TourneyPhase.Live && outcome.Length == 0;
    string[] classes = [];
    readonly List<Rectangle> heroTiles = [];
    Matrix transform;
    Vector2 clientToBuffer = Vector2.One;
    nint windowsHandle, retinaView;
    AccessibleWindow? accessible;
    readonly List<(string Text, Rectangle Box)> labels = [];
    double nextAccess;
    bool collectLabels;
    void PublishAccessibility()
    {
        var items = new List<AccessibleWindow.Item>();
        // The macOS AccessKit adapter converts backing pixels to AppKit points itself.
        var scale = OperatingSystem.IsMacOS() ? Vector2.One : clientToBuffer;
        Rectangle Screen(Rectangle box)
        {
            var p = Vector2.Transform(new Vector2(box.X, box.Y), transform);
            p /= scale;
            return new((int)p.X, (int)p.Y, (int)(transform.M11 * box.Width / scale.X), (int)(transform.M22 * box.Height / scale.Y));
        }
        ulong pageId = (splashVisible ? 0xFFUL : (ulong)page + 1) << 32;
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
        accessible!.Publish(splashVisible ? "Intro" : page.ToString(), items.ToArray(), focus, IsActive, Window.ClientBounds);
    }
    Point pointer;
    double clock;
    bool editing;
    int focus = -1;
    uint draggedCard;
    GamePadState pad;
    string stageId = "colosseum";
    string[] stages = [];
    MonsterAnimation boss = null!;

    bool reducedFx, hotDevice;
    string effectsReason = "";
    double nextEffectsCheck;
    void RefreshEffects()
    {
        string mode = Environment.GetEnvironmentVariable("RR_EFFECTS") ?? profile.EffectsChoice;
        if (OperatingSystem.IsMacOS())
        {
            int thermal = MacDesktop.ThermalState;
            if (thermal != 1) hotDevice = thermal >= 2;
        }
        effectsReason = DesktopPower.ReduceMotion() ? "Reduce Motion is on" :
            mode != "auto" ? "" : DesktopPower.Saving() ? "Low Power Mode" : hotDevice ? "the device is hot" : "";
        reducedFx = mode == "reduced" || effectsReason.Length > 0;
        fx.Configure(reducedFx);
        nextEffectsCheck = clock + 5;
    }

    internal const int MinWindowWidth = 360, MinWindowHeight = 640;

    // `soundDevice`: the game plays through the audio device; the checks leave it false, so their players are headless
    // (the Director runs, nothing is heard).
    public DesktopGame(bool showSplash = false, bool soundDevice = false)
    {
        this.soundDevice = soundDevice;
        splashVisible = showSplash && Environment.GetEnvironmentVariable("RR_SPLASH") != "0";
        var display = GraphicsAdapter.DefaultAdapter.CurrentDisplayMode;
        graphics = new(this) {
            PreferredBackBufferWidth = Math.Max(1, (int)(display.Width * .86f)),
            PreferredBackBufferHeight = Math.Max(1, (int)(display.Height * .82f))
        };
        Window.AllowUserResizing = true;
        Window.Title = "Kinbrava Mesh";
        IsMouseVisible = true;
        Window.TextInput += (_, e) =>
        {
            if (!editing || ModalOpen || char.IsControl(e.Character)) return;
            if (page == Page.Join && field.Length < 4 && char.IsAsciiLetterOrDigit(e.Character))
                field += char.ToUpperInvariant(e.Character);
            else if (page == Page.Hero) field = Profile.CleanName(field + e.Character);
            else if (page == Page.Settings) TypeSetting(e.Character);
            else if ((page is Page.Tournament or Page.Claims or Page.Mesh) && field.Length < 32) field += e.Character;
        };
    }

    protected override void LoadContent()
    {
        boss = new(Path.Combine(assets, "monster_362.json"));
        batch = new(GraphicsDevice);
        var fontSettings = new FontSystemSettings { FontResolutionFactor = 2 };
        fonts = new(fontSettings);
        fonts.AddFont(File.ReadAllBytes(Path.Combine(assets, "PixelifySans-Regular.ttf")));
        boldFonts = new(fontSettings);
        boldFonts.AddFont(File.ReadAllBytes(Path.Combine(assets, "PixelifySans-Bold.ttf")));
        foreach (var fallback in FontFallback.Fonts) { fonts.AddFont(fallback); boldFonts.AddFont(fallback); }
        menuScrim = new(GraphicsDevice, 1, 256);
        menuScrim.SetData(Enumerable.Range(0, 256)
            .Select(i => Color.Black * (0.5f + 0.3f * i / 255f)).ToArray());
        pixel = new(GraphicsDevice, 1, 1);
        pixel.SetData(new[] { Color.White });
        catalog = new(Path.Combine(assets, "balance.json"));
        stages = System.Text.Json.Nodes.JsonNode.Parse(File.ReadAllText(Path.Combine(assets, "arenas.json")))!["items"]!.AsArray()
            .Select(a => (string)a!["id"]!).ToArray();
        if (OperatingSystem.IsWindows()) windowsHandle = DesktopDisplay.WindowsHandle(Window.Handle);
        if (OperatingSystem.IsMacOS())
        {
            retinaView = MacDesktop.EnableRetina();
            MacDesktop.SetApplicationIcon();
        }
        accessible = new(OperatingSystem.IsMacOS() ? MacDesktop.WindowForView(retinaView) : windowsHandle);
        // The Swift player's Mac window: minWidth 360, minHeight 640 (RuneRaidPlayerApp.swift).
        DesktopDisplay.SetMinimumWindowSize(Window.Handle, MinWindowWidth, MinWindowHeight,
            windowsHandle != 0 ? DesktopDisplay.DpiScale(windowsHandle) : OperatingSystem.IsLinux() ? DesktopDisplay.LinuxScale(Window.Handle) : 1);
        fx = new();
        RefreshEffects();
        // Computed once at start; the SETTINGS screen changes it from then on. Applied before any music call.
        soundNow = Effective;
        sound = new SoundPlayer(assets, device: soundDevice, log: Environment.GetEnvironmentVariable("RR_SOUND_LOG") == "1");
        sound.Apply(soundNow);
        if (profile.RecoveryNotice != null) Notify(profile.RecoveryNotice);
    }

    bool contentReleased;

    protected override void Dispose(bool disposing)
    {
        try
        {
            // RunOneFrame and platform shutdown can dispose the game without an Exit tick.
            if (disposing && batch != null) UnloadContent();
        }
        finally { base.Dispose(disposing); }
    }

    protected override void UnloadContent()
    {
        if (contentReleased) return;
        contentReleased = true;
        StopPlayerBot();
        StopMenuMesh();
        callAlert.Dispose();
        accessible?.Dispose();
        CloseScanner();
        shutdown.Retire(events);
        shutdown.Retire(session);
        // At process shutdown all native owners must finish before the rules runtime is released.
        shutdown.Drained.GetAwaiter().GetResult();
        try { clearingPlayers?.GetAwaiter().GetResult(); }
        catch (Exception e) { Console.Error.WriteLine($"Could not finish clearing players: {e}"); }
        fx?.Dispose();
        sound?.Dispose();
        foreach (var t in textures.Values) t.Dispose();
        clipRasterizer.Dispose();
        menuScrim?.Dispose();
        splashGradient?.Dispose();
        targetRules?.Dispose();
        boldFonts?.Dispose();
        fonts?.Dispose();
        pixel?.Dispose();
        batch?.Dispose();
    }

    void Home()
    {
        StopPlayerBot();
        StopMenuMesh();

        ResetDuelInput();
        clearPrompt = false; incomingCard = 0; aiming = false; tournamentPhase = TourneyPhase.Unspecified;
        claim = null; shownCode = correction = ""; staffAsk = null; bracketScrollX = 0; showCompletedBracket = false; raidActionPage = 0;
        focus = -1; draggedCard = 0; stageId = stages.Length == 0 ? "colosseum" : stages[Random.Shared.Next(stages.Length)];
        CloseScanner();
        openWhenReady = null;
        shutdown.Retire(events); events = null;
        shutdown.Retire(session);
        session = null;
        raid = null; phase = null; results = null; duel = null; prompt = null;
        outcome = notice = "";
        editing = false; slot = selected = 0;
        fx.Reset();
        menuScroll = 0;
        page = Page.Home;
    }

    void Start(Page target, Func<Session> open)
    {
        Home();
        OpenAfterShutdown(target, () => session = open());
    }

    void Local(bool isRaid, int count)
    {
        classes = new[] { profile.ClassId }.Concat(new[] { "warrior", "mage", "cleric", "rogue" }
            .Where(c => c != profile.ClassId)).Take(count).ToArray();
        Start(isRaid ? Page.Raid : Page.Duel, () => RulesSession.Create(isRaid ? "raid" : "duel", classes));
    }

    void Join()
    {
        if (!CanJoinRaid) return;
        profile.Code = field; profile.Save();
        Start(Page.Join, () => new MeshSession(profile));
        field = profile.Code; joinError = "";
    }

    void Notify(string message) { notice = message; noticeUntil = clock + 4; }

    bool meshSwitchRead;

    protected override void Update(GameTime time)
    {
        CompleteNavigation();
        // RR_MESH=1: open the Presence viewer once at launch, as on Apple.
        if (!meshSwitchRead && !splashVisible)
        {
            meshSwitchRead = true;
            if (Environment.GetEnvironmentVariable("RR_MESH") == "1") OpenPresence();
        }
        if (shutdown.Drained.IsCompleted && openWhenReady == null && clearingPlayers == null && menuMesh == null && events == null && (session == null || session is RulesSession) && MeshSession.HasConfiguration)
            menuMesh = new MenuMesh(profile);
        clock = time.TotalGameTime.TotalSeconds;
        if (clearingPlayers is { IsCompleted: true } cleared)
        {
            clearingPlayers = null;
            try { cleared.GetAwaiter().GetResult(); profile.ClearPlayers(); if (page == Page.Settings) Home(); Notify("Players cleared"); }
            catch (Exception ex) { Notify(ex.GetBaseException().Message); }
        }
        if (clock >= nextEffectsCheck) RefreshEffects();
        callAlert.Update();
        sound?.Update();
        var keys = Keyboard.GetState();
        var next = Mouse.GetState();
        var nextPad = GamePad.GetState(PlayerIndex.One);
        if (HandleSplashInput(clock, keys, next, nextPad)) { base.Update(time); return; }
        while (accessible != null && accessible.Actions.TryDequeue(out var act))
        {
            int button = accessible.FindButton(act.Id);
            if (button < 0 || button >= buttons.Count || act.Id >> 32 != (uint)page + 1) continue;
            focus = button;
            if (Scrolls) RevealMenuButton(button);
            if (act.Click) buttons[button].Press();
        }
        SetViewportTransform();
        float scale = transform.M11;
        pointer = Vector2.Transform(new Vector2(next.X, next.Y) * clientToBuffer, Matrix.Invert(transform)).ToPoint();
        ScrollPlayerPage((mouse.ScrollWheelValue - next.ScrollWheelValue) / 120f * 64);
        bool Key(Keys k) => keys.IsKeyDown(k) && keyboard.IsKeyUp(k);
        bool Pad(Buttons k) => nextPad.IsButtonDown(k) && pad.IsButtonUp(k);
        if (buttons.Count > 0 && (Key(Keys.Tab) || Key(Keys.Down) || Key(Keys.Up) || Pad(Buttons.DPadDown) || Pad(Buttons.DPadUp) || Pad(Buttons.DPadLeft) || Pad(Buttons.DPadRight)))
        {
            int direction = Key(Keys.Up) || Pad(Buttons.DPadUp) || Pad(Buttons.DPadLeft) || keys.IsKeyDown(Keys.LeftShift) ? -1 : 1;
            focus = (focus + direction + buttons.Count) % buttons.Count;
            if (Scrolls) RevealMenuButton(focus);
        }
        else if (focus >= 0 && focus < buttons.Count && (Key(Keys.Enter) || Pad(Buttons.A))) buttons[focus].Press();
        else if (Key(Keys.Escape) || Pad(Buttons.B))
        {
            if (claim != null) claim = null;
            else if (shownCode != "") { shownCode = ""; qr = null; }
            else if (staffAsk != null) staffAsk = null;
            else if (correction != "") correction = "";
            else if (page == Page.Mesh && MeshEscape()) { }
            else if (page == Page.Home) { } // Like Swift (MainMenu.canGoBack(.menu) is false), Back never quits.
            else if (page == Page.Hero) CloseBook();
            else if (page == Page.Settings) { if (clearPrompt) clearPrompt = false; else if (clearingPlayers == null) CloseSettings(); }
            else if (SeatedLobby) LeaveRaidLobby();
            else if (WatchingTournament) StopWatching();
            else if (clearingPlayers == null && !FighterLocked) Home();
        }
        else if (Key(Keys.Back) && editing && field.Length != 0) field = field[..^1];
        else if (Key(Keys.Enter) && page == Page.Join) Join();
        else if (Key(Keys.Enter) && page == Page.Mesh) SubmitMeshSearch();
        else if (Key(Keys.Enter) && page == Page.Hero) SaveHero();
        else if (Key(Keys.F11)) graphics.ToggleFullScreen();
        else if (!HandleDuelPointer(pointer, mouse.LeftButton, next.LeftButton, clock) && !MeshPointerDown(next) && next.LeftButton == ButtonState.Pressed && mouse.LeftButton == ButtonState.Released)
        {
            focus = -1;
            if (page == Page.Settings && !settingsViewport.Contains(pointer) && !clearPrompt && clearingPlayers == null) CloseSettings();
            else for (int i = buttons.Count - 1; i >= (pointer.Y < 56 ? Math.Max(0, headerButtonStart) : 0); i--)
                if (buttons[i].Box.Contains(pointer)) { buttons[i].Press(); break; }
        }
        if (draggedCard != 0 && next.LeftButton == ButtonState.Released && mouse.LeftButton == ButtonState.Pressed)
        {
            foreach (var target in targets) if (target.Box.Contains(pointer)) { selected = draggedCard; CastAt(target.Slot, target.Hero); break; }
            draggedCard = 0;
        }
        pad = nextPad;
        UpdateMeshPointer(next);
        if (!ModalOpen && page == Page.Raid && session is MeshSession && clock >= nextAim && (selected != 0 || aiming))
        {
            nextAim = clock + .067; aiming = selected != 0;
            session.Send(new() { Aim = new() { CardId = selected, X = Math.Clamp((pointer.X - raidStage.X) / (float)Math.Max(1, raidStage.Width), 0, 1), Y = Math.Clamp((pointer.Y - raidStage.Y) / (float)Math.Max(1, raidStage.Height), 0, 1) } });
        }
        ReadScanner();
        if (events != null)
        {
            while (events.TryReceive(out var packet)) ReceiveEvent(packet, events.View);
            if (page == Page.Tournament && IsActive && events.View?["ladder"]?["up"]?["matchId"] is { } called)
                callAlert.Play(events.SelectedId, called.ToString());
            ApplyTournamentVerdict(events.View);

        }
        if (session != null)
        {
            if (session is RaidTable table) table.Poll();
            while (session.Messages.TryDequeue(out var e)) Receive(e);
            if (prompt != null && Environment.TickCount64 - catchStart >= prompt.WindowMs)
                AnswerCatch(prompt.CatchId, Environment.TickCount64);
        }
        SelectCardByKey(keys);
        if (playerBot != null && outcome.Length == 0)
            while (playerBot.Messages.TryDequeue(out var move))
            {
                move.Slot = slot;
                if (move.CatchResult is { } caught && prompt?.CatchId == caught.CatchId) prompt = null;
                if (events != null) { if (!spectating) events.Send(move); }
                else session?.Send(move);
            }
        fx.Step((float)time.ElapsedGameTime.TotalSeconds);
        mouse = next; keyboard = keys;
        base.Update(time);
    }

    void SelectCardByKey(KeyboardState keys)
    {
        if (outcome.Length != 0 || page is not (Page.Duel or Page.Arena or Page.Raid or Page.Tournament)) return;
        if (session is RaidTable || (page == Page.Tournament && (spectating || tournamentPhase != TourneyPhase.Live))) return;
        var hand = raid?.Hand ?? duel?.Hand;
        if (hand == null) return;
        for (int i = 0; i < Math.Min(hand.Count, 9); i++)
            if (keys.IsKeyDown(Keys.D1 + i) && keyboard.IsKeyUp(Keys.D1 + i)) selected = hand[i];
    }

    void Receive(Envelope e)
    {
        if (e.ArenaAim is { } aim) incomingCard = aim.CardId;
        if (e.TourneyMatch is { } matchPhase) tournamentPhase = matchPhase.Phase;
        ReceiveRaidFeedback(e);
        if (e.Welcome != null) { slot = e.Welcome.Slot; if (page == Page.Join && session is MeshSession) { page = Page.Raid; focus = -1; } }
        if (e.JoinRefused != null) { joinError = PlayerText.JoinRefused(e.JoinRefused.Reason); Notify(joinError); }
        if (e.State is { } state)
        {
            raid = state;
            boss.Observe(raid.Monsters.FirstOrDefault(m => m.Id == boss.Monster), Environment.TickCount64);
        }
        if (e.Phase is { } nextPhase)
        {
            bool sameRoom = nextPhase.Phase is Phase.Room or Phase.Boss && results?.RoomIndex == nextPhase.RoomIndex;
            bool finalBoard = nextPhase.Phase == Phase.Results && nextPhase.Outcome == RaidOutcome.Victory && results?.LastRoom == true;
            if (phase?.RunId != nextPhase.RunId || (!sameRoom && !finalBoard)) results = null;
            phase = nextPhase;
            if (phase.Phase == Phase.Lobby)
            {
                if (session is not MeshSession) raid = null;
                outcome = "";
                selected = 0;
                prompt = null;
            }
            if (phase.Phase == Phase.Results)
            {
                outcome = PlayerText.RaidResult(phase);
                prompt = null;
                menuScroll = 0;
            }
        }
        if (e.RoomResults is { } board)
        {
            if (results?.RoomIndex != board.RoomIndex) menuScroll = 0;
            results = board;
            resultsReceivedAt = Environment.TickCount64;
        }
        if (e.CatchPrompt is { } offered && session is not RaidTable)
        {
            prompt = offered;
            catchStart = Environment.TickCount64;
        }
        if (e.TourneyState != null) duel = e.TourneyState;
        if (session is ArenaSession && e.TourneyMatch is { Phase: TourneyPhase.Finished, Outcome: null })
            outcome = "No result · Connection lost";
        if (e.TourneyMatch?.Outcome is { } end)
        {
            int winner = classes.Length == 4 ? end.WinnerTeam : end.WinnerSlot;
            outcome = winner < 0 ? "Draw" : winner == 0 ? "Victory" : "Defeat";
        }
        if (profile.AutoPlay && (session is MeshSession or ArenaSession || (events != null && !spectating && currentMatch.Length > 0)))
        {
            playerBot ??= session is MeshSession ? new RaidPlayerBot(profile.ClassId, skill: profile.BotSkill) : new ArenaPlayerBot(tournament: session is not ArenaSession);
            var observed = e.Clone();
            observed.Slot = slot;
            playerBot.Send(observed);
        }
        NoteDuelFeedback(e);
        fx.Push(e, catalog);
    }

    protected override bool BeginDraw()
    {
        if (!base.BeginDraw()) return false;
        var bounds = Window.ClientBounds;
        if (retinaView != 0 && bounds.Width > 0 && bounds.Height > 0)
        {
            var backing = MacDesktop.BackingSize(retinaView, bounds.Width, bounds.Height);
            int width = (int)Math.Round(backing.Width), height = (int)Math.Round(backing.Height);
            if (width > 0 && height > 0 && (GraphicsDevice.Viewport.Width != width || GraphicsDevice.Viewport.Height != height))
            {
                var presentation = GraphicsDevice.PresentationParameters;
                presentation.BackBufferWidth = width;
                presentation.BackBufferHeight = height;
                GraphicsDevice.Viewport = new(0, 0, width, height);
                GraphicsDevice.ScissorRectangle = GraphicsDevice.Viewport.Bounds;
            }
        }
        return true;
    }

    protected override void Draw(GameTime time)
    {
        GraphicsDevice.Clear(LobbyBackground); headerButtonStart = -1; buttons.Clear(); targets.Clear(); labels.Clear(); duelCards.Clear();
        collectLabels = accessible != null && clock >= nextAccess;
        SetViewportTransform();
        batch.Begin(samplerState: SamplerState.PointClamp, transformMatrix: transform);
        if (openWhenReady != null)
        {
            Header(page.ToString());
            MessagePanel(new(ContentLeft, 72, ContentWidth, 64), "Connecting…");
        }
        else switch (page)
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
        if (clock < noticeUntil && notice.Length > 0)
        {
            var toast = new Rectangle(12, menuHeight - 48, menuWidth - 24, 40);
            RoundedPanel(toast, 8, Ink);
            MenuText(notice, toast, 16, Gold, true, 0);
        }
        if (focus >= 0 && focus < buttons.Count)
        {
            var r = buttons[focus].Box;
            if (page == Page.Settings) r = Rectangle.Intersect(r, settingsViewport);
            if (r.Width > 0 && r.Height > 0)
            {
                Fill(new(r.Left, r.Top, r.Width, 3), Jade); Fill(new(r.Left, r.Bottom - 3, r.Width, 3), Jade);
                Fill(new(r.Left, r.Top, 3, r.Height), Jade); Fill(new(r.Right - 3, r.Top, 3, r.Height), Jade);
            }
        }
        if (splashVisible) DrawSplash();
        if (collectLabels) { PublishAccessibility(); nextAccess = clock + .15; }
        batch.End();
        base.Draw(time);
    }

    void Fill(Rectangle box, Color color) => batch.Draw(pixel, box, color);
    void Label(string text, float x, float y, float size = 22, Color? color = null, bool bold = false)
    {
        var font = (bold ? boldFonts : fonts).GetFont(FontSizes.Snap(size));
        batch.DrawString(font, text, new Vector2(x, y), color ?? Color.White);
        if (collectLabels && !string.IsNullOrWhiteSpace(text))
        {
            var dimensions = font.MeasureString(text);
            labels.Add((text, new((int)x, (int)y, (int)dimensions.X, (int)dimensions.Y)));
        }
    }
    Texture2D? Texture(string id)
    {
        if (!textures.TryGetValue(id, out var texture))
        {
            var file = Path.Combine(assets, id + ".png");
            if (!File.Exists(file)) return null;
            using var stream = File.OpenRead(file);
            texture = Texture2D.FromStream(GraphicsDevice, stream);
            textures[id] = texture;
        }
        return texture;
    }

    void Art(string id, Rectangle box, bool crop = false, Rectangle? source = null)
    {
        if (Texture(id) is not { } texture) return;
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
        DrawFrame("button_frame", box, 28, 28, 24, 24, .36f, Color.White);
        if (accent || box.Contains(pointer))
            RoundedPanel(new(box.X + 7, box.Y + 5, box.Width - 14, box.Height - 10), 4, MenuGold * .20f);
        MenuText(text.ToUpperInvariant(), new(box.X + 10, box.Y, box.Width - 20, box.Height), 15, MenuGold, true, 0);
        buttons.Add((box, click, text));
    }

    void Header(string title)
    {
        Fill(new(0, 0, menuWidth, 56), LobbyBackground);
        int logo = 16;
        if (!FighterLocked)
            logo = BackChevron(16, 8, WatchingTournament ? StopWatching : Home, WatchingTournament ? Word("stopWatchingLabel") : BackName).Right + 8;
        DrawRaidHeader(8, logo, 16, title.ToUpperInvariant());
    }
}
