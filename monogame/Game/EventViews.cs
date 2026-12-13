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
            tournamentPhase = TourneyPhase.Finished;
            outcome = spectating ? "Match finished" : winner == (classes.Length == 4 ? slot / 2 : slot) ? "Victory" : "Defeat";
        }
        else if (verdict.Status == "pending")
        {
            tournamentPhase = TourneyPhase.Replay;
            outcome = "Replay";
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
            if (w.Role is not (TourneyRole.Fighter or TourneyRole.Spectator)) return;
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
            outcome = winner < 0 ? "Replay" : spectating ? "Match finished" : winner == (classes.Length == 4 ? slot / 2 : slot) ? "Victory" : "Defeat";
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
        headerButtonStart = buttons.Count;
        Fill(new(0, 0, menuWidth, 58), LobbyBackground);
        MenuText(title, new(x, 10, w - 92, 38), 22, MenuGold, true);
        PixelAction("CLOSE", new(x + w - 80, 10, 80, 38), Home);
        if (events?.Message is { Length: > 0 } error)
            MessagePanel(new(x, menuHeight - 54, w, 48), error);
    }

    void DrawLeaderboard()
    {
        int w = Math.Min(720, ContentWidth), x = (menuWidth - w) / 2, y = ContentTop;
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
            MenuText("ALL TIME · no event set (System Configuration → Event)", new(x, y, w, 24), 14, MenuMuted, true);
            y += 30;
        }
        MenuText("Bot runs and matches are never ranked. Updates as records sync in.", new(x, y, w, 24), 13, MenuMuted);
        y += 36;
        int first = y;
        var board = events?.View;
        void Section(string title)
        {
            MenuText(title, new(x, y, w, 28), 16, MenuGold, true);
            y += 34;
        }
        void Rank(JsonNode row, string name, string value, string detail)
        {
            RoundedPanel(new(x, y, w, 54), 8, LobbyPanel);
            MenuText(Text(row, "rank"), new(x + 6, y, 36, 54), 17, MenuGold, true, 0);
            int left = x + 49;
            if ((int?)row["portraitId"] is > 0 and var portrait)
            {
                Face(portrait, new(left, y + 9, 36, 36));
                left += 44;
            }
            int labelWidth = x + w - 84 - left;
            MenuText(name, new(left, y + 3, labelWidth, detail == "" ? 47 : 26), 16, LobbyText, true);
            MenuText(detail, new(left, y + 28, labelWidth, 23), 12, MenuMuted);
            MenuText(value, new(x + w - 80, y, 70, 54), 17, MenuGold, true, 1);
            y += 60;
        }
        foreach (var group in Rows(board?["teams"]))
        {
            var teams = Rows(group["teams"]).Take(10).ToArray();
            if (teams.Length == 0) continue;
            Section("TOP TEAMS · " + Text(group, "difficulty").ToUpperInvariant());
            foreach (var team in teams)
                Rank(team, string.Join(" & ", Rows(team["names"])), Text(team, "score"), Text(team, "tableLabel"));
        }
        foreach (var (key, title) in new[] { ("damage", "TOP DAMAGE"), ("healing", "TOP HEALING"), ("arena", "ARENA · MOST WINS") })
        {
            var players = Rows(board?[key]).Take(10).ToArray();
            if (players.Length == 0) continue;
            Section(title);
            foreach (var row in players)
                Rank(row, Text(row, "name"), key == "arena" ? Text(row, "wins") + " W" : Text(row, "value"),
                    key == "arena" ? $"{Text(row, "matches")} matches · {Text(row, "winPercent")}% wins" :
                        string.Join(" · ", new[] { Text(row, "tableLabel"), Text(row, "difficulty") }.Where(t => t.Length > 0)));
        }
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

    void DrawTournament()
    {
        var v = events?.View;
        int x = ContentLeft, w = ContentWidth, y = ContentTop;
        if (currentMatch.Length > 0 && !tournamentResultDismissed)
        {
            if (duel != null)
            {
                DrawDuel();
                return;
            }
            if (tournamentPhase is TourneyPhase.Countdown or TourneyPhase.Live)
            {
                Art("background_arena_" + stageId, new(x, 68, w, menuHeight - 84), true);
                long seconds = Math.Max(0, (countdownEndsAt - Environment.TickCount64 + 999) / 1000);
                MessagePanel(new(x + 10, menuHeight / 2 - 45, w - 20, 90), "TOURNAMENT MATCH", tournamentPhase == TourneyPhase.Countdown ? $"Starting in {seconds}" : "Waiting for match state…");
                Header("Tournament match");
                return;
            }
        }
        if (v?["board"] == null)
        {
            DrawHeroShelf(x, y, w);
            y += profile.Heroes.Count == 0 ? 112 : shelfLimit > 0 ? 250 : 220;
            var items = Rows(v?["lobby"]).ToArray();
            MessagePanel(new(x, y, w, 66), "TOURNAMENTS", v == null ? "Looking for tournaments…" : items.Length == 0 ? "No tournaments open right now. Ask at the booth." : $"{items.Length} nearby");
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
            var ladder = v["ladder"];
            MessagePanel(new(x, y, w, 72), Text(v["board"], "title"), Text(v["board"], "countLine"));
            y += 82;
            if (ladder != null)
            {
                MessagePanel(new(x, y, w, 70), Text(ladder, "line"), Text(ladder, "nextLine") + Text(ladder, "championLine"));
                y += 80;
                if (ladder["up"] is { } up)
                {
                    RecordRow(new(x, y, w, 46), "You're up · " + Text(up, "matchId"));
                    y += 52;
                }
                if ((bool?)ladder["canWatch"] == true)
                {
                    Button(new(x, y, w, 44), "Watch", () => events?.Watch());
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
                foreach (var (flag, action, title) in new[] { ("canRegister", "register", "Register"), ("canCreateTeam", "create", "Create a team"), ("canPlaySolo", "solo", "Play solo"), ("canLeaveTeam", "solo", "Leave team"), ("canWithdraw", "withdraw", "Withdraw") })
                {
                    if ((bool?)mine?[flag] != true || action == "register" && Text(v, "format") != "1v1") continue;
                    Button(new(x, y, w, 44), title, () => events?.Queue(action));
                    y += 52;
                }
                if ((bool?)mine?["canPickTeam"] == true)
                {
                    RecordRow(new(x, y, w - 142, 48), "Team code   " + field + "_");
                    Button(new(x + w - 136, y, 136, 48), "Join team", () => events?.Queue("join", new() { ["team"] = field }));
                    y += 56;
                }
            }
            Button(new(x, y, w, 44), "Tournaments", () =>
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
}
