using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    (string Prompt, Action Yes)? staffAsk;
    string correction = "";
    void PingGraph(TournamentBooth booth, string player, Rectangle box)
    {
        long now = Environment.TickCount64;
        var samples = booth.Pings(player);
        Fill(box, Ink);
        int baseline = box.Bottom - 2;
        foreach (var sample in samples)
        {
            int bin = (int)(now / 1000 - sample.Time / 1000);
            if (bin is < 0 or >= 60) continue;
            int height = Math.Clamp(sample.Milliseconds * (box.Height - 3) / 300, 1, box.Height - 2);
            int x = box.Right - (bin + 1) * box.Width / 60;
            Fill(new(x, baseline - height, Math.Max(1, box.Width / 60), height), sample.Milliseconds < 60 ? Jade : sample.Milliseconds < 150 ? Gold : Color.IndianRed);
        }
        for (int x = box.Left; x < box.Right; x += 6) Fill(new(x, box.Center.Y, 2, 1), Muted);
        string latest = samples.Length > 0 && now - samples[^1].Time < 3000 ? $"{samples[^1].Milliseconds} ms" : "No ping";
        Label(latest, box.Left, box.Y - 17, 15);
    }
    int bracketRound;
    bool showCompletedBracket;

    void DrawBooth()
    {
        if (session is not TournamentBooth booth) return;
        var v = booth.View;
        string state = Text(v, "status"), mid = Text(v, "current"), phaseName = Text(v, "phase");
        var board = v?["board"];
        var seats = Rows(v?["seats"]).ToArray();
        bool live = phaseName == "live" && duel?.MatchId == mid;
        Art(state == "done" ? "booth_champion" : state == "running" ? "booth_bracket" : "booth_hall", new(0, 0, menuWidth, menuHeight), true);
        int x = ContentLeft, w = ContentWidth, y = ContentTop;
        bool wide = w >= 740;
        int panel = wide ? Math.Clamp(w / 3, 238, 368) : w;
        int stageLeft = wide ? x + panel + 14 : x;
        int stageWidth = x + w - stageLeft;
        int stageBottom = 0;
        void Open(string format)
        {
            booth.Action("open", new() { ["format"] = format });
            bracketRound = 0;
            showCompletedBracket = false;
            menuScroll = 0;
        }
        void Confirm(string question, string action, JsonObject? values = null) => staffAsk = (question, () => booth.Action(action, values));
        if (live)
        {
            classes = seats.Select(s => Text(s, "heroClass")).ToArray();
            names = seats.Select(s => Text(s, "name")).ToArray();
            portraits = seats.Select(PortraitNumber).ToArray();
            stageId = stages[(uint)((int?)v?["stageSeed"] ?? 0) % stages.Length];
            DrawDuel();
            y = menuHeight - 156;
            int cell = w / Math.Max(1, seats.Length);
            for (int i = 0; i < seats.Length; i++) PingGraph(booth, Text(seats[i], "playerId"), new(x + i * cell, y + 15, cell - 6, 15));
            y += 36;
        }
        else if (v == null || state is "" or "cancelled")
        {
            MessagePanel(new(x, y, panel, 66), v == null ? "Opening booth…" : "OPEN REGISTRATION");
            y += 76;
            if (v != null)
            {
                Button(new(x, y, panel, 52), "1v1 tournament", () => Open("1v1"));
                y += 60;
                Button(new(x, y, panel, 52), "2v2 tournament", () => Open("2v2"));
                y += 60;
            }
        }
        else if (state == "registration" || booth.NeedsResume)
        {
            MessagePanel(new(x, y, panel, 76), Text(board, "title"), Text(board, "countLine"));
            y += 86;
            if (booth.NeedsResume)
            {
                RecordRow(new(x, y, panel, 56), "A tournament was running when this booth closed.");
                y += 64;
                Button(new(x, y, panel, 46), "Resume", () => booth.Action("resume"));
                y += 54;
            }
            else
            {
                if ((bool?)board?["canStart"] == true)
                {
                    Button(new(x, y, panel, 46), "Start tournament", () => booth.Action("start"), true);
                    y += 54;
                }
                int rosterY = wide ? ContentTop : y;
                int cols = Math.Max(1, stageWidth / 325), cell = (stageWidth + 10) / cols;
                var rows = Rows(board?["rows"]).ToArray();
                for (int i = 0; i < rows.Length; i++)
                {
                    var r = rows[i];
                    string id = Text(r, "playerId"), name = Text(r, "name");
                    var tile = new Rectangle(stageLeft + i % cols * cell, rosterY + i / cols * 108, cell - 10, 98);
                    RoundedPanel(tile, 8, LobbyPanel);
                    Face(PortraitNumber(r), new(tile.X + 9, tile.Y + 9, 46, 46));
                    MenuText(name, new(tile.X + 63, tile.Y + 6, tile.Width - 74, 23), 17, MenuGold, true);
                    MenuText(Text(r, "className") + "  " + Text(r, "teamLine"), new(tile.X + 63, tile.Y + 29, tile.Width - 74, 24), 13, LobbyText);
                    PingGraph(booth, id, new(tile.X + 11, tile.Bottom - 23, tile.Width - 130, 16));
                    Button(new(tile.Right - 100, tile.Bottom - 40, 90, 34), "Remove", () => Confirm("Remove " + name + "?", "remove", new() { ["entrant"] = id }));
                }
                stageBottom = rosterY + (rows.Length + cols - 1) / cols * 108;
                if (!wide) y = stageBottom;
            }
        }
        else if (state == "done")
        {
            var rounds = Rows(v["ladder"]?["rounds"]).ToArray();
            var final = Rows(rounds.LastOrDefault()?["matches"]).LastOrDefault();
            var ids = Rows(final?[Text(final, "winner") == "A" ? "sideA" : "sideB"]).Select(id => id.ToString()).ToHashSet();
            var champions = Rows(board?["rows"]).Where(r => ids.Contains(Text(r, "playerId"))).ToArray();
            string title = Text(v, "format") == "2v2" ? "CHAMPIONS" : "CHAMPION";
            Button(new(x, y, panel, 44), "New tournament", () => Open(Text(v, "format")));
            y += 52;
            if (v["corrections"]?[Text(final, "id")] != null)
            {
                Button(new(x, y, panel, 44), "Change result", () => correction = Text(final, "id"));
                y += 52;
            }
            if (rounds.Length > 0)
            {
                Button(new(x, y, panel, 44), showCompletedBracket ? "Champion" : "Bracket", () =>
                {
                    showCompletedBracket = !showCompletedBracket;
                    menuScroll = 0;
                });
                y += 52;
            }
            y = wide ? ContentTop : y + 10;
            x = stageLeft;
            w = stageWidth;
            if (showCompletedBracket) y = DrawBracket(v, x, y, w);
            else
            {
                y += Math.Max(8, (menuHeight - 430) / 3);
                MessagePanel(new(x, y, w, 64), title, Text(v, "champion"));
                y += 80;
                int cw = Math.Min(224, (w - 12) / Math.Max(1, champions.Length));
                if (champions.Length == 0)
                {
                    MessagePanel(new(x + w / 6, y, w * 2 / 3, 90), Text(v["ladder"], "championName") is { Length: > 0 } n ? n : Text(v, "champion"));
                    y += 104;
                }
                else
                {
                    for (int i = 0; i < champions.Length; i++)
                    {
                        var r = champions[i];
                        var card = new Rectangle(x + w / 2 - (cw + 8) * champions.Length / 2 + i * (cw + 8), y, cw, 192);
                        DrawFrame("hero_card_frame", card, 42, 42, 51, 47, .4f, Color.White);
                        Face(PortraitNumber(r), new(card.Center.X - 48, y + 21, 96, 96));
                        MenuText(Text(r, "name"), new(card.X + 12, y + 119, cw - 24, 31), 21, MenuGold, true, 0);
                        MenuText(Text(r, "className"), new(card.X + 12, y + 152, cw - 24, 23), 15, LobbyText, false, 0);
                    }
                    y += 206;
                }
            }
        }
        else
        {
            MessagePanel(new(x, y, panel, 66), Text(board, "title"), Text(v["ladder"], "nextLine"));
            y += 76;
            if (mid == "")
            {
                Button(new(x, y, panel, 44), "Next match", () => booth.Action("next"), true);
                y += 52;
            }
        }
        if (!booth.NeedsResume && mid != "" && state == "running" && (live || phaseName == "called"))
        {
            int cell = live ? w / 3 : panel;
            int start = y;
            if (live) Button(new(x, y, cell - 4, 44), "Restart match", () => Confirm("Restart this match?", "restart", new() { ["match"] = mid }));
            else if (booth.AllReady) Button(new(x, y, cell - 4, 44), "Start match", () => booth.Action("live"), true);
            else RecordRow(new(x, y, cell - 4, 44), "Waiting for fighters");
            for (int team = 0; team < 2; team++)
            {
                int side = team;
                string label = string.Join(" & ", seats.Where(s => (int?)s["team"] == side).Select(s => Text(s, "name")));
                Button(new(live ? x + (side + 1) * cell : x, live ? y : start + (side + 1) * 50, cell - 4, 44), "Forfeit " + label, () => Confirm("Forfeit " + label + "?", "forfeit", new() { ["side"] = side, ["match"] = mid }));
            }
            y += live ? 52 : 150;
        }
        if (state is "registration" or "running")
        {
            Button(new(x, y, Math.Min(240, w / 2), 40), "Cancel tournament", () => Confirm("Cancel this tournament?", "cancel", new() { ["id"] = Text(v, "id") }));
            if (live) MenuText($"{booth.Watchers} watching", new(x + w / 2, y, w / 2, 40), 15, MenuGold, true, 1);
            y += 48;
        }
        if (!string.IsNullOrEmpty(booth.Status) && !live)
        {
            RecordRow(new(ContentLeft, y, panel, 36), booth.Status);
            y += 42;
        }
        if (state == "running" && !live && !booth.NeedsResume) stageBottom = DrawBracket(v!, stageLeft, wide ? ContentTop : y, stageWidth);
        FinishContent(Math.Max(y, stageBottom));
        if (!live) ScrollHeader("Tournament booth");
        if (correction != "" && v?["corrections"]?[correction] is { } sheet)
        {
            var opts = Rows(sheet["options"]).ToArray();
            var box = Dialog(570, 114 + 50 * opts.Length);
            MenuText(Text(sheet, "title"), new(box.X + 16, box.Y + 9, box.Width - 32, 42), 20, MenuGold, true, 0);
            int top = box.Y + 53;
            string id = correction;
            foreach (var option in opts)
            {
                Button(new(box.X + 16, top, box.Width - 32, 40), Text(option, "label"), () =>
                {
                    correction = "";
                    Confirm(Text(option, "confirmMessage"), "correct", new() { ["side"] = (int?)option["team"] ?? -1, ["match"] = id });
                });
                top += 50;
            }
            Button(new(box.X + 16, top, box.Width - 32, 40), "Keep", () => correction = "");
        }
        if (staffAsk is { } ask)
        {
            var box = Dialog(530, 192);
            MenuText(ask.Prompt, new(box.X + 14, box.Y + 20, box.Width - 28, 62), 20, LobbyText, true, 0);
            DialogActions(box, "Keep", () => staffAsk = null, "Confirm", () =>
            {
                staffAsk = null;
                ask.Yes();
            });
        }
    }

    static int PortraitNumber(JsonNode r) => int.TryParse(Text(r, "portraitId").Replace("portrait_", ""), out int n) && n > 0 ? n : 1;

    int DrawBracket(JsonNode v, int x, int y, int w)
    {
        var rounds = Rows(v["ladder"]?["rounds"]).ToArray();
        if (rounds.Length == 0) return y;
        int cols = Math.Min(rounds.Length, Math.Max(1, (w + 18) / 190));
        bracketRound = Math.Clamp(bracketRound, 0, rounds.Length - cols);
        if (cols < rounds.Length)
        {
            int half = (w - 8) / 2;
            if (bracketRound > 0) Button(new(x, y, half, 38), "Previous round", () => bracketRound--);
            if (bracketRound + cols < rounds.Length) Button(new(x + half + 8, y, half, 38), "Next round", () => bracketRound++);
            y += 46;
        }
        int gap = 22, cell = (w + gap) / cols, cardW = cell - gap;
        int firstCount = Rows(rounds[bracketRound]["matches"]).Count(), height = Math.Max(1, firstCount) * 68;
        for (int c = 0; c < cols; c++)
        {
            var round = rounds[bracketRound + c];
            var matches = Rows(round["matches"]).ToArray();
            int left = x + c * cell;
            MessagePanel(new(left, y, cardW, 38), Text(round, "title"));
            for (int i = 0; i < matches.Length; i++)
            {
                var m = matches[i];
                int cy = y + 44 + (2 * i + 1) * height / (2 * matches.Length);
                var tile = new Rectangle(left, cy - 26, cardW, 52);
                if (c + 1 < cols)
                {
                    int nextCount = Rows(rounds[bracketRound + c + 1]["matches"]).Count();
                    if (nextCount > 0)
                    {
                        int nextY = y + 44 + (2 * (i / 2) + 1) * height / (2 * nextCount);
                        Color ink = Text(m, "winner") == "" ? MenuMuted : MenuGold;
                        Fill(new(tile.Right, cy, gap / 2, 2), ink);
                        Fill(new(tile.Right + gap / 2, Math.Min(cy, nextY), 2, Math.Abs(cy - nextY) + 2), ink);
                        Fill(new(tile.Right + gap / 2, nextY, gap - gap / 2, 2), ink);
                    }
                }
                RoundedPanel(tile, 6, LobbyPanel);
                MenuText(Text(m, "a"), new(left + 9, cy - 24, cardW - 18, 24), 15, Text(m, "winner") == "A" ? MenuGold : LobbyText, true);
                MenuText(Text(m, "b"), new(left + 9, cy, cardW - 18, 24), 15, Text(m, "winner") == "B" ? MenuGold : LobbyText, true);
                string id = Text(m, "id");
                if (v["corrections"]?[id] != null)
                {
                    MenuText("✎", new(tile.Right - 25, tile.Y + 2, 20, 20), 13, MenuGold, true, 0);
                    buttons.Add((tile, () => correction = id, "Change result · " + Text(m, "a") + " vs " + Text(m, "b")));
                }
            }
        }
        return y + height + 52;
    }
}
