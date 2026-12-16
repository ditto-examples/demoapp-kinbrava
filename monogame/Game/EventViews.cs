using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    EventSession? events;
    string lookupMethod = "code";
    string lastLookup = "", lastLookupHash = "";
    JsonNode? claim;
    bool spectating;
    PrizeScanner? scanner;
    double lastScan;
    string shownCode = "";
    ZXing.Common.BitMatrix? qr;
    int window;
    void CloseScanner()
    {
        scanner?.Dispose();
        scanner = null;
    }
    void ReadScanner()
    {
        if (scanner == null || clock - lastScan < .2) return;
        lastScan = clock;
        try
        {
            if (scanner.Read() is not { } value) return;
            field = value;
            lookupMethod = "code";
            CloseScanner();
            SubmitLookup(0);
        }
        catch (Exception ex)
        {
            CloseScanner();
            Notify(ex.Message);
        }
    }
    void CodeImage(ZXing.Common.BitMatrix matrix, int x, int y, int size)
    {
        int k = Math.Max(1, size / matrix.Width);
        Fill(new(x, y, matrix.Width * k, matrix.Height * k), Color.White);
        for (int r = 0; r < matrix.Height; r++)
            for (int c = 0; c < matrix.Width; c++)
                if (matrix[c, r]) Fill(new(x + c * k, y + r * k, k, k), Color.Black);
    }
    string currentMatch = "";
    bool tournamentResultDismissed;
    long countdownEndsAt;
    bool previousAttempt;
    (string Status, int? Winner)? supersededVerdict;

    (string Status, int? Winner) DocumentVerdict(JsonNode? tournament)
    {
        var verdict = tournament?["verdicts"]?[currentMatch];
        return (Text(verdict, "status"), (int?)verdict?["winner"]);
    }

    // Every phone word is the shared text (cpp/rules Words.cpp): the phone's, and the watch lines the booth shares.
    static readonly Lazy<JsonNode> phoneWords = new(() => TournamentText("words")), watchWords = new(() => TournamentText("watchWords"));
    static JsonNode TournamentText(string op) =>
        EventRpc.Shared.Call(new JsonObject { ["op"] = op }, CancellationToken.None).GetAwaiter().GetResult();
    static string Word(string key) => (string?)phoneWords.Value[key] ?? "";
    static string WatchWord(string key) => (string?)watchWords.Value[key] ?? "";

    // A side by its index: a 1v1 seat, or a 2v2 team ("Vex & Mara").
    string SideName(int side) => classes.Length == 4
        ? string.Join(" & ", names.Where((_, s) => s / 2 == side))
        : side >= 0 && side < names.Length ? names[side] : "";

    // Swift's TourneyMatchClient.resultLine (fighter) and watchLine (spectator).
    string ResultLine(int winner, bool forfeit, Func<int, string> side)
    {
        if (winner < 0) return Word("replayed");
        if (spectating)
            return classes.Length == 4
                ? WatchWord(forfeit ? "teamWinsByForfeit" : "teamWins").Replace("{team}", side(winner))
                : (forfeit ? WatchWord("winsByForfeit") : Word("watchWins")).Replace("{name}", side(winner));
        int mine = classes.Length == 4 ? (int)slot / 2 : (int)slot;
        bool won = winner == mine;
        if (!forfeit) return Word(won ? "youWon" : "youLost");
        return Word(won ? "youWonForfeit" : "youLostForfeit").Replace("{name}", side(1 - mine));
    }

    void ApplyTournamentVerdict(JsonNode? tournament)
    {
        if (tournament == null || currentMatch.Length == 0 || tournamentResultDismissed) return;
        if (Text(tournament, "status") == "cancelled")
        {
            tournamentPhase = TourneyPhase.Replay;
            outcome = "Tournament cancelled";
            return;
        }
        var verdict = DocumentVerdict(tournament);
        if (supersededVerdict == verdict) return;
        supersededVerdict = null;
        if (verdict.Winner is int winner)
        {
            var row = tournament["verdicts"]?[currentMatch];
            // The document's result can come first (a late or lost FINISHED): its sting, once per match id.
            if (tournamentPhase != TourneyPhase.Finished) TourneyResultSting(winner);
            tournamentPhase = TourneyPhase.Finished;
            outcome = ResultLine(winner, Text(row, "how") == "FORFEIT",
                side => row?["names"]?[side]?.ToString() is { Length: > 0 } name ? name : SideName(side));
        }
        else if (verdict.Status == "pending")
        {
            tournamentPhase = TourneyPhase.Replay;
            outcome = Word("replayed");
        }
    }
    string[] names = [];
    int[] portraits = [];

    void EventPage(Page target, string mode)
    {
        Home();
        OpenAfterShutdown(target, () => events = new(profile, mode));
        field = "";
        editing = target is Page.Claims or Page.Tournament;
        lastLookup = lastLookupHash = "";
        lookupMethod = "code";
        window = 2;
        claim = null;
        currentMatch = "";
        tournamentResultDismissed = false;
        spectating = false;
        watchFull = false;
    }

    static string Text(JsonNode? n, string key) => n?[key]?.ToString() ?? "";
    static IEnumerable<JsonNode> Rows(JsonNode? n) => n is JsonArray a ? a.OfType<JsonNode>() : [];
    void ClearTournamentDuel()
    {
        ResetDuelInput();
        StopPlayerBot();
        duel = null;
        outcome = "";
        selected = draggedCard = incomingCard = 0;
        raidDragMoved = false;
        lastHand.Clear();
        aiming = false;
        fx.Reset();
    }

    void DismissTournamentResult()
    {
        ClearTournamentDuel();
        tournamentResultDismissed = true;
    }

    void ReceiveEvent(Envelope packet, JsonNode? tournament)
    {
        if (packet.TourneyWelcome is { } w)
        {
            // NONE + full: watching is full; the session says hello again every 15 s.
            if (w.Role == TourneyRole.None) watchFull = w.Full && events?.Watching == true;
            // A late welcome from a spectator link that STOP WATCHING already dropped.
            if (w.Role == TourneyRole.Spectator && events is { Watching: false }) return;
            if (w.Role is not (TourneyRole.Fighter or TourneyRole.Spectator)) return;
            watchFull = false;
            slot = w.Slot;
            spectating = w.Role == TourneyRole.Spectator;
            if (currentMatch != w.MatchId)
            {
                currentMatch = w.MatchId;
                previousAttempt = false;
                supersededVerdict = null;
                ClearTournamentDuel();
                tournamentPhase = TourneyPhase.Unspecified;
                tournamentResultDismissed = false;
            }
            var seats = Rows(tournament?["seats"]).OrderBy(s => (int?)s["slot"]).ToList();
            classes = seats.Select(s => Text(s, "heroClass")).ToArray();
            names = seats.Select(s => Text(s, "name")).ToArray();
            portraits = seats.Select(s => int.TryParse(Text(s, "portraitId").Replace("portrait_", ""), out var id) ? id : 0).ToArray();
        }
        if (packet.TourneyState is { } state &&
            (currentMatch != state.MatchId || tournamentPhase != TourneyPhase.Live || tournamentResultDismissed)) return;
        if (packet.TourneyMatch is { } match)
        {
            if (currentMatch != match.MatchId) return;
            // A restart or tie uses the same bracket ID. The reliable phase transition identifies the new attempt.
            bool newAttempt = match.Phase switch
            {
                TourneyPhase.Called => tournamentPhase is TourneyPhase.Countdown or TourneyPhase.Live,
                TourneyPhase.Countdown => tournamentPhase != TourneyPhase.Countdown,
                TourneyPhase.Live => tournamentPhase is not (TourneyPhase.Countdown or TourneyPhase.Live),
                _ => false
            };
            if (newAttempt)
            {
                // A repeated match can be live on the stream before the document shows its new call.
                // Ignore only the old verdict. The next changed document, including a correction, still wins.
                if (previousAttempt && supersededVerdict == null)
                {
                    var old = DocumentVerdict(tournament);
                    if (old.Status is "pending" or "done") supersededVerdict = old;
                }
                ClearTournamentDuel();
                tournamentResultDismissed = false;
            }
            if (match.Phase is TourneyPhase.Live or TourneyPhase.Replay or TourneyPhase.Finished) previousAttempt = true;
            if (tournamentResultDismissed && match.Phase is TourneyPhase.Finished or TourneyPhase.Replay) return;
        }
        if (packet.TourneyMatch is { Phase: TourneyPhase.Countdown } countdown)
            countdownEndsAt = Environment.TickCount64 + countdown.MsLeft;
        if (packet.TourneyMatch is { StageId.Length: > 0 } stage && stages.Contains(stage.StageId)) stageId = stage.StageId;
        Receive(packet);
        if (packet.TourneyMatch?.Outcome is { } final)
        {
            int winner = classes.Length == 4 ? final.WinnerTeam : final.WinnerSlot;
            TourneyResultSting(winner);
            outcome = ResultLine(winner, final.End == TourneyEnd.Forfeit, SideName);
        }
    }

    void EventHeader(string title)
    {
        ScrollHeader(title);
        if (events?.Message is { Length: > 0 } error)
            MessagePanel(new(ContentLeft, menuHeight - 54, ContentWidth, 48), error);
    }

    void DrawPrizes()
    {
        int w = Math.Min(720, ContentWidth), x = (menuWidth - w) / 2, y = ContentTop;
        var codes = profile.PrizesForHero();
        if (codes.Count == 0) MessagePanel(new(x, y, w, 80), "No codes yet", "Finish a run at a table to earn a prize code.");
        foreach (var code in codes)
        {
            var status = events?.View?[code.RunId]?[code.Hash];
            if ((bool?)status?["registered"] == true)
            {
                string state = Text(status["claim"], "state") switch { "CLAIMED" => "Claimed", "CLAIMED_TWICE" => "Claimed more than once", _ => code.RunId };
                RecordRow(new(x, y, w - 82, 62), code.Code, state);
                Button(new(x + w - 76, y + 7, 76, 48), "QR", () =>
                {
                    shownCode = code.Code;
                    qr = null;
                });
            }
            else RecordRow(new(x, y, w, 62), "Saving your prize code…");
            y += 70;
        }
        FinishContent(y);
        StatsHeader("MY CODES", x, w);
        if (shownCode == "") return;
        if (!codes.Any(p => p.Code == shownCode && (bool?)events?.View?[p.RunId]?[p.Hash]?["registered"] == true))
        {
            shownCode = "";
            qr = null;
            return;
        }
        var box = Dialog(420, 424);
        int size = Math.Min(box.Width - 50, box.Height - 140);
        var matrix = qr ??= PrizeQr.Encode(shownCode);
        int actual = matrix.Width * Math.Max(1, size / matrix.Width);
        CodeImage(matrix, box.Center.X - actual / 2, box.Y + 25, size);
        MenuText(shownCode, new(box.X + 12, box.Y + 30 + actual, box.Width - 24, 45), 22, MenuGold, true, 0);
        Button(new(box.X + 20, box.Bottom - 62, box.Width - 40, 44), "Close", () =>
        {
            shownCode = "";
            qr = null;
        });
    }

    void StatsHeader(string title, int x, int w)
    {
        // The same header as every top-level screen: the chevron back, the brand and the title.
        headerButtonStart = buttons.Count;
        Fill(new(0, 0, menuWidth, 58), LobbyBackground);
        var back = BackChevron(16, 8, Home);
        DrawRaidHeader(8, back.Right + 8, 16, title);
        if (events?.Message is { Length: > 0 } error)
            MessagePanel(new(x, menuHeight - 54, w, 48), error);
    }

    // Shared number and run-label text (Swift's NumberText.grouped and Stats.RunLabel), cached per value.
    readonly Dictionary<string, string> statsLabels = [];
    string StatsLabel(string kind, string value) => statsLabels.TryGetValue(kind + "\n" + value, out var cached) ? cached
        : statsLabels[kind + "\n" + value] = kind == "grouped"
            ? GameRules.Call(new { op = "grouped", value }).ToString()
            : new NativeRecords().Call(new JsonObject { ["action"] = "runLabel", ["style"] = kind, ["id"] = kind == "title" ? value.ToUpperInvariant() : value.ToLowerInvariant() })?.ToString() ?? value;
    string Grouped(JsonNode? row, string key) => row?[key] is JsonValue n && n.TryGetValue<long>(out long v) ? StatsLabel("grouped", v.ToString()) : Text(row, key);
    // Swift's StatsText.when: "MMM d HH:mm" in local time.
    static string When(JsonNode? row, string key) => row?[key] is JsonValue n && n.TryGetValue<long>(out long ms) && ms > 0
        ? DateTimeOffset.FromUnixTimeMilliseconds(ms).ToLocalTime().ToString("MMM d HH:mm", System.Globalization.CultureInfo.InvariantCulture) : "";
    static string Joined(params string[] parts) => string.Join(" · ", parts.Where(p => p.Length > 0));

    void DrawLeaderboard()
    {
        // The whole window, like the other top-level screens; wide windows get two columns of boards (Swift's host board).
        int w = menuWidth - 32, x = 16, y = ContentTop;
        string eventName = profile.SharedEventName;
        if (eventName.Length > 0 && events != null)
        {
            int half = (w - 8) / 2;
            Button(new(x, y, half, 42), eventName, () => events.AllTime = false, !events.AllTime);
            Button(new(x + half + 8, y, half, 42), "All time", () => events.AllTime = true, events.AllTime);
            y += 50;
        }
        else
        {
            MenuText("ALL TIME · no event set (System Configuration → EVENT)", new(x, y, w, 24), 14, MenuMuted, true);
            y += 30;
        }
        MenuText("Bot runs and matches are never ranked. Updates as records sync in.", new(x, y, w, 24), 13, MenuMuted);
        y += 36;
        int first = y;
        var board = EventView;
        int columns = w >= 900 ? 2 : 1, columnWidth = (w - (columns - 1) * 14) / columns;
        int[] columnY = [y, y];
        // Swift's ConfigSection: a framed panel with the title, then the rows (BoardRow).
        void Section(string title, JsonNode[] rows, Action<JsonNode, Rectangle> row)
        {
            // Each board goes into the shorter column.
            int column = columns == 2 && columnY[1] < columnY[0] ? 1 : 0;
            int sx = x + column * (columnWidth + 14), sy = columnY[column];
            var frame = new Rectangle(sx, sy, columnWidth, 14 + 34 + rows.Length * 60 + 8);
            RoundedPanel(frame, 12, LobbyPanel * .55f);
            Border(frame, MenuGold * .25f, 2);
            MenuText(title, new(sx + 14, sy + 12, columnWidth - 28, 28), 20, MenuGold, true);
            int top = sy + 48;
            foreach (var r in rows)
            {
                row(r, new(sx + 14, top, columnWidth - 28, 54));
                top += 60;
            }
            columnY[column] = frame.Bottom + 14;
            y = Math.Max(columnY[0], columns == 2 ? columnY[1] : 0);
        }
        void Rank(Rectangle box, JsonNode row, string name, string value, string detail, bool portrait)
        {
            int rank = (int?)row["rank"] ?? 0;
            MenuText(rank.ToString(), new(box.X, box.Y, 30, box.Height), 18, rank == 1 ? MenuGold : MenuMuted, true, 1);
            int left = box.X + 40;
            if (portrait && (int?)row["portraitId"] is > 0 and var face)
            {
                Face(face, new(left, box.Y + 9, 36, 36));
                left += 44;
            }
            int labelWidth = box.Right - 104 - left;
            MenuText(name, new(left, box.Y + 3, labelWidth, detail == "" ? 47 : 26), 16, LobbyText, true);
            MenuText(detail, new(left, box.Y + 28, labelWidth, 23), 12, MenuMuted);
            MenuText(value, new(box.Right - 100, box.Y, 100, box.Height), 17, MenuGold, true, 1);
        }
        foreach (var group in Rows(board?["teams"]))
        {
            var teams = Rows(group["teams"]).Take(10).ToArray();
            if (teams.Length == 0) continue;
            Section("TOP TEAMS · " + StatsLabel("title", Text(group, "difficulty")), teams, (team, box) =>
                Rank(box, team, string.Join(" · ", Rows(team["names"])), Grouped(team, "score"),
                    Joined(When(team, "playedAtMs"), Text(team, "tableLabel")), false));
        }
        foreach (var (key, title) in new[] { ("damage", "TOP DAMAGE"), ("healing", "TOP HEALING") })
        {
            var players = Rows(board?[key]).Take(10).ToArray();
            if (players.Length == 0) continue;
            Section(title, players, (row, box) => Rank(box, row, Text(row, "name"), Grouped(row, "value"),
                Joined(When(row, "playedAtMs"), Text(row, "tableLabel"), Text(row, "difficulty") is { Length: > 0 } d ? StatsLabel("word", d) : ""), true));
        }
        var arena = Rows(board?["arena"]).Take(10).ToArray();
        if (arena.Length > 0)
            Section("ARENA · MOST WINS", arena, (row, box) => Rank(box, row, Text(row, "name"), Grouped(row, "wins") + " W",
                $"{Grouped(row, "matches")} {((int?)row["matches"] == 1 ? "match" : "matches")} · {Text(row, "winPercent")}% wins · last {When(row, "lastPlayedAtMs")}", true));
        if (y == first)
            MenuText(board == null ? "Loading records…" : "No ranked runs or matches yet.", new(x, y, w, 40), 16, MenuMuted);
        FinishContent(y + 42);
        StatsHeader("LEADERBOARD", x, w);
    }

    void SubmitLookup(long from)
    {
        lastLookup = field;
        lastLookupHash = "";
        if (lookupMethod == "code")
        {
            try
            {
                lastLookupHash = ClaimCodes.Hash(field.Trim());
            }
            catch (InvalidOperationException)
            {
                Notify("Check the prize code against the player's screen.");
                return;
            }
        }
        events?.Queue("lookup", new() { ["method"] = lookupMethod, ["query"] = field, ["from"] = from });
    }

    void DrawClaims()
    {
        int w = Math.Min(860, ContentWidth), x = (menuWidth - w) / 2, y = ContentTop;
        int third = (w + 6) / 3;
        Button(new(x, y, third - 6, 42), "Scan QR", () =>
        {
            if (scanner != null)
            {
                CloseScanner();
                return;
            }
            try
            {
                scanner = new();
                Notify("Point the camera at the prize code");
            }
            catch (Exception ex)
            {
                Notify(ex.Message);
            }
        }, scanner != null);
        Button(new(x + third, y, third - 6, 42), "Enter code", () =>
        {
            CloseScanner();
            lookupMethod = "code";
            field = lastLookupHash = lastLookup = "";
        }, lookupMethod == "code" && scanner == null);
        Button(new(x + 2 * third, y, third - 6, 42), "Search", () =>
        {
            CloseScanner();
            lookupMethod = "name";
            field = lastLookupHash = lastLookup = "";
        }, lookupMethod == "name");
        y += 54;
        var windows = new[] { "All time", "Last hour", "Today", "Last 7 days" };
        MenuText(lookupMethod == "name" ? "HERO NAME" : "PRIZE CODE", new(x, y, w / 2, 40), 14, MenuGold, true);
        if (lookupMethod == "name") Button(new(x + w - 132, y, 132, 38), windows[window], () =>
        {
            window = (window + 1) % windows.Length;
            if (field.Length > 0 && field == lastLookup) SubmitLookup(From());
        });
        y += 46;
        long From() => window switch { 1 => DateTimeOffset.Now.AddHours(-1).ToUnixTimeMilliseconds(), 2 => new DateTimeOffset(DateTime.Today).ToUnixTimeMilliseconds(), 3 => DateTimeOffset.Now.AddDays(-7).ToUnixTimeMilliseconds(), _ => 0 };
        RoundedPanel(new(x, y, w - 106, 48), 8, LobbyPanel);
        MenuText(field.Length == 0 && lookupMethod == "code" ? "RR-XXXX-XXXX-XXX" : field + "_", new(x + 10, y, w - 126, 48), 18, LobbyText);
        Button(new(x + w - 100, y, 100, 48), "Look up", () => SubmitLookup(From()));
        y += 62;
        foreach (var hit in Rows(events?.View).Where(hit => field.Length > 0 && field == lastLookup && (lookupMethod != "code" || lastLookupHash.Length > 0 && Text(hit, "hash") == lastLookupHash)))
        {
            bool open = lookupMethod == "code" && Text(hit, "state") == "UNCLAIMED";
            RecordRow(new(x, y, w - (open ? 138 : 0), 58), Text(hit, "name"), Text(hit, "kind") + " · " + Text(hit, "state"));
            if (open) Button(new(x + w - 132, y + 6, 132, 46), "Mark claimed", () => claim = hit);
            y += 66;
        }
        FinishContent(y);
        StatsHeader("CLAIM A PRIZE", x, w);
        if (claim == null) return;
        var box = Dialog(490, 190);
        MenuText($"Mark the prize for {Text(claim, "name")} as claimed?", new(box.X + 18, box.Y + 20, box.Width - 36, 66), 18, LobbyText, true, 0);
        DialogActions(box, "Keep", () => claim = null, "Mark claimed", () =>
        {
            events?.Queue("claim", new() { ["record"] = Text(claim, "record"), ["hash"] = Text(claim, "hash"), ["method"] = lookupMethod, ["query"] = field });
            claim = null;
        });
    }

    bool watchFull;
    const int StopBarHeight = 60;
    bool WatchingTournament => page == Page.Tournament && (spectating || events?.Watching == true);

    // Swift's TournamentClient.stopWatching: STOP WATCHING, Back, Escape or B while watching go back to the ladder.
    void StopWatching()
    {
        events?.StopWatching();
        watchFull = false;
        menuScroll = 0;
        if (!spectating) return;
        ClearTournamentDuel();
        spectating = false;
        currentMatch = "";
        tournamentPhase = TourneyPhase.Unspecified;
        tournamentResultDismissed = false;
    }

    void StopWatchingButton(Rectangle box) => Button(box, Word("stopWatching"), StopWatching);
    string WatchRow() => Word("watchingRow").Replace("{a}", SideName(0)).Replace("{b}", SideName(1));

    void Border(Rectangle box, Color color, int width)
    {
        Fill(new(box.X, box.Y, box.Width, width), color);
        Fill(new(box.X, box.Bottom - width, box.Width, width), color);
        Fill(new(box.X, box.Y, width, box.Height), color);
        Fill(new(box.Right - width, box.Y, width, box.Height), color);
    }

    // The page's document view; the graphical check supplies its own.
    JsonNode? checkView;
    JsonNode? EventView => checkView ?? events?.View;

    void DrawTournament()
    {
        var v = EventView;
        int x = ContentLeft, w = ContentWidth, y = ContentTop;
        if (currentMatch.Length > 0 && !tournamentResultDismissed)
        {
            if (duel != null)
            {
                // STOP WATCHING sits under the watched duel (Swift's TourneyWatchScreen); the duel leaves it the bottom band.
                bool stopBar = spectating && outcome.Length == 0;
                if (stopBar) menuHeight -= StopBarHeight;
                DrawDuel();
                if (stopBar)
                {
                    menuHeight += StopBarHeight;
                    StopWatchingButton(new(x, menuHeight - StopBarHeight + 4, w, 48));
                }
                return;
            }
            if (tournamentPhase is TourneyPhase.Countdown or TourneyPhase.Live)
            {
                // The duel's column during the countdown, as Swift: the arena's name and "Starting in 3" in the Message card.
                bool stopBar = spectating;
                if (stopBar) menuHeight -= StopBarHeight;
                DrawDuel();
                if (stopBar)
                {
                    menuHeight += StopBarHeight;
                    StopWatchingButton(new(x, menuHeight - StopBarHeight + 4, w, 48));
                }
                return;
            }
        }
        if (WatchingTournament)
        {
            DrawWatchCard(v, x, y, w);
            return;
        }
        var ladder = v?["ladder"];
        // A started tournament's ladder takes the shelf's place: the hero is frozen into the bracket.
        if (ladder == null)
        {
            DrawHeroShelf(x, y, w);
            y += profile.Heroes.Count == 0 ? 112 : shelfLimit > 0 ? 250 : 220;
        }
        if (v?["board"] == null)
        {
            var items = Rows(v?["lobby"]).ToArray();
            MessagePanel(new(x, y, w, 66), Word("heading"), v == null ? "Looking for tournaments…" : items.Length == 0 ? Word("empty") : $"{items.Length} nearby");
            y += 76;
            foreach (var item in items)
            {
                var box = new Rectangle(x, y, w, 58);
                RecordRow(box, Text(item, "title"), Text(item, "place") + " · " + Text(item, "line"));
                buttons.Add((box, () =>
                {
                    events?.Select(Text(item, "tournamentId"));
                    menuScroll = 0;
                    field = "";
                }, Text(item, "title")));
                y += 66;
            }
        }
        else
        {
            var mine = v["mine"];
            MessagePanel(new(x, y, w, 72), Text(v["board"], "title"), Text(v["board"], "countLine"));
            y += 82;
            if (ladder != null)
            {
                MessagePanel(new(x, y, w, 70), Text(ladder, "line"), Text(ladder, "nextLine") + Text(ladder, "championLine"));
                y += 80;
                // Phase 6: the booth changed my last result (shared correction line), kept until my next match is up.
                if (Text(v, "correctionNotice") is { Length: > 0 } notice)
                {
                    MenuText(notice, new(x, y, w, 28), 15, LobbyWarn, true);
                    y += 36;
                }
                if (ladder["up"] is { } up) y = DrawUpCard(up, x, y, w);
                if ((bool?)ladder["canWatch"] == true)
                {
                    Button(new(x, y, w, 44), Word("watch"), () => events?.Watch());
                    y += 50;
                }
                foreach (var round in Rows(ladder["rounds"]))
                {
                    MenuText(Text(round, "title"), new(x, y, w, 28), 15, MenuGold, true);
                    y += 32;
                    foreach (var match in Rows(round["matches"]))
                    {
                        RecordRow(new(x, y, w, 54), Text(match, "a") + "  vs  " + Text(match, "b"), Text(match, "tag"));
                        y += 60;
                    }
                }
            }
            else
            {
                RecordRow(new(x, y, w, 52), Text(mine, "line"), Text(mine, "teamLine"));
                y += 60;
                foreach (var (flag, action, title) in new[] { ("canRegister", "register", "registerTitle"), ("canCreateTeam", "create", "createTeamTitle"), ("canPlaySolo", "solo", "playSoloTitle"), ("canLeaveTeam", "solo", "leaveTeamTitle"), ("canWithdraw", "withdraw", "withdrawTitle") })
                {
                    if ((bool?)mine?[flag] != true || action == "register" && Text(v, "format") != "1v1") continue;
                    Button(new(x, y, w, 44), Word(title), () => events?.Queue(action));
                    y += 52;
                }
                if ((bool?)mine?["canPickTeam"] == true)
                {
                    RecordRow(new(x, y, w - 142, 48), Word("codeLabel") + "   " + field + "_");
                    Button(new(x + w - 136, y, 136, 48), Word("joinTeamTitle"), () => events?.Queue("join", new() { ["team"] = field }));
                    y += 56;
                }
            }
            Button(new(x, y, w, 44), Word("heading"), () =>
            {
                events?.Select("");
                menuScroll = 0;
                field = "";
            });
            y += 52;
        }
        FinishContent(y);
        EventHeader("Tournament · At the booth");
    }

    // Swift's TourneyMatchCard: YOU'RE UP, the shared up line, and where the connection stands.
    int DrawUpCard(JsonNode up, int x, int y, int w)
    {
        bool ready = !spectating && currentMatch == Text(up, "matchId");
        var card = new Rectangle(x, y, w, 120);
        RoundedPanel(card, 10, LobbyPanel);
        Border(card, MenuGold, 2);
        Art("tourney_1v1", new(x + 14, y + 12, 32, 32));
        MenuText(Word("youreUp"), new(x + 54, y + 8, w - 68, 40), 26, MenuGold, true);
        MenuText(Text(up, "line"), new(x + 14, y + 52, w - 28, 28), 16, LobbyText, true);
        MenuText(Word(ready ? "readyWait" : "connecting"), new(x + 14, y + 84, w - 28, 26), 15, ready ? ConfigOk : MenuMuted);
        return card.Bottom + 10;
    }

    // Swift's TourneyWatchScreen card while no watched duel shows: connecting, full, the called match or waiting,
    // the ladder's "Now playing" line, then STOP WATCHING.
    void DrawWatchCard(JsonNode? v, int x, int y, int w)
    {
        var (line, color) = watchFull ? (Word("watchFull"), LobbyWarn)
            : spectating && tournamentPhase == TourneyPhase.Called && names.Length >= 2 ? (WatchRow(), LobbyText)
            : spectating ? (Word("watchWaiting"), LobbyText)
            : (Word("connecting"), MenuMuted);
        string now = Text(v?["ladder"], "nowLine");
        var card = new Rectangle(x, y, w, now.Length > 0 ? 116 : 84);
        RoundedPanel(card, 10, LobbyPanel);
        MenuText(Word("watch"), new(x + 14, y + 10, w - 28, 24), 16, MenuGold, true);
        MenuText(line, new(x + 14, y + 42, w - 28, 26), 16, color, true);
        if (now.Length > 0) MenuText(now, new(x + 14, y + 76, w - 28, 26), 15, LobbyText);
        y = card.Bottom + 12;
        StopWatchingButton(new(x, y, w, 48));
        FinishContent(y + 56);
        EventHeader("Tournament · At the booth");
    }
}
