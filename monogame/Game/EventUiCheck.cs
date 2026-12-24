using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    // A stand-in for the tournament link: the test puts packets on it as the stream would.
    sealed class QueuedLink : Session
    {
        public override void Send(Envelope message) { }
        public override void Dispose() { }
    }

    // Graphical check of the phone's tournament screens, the leaderboard and the booth bracket against Swift.
    internal static void CheckEventUi()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-event-ui-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        Environment.SetEnvironmentVariable("RR_SPLASH", "0");
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            void Fail(string what) => throw new InvalidDataException(what);
            // RR_CHECK_SNAPSHOTS=<dir> also saves each rendered screen as a PNG (works with the screen locked).
            string? snapshots = Environment.GetEnvironmentVariable("RR_CHECK_SNAPSHOTS");
            int shot = 0;
            string[] Render(Action draw)
            {
                game.buttons.Clear(); game.labels.Clear(); game.targets.Clear();
                game.collectLabels = true;
                game.SetViewportTransform();
                var bounds = game.GraphicsDevice.Viewport.Bounds;
                using var target = snapshots == null ? null : new RenderTarget2D(game.GraphicsDevice, bounds.Width, bounds.Height);
                if (target != null) { game.GraphicsDevice.SetRenderTarget(target); game.GraphicsDevice.Clear(LobbyBackground); }
                game.batch.Begin(samplerState: SamplerState.PointClamp, transformMatrix: game.transform);
                draw();
                game.batch.End();
                if (target != null)
                {
                    game.GraphicsDevice.SetRenderTarget(null);
                    using var file = File.Create(Path.Combine(snapshots!, $"event-ui-{++shot:00}.png"));
                    target.SaveAsPng(file, target.Width, target.Height);
                }
                game.collectLabels = false;
                return game.labels.Select(l => l.Text).ToArray();
            }
            bool Shows(string[] shown, string text) => shown.Any(l => l.Contains(text, StringComparison.Ordinal));

            // F12: link packets reach the screen as they arrive, not with the 350 ms document refresh.
            var inbox = new LinkInbox();
            var link = new QueuedLink();
            inbox.Attach(link, called: false, watching: true);
            link.Messages.Enqueue(new() { TourneyWelcome = new() { Role = TourneyRole.None, Full = true } });
            if (!inbox.TryReceive(out var first) || first.TourneyWelcome == null) Fail("A link packet waited for the document refresh");
            long now = Environment.TickCount64;
            if (inbox.RetryDue(now) || !inbox.RetryDue(now + 15_001)) Fail("A refused watcher did not say hello again after 15 s");
            inbox.Attach(null, called: false, watching: false);
            if (inbox.TryReceive(out _)) Fail("A dropped link still delivered packets");

            // F22: arrows and symbols the pixel font lacks come from a fallback font, as SwiftUI's.
            var gameFont = File.ReadAllBytes(Path.Combine(game.assets, "KinbravaPixel-Regular.ttf"));
            if (FontFallback.Covers([gameFont], '→')) Fail("Kinbrava Pixel unexpectedly covers the arrow; the check is stale");
            if (!FontFallback.Covers([gameFont, .. FontFallback.Fonts], '→') || !FontFallback.Covers([gameFont, .. FontFallback.Fonts], '✎'))
                Fail("No fallback font covers → and ✎");

            // F27: the shared result, forfeit and correction lines, never raw match ids.
            game.page = Page.Tournament;
            const string match = "r1m0";
            var roster = JsonNode.Parse("""{"seats":[{"slot":0,"name":"Vex","heroClass":"mage","portraitId":"1"},{"slot":1,"name":"Mara","heroClass":"rogue","portraitId":"2"}]}""")!;
            game.ReceiveEvent(new() { TourneyWelcome = new() { MatchId = match, Role = TourneyRole.Fighter, Slot = 0 } }, roster);
            game.ReceiveEvent(new() { TourneyMatch = new() { MatchId = match, Phase = TourneyPhase.Live } }, roster);
            game.ReceiveEvent(new() { TourneyMatch = new() { MatchId = match, Phase = TourneyPhase.Finished, Outcome = new() { WinnerSlot = 0, End = TourneyEnd.Forfeit } } }, roster);
            if (game.outcome != "You win: Mara forfeited.") Fail("Forfeit win line: " + game.outcome);
            game.ReceiveEvent(new() { TourneyMatch = new() { MatchId = match, Phase = TourneyPhase.Finished, Outcome = new() { WinnerSlot = 1 } } }, roster);
            if (game.outcome != "You lost.") Fail("Loss line: " + game.outcome);
            roster["verdicts"] = JsonNode.Parse("""{"r1m0":{"status":"done","winner":1,"how":"FORFEIT","names":["Vex","Mara"]}}""");
            game.ApplyTournamentVerdict(roster);
            if (game.outcome != "This match went to Mara by forfeit.") Fail("Document forfeit line: " + game.outcome);
            game.DismissTournamentResult();
            game.currentMatch = "";
            var ladderView = JsonNode.Parse("""
                {"board":{"title":"PVP TOURNAMENT","countLine":"2 of 2"},"mine":{"state":"REGISTERED"},"correctionNotice":"The booth changed your last result: Mara beat Vex.",
                 "ladder":{"line":"Your next match: the final","rounds":[],"canWatch":true,
                   "up":{"matchId":"r2m0","live":false,"line":"Your match against Mara is next. Stay close to the booth."}}}
                """);
            game.checkView = ladderView;
            var shown = Render(game.DrawTournament);
            if (!Shows(shown, "YOU'RE UP") || !Shows(shown, "Stay close to the booth") || Shows(shown, "r2m0") || !Shows(shown, "Connecting to the host"))
                Fail("YOU'RE UP card: " + string.Join(" | ", shown));
            if (!Shows(shown, "The booth changed your last result")) Fail("The correction line is missing");
            if (game.buttons.All(b => b.Name != "WATCH")) Fail("The shared WATCH title is missing");

            // F29: the hero shelf stays during registration, and goes once the bracket started.
            game.checkView = JsonNode.Parse("""{"board":{"title":"PVP TOURNAMENT","countLine":"1 of 2"},"mine":{"line":"You're in.","canWithdraw":true},"format":"1v1"}""");
            shown = Render(game.DrawTournament);
            bool Shelf(string[] s) => Shows(s, "YOUR HEROES") || Shows(s, "Every adventure starts with a hero.");
            if (!Shelf(shown)) Fail("Registration hid the hero shelf");
            if (game.buttons.All(b => b.Name != "WITHDRAW")) Fail("The shared WITHDRAW title is missing");
            game.checkView = ladderView;
            if (Shelf(Render(game.DrawTournament))) Fail("A started bracket kept the hero shelf");

            // F10: WATCH latches until STOP WATCHING or Back, which go back to the ladder.
            game.ReceiveEvent(new() { TourneyWelcome = new() { MatchId = "r1m1", Role = TourneyRole.Spectator } }, roster);
            game.ReceiveEvent(new() { TourneyMatch = new() { MatchId = "r1m1", Phase = TourneyPhase.Live } }, roster);
            var state = new TourneyState { MatchId = "r1m1" };
            state.Heroes.Add(new TourneyHeroState { Slot = 0, Hp = 50, MaxHp = 50 });
            state.Heroes.Add(new TourneyHeroState { Slot = 1, Hp = 40, MaxHp = 50 });
            game.ReceiveEvent(new() { TourneyState = state }, roster);
            if (!game.spectating || game.duel == null) Fail("The watched duel did not start");
            Render(game.DrawTournament);
            var stop = game.buttons.SingleOrDefault(b => b.Name == "STOP WATCHING");
            if (stop.Press == null || stop.Box.Bottom > game.menuHeight) Fail("The watched duel has no STOP WATCHING");
            stop.Press();
            if (game.spectating || game.currentMatch != "" || game.duel != null || game.WatchingTournament) Fail("STOP WATCHING kept the watch");
            game.ReceiveEvent(new() { TourneyWelcome = new() { MatchId = "r1m1", Role = TourneyRole.Spectator } }, roster);
            Render(game.DrawTournament);
            if (game.buttons.All(b => b.Name != "STOP WATCHING")) Fail("The watch card has no STOP WATCHING");
            game.buttons.Single(b => b.Name == Word("stopWatchingLabel")).Press();
            if (game.spectating || game.page != Page.Tournament) Fail("Back while watching left the tournament page");
            game.checkView = null;

            // F23: leaderboard rows as Swift's StatsViews: grouped values, singular forms, when, gold #1 only.
            game.page = Page.Leaderboard;
            game.checkView = JsonNode.Parse("""
                {"teams":[{"difficulty":"normal","teams":[{"rank":1,"names":["Vex","Mara"],"score":1980,"playedAtMs":1765000000000,"tableLabel":"Table 4"}]}],
                 "damage":[{"rank":1,"name":"Vex","portraitId":3,"value":12345,"playedAtMs":1765000000000,"tableLabel":"Table 4","difficulty":"ditto_office"},
                           {"rank":2,"name":"Mara","portraitId":4,"value":980,"playedAtMs":1765000000000,"tableLabel":"","difficulty":"hard"}],
                 "arena":[{"rank":1,"name":"Kai","portraitId":5,"wins":1,"matches":1,"winPercent":100,"lastPlayedAtMs":1765000000000}]}
                """);
            shown = Render(game.DrawLeaderboard);
            game.StandardBack("Leaderboards");
            // A wide window: the leaderboard spans the window, its sections side by side (Swift's two-column board).
            {
                var teamsTitle = game.labels.First(l => l.Text == "TOP TEAMS · NORMAL").Box;
                var damageTitle = game.labels.First(l => l.Text == "TOP DAMAGE").Box;
                if (game.menuWidth < 900) Fail($"The check window is too narrow for the wide leaderboard: {game.menuWidth}");
                if (teamsTitle.X > 40) Fail($"The leaderboard does not use the window's width: first section at x {teamsTitle.X} of {game.menuWidth}");
                if (damageTitle.Y != teamsTitle.Y || damageTitle.X < game.menuWidth / 2 - 40)
                    Fail($"The wide leaderboard is not two columns: TOP TEAMS at {teamsTitle}, TOP DAMAGE at {damageTitle}");
            }
            foreach (var expected in new[] { "1,980", "12,345", "TOP TEAMS · NORMAL", "Vex · Mara", "1 match · 100% wins · last ", "Ditto Office", "EVENT)" })
                if (!Shows(shown, expected)) Fail($"Leaderboard is missing '{expected}': " + string.Join(" | ", shown));
            if (Shows(shown, "1 matches")) Fail("The leaderboard said '1 matches'");
            game.checkView = null;

            // F07: the booth bracket is Swift's sports bracket: tags, WIN, correction buttons, no round paging, scrolls above 16.
            var geometry = new BracketLayout([2, 1], new(220, 72), 56, 18);
            if (Math.Abs(geometry.Frames[1][0].MidY - (geometry.Frames[0][0].MidY + geometry.Frames[0][1].MidY) / 2) > .01f || geometry.Lines.Length != 2)
                Fail("The bracket geometry is not centred between its feeders");
            if (BracketLayout.Scale(32) != BracketLayout.MinScale || BracketLayout.Scale(16) != 1) Fail("Bracket scale per entrants");
            game.page = Page.Booth;
            var bracket = JsonNode.Parse("""
                {"people":{"p1":{"name":"Vex","portraitId":"portrait_01"},"p2":{"name":"Mara","portraitId":2},"p3":{"name":"Kai","portraitId":3},"p4":{"name":"Juno","portraitId":4}},
                 "corrections":{"r1m0":{"title":"Change Vex against Mara"}},
                 "ladder":{"rounds":[{"title":"ROUND 1","matches":[
                   {"id":"r1m0","a":"Vex","b":"Mara","winner":"A","sideA":["p1"],"sideB":["p2"]},
                   {"id":"r1m1","a":"Kai","b":"Juno","live":true,"tag":"LIVE","sideA":["p3"],"sideB":["p4"]}]},
                   {"title":"FINAL","matches":[{"id":"r2m0","a":"Vex","b":"Winner of Kai / Juno","sideA":["p1"],"sideB":[]}]}]}}
                """)!;
            shown = Render(() => game.DrawBracket(bracket, 40, 80, 900));
            if (!Shows(shown, "LIVE") || !Shows(shown, "WIN") || Shows(shown, "✎") || !Shows(shown, "FINAL"))
                Fail("Bracket cards: " + string.Join(" | ", shown));
            if (game.buttons.Any(b => b.Name.Contains("round", StringComparison.OrdinalIgnoreCase) && b.Name.Contains("Previous")) ||
                !game.buttons.Any(b => b.Name.Contains("Change Vex against Mara")))
                Fail("Bracket buttons: " + string.Join(" | ", game.buttons.Select(b => b.Name)));
            var big = new JsonArray();
            for (int r = 0, n = 16; n >= 1; r++, n /= 2)
            {
                var ms = new JsonArray();
                for (int i = 0; i < n; i++) ms.Add(new JsonObject { ["id"] = $"r{r + 1}m{i}", ["a"] = "A", ["b"] = "B" });
                big.Add(new JsonObject { ["title"] = n == 1 ? "FINAL" : $"ROUND {r + 1}", ["matches"] = ms });
            }
            Render(() => game.DrawBracket(new JsonObject { ["ladder"] = new JsonObject { ["rounds"] = big } }, 40, 80, 900));
            if (game.buttons.All(b => b.Name != "›")) Fail("A 32-entrant bracket does not scroll sideways");
            Console.WriteLine("Event screens: link packets, fallback glyphs, result and forfeit lines, YOU'RE UP, shelf, stop watching, leaderboard rows and booth bracket passed");
        }
        finally { folder.Delete(true); }
    }
}
