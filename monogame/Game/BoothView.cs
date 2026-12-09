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
    void DrawBooth()
    {
        if (session is not TournamentBooth booth) return;
        var v = booth.View;
        var state = Text(v, "status");
        var board = v?["board"];
        Art(state == "done" ? "booth_champion" : state == "running" ? "booth_bracket" : "booth_hall", new(0, 0, Width, Height), true);
        Fill(new(18, 82, 986, 528), Ink * .90f);
        Header("Tournament booth");
        void Open(string format) { booth.Action("open", new() { ["format"] = format }); listOffset = 0; }
        void Confirm(string prompt, string action, JsonObject? values = null) => staffAsk = (prompt, () => booth.Action(action, values));
        if (v == null) Label("Opening booth…", 38, 120);
        else if (state == "" || state == "cancelled")
        {
            Label("Open registration", 42, 120, 30, Gold);
            Button(new(42, 192, 328, 56), "1v1 tournament", () => Open("1v1"), true);
            Button(new(395, 192, 328, 56), "2v2 tournament", () => Open("2v2"));
        }
        else
        {
            Label(state == "done" ? Text(v, "champion") : Text(board, "title"), 35, 98, 30, Gold);
            if (!booth.NeedsResume && state == "registration")
            {
                Label(Text(board, "countLine"), 36, 146);
                var rows = Rows(board?["rows"]).ToList(); PageList(rows.Count, 6);
                int y = 201;
                foreach (var r in rows.Skip(listOffset).Take(6))
                {
                    string name = Text(r, "name"), id = Text(r, "playerId");
                    Label(name + "   " + Text(r, "className") + "   " + Text(r, "teamLine"), 36, y);
                    PingGraph(booth, id, new(646, y + 11, 145, 22));
                    Button(new(806, y - 2, 163, 35), "Remove", () => Confirm("Remove " + name + "?", "remove", new() { ["entrant"] = id })); y += 47;
                }
                if ((bool?)board?["canStart"] == true) Button(new(36, 510, 292, 44), "Start tournament", () => booth.Action("start"), true);
            }
            else if (booth.NeedsResume)
            {
                Label("A tournament was running when this booth closed.", 36, 164);
                Button(new(36, 225, 290, 46), "Resume", () => booth.Action("resume"), true);
            }
            else
            {
                var ladder = v["ladder"];
                var mid = Text(v, "current");
                var seats = Rows(v["seats"]).ToList();
                if (Text(v, "phase") == "live" && duel?.MatchId == mid)
                {
                    classes = seats.Select(s => Text(s, "heroClass")).ToArray(); names = seats.Select(s => Text(s, "name")).ToArray();
                    portraits = seats.Select(s => int.TryParse(Text(s, "portraitId").Replace("portrait_", ""), out var id) ? id : 0).ToArray();
                    stageId = stages[(uint)((int?)v["stageSeed"] ?? 0) % stages.Length]; DrawDuel();
                    for (int i = 0; i < Math.Min(heroTiles.Count, seats.Count); i++)
                        PingGraph(booth, Text(seats[i], "playerId"), new(heroTiles[i].X, 423, heroTiles[i].Width, 28));
                    Label($"{booth.Watchers} watching", 745, 457, 18, Jade);
                }
                else
                {
                    Label(Text(ladder, "nextLine"), 38, 146);
                    var matches = Rows(ladder?["rounds"]).SelectMany(round => Rows(round["matches"]).Select(m => (Round: Text(round, "title"), Match: m))).ToList();
                    PageList(matches.Count, 6); int y = 202;
                    foreach (var r in matches.Skip(listOffset).Take(6))
                    {
                        var m = r.Match; Label($"{r.Round}   {Text(m, "a")}   vs   {Text(m, "b")}", 38, y, 21);
                        string id = Text(m, "id");
                        if (v["corrections"]?[id] != null) Button(new(780, y - 4, 183, 36), "Change result", () => correction = id);
                        y += 41;
                    }
                }
                if (state == "done") Button(new(35, 520, 285, 43), "New tournament", () => Open(Text(v, "format")));
                else if (mid == "") Button(new(35, 520, 262, 43), "Next match", () => booth.Action("next"), true);
                else
                {
                    if (Text(v, "phase") == "called" && booth.AllReady) Button(new(35, 489, 238, 44), "Start match", () => booth.Action("live"), true);
                    if (Text(v, "phase") == "called" && !booth.AllReady) Label("Waiting for fighters", 35, 487, 21, Muted);
                    if (Text(v, "phase") == "live") Button(new(35, 489, 238, 44), "Restart match", () => Confirm("Restart this match?", "restart", new() { ["match"] = mid }));
                    for (int team = 0; team < 2; team++)
                    {
                        int side = team;
                        string name = string.Join(" & ", seats.Where(s => (int?)s["team"] == side).Select(s => Text(s, "name")));
                        Button(new(284 + side * 350, 489, 338, 44), "Forfeit " + name, () => Confirm("Forfeit " + name + "?", "forfeit", new() { ["side"] = side, ["match"] = mid }));
                    }
                }
            }
            if (state != "done") Button(new(35, 563, 252, 40), "Cancel tournament", () => Confirm("Cancel this tournament?", "cancel", new() { ["id"] = Text(v, "id") }));
            if (correction != "" && v["corrections"]?[correction] is { } sheet)
            {
                buttons.Clear(); Fill(new(154, 172, 720, 320), Ink);
                Label(Text(sheet, "title"), 179, 190, 27); int y = 244; string id = correction;
                foreach (var option in Rows(sheet["options"]))
                {
                    Button(new(180, y, 655, 43), Text(option, "label"), () =>
                    {
                        correction = ""; Confirm(Text(option, "confirmMessage"), "correct", new() { ["side"] = (int?)option["team"] ?? -1, ["match"] = id });
                    }); y += 50;
                }
                Button(new(180, y, 200, 42), "Keep", () => correction = "");
            }
        }
        if (!string.IsNullOrEmpty(booth.Status)) Label(booth.Status, 326, 565, 18, Gold);
        if (staffAsk is { } ask)
        {
            buttons.Clear(); Fill(new(101, 194, 820, 206), Ink); Label(ask.Prompt, 133, 231, 24);
            Button(new(135, 315, 288, 47), "Keep", () => staffAsk = null);
            Button(new(445, 315, 431, 47), "Confirm", () => { staffAsk = null; ask.Yes(); }, true);
        }
    }
}
