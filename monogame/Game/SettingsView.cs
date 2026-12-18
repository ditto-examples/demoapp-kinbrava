using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    Rectangle settingsViewport, settingsSheet;
    Radios settingRadios, openedRadios;
    string settingsMode = "";
    bool settingEvent, settingBot, nearestBot, desktopOptions;
    string settingField = "", eventDraft = "", tableDraft = "", botCode = "", skillDraft = "good", radioHint = "";
    HeroClass botClass;
    // SOUND for this launch: the saved settings with the RR_SOUND / RR_MUSIC / RR_SFX switches, read once at start
    // (`Effective`); a change on the screen updates it and the saved settings field by field (ChangeSound).
    SoundSettings soundNow;
    static readonly Color ConfigBorder = new(80, 67, 50), ConfigPanel = new(29, 22, 39), ConfigOk = new(115, 217, 140);
    static readonly string sdkDisplayVersion = typeof(DittoSDK.Ditto).Assembly
        .GetCustomAttribute<AssemblyInformationalVersionAttribute>()!.InformationalVersion.Split('+')[0];

    void OpenSettings()
    {
        page = Page.Settings; menuScroll = 0; focus = -1; editing = false;
        settingsMode = !MeshSession.HasConfiguration ? "UNCONFIGURED" : DesktopDittoSettings.Current.UseServer ?
            "DITTO SERVER + DEVELOPMENT TOKEN" : "SMALL PEERS ONLY (OFFLINE LICENSE)";
        settingField = radioHint = ""; desktopOptions = false;
        openedRadios = settingRadios = DesktopMesh.RadiosFor(profile.Transport);
        settingEvent = profile.UsesEvent; eventDraft = profile.EventName; tableDraft = profile.TableLabel;
        settingBot = profile.BotMode; botClass = profile.BotClass; skillDraft = profile.BotSkill;
        botCode = profile.BotCode; nearestBot = botCode.Length == 0;
    }

    void FinishSettingField()
    {
        switch (settingField)
        {
            case "EVENT NAME": eventDraft = field.Trim(); break;
            case "TABLE LABEL": tableDraft = field.Trim(); break;
            case "CODE": botCode = field; break;
        }
        settingField = ""; editing = false;
    }

    void TypeSetting(char c)
    {
        if (settingField == "CODE")
        {
            if (field.Length < 4 && char.IsAsciiLetter(c)) field += char.ToUpperInvariant(c);
        }
        else if (settingField.Length > 0 && field.Length < 24) field += c;
    }

    void ApplySettings()
    {
        FinishSettingField();
        profile.EventEnabled = settingEvent; profile.EventName = eventDraft; profile.TableLabel = tableDraft;
        if (settingRadios != openedRadios)
        {
            profile.Transport = DesktopMesh.TransportModeFor(settingRadios);
            StopMenuMesh();
            openedRadios = settingRadios;
        }
        profile.SavePreferences();
    }

    void CloseSettings() { ApplySettings(); Home(); }

    // A SOUND change from the screen, per field (as Kotlin `PhoneSettingsStore.setEffects` and Swift `SettingsStore`): the
    // touched field (`field`: -1 ON/OFF, else the slider 0 master, 1 music, 2 effects) steps from the value shown and
    // goes to this launch's value and to the saved one; every other field keeps its saved value on disk and its switched
    // value this launch, so a launch switch on a field nobody touched is never saved (AGENTS.md). Applied at once.
    void ChangeSound(int field, Func<SoundSettings, SoundSettings> change)
    {
        var next = change(soundNow);
        var saved = profile.SoundSettings;
        saved = field switch
        {
            -1 => saved with { On = next.On },
            0 => saved with { Master = next.Master },
            1 => saved with { Music = next.Music },
            2 => saved with { Effects = next.Effects },
            _ => throw new ArgumentOutOfRangeException(nameof(field)),
        };
        soundNow = next;
        profile.SoundSettings = saved;
        profile.SavePreferences();
        sound?.Apply(soundNow);
    }

    void StartSettingsBot()
    {
        ApplySettings();
        profile.BotMode = true; profile.BotSkill = skillDraft; profile.BotClass = botClass;
        profile.BotCode = nearestBot ? "" : botCode;
        string name = "Bot " + botClass;
        profile.SelectHero(profile.Heroes.FirstOrDefault(h => h.Name == name && h.Class == botClass)
            ?? new HeroProfile(Guid.NewGuid().ToString(), name, botClass, Random.Shared.Next(1, 25)));
        profile.Code = profile.BotCode; profile.Save();
        Start(Page.Join, () => new MeshSession(profile, nearest: nearestBot)); field = profile.Code;
    }

    readonly Dictionary<(string, int, float), string> wrappedSettings = [];
    int settingsTextWidth;

    string WrapSettingText(string text, int maxWidth, float fontSize)
    {
        var key = (text, maxWidth, fontSize);
        if (wrappedSettings.TryGetValue(key, out var wrapped)) return wrapped;
        var font = fonts.GetFont(fontSize);
        var lines = new List<string>();
        string line = "";
        foreach (var word in text.Split(' '))
        {
            string next = line.Length == 0 ? word : line + " " + word;
            if (line.Length > 0 && font.MeasureString(next).X > maxWidth) { lines.Add(line); line = word; }
            else line = next;
        }
        lines.Add(line);
        if (wrappedSettings.Count >= 1024) wrappedSettings.Clear();
        return wrappedSettings[key] = string.Join('\n', lines);
    }

    void DrawSettings()
    {
        // A large presentation sheet, with the player menu visible behind it on a laptop or tablet.
        float scroll = menuScroll, limit = menuScrollLimit;
        menuScroll = 0; DrawHome(); menuScroll = scroll; menuScrollLimit = limit;
        buttons.Clear(); labels.Clear();
        Fill(new(0, 0, menuWidth, menuHeight), Color.Black * .48f);
        // On a Mac or PC window the sheet takes the room it has and the sections flow into columns, so nothing hides
        // below the fold; a phone-sized window keeps the single scrolling column. CLOSE stays in the title bar.
        bool roomy = menuWidth >= 900 && menuHeight >= 500;
        int sheetWidth = roomy ? Math.Min(menuWidth - 48, 1560) : Math.Min(600, menuWidth);
        int sheetHeight = menuHeight < 500 ? menuHeight : roomy ? menuHeight - 48 : Math.Min(740, menuHeight - 48);
        var sheet = new Rectangle((menuWidth - sheetWidth) / 2, (menuHeight - sheetHeight) / 2, sheetWidth, sheetHeight);
        RoundedPanel(sheet, 18, LobbyBackground);
        settingsSheet = sheet;
        int margin = Math.Min(20, sheet.Width / 24);
        int fullLeft = sheet.X + margin, fullWidth = sheet.Width - 2 * margin, titleTop = sheet.Y + 14;
        int closeWidth = Math.Min(150, fullWidth / 3);
        var close = new Rectangle(fullLeft + fullWidth - closeWidth, titleTop - 4, closeWidth, 46);
        MenuText("SYSTEM CONFIGURATION", new(fullLeft, titleTop, fullWidth - closeWidth - 140, 34), 22, MenuGold, true);
        MenuText("Ditto " + sdkDisplayVersion, new(close.X - 136, titleTop, 126, 34), 12, MenuMuted, align: 1);
        DrawSettingsAction(close, "CLOSE", "check", CloseSettings);
        settingsViewport = new(sheet.X, close.Bottom + 8, sheet.Width, sheet.Bottom - 10 - (close.Bottom + 8));

        batch.End();
        var previousClip = GraphicsDevice.ScissorRectangle;
        float scale = transform.M11;
        GraphicsDevice.ScissorRectangle = Rectangle.Intersect(GraphicsDevice.Viewport.Bounds, new Rectangle(
            (int)(settingsViewport.X * scale), (int)(settingsViewport.Y * scale),
            (int)(settingsViewport.Width * scale), (int)(settingsViewport.Height * scale)));
        batch.Begin(samplerState: SamplerState.PointClamp, rasterizerState: clipRasterizer, transformMatrix: transform);

        int columns = fullWidth >= 1350 ? 3 : fullWidth >= 840 ? 2 : 1, gap = 16;
        int width = (fullWidth - (columns - 1) * gap) / columns, x = fullLeft;
        if (width != settingsTextWidth) { wrappedSettings.Clear(); settingsTextWidth = width; }
        int inner = x + 14, innerWidth = width - 28, y = settingsViewport.Top + 4 - (int)menuScroll;
        var columnY = Enumerable.Repeat(y, columns).ToArray();
        var draws = new List<Action>();
        void Section(string title, Action body)
        {
            // Each section goes into the shortest column.
            int column = Array.IndexOf(columnY, columnY.Min());
            x = fullLeft + column * (width + gap); inner = x + 14; y = columnY[column];
            int top = y; y += 14;
            int heading = y;
            draws.Add(() => MenuText(title, new(inner, heading, innerWidth, 26), 20, MenuGold, true));
            y += 36;
            body();
            int h = y - top + 4;
            RoundedPanel(new(x, top, width, h), 12, ConfigBorder);
            RoundedPanel(new(x + 1, top + 1, width - 2, h - 2), 11, ConfigPanel);
            foreach (var draw in draws) draw();
            draws.Clear(); y = top + h + 14;
            columnY[column] = y;
        }
        void Note(string text, float points = 12, Color? color = null)
        {
            float size = points * 1.2f;
            string lines = WrapSettingText(text, innerWidth, size);
            int top = y;
            draws.Add(() => Label(lines, inner, top, size, color ?? MenuMuted));
            y += (int)Math.Ceiling(fonts.GetFont(size).MeasureString(lines).Y) + 10;
        }
        void Picks(params (string title, string hint, bool selected, Action action)[] choices) =>
            NamedPicks(choices.Select(c => (c.title, c.hint, c.selected, (Action?)c.action, c.title)).ToArray());
        // `name` is the control's name (the button list, accessibility and the checks) when the title alone is ambiguous,
        // e.g. SOUND's "ON" beside EVENT's. A choice with no action is drawn at 55 % and does nothing (a SOUND step at 0
        // or 100).
        void NamedPicks(params (string title, string hint, bool selected, Action? action, string name)[] choices)
        {
            int top = y;
            for (int i = 0; i < choices.Length; ++i)
            {
                var c = choices[i];
                int left = i * (innerWidth + 8) / choices.Length;
                int right = (i + 1) * (innerWidth + 8) / choices.Length - 8;
                var box = new Rectangle(inner + left, top, right - left, 52);
                draws.Add(() =>
                {
                    // The pixel button (as MY CODES), with a gold face when selected (button_frame_on), as Swift ConfigPick.
                    float alpha = c.action == null ? .55f : 1f;
                    DrawFrame(c.selected ? "button_frame_on" : "button_frame", box, 28, 28, 24, 24, .35f, Color.White * alpha);
                    var ink = (c.selected ? LobbyBackground : LobbyText) * alpha;
                    MenuText(c.title, new(box.X + 4, top + 8, box.Width - 8, 20), 13, ink, true, 0);
                    MenuText(c.hint, new(box.X + 3, top + 29, box.Width - 6, 13), 9, ink, align: 0);
                    if (c.action is { } act) buttons.Add((box, () => { FinishSettingField(); act(); }, c.name));
                });
            }
            y += 62;
        }
        void Actions(params (string title, string icon, Action? action)[] choices)
        {
            int top = y, offset = 0;
            foreach (var c in choices)
            {
                int maxWidth = (innerWidth + 8) / choices.Length - 8;
                int w = Math.Min(maxWidth, (int)boldFonts.GetFont(18).MeasureString(c.title).X + 62);
                var box = new Rectangle(inner + offset, top, w, 46);
                draws.Add(() => DrawSettingsAction(box, c.title, c.icon, c.action));
                offset += w + 8;
            }
            y += 56;
        }
        void TextField(string label, string value, string placeholder)
        {
            Note(label);
            int top = y;
            var box = new Rectangle(inner, top, innerWidth, 40);
            draws.Add(() =>
            {
                RoundedPanel(box, 8, settingField == label ? MenuGold : ConfigBorder);
                RoundedPanel(new(box.X + 2, top + 2, box.Width - 4, 36), 6, LobbyBackground);
                string shown = settingField == label ? field + "_" : value;
                MenuText(shown.Length == 0 ? placeholder : shown, new(inner + 12, top, innerWidth - 24, 40),
                    18, shown.Length == 0 ? MenuMuted : MenuGold, true);
                buttons.Add((box, () => { if (settingField != label) { FinishSettingField(); field = value; settingField = label; } editing = true; focus = -1; }, label == "CODE" ? "Table code" : label));
            });
            y += 50;
        }

        var available = menuMesh?.AvailableRadios ?? Radios.All;
        void Radio(Radios radio, string title, string detail, string icon)
        {
            bool enabled = available.HasFlag(radio), on = enabled && settingRadios.HasFlag(radio);
            int textWidth = innerWidth - 162;
            string lines = WrapSettingText(enabled ? detail : "Not available on this device.", textWidth, 13.2f);
            int descriptionHeight = (int)Math.Ceiling(fonts.GetFont(13.2f).MeasureString(lines).Y);
            var box = new Rectangle(inner, y, innerWidth, 52 + Math.Max(48, 24 + descriptionHeight));
            draws.Add(() =>
            {
                if (on) DrawFrame("hero_card_frame", box, 42, 42, 51, 47, .5f, Color.White);
                else
                {
                    RoundedPanel(box, 10, ConfigBorder);
                    RoundedPanel(new(box.X + 2, box.Y + 2, box.Width - 4, box.Height - 4), 8, LobbyPanel);
                }
                DrawRadioIcon(icon, new(inner + 24, box.Center.Y - 24, 48, 48), on);
                int textTop = box.Center.Y - (24 + descriptionHeight) / 2;
                MenuText(title, new(inner + 84, textTop, textWidth, 22), 18, on ? MenuGold : LobbyText, true);
                Label(lines, inner + 84, textTop + 24, 13.2f, MenuMuted);
                var pill = new Rectangle(box.Right - 76, box.Center.Y - 13, 52, 26);
                RoundedPanel(pill, 13, on ? ConfigOk : LobbyBackground);
                MenuText(on ? "ON" : "OFF", pill, 15, on ? LobbyBackground : MenuMuted, true, 0);
                if (!enabled) RoundedPanel(box, 10, ConfigPanel * .6f);
                if (enabled) buttons.Add((box, () =>
                {
                    if (on && (settingRadios & available) == radio)
                        radioHint = "Keep at least one on, or this device can't reach anyone.";
                    else { settingRadios ^= radio; radioHint = ""; }
                }, title + (on ? ", on" : ", off")));
            });
            y += box.Height + 10;
        }

        Section("NETWORK", () =>
        {
            Note("Choose which radios this device uses to find other players. Turn some off to see how each one performs.", 14);
            Radio(Radios.Wifi, "Wi-Fi", "Shared Wi-Fi network. Fastest when everyone is on the same access point.", "net_wifi");
            Radio(Radios.PeerWifi, "P2P Wi-Fi", "Only can communicate with devices on the same Platform (Apple or Android)", "net_p2p");
            Radio(Radios.Bluetooth, "Bluetooth", "Bluetooth LE. Slower, but works anywhere and between iPhone and Android.", "net_bluetooth");
            if (radioHint.Length > 0) Note(radioHint, color: LobbyWarn);
        });
        Section("GRAPHICS", () =>
        {
            Note("How many effects the duel shows. Auto uses every effect unless Low Power Mode or a hot device call for fewer. Reduce Motion always means fewer.");
            void Set(string mode) { profile.Effects = mode; RefreshEffects(); profile.SavePreferences(); }
            Picks(("AUTO", "fits the device", profile.EffectsChoice == "auto", () => Set("auto")),
                ("FULL", "every effect", profile.EffectsChoice == "full", () => Set("full")),
                ("REDUCED", "fewer effects", profile.EffectsChoice == "reduced", () => Set("reduced")));
            string reason = effectsReason.Length == 0 ? "" : $" ({effectsReason})";
            Note("NOW · " + (reducedFx ? "Reduced effects" : "Full effects") + reason, 13);
            Note("Reduced effects keep every number and warning visible.");
        });
        Section(SoundNative.Word(SoundNative.WordSection), () =>
        {
            // SOUND, as Swift's SoundSection: ON/OFF, then a row and − / + per slider (steps of 10), applied and saved at
            // once; every word is rrsfx's.
            string section = SoundNative.Word(SoundNative.WordSection);
            string on = SoundNative.Word(SoundNative.WordOn), off = SoundNative.Word(SoundNative.WordOff);
            NamedPicks((on, "", soundNow.On, () => ChangeSound(-1, s => s with { On = true }), $"{section} {on}"),
                (off, "", !soundNow.On, () => ChangeSound(-1, s => s with { On = false }), $"{section} {off}"));
            for (int slider = 0; slider < 3; ++slider)
            {
                int which = slider;
                string name = SoundNative.Word(which switch { 0 => SoundNative.WordMaster, 1 => SoundNative.WordMusic, _ => SoundNative.WordEffects });
                int value = which switch { 0 => soundNow.Master, 1 => soundNow.Music, _ => soundNow.Effects };
                Note(SoundNative.Row(name, value), 13, LobbyText);
                NamedPicks(("\u2212", "", false, value > 0 ? () => ChangeSound(which, s => s.Stepped(which, -SoundNative.SliderStep)) : null, $"{name} \u2212"),
                    ("+", "", false, value < 100 ? () => ChangeSound(which, s => s.Stepped(which, SoundNative.SliderStep)) : null, $"{name} +"));
            }
            Note(SoundNative.Word(SoundNative.WordFooter));
        });
        Section("PLAYER", () =>
        {
            Picks(("HUMAN", "a person plays", !settingBot, () => { settingBot = profile.BotMode = false; profile.SavePreferences(); }),
                ("BOT", "plays by itself", settingBot, () => settingBot = true));
            if (!settingBot) return;
            if (profile.BotMode) Note($"BOT ON · {profile.BotSkill.ToUpperInvariant()} {profile.BotClass.ToString().ToUpperInvariant()}", color: MenuGold);
            Note("This device joins a table and plays by itself, for demos with one person. It's a real Ditto peer.");
            Note("SKILL");
            Picks(("CASUAL", "slow, misses", skillDraft == "casual", () => skillDraft = "casual"),
                ("GOOD", "combos, saves", skillDraft == "good", () => skillDraft = "good"),
                ("EXPERT", "fast, sharp", skillDraft == "expert", () => skillDraft = "expert"));
            Note("CLASS");
            Picks(catalog.Classes.Select(c => (c.Name.ToUpperInvariant(), c.Role, botClass == c.Id, (Action)(() => botClass = c.Id))).ToArray());
            Note("JOIN");
            Picks(("NEAREST", "table in its lobby", nearestBot, () => nearestBot = true), ("CODE", "type it below", !nearestBot, () => nearestBot = false));
            if (!nearestBot) TextField("CODE", botCode, "CODE");
            Note($"Its hero is \"Bot {botClass}\". It stays a bot until you pick HUMAN.");
            Actions((profile.BotMode ? "RESTART BOT" : "START BOT", "play", nearestBot || (settingField == "CODE" ? field : botCode).Length == 4 ? StartSettingsBot : null));
        });
        Section("EVENT", () =>
        {
            Note("Optional. The event name goes on your Arena matches. At a table, the host's event is used.");
            Picks(("OFF", "no event", !settingEvent, () => settingEvent = false), ("ON", "name the event", settingEvent, () => settingEvent = true));
            if (settingEvent) TextField("EVENT NAME", eventDraft, "DevCon 2026");
        });
        Section("PRIZES", () =>
        {
            Note("Your prize codes from past runs and Arena matches, and the event leaderboard.");
            Actions(("MY CODES", "codes", () => { ApplySettings(); shownCode = ""; qr = null; EventPage(Page.Prizes, "prizes"); }),
                ("LEADERBOARD", "menu_leaderboards", () => { ApplySettings(); EventPage(Page.Leaderboard, "leaderboard"); }));
        });
        Section("CLEAR PLAYERS", () =>
        {
            Note("For shared booth devices: removes every hero on this device, the selected hero and its saved prize codes, leaves the table or Arena match and turns bot mode off. Network and event settings stay.");
            Actions(("CLEAR PLAYERS FROM DEVICE", "trash", () => { FinishSettingField(); clearPrompt = true; focus = -1; }));
        });
        Section("EXTRAS", () =>
        {
            Note($"THIS DEVICE · #{profile.DeviceId[..4].ToUpperInvariant()} · {settingsMode}", 13);
            Actions(("MESH GRAPH", "presence", () => { ApplySettings(); OpenPresence(); }));
            Actions(("DESKTOP OPTIONS", "cog", () => { FinishSettingField(); desktopOptions = !desktopOptions; }));
            if (!desktopOptions) return;
            TextField("TABLE LABEL", tableDraft, "Table 4");
            Actions(("HOST A RAID TABLE", "mode_raid", () => { ApplySettings(); Start(Page.Raid, () => new RaidTable(profile)); }),
                ("HOST TOURNAMENT", "menu_tournament", () => { ApplySettings(); Start(Page.Booth, () => new TournamentBooth(profile)); staffAsk = null; correction = ""; }));
            Actions(("PRIZE CLAIMS", "codes", () => { ApplySettings(); EventPage(Page.Claims, "claims"); }),
                ("RAID WITH BOTS", "mode_raid", () => { ApplySettings(); Local(true, 4); }));
            Actions(("1V1 DUEL", "mode_arena", () => { ApplySettings(); Local(false, 2); }),
                ("2V2 DUEL", "mode_arena", () => { ApplySettings(); Local(false, 4); }));
        });
        menuScrollLimit = Math.Max(0, columnY.Max() + (int)menuScroll - settingsViewport.Bottom);
        menuScroll = Math.Clamp(menuScroll, 0, menuScrollLimit);
        if (clearPrompt || clearingPlayers != null) DrawClearSettingsDialog();
        batch.End();
        GraphicsDevice.ScissorRectangle = previousClip;
        batch.Begin(samplerState: SamplerState.PointClamp, transformMatrix: transform);
    }

    void DrawRadioIcon(string icon, Rectangle box, bool on)
    {
        if (on) { Art(icon, box); return; }
        string key = icon + "-off";
        if (!textures.TryGetValue(key, out var gray) && Texture(icon) is { } source)
        {
            var pixels = new Color[source.Width * source.Height];
            source.GetData(pixels);
            for (int i = 0; i < pixels.Length; i++)
            {
                var p = pixels[i];
                byte luminance = (byte)((54 * p.R + 183 * p.G + 19 * p.B) / 256);
                pixels[i] = new Color(luminance, luminance, luminance, p.A);
            }
            gray = new Texture2D(GraphicsDevice, source.Width, source.Height);
            gray.SetData(pixels); textures[key] = gray;
        }
        if (gray != null) batch.Draw(gray, box, Color.White * .45f);
    }

    void DrawSettingsAction(Rectangle box, string title, string icon, Action? action)
    {
        bool large = title == "CLOSE";
        var tint = action == null ? MenuMuted : icon == "trash" ? LobbyWarn : MenuGold;
        DrawFrame("button_frame", box, 28, 28, 24, 24, large ? .45f : .35f, action == null ? Color.Gray : Color.White);
        int textWidth = Math.Min(box.Width - 34, (int)Math.Ceiling(boldFonts.GetFont((large ? 19 : 15) * 1.2f).MeasureString(title).X));
        int left = box.Center.X - (textWidth + 24) / 2;
        var glyph = new Rectangle(left, box.Center.Y - 8, 16, 16);
        DrawConfigIcon(icon, glyph, tint);
        MenuText(title, new(left + 24, box.Y, textWidth, box.Height), large ? 19 : 15, tint, true, 0);
        if (action != null) buttons.Add((box, action, title));
    }

    void DrawConfigIcon(string icon, Rectangle box, Color color)
    {
        if (OperatingSystem.IsMacOS())
        {
            string? symbol = icon switch { "check" => "checkmark", "trash" => "trash", "play" => "play.fill",
                "codes" => "qrcode", "menu_leaderboards" => "trophy", "presence" => "point.3.connected.trianglepath.dotted", _ => null };
            if (symbol != null)
            {
                string key = "sf-" + symbol;
                if (!textures.TryGetValue(key, out var glyph))
                {
                    glyph = MacDesktop.Symbol(GraphicsDevice, symbol);
                    if (glyph != null) textures[key] = glyph;
                }
                if (glyph != null)
                {
                    float scale = Math.Min((float)box.Width / glyph.Width, (float)box.Height / glyph.Height);
                    int w = (int)(glyph.Width * scale), h = (int)(glyph.Height * scale);
                    batch.Draw(glyph, new Rectangle(box.Center.X - w / 2, box.Center.Y - h / 2, w, h), color);
                    return;
                }
            }
        }
        // SF Symbols supply these glyphs in the Swift buttons. Use pixel glyphs at the same size on desktop.
        string[]? pattern = icon switch
        {
            "check" => ["00000001","00000011","00000110","00001100","10011000","11110000","01100000"],
            "play" => ["01000000","01110000","01111100","01111111","01111100","01110000","01000000"],
            "trash" => ["00111100","11111111","01100110","01100110","01100110","01100110","00111100"],
            "codes" => ["11100111","10100101","11100111","00011000","11101010","10100111","11101001"],
            _ => null
        };
        if (pattern == null) { Art(icon, box); return; }
        for (int row = 0; row < pattern.Length; row++)
            for (int col = 0; col < pattern[row].Length; col++)
                if (pattern[row][col] == '1') Fill(new(box.X + col * 2, box.Y + row * 2, 2, 2), color);
    }

    void DrawClearSettingsDialog()
    {
        buttons.Clear(); labels.Clear();
        Fill(settingsViewport, Color.Black * .72f);
        int width = Math.Min(settingsViewport.Width - 24, 420);
        var dialog = new Rectangle(settingsViewport.Center.X - width / 2, settingsViewport.Center.Y - 72, width, 144);
        RoundedPanel(dialog, 12, LobbyPanel);
        MenuText(clearingPlayers != null ? "Clearing players…" : "Clear every player from this device?",
            new(dialog.X + 12, dialog.Y + 10, width - 24, 30), 18, MenuGold, true, 0);
        if (clearingPlayers != null) return;
        Label(WrapSettingText("Every hero on this device is removed. Saved run records stay.", width - 32, 15),
            dialog.X + 16, dialog.Y + 44, 15, MenuMuted);
        int half = (width - 36) / 2;
        DrawSettingsAction(new(dialog.X + 14, dialog.Bottom - 54, half, 42), "CANCEL", "check", () => clearPrompt = false);
        DrawSettingsAction(new(dialog.X + 22 + half, dialog.Bottom - 54, half, 42), "CLEAR PLAYERS", "trash", () =>
        {
            ApplySettings(); clearPrompt = false; StopMenuMesh();
            var drained = shutdown.Drained;
            clearingPlayers = Task.Run(async () =>
            {
                await drained.ConfigureAwait(false);
                await EventRelay.WithdrawEntries(profile).ConfigureAwait(false);
            });
        });
    }
}
