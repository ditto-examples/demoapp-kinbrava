using System.Runtime.InteropServices;
using FontStashSharp;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame : Game
{
    enum Page { Home, Tutorial, Hero, Join, Raid, Arena, Duel, Tournament, Booth, Mesh, Settings, Leaderboard, Claims, Prizes }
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
        fonts.AddFont(File.ReadAllBytes(Path.Combine(assets, "KinbravaPixel-Regular.ttf")));
        boldFonts = new(fontSettings);
        boldFonts.AddFont(File.ReadAllBytes(Path.Combine(assets, "KinbravaPixel-Bold.ttf")));
        foreach (var fallback in FontFallback.Fonts) { fonts.AddFont(fallback); boldFonts.AddFont(fallback); }
        menuScrim = new(GraphicsDevice, 1, 256);
        menuScrim.SetData(Enumerable.Range(0, 256)
            .Select(i => Color.Black * (0.32f + 0.46f * i / 255f)).ToArray());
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
        // Computed once at start; the SETTINGS screen changes it from then on. Applied before any music call.
        soundNow = Effective;
        sound = new SoundPlayer(assets, device: soundDevice, log: Environment.GetEnvironmentVariable("RR_SOUND_LOG") == "1");
        sound.Apply(soundNow);
        fx = new(sound.Fx);
        RefreshEffects();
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
        stings.Dispose();
        raidSounds.Dispose();
        sound?.Dispose();
        foreach (var t in textures.Values) t.Dispose();
        clipRasterizer.Dispose();
        menuScrim?.Dispose();
        castleTexture?.Dispose();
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
        focus = -1; draggedCard = 0; raidDragMoved = false; lastHand.Clear(); arenaCounting = boothMatchShown = false; stageId = stages.Length == 0 ? "colosseum" : stages[Random.Shared.Next(stages.Length)];
        CloseScanner();
        openWhenReady = null;
        shutdown.Retire(events); events = null;
        shutdown.Retire(session);
        session = null;
        raidSounds.Reset(); raidSoundSession = null; raidSeated = false;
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
        classes = new[] { profile.ClassId }.Concat(catalog.Classes.Select(c => c.Id.ToString().ToLowerInvariant())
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
        if (page == Page.Tutorial && tutorial["tick"] is { } tick)
        {
            double step = ((int?)tutorial["tickMs"] ?? 1000) / 1000.0;
            if (!IsActive) tutorialOpened = clock;
            else if (heldPracticeCard == null && clock - tutorialOpened >= step)
            {
                int due = tutorial["tickMs"] == null ? 1 : Math.Min(400, (int)((clock - tutorialOpened) / step));
                tutorialOpened += due * step;
                OpenTutorial((string)tick! + new string('.', due - 1));
            }
        }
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
            if (act.Click) PressButton(button);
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
        else if (focus >= 0 && focus < buttons.Count && (Key(Keys.Enter) || Pad(Buttons.A))) PressButton(focus);
        else if (Key(Keys.Escape) || Pad(Buttons.B))
        {
            bool back = true;
            if (claim != null) claim = null;
            else if (shownCode != "") { shownCode = ""; qr = null; }
            else if (staffAsk != null) staffAsk = null;
            else if (correction != "") correction = "";
            else if (page == Page.Mesh && MeshEscape()) { }
            else if (page == Page.Home) back = false; // Like Swift (MainMenu.canGoBack(.menu) is false), Back never quits.
            else if (page == Page.Tutorial) LeaveTutorialPage();
            else if (page == Page.Hero) CloseBook();
            else if (page == Page.Settings) { if (clearPrompt) clearPrompt = false; else if (clearingPlayers == null) CloseSettings(); else back = false; }
            else if (SeatedLobby) LeaveRaidLobby();
            else if (WatchingTournament) StopWatching();
            else if (clearingPlayers == null && !FighterLocked) Home();
            else back = false;
            if (back) sound?.Cue("ui.back");
        }
        else if (Key(Keys.Back) && editing && field.Length != 0) field = field[..^1];
        else if (Key(Keys.Enter) && page == Page.Join) Join();
        else if (Key(Keys.Enter) && page == Page.Mesh) SubmitMeshSearch();
        else if (Key(Keys.Enter) && page == Page.Hero) SaveHero();
        else if (Key(Keys.F11)) graphics.ToggleFullScreen();
        else if (!HandlePracticePointer(mouse.LeftButton, next.LeftButton) &&
                 !HandleDuelPointer(pointer, mouse.LeftButton, next.LeftButton, clock) && !MeshPointerDown(next) && next.LeftButton == ButtonState.Pressed && mouse.LeftButton == ButtonState.Released)
        {
            focus = -1;
            if (page == Page.Settings && !settingsViewport.Contains(pointer) && !clearPrompt && clearingPlayers == null) CloseSettings();
            else for (int i = buttons.Count - 1; i >= (pointer.Y < 56 ? Math.Max(0, headerButtonStart) : 0); i--)
                if (buttons[i].Box.Contains(pointer)) { PressButton(i); break; }
        }
        // A Raid card held from its press: ui.card.drag once it moves 8 px; let go on no target (or one it can't go on)
        // after a drag, ui.card.return. A drop that casts plays ui.card.cast in CastAt.
        if (draggedCard != 0 && next.LeftButton == ButtonState.Pressed && !raidDragMoved &&
            (pointer - raidDragStart).ToVector2().LengthSquared() >= 8 * 8)
        {
            raidDragMoved = true;
            sound?.Cue("ui.card.drag");
        }
        if (draggedCard != 0 && next.LeftButton == ButtonState.Released && mouse.LeftButton == ButtonState.Pressed)
        {
            uint casts = castId;
            foreach (var target in targets) if (target.Box.Contains(pointer)) { selected = draggedCard; CastAt(target.Slot, target.Hero); break; }
            if (raidDragMoved && castId == casts) sound?.Cue("ui.card.return");
            draggedCard = 0;
            raidDragMoved = false;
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
                callAlert.Play(events.SelectedId, called.ToString(), sound, soundNow.StingAudible);
            ApplyTournamentVerdict(events.View);

        }
        if (session != null)
        {
            if (session is RaidTable table)
            {
                table.Poll();
                // The host plays the room (every rules event, host bots included); never seat 0's feedback.
                while (table.RoomSounds.TryDequeue(out var room)) sound?.Raid(RaidHostSounds.Moments(room));
            }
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
                bool sent = false;
                if (events != null) { if (!spectating) { events.Send(move); sent = true; } }
                else if (session != null) { session.Send(move); sent = true; }
                // The bot's drop sounds as a person's would (Swift TableClient's bot cast).
                if (sent && (move.Cast != null || move.TourneyCast != null)) sound?.Cue("ui.card.cast");
                // Remembered as a person's cast is, so its CastResult names the card and plays its moment.
                if (sent && events == null && session is MeshSession && move.Cast is { } botCast)
                    raidCasts[botCast.CastId] = botCast.CardId == catalog.Interrupt ? (0, true) : (botCast.CardId, false);
            }
        fx.Step((float)time.ElapsedGameTime.TotalSeconds);
        MusicNow();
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
        if (e.TourneyMatch is { } matchPhase)
        {
            // My own match counting down (not watching, not the booth): ui.ready on the edge.
            if (matchPhase.Phase == TourneyPhase.Countdown && tournamentPhase != TourneyPhase.Countdown && !spectating && session is not TournamentBooth)
                sound?.Cue("ui.ready");
            tournamentPhase = matchPhase.Phase;
        }
        ReceiveRaidFeedback(e);
        if (e.Welcome != null)
        {
            slot = e.Welcome.Slot;
            // The edge into a seat.
            if (page == Page.Join && session is MeshSession) { page = Page.Raid; focus = -1; sound?.Cue("ui.join"); }
        }
        if (e.JoinRefused != null) { joinError = PlayerText.JoinRefused(e.JoinRefused.Reason); Notify(joinError); }
        if (e.State is { } state)
        {
            if (session is not RaidTable) NoteHand(state.Hand, wholeNewHandSilent: false);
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
                // A new run's first hand is a first hand (Swift TableClient drops the raid in the lobby).
                lastHand.Clear();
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
        if (e.TourneyState != null)
        {
            if (!spectating && session is not TournamentBooth) NoteHand(e.TourneyState.Hand, wholeNewHandSilent: true);
            if (ArenaCountdownEdge(ref arenaCounting, session is ArenaSession, e.TourneyState.MsLeft)) sound?.Cue("ui.ready");
            duel = e.TourneyState;
        }
        if (session is ArenaSession && e.TourneyMatch is { Phase: TourneyPhase.Finished, Outcome: null })
            outcome = "No result · Connection lost";
        if (e.TourneyMatch?.Outcome is { } end)
        {
            int winner = classes.Length == 4 ? end.WinnerTeam : end.WinnerSlot;
            // The Arena's (and a practice duel's) first result plays its sting; the tournament's is ReceiveEvent's.
            if (outcome.Length == 0 && events == null && page is Page.Arena or Page.Duel && ArenaSting(winner) is { } sting)
                sound?.Cue(sting);
            outcome = winner < 0 ? "Draw" : winner == 0 ? "Victory" : "Defeat";
        }
        if (profile.AutoPlay && (session is MeshSession or ArenaSession || (events != null && !spectating && currentMatch.Length > 0)))
        {
            playerBot ??= session is MeshSession ? new RaidPlayerBot(profile.ClassId, skill: profile.BotSkill) : new ArenaPlayerBot(tournament: session is not ArenaSession);
            var observed = e.Clone();
            observed.Slot = slot;
            if (session is ArenaSession peer && observed.TourneyState is { } duelState)
                foreach (uint id in peer.BotUnavailable) duelState.Hand.Remove(id);
            playerBot.Send(observed);
        }
        NoteDuelFeedback(e);
        fx.Push(e, catalog);
        StartCardFlight(e);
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
            case Page.Tutorial: DrawTutorial(); break;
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

    void Art(string id, Rectangle box, bool crop = false, Rectangle? source = null, Color? tint = null)
    {
        if (Texture(id) is not { } texture) return;
        var color = tint ?? Color.White;
        if (source != null) { batch.Draw(texture, box, source, color); return; }
        if (crop)
        {
            float factor = Math.Max((float)box.Width / texture.Width, (float)box.Height / texture.Height);
            int w = Math.Max(1, (int)(box.Width / factor)), h = Math.Max(1, (int)(box.Height / factor));
            batch.Draw(texture, box, new Rectangle((texture.Width - w) / 2, (texture.Height - h) / 2, w, h), color);
        }
        else
        {
            float factor = Math.Min((float)box.Width / texture.Width, (float)box.Height / texture.Height);
            int w = (int)(texture.Width * factor), h = (int)(texture.Height * factor);
            batch.Draw(texture, new Rectangle(box.Center.X - w / 2, box.Center.Y - h / 2, w, h), color);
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

    // ── Game sound: what the screens hand the shared rules (every decision is rrsfx's; nothing is decided here) ─────

    // A press's sound: PressButton sets "ui.tap", the pressed action may change it (BackChevron "ui.back", a Raid card
    // "ui.card.pickup", CastAt "ui.card.cast") or clear it, and it plays once the action returns. Taps sound on the press
    // (the mouse-down edge), which is how every desktop button acts.
    string? pressSound;
    bool pressing;

    void PressButton(int i)
    {
        pressSound = "ui.tap";
        pressing = true;
        try { buttons[i].Press(); }
        finally
        {
            pressing = false;
            var cue = pressSound;
            pressSound = null;
            if (cue != null) sound?.Cue(cue);
        }
    }

    // A Raid card held since its press (DrawFightHand / DrawHand set draggedCard): where the press began, and whether it
    // has moved 8 px (ui.card.drag played).
    Point raidDragStart;
    bool raidDragMoved;

    // The last hand seen (Raid or duel), for ui.card.draw. Cleared with the match, on the Raid lobby and on Home.
    // Reused: no allocation per State.
    readonly HashSet<uint> lastHand = [];

    void NoteHand(Google.Protobuf.Collections.RepeatedField<uint> hand, bool wholeNewHandSilent)
    {
        // A whole new hand (a new match) ends the card flights.
        if (wholeNewHandSilent && lastHand.Count > 0)
        {
            bool shared = false;
            for (int i = 0; i < hand.Count && !shared; i++) shared = lastHand.Contains(hand[i]);
            if (!shared) fx.StopFlights();
        }
        for (int n = HandDraws(lastHand, hand, wholeNewHandSilent); n > 0; n--) sound?.Cue("ui.card.draw");
    }

    /// How many cards entered `hand` since `last` (then `last` becomes `hand`): none for a first hand (`last` empty), and
    /// with `wholeNewHandSilent` none when the two share no card (Swift DuelScene: "not a whole new hand"; the Raid's
    /// PlayerView rule only skips an empty last hand). Indexed: RepeatedField's enumerator is a heap object.
    static int HandDraws(HashSet<uint> last, Google.Protobuf.Collections.RepeatedField<uint> hand, bool wholeNewHandSilent)
    {
        int entered = 0, kept = 0;
        for (int i = 0; i < hand.Count; i++)
            if (last.Contains(hand[i])) kept++; else entered++;
        bool draws = last.Count > 0 && (!wholeNewHandSilent || kept > 0);
        last.Clear();
        for (int i = 0; i < hand.Count; i++) last.Add(hand[i]);
        return draws ? entered : 0;
    }

    // The Arena's countdown (DuelScene's "Starting in N": an Arena State with more than the match's time left).
    bool arenaCounting;

    /// True on the edge into an Arena countdown (ui.ready, as Swift ArenaClient.beginCountdown and Cocos); the State that
    /// starts the match, or any other screen's, ends it.
    static bool ArenaCountdownEdge(ref bool counting, bool arena, uint msLeft)
    {
        bool now = arena && msLeft > ArenaNumbers.MatchMs;
        bool edge = now && !counting;
        counting = now;
        return edge;
    }

    readonly TourneyStings stings = new();

    /// My tournament match's result sting, once per tournament and match id (rrsfx_stings); never while watching.
    void TourneyResultSting(int winner)
    {
        if (spectating || winner < 0 || events == null || currentMatch.Length == 0) return;
        int mine = classes.Length == 4 ? (int)slot / 2 : (int)slot;
        if (stings.Next(events.SelectedId, currentMatch, winner == mine) is { } cue) sound?.Cue(cue);
    }

    /// An Arena match's sting by its winner (-1 draw, 0 me, else the opponent): rrsfx_arena_sting's cue id, or null.
    static string? ArenaSting(int winner)
    {
        int cue = SoundNative.rrsfx_arena_sting(winner < 0 ? SoundNative.ArenaDraw : winner == 0 ? SoundNative.ArenaWin : SoundNative.ArenaLose);
        return cue >= 0 && cue < SoundNative.CueIds.Count ? SoundNative.CueIds[cue] : null;
    }

    /// What a page's music depends on (the plan's "MonoGame screens → music" table). `Wing` is balance.json's wing id.
    readonly record struct MusicScene(bool Hosting = false, bool RaidRunning = false, bool RaidFighting = false,
        string? Wing = null, bool TourneyMatch = false, int Booth = SoundNative.BoothLobby);

    /// The music context (RRSFX_MUSIC_*) a page asks for, and the wing when it is RAID_WING; -1 = keep what plays
    /// (SETTINGS). The rules are rrsfx_music_player / rrsfx_music_host.
    static (int Context, string? Wing) MusicFor(Page page, in MusicScene s)
    {
        int context = page switch
        {
            Page.Settings => -1,
            Page.Raid when s.Hosting => SoundNative.rrsfx_music_host(0, SoundNative.BoothLobby, SoundNative.B(s.RaidRunning)),
            Page.Raid => SoundNative.rrsfx_music_player(SoundNative.ScreenRaid, SoundNative.B(s.RaidFighting), 0),
            Page.Arena or Page.Duel => SoundNative.rrsfx_music_player(SoundNative.ScreenArena, 0, 0),
            Page.Tournament => SoundNative.rrsfx_music_player(SoundNative.ScreenTournament, 0, SoundNative.B(s.TourneyMatch)),
            Page.Booth => SoundNative.rrsfx_music_host(1, s.Booth, 0),
            _ => SoundNative.rrsfx_music_player(SoundNative.ScreenMenu, 0, 0),
        };
        return (context, context == SoundNative.MusicRaidWing ? s.Wing : null);
    }

    // The booth has shown a match since its last call (BoothMusic).
    bool boothMatchShown;

    /// The booth's screen for music (Swift TournamentHost.booth / HostLobbyView): the done tournament → CHAMPION; a match
    /// from going live (its countdown included) through its result until NEXT MATCH calls the next → MATCH; else LOBBY
    /// (registration, a called match, a new or cancelled tournament). The desktop view drops a played match from
    /// "current" (phase null), so `shown` remembers it until a call or a tournament that isn't running. Reads the view
    /// without allocating.
    static int BoothMusic(System.Text.Json.Nodes.JsonNode? view, ref bool shown)
    {
        if (Is(view, "status", "done")) { shown = false; return SoundNative.BoothChampion; }
        if (Is(view, "phase", "live")) shown = true;
        else if (!Is(view, "status", "running") || Is(view, "phase", "called")) shown = false;
        return shown ? SoundNative.BoothMatch : SoundNative.BoothLobby;
    }

    static bool Is(System.Text.Json.Nodes.JsonNode? node, string key, string value)
    {
        if (node is not System.Text.Json.Nodes.JsonObject o || !o.TryGetPropertyValue(key, out var v) || v is not System.Text.Json.Nodes.JsonValue j) return false;
        if (j.TryGetValue(out System.Text.Json.JsonElement e)) return e.ValueKind == System.Text.Json.JsonValueKind.String && e.ValueEquals(value);
        return j.TryGetValue(out string? text) && text == value;
    }

    int musicContext = -1;
    string? musicWing;
    Wing musicWingId = (Wing)(-1);
    string musicWingName = "";

    /// Each frame: the music for what shows, handed to the player only when the choice changes (SETTINGS keeps it). The
    /// wing's name is made once per wing, so the choice allocates nothing per frame.
    void MusicNow()
    {
        if (sound == null) return;
        string? wing = null;
        if (page == Page.Raid && phase != null)
        {
            if (phase.Wing != musicWingId)
            {
                musicWingId = phase.Wing;
                musicWingName = System.Text.Json.JsonNamingPolicy.SnakeCaseLower.ConvertName(phase.Wing.ToString());
            }
            wing = musicWingName;
        }
        bool inRoom = phase?.Phase is Phase.Room or Phase.Boss && results == null;
        var host = session as RaidTable;
        var scene = new MusicScene(
            Hosting: host != null,
            RaidRunning: host?.Playing == true && inRoom,
            RaidFighting: inRoom,
            Wing: wing,
            TourneyMatch: WatchingTournament || !spectating && tournamentPhase is TourneyPhase.Countdown or TourneyPhase.Live && outcome.Length == 0,
            Booth: page == Page.Booth && session is TournamentBooth booth ? BoothMusic(booth.View, ref boothMatchShown) : SoundNative.BoothLobby);
        var (context, w) = MusicFor(page, scene);
        if (context < 0 || (context == musicContext && w == musicWing)) return;
        musicContext = context;
        musicWing = w;
        sound.Music(context, w);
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
