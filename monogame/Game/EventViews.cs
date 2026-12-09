using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    EventSession? events;
    int listOffset;
    string ranking = "damage", lookupMethod = "name";
    JsonNode? claim;
    bool spectating;
    PrizeScanner? scanner;
    double lastScan;
    string shownCode = "";
    ZXing.Common.BitMatrix? qr;
    int window;
    void CloseScanner() { scanner?.Dispose(); scanner = null; }
    void ReadScanner()
    {
        if (scanner == null || clock - lastScan < .2) return;
        lastScan = clock;
        try
        {
            if (scanner.Read() is not { } value) return;
            field = value; lookupMethod = "code"; CloseScanner();
            events?.Queue("lookup", new() { ["method"] = "code", ["query"] = value });
        }
        catch (Exception ex) { CloseScanner(); Notify(ex.Message); }
    }
    void CodeImage(string code, int x, int y, int size)
    {
        if (shownCode != code || qr == null) { qr = PrizeQr.Encode(code); shownCode = code; }
        int k = Math.Max(1, size / qr.Width);
        Fill(new(x, y, qr.Width * k, qr.Height * k), Color.White);
        for (int r = 0; r < qr.Height; r++) for (int c = 0; c < qr.Width; c++) if (qr[c, r]) Fill(new(x + c * k, y + r * k, k, k), Color.Black);
    }
    string currentMatch = "";
    string[] names = [];
    int[] portraits = [];

    void EventPage(Page target, string mode)
    {
        Home();
        events = new(profile, mode);
        listOffset = 0; page = target; field = ""; editing = target is Page.Claims or Page.Tournament;
        claim = null; currentMatch = "";
    }

    static string Text(JsonNode? n, string key) => n?[key]?.ToString() ?? "";
    static IEnumerable<JsonNode> Rows(JsonNode? n) => n is JsonArray a ? a.OfType<JsonNode>() : [];
    void PageList(int count, int limit)
    {
        listOffset = Math.Clamp(listOffset, 0, Math.Max(0, count - limit));
        if (listOffset > 0) Button(new(768, 565, 104, 40), "Prev", () => listOffset = Math.Max(0, listOffset - limit));
        if (listOffset + limit < count) Button(new(880, 565, 110, 40), "Next", () => listOffset += limit);
    }

    void ReceiveEvent(Envelope packet)
    {
        if (events == null) return;
        if (packet.TourneyWelcome is { } w)
        {
            if (w.Role is not (TourneyRole.Fighter or TourneyRole.Spectator)) return;
            slot = w.Slot; spectating = w.Role == TourneyRole.Spectator;
            if (currentMatch != w.MatchId) { StopPlayerBot(); currentMatch = w.MatchId; duel = null; outcome = ""; selected = 0; fx.Reset(); }
            var seats = Rows(events.View?["seats"]).OrderBy(s => (int?)s["slot"]).ToList();
            classes = seats.Select(s => Text(s, "heroClass")).ToArray();
            names = seats.Select(s => Text(s, "name")).ToArray();
            portraits = seats.Select(s => int.TryParse(Text(s, "portraitId").Replace("portrait_", ""), out var id) ? id : 0).ToArray();
        }
        if (packet.TourneyState is { } state && currentMatch != state.MatchId) return;
        if (packet.TourneyMatch is { } match && match.MatchId != currentMatch) return;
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
        Header(title);
        if (events?.Message is { Length: > 0 } error) Label(error, 28, 604, 18, Gold);
    }

    void DrawPrizes()
    {
        Header("My prize codes");
        var codes = profile.Prizes.Where(c => c.HeroId == profile.HeroId).Reverse().ToList();
        PageList(codes.Count, 7);
        if (codes.Count == 0) Label("Play a Raid at a table to earn a prize code.", 32, 120);
        int y = 105;
        foreach (var code in codes.Skip(listOffset).Take(7))
        {
            Label(code.Code, 34, y, 26, Gold);
            Label(code.RunId, 350, y + 3, 17, Muted);
            Button(new(861, y - 1, 106, 38), "QR", () => { shownCode = code.Code; qr = null; });
            y += 64;
        }
        if (shownCode != "")
        {
            buttons.Clear(); Fill(new(278, 118, 468, 430), Ink); CodeImage(shownCode, 404, 153, 227);
            Label(shownCode, 357, 399, 30, Gold); Button(new(321, 469, 381, 44), "Close", () => { shownCode = ""; qr = null; });
        }
    }


    void DrawLeaderboard()
    {
        EventHeader("Leaderboard");
        int x = 28;
        foreach (var (key, title) in new[] { ("teams", "Teams"), ("damage", "Damage"), ("healing", "Healing"), ("arena", "Arena wins") })
        {
            Button(new(x, 94, 213, 45), title, () => { ranking = key; listOffset = 0; }, ranking == key); x += 226;
        }
        if (events?.View == null) { Label("Loading records…", 30, 174); return; }
        var lines = new List<string>();
        foreach (var row in Rows(events.View[ranking]))
        {
            if (ranking == "teams")
                foreach (var team in Rows(row["teams"])) lines.Add($"{Text(row, "difficulty")}    {Text(team, "rank")}.  {string.Join(" & ", Rows(team["names"]))}    {Text(team, "score")}");
            else lines.Add($"{Text(row, "rank")}.   {Text(row, "name")}      {Text(row, ranking == "arena" ? "wins" : "value")}");
        }
        PageList(lines.Count, 8);
        if (lines.Count == 0) Label("No results yet", 30, 178);
        int y = 173;
        foreach (var line in lines.Skip(listOffset).Take(8)) { Label(line, 35, y, 24); y += 45; }
    }

    void DrawClaims()
    {
        EventHeader("Prize claims");
        Button(new(24, 90, 154, 44), "Name", () => { lookupMethod = "name"; field = ""; }, lookupMethod == "name");
        Button(new(190, 90, 154, 44), "Code", () => { lookupMethod = "code"; field = ""; }, lookupMethod == "code");
        Button(new(357, 90, 146, 44), scanner == null ? "Scan QR" : "Stop scan", () =>
        {
            if (scanner != null) { CloseScanner(); return; }
            try { scanner = new(); Notify("Point the camera at the prize code"); } catch (Exception ex) { Notify(ex.Message); }
        });
        var windows = new[] { "All time", "Last hour", "Today", "Last 7 days" };
        Button(new(522, 90, 224, 44), windows[window], () => window = (window + 1) % windows.Length);
        long from = window switch { 1 => DateTimeOffset.Now.AddHours(-1).ToUnixTimeMilliseconds(), 2 => new DateTimeOffset(DateTime.Today).ToUnixTimeMilliseconds(), 3 => DateTimeOffset.Now.AddDays(-7).ToUnixTimeMilliseconds(), _ => 0 };
        Fill(new(24, 147, 688, 49), Panel); Label(field + "_", 38, 157);
        Button(new(728, 147, 246, 49), "Search", () => { events?.Queue("lookup", new() { ["method"] = lookupMethod, ["query"] = field, ["from"] = from }); listOffset = 0; });
        var hits = Rows(events?.View).ToList();
        PageList(hits.Count, 6);
        int y = 224;
        foreach (var hit in hits.Skip(listOffset).Take(6))
        {
            Label($"{Text(hit, "name")}   ·   {Text(hit, "kind")}   ·   {Text(hit, "state")}", 34, y + 6, 21);
            if (Text(hit, "state") == "UNCLAIMED") Button(new(763, y, 210, 38), "Mark claimed", () => claim = hit);
            y += 51;
        }
        if (claim != null)
        {
            buttons.Clear(); Fill(new(177, 205, 670, 183), Ink); Label($"Mark the prize for {Text(claim, "name")} as claimed?", 207, 242);
            Button(new(208, 308, 252, 46), "Keep", () => claim = null);
            Button(new(476, 308, 334, 46), "Mark claimed", () =>
            {
                events?.Queue("claim", new()
                {
                    ["record"] = Text(claim, "record"),
                    ["hash"] = Text(claim, "hash"),
                    ["method"] = lookupMethod,
                    ["query"] = field
                }); claim = null;
            }, true);
        }
    }

    void DrawTournament()
    {
        var v = events?.View;
        if (duel != null && currentMatch.Length > 0) { DrawDuel(); return; }
        EventHeader("Tournament");
        if (events == null || v == null) { Label("Looking for tournaments…", 36, 113); return; }
        if (v["board"] == null)
        {
            var items = Rows(v["lobby"]).ToList(); PageList(items.Count, 6);
            if (items.Count == 0) Label("No tournaments nearby", 35, 126);
            int row = 112;
            foreach (var item in items.Skip(listOffset).Take(6))
            {
                Button(new(34, row, 950, 54), $"{Text(item, "title")}   ·   {Text(item, "place")}   ·   {Text(item, "line")}", () =>
                {
                    events.Select(Text(item, "tournamentId")); listOffset = 0; field = "";
                });
                row += 65;
            }
            return;
        }
        var mine = v["mine"]; var board = v["board"]; var ladder = v["ladder"];
        Label(Text(board, "title"), 32, 91, 30, Gold); Label(Text(board, "countLine"), 34, 137);
        if (ladder != null)
        {
            Label(Text(ladder, "line"), 34, 177, 24, Jade);
            Label(Text(ladder, "nextLine") + Text(ladder, "championLine"), 34, 212);
            if (ladder["up"] is { } up) Label($"You’re up   ·   {Text(up, "matchId")}", 535, 177, 24, Gold);
            if ((bool?)ladder["canWatch"] == true) Button(new(734, 174, 242, 42), "Watch", () => events.Watch());
            var matches = Rows(ladder["rounds"]).SelectMany(r => Rows(r["matches"]).Select(m => $"{Text(r, "title")}   {Text(m, "a")}  vs  {Text(m, "b")}   {Text(m, "tag")}")).ToList();
            PageList(matches.Count, 7); int row = 260;
            foreach (var line in matches.Skip(listOffset).Take(7)) { Label(line, 34, row, 20); row += 40; }
        }
        else
        {
            Label(Text(mine, "line") + "   " + Text(mine, "teamLine"), 32, 192, 22, Jade);
            int y = 251;
            foreach (var (flag, action, title) in new[]{("canRegister","register","Register"),("canCreateTeam","create","Create a team"),
                ("canPlaySolo","solo","Play solo"),("canLeaveTeam","solo","Leave team"),("canWithdraw","withdraw","Withdraw")})
            {
                if ((bool?)mine?[flag] != true || (action == "register" && Text(v, "format") != "1v1")) continue;
                Button(new(32, y, 278, 43), title, () => events.Queue(action)); y += 51;
            }
            if ((bool?)mine?["canPickTeam"] == true)
            {
                Label($"Team code   {field}_", 374, 259);
                Button(new(374, 313, 257, 44), "Join team", () => events.Queue("join", new() { ["team"] = field }));
            }
        }
        Button(new(32, 552, 247, 45), "Tournaments", () => { events.Select(""); listOffset = 0; });
    }
}
