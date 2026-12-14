using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Runeraid.V1;

namespace RuneRaid;

// The duel says what Swift's DuelScene says: the Message card, the arena's name and clock, HP numbers with status, the
// WEAK line, "(you)", the team captions, the power gauge and hero names (never a class id); and the Arena result shows
// both HPs, the prize code and Back to the lobby. RR_CHECK_SHOTS=<dir> also saves each screen as a PNG.
internal sealed partial class DesktopGame
{
    internal static void CheckDuelLook()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-duel-look-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        var config = Path.Combine(folder.FullName, "ditto.properties");
        File.WriteAllText(config, "");
        Environment.SetEnvironmentVariable("RR_DITTO_PROPERTIES", config);
        Environment.SetEnvironmentVariable("DITTO_DATABASE_ID", null);
        string? shots = Environment.GetEnvironmentVariable("RR_CHECK_SHOTS");
        try
        {
            using var game = new DesktopGame();
            // Without vsync a present never waits for a display link, so the check also runs while the Mac is locked.
            game.graphics.SynchronizeWithVerticalRetrace = false;
            game.RunOneFrame();
            game.Home();
            game.profile.Name = "Freya";
            game.graphics.PreferredBackBufferWidth = 1180;
            game.graphics.PreferredBackBufferHeight = 820;
            game.graphics.ApplyChanges();
            List<string> Render(string name)
            {
                using var surface = new RenderTarget2D(game.GraphicsDevice, game.GraphicsDevice.Viewport.Width, game.GraphicsDevice.Viewport.Height);
                game.GraphicsDevice.SetRenderTarget(surface);
                try
                {
                    game.nextAccess = 0;
                    game.Draw(new GameTime());
                }
                finally { game.GraphicsDevice.SetRenderTarget(null); }
                if (shots != null)
                {
                    Directory.CreateDirectory(shots);
                    using var file = File.Create(Path.Combine(shots, name + ".png"));
                    surface.SaveAsPng(file, surface.Width, surface.Height);
                }
                return game.labels.Select(l => l.Text).Concat(game.duelWords).Concat(game.buttons.Select(b => b.Name)).ToList();
            }
            void Expect(List<string> words, string want, string screen)
            {
                if (!words.Any(w => w.Contains(want, StringComparison.Ordinal)))
                    throw new InvalidDataException($"{screen}: expected \"{want}\" among: {string.Join(" | ", words.Distinct())}");
            }
            void Never(List<string> words, string unwanted, string screen)
            {
                if (words.Any(w => w == unwanted)) throw new InvalidDataException($"{screen}: unexpected \"{unwanted}\"");
            }

            // 1v1: my practice duel against a Rogue whose poison weakness glows.
            game.page = Page.Duel;
            game.stageId = "lava_bridge";
            game.classes = ["mage", "rogue"];
            game.names = []; game.portraits = [];
            game.duel = new TourneyState { Hand = { 201, 202, 203, 205 }, MsLeft = 140_000, PowerMilli = 4400 };
            game.duel.Heroes.Add(new TourneyHeroState { Slot = 0, Hp = 250, MaxHp = 300, Weakness = "fire" });
            game.duel.Heroes.Add(new TourneyHeroState { Slot = 1, Hp = 160, MaxHp = 300, Weakness = "poison", Glowing = true, Shielded = true });
            game.Receive(new() { TourneyHit = new() { CasterSlot = 1, TargetSlot = 0, CardId = 501, Damage = 12 } });
            var one = Render("duel-1v1");
            foreach (var want in new[] { "LAVA BRIDGE", "2:20", "WEAK: POISON ×3", "160 / 300 HP", "250 / 300 HP", "Freya (you)",
                "Rogue · SHIELDED", "Drag a card onto Rogue", "Rogue hit you with Backstab: 12", "4 / 10" })
                Expect(one, want, "1v1");
            Never(one, "rogue", "1v1");

            // 2v2: the other team on top with its name, my partner and me below with ours.
            game.ResetDuelInput();
            game.classes = ["mage", "cleric", "rogue", "warrior"];
            game.duel = new TourneyState { Hand = { 201, 202, 203, 205 }, MsLeft = 100_000, PowerMilli = 2000 };
            for (uint i = 0; i < 4; i++)
                game.duel.Heroes.Add(new TourneyHeroState { Slot = i, Hp = 100, MaxHp = 120, Weakness = "ice", KnockedOut = i == 3 });
            var two = Render("duel-2v2");
            foreach (var want in new[] { "Rogue & Warrior", "Freya & Cleric", "Freya (you)", "100 / 120 HP", "KNOCKED OUT",
                "no weakness showing", "Drag a card onto Rogue & Warrior" })
                Expect(two, want, "2v2");

            // A tournament fight counting down: the duel's column with the arena's name and "Starting in 3".
            game.ResetDuelInput();
            game.page = Page.Tournament;
            game.currentMatch = "r1m0";
            game.tournamentPhase = TourneyPhase.Countdown;
            game.countdownEndsAt = Environment.TickCount64 + 2500;
            game.duel = null;
            game.classes = ["mage", "rogue"];
            game.names = ["Freya", "Vex"];
            var countdown = Render("tourney-countdown");
            foreach (var want in new[] { "Lava Bridge", "Starting in 3", "LAVA BRIDGE" }) Expect(countdown, want, "Countdown");
            game.currentMatch = "";
            game.tournamentPhase = TourneyPhase.Unspecified;

            // The Arena result: both HPs, the prize code and Back to the lobby.
            game.ResetDuelInput();
            using (var arena = new ArenaSession(game.profile, Path.Combine(folder.FullName, "arena")))
            {
                game.session = arena;
                game.page = Page.Arena;
                arena.Opponent = new("Rook", "warrior", 3);
                arena.ResultPrize = new(new PrizeCode("ABCD", "RR-7K2M-9QXT", "hash", game.profile.HeroId), true, true, "");
                game.duel = new TourneyState { MsLeft = 0 };
                game.duel.Heroes.Add(new TourneyHeroState { Slot = 0, Hp = 160, MaxHp = 300 });
                game.duel.Heroes.Add(new TourneyHeroState { Slot = 1, Hp = 0, MaxHp = 250, KnockedOut = true });
                game.outcome = "Victory";
                var result = Render("arena-result");
                foreach (var want in new[] { "VICTORY", "You 160/300 HP · Rook 0/250 HP", "RR-7K2M-9QXT", "SAVE THIS CODE TO CLAIM A PRIZE", "Back to the lobby" })
                    Expect(result, want, "Arena result");
                Never(result, "Return to menu", "Arena result");
                game.session = null;
            }
            Console.WriteLine("Duel message card, arena name and clock, HP and WEAK lines, (you), team captions, power gauge and Arena result passed.");
        }
        finally { folder.Delete(true); }
    }
}
