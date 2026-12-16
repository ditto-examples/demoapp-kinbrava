using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    // A seat at a live table, as MeshSession and ArenaSession report it, without a network.
    sealed class SeatedRecorder : Session
    {
        internal readonly List<Envelope> Sent = [];
        internal bool Seated = true;
        internal override bool HoldsSeat => Seated;
        public override void Send(Envelope message) => Sent.Add(message);
        public override void Dispose() { }
    }

    internal static void CheckRaidFight()
    {
        var directory = Directory.CreateTempSubdirectory("kinbrava-raid-fight-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", directory.FullName);
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        Environment.SetEnvironmentVariable("RR_SPLASH", "0");
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            var seat = new SeatedRecorder();
            game.Start(Page.Raid, () => seat);
            if (!SpinWait.SpinUntil(() => game.shutdown.Drained.IsCompleted, TimeSpan.FromSeconds(15)))
                throw new TimeoutException("Could not release the menu store for the Raid fight check");
            game.CompleteNavigation();
            void Require(bool ok, string description)
            {
                if (!ok) throw new InvalidDataException(description);
            }
            bool HasLabel(string text) => game.labels.Any(label => label.Text == text);
            void Frame()
            {
                game.nextAccess = 0;
                game.Draw(new GameTime());
            }
            void Size(int w, int h)
            {
                game.graphics.PreferredBackBufferWidth = w;
                game.graphics.PreferredBackBufferHeight = h;
                game.graphics.ApplyChanges();
            }
            HeroState Me(HeroLife life) => new() { Slot = 0, Name = "Mira", HeroClass = HeroClass.Cleric, Hp = 80, MaxHp = 100, Life = life };
            State Fight(HeroLife life) => new()
            {
                Score = 8202, RoomMsLeft = 65000, InterruptReady = true, YourPowerTenths = 45,
                Hand = { 101, 104, 105, 202 }, Belt = { 601 },
                Monsters = { new MonsterState { Id = 311, HpPct = 70, Ability = 701, AbilityMs = 2400, AbilityWindupMs = 3000, AbilityTarget = 1 } },
                Heroes = { Me(life), new HeroState { Slot = 1, Name = "Vex", HeroClass = HeroClass.Mage, Hp = 50, MaxHp = 90, Life = HeroLife.Up } }
            };
            // RR_CHECK_SHOTS=<dir>: also save each checked screen as a PNG (the screen may be locked).
            void Shot(string name)
            {
                if (Environment.GetEnvironmentVariable("RR_CHECK_SHOTS") is not { Length: > 0 } folder) return;
                var device = game.GraphicsDevice;
                using var target = new Microsoft.Xna.Framework.Graphics.RenderTarget2D(device, device.PresentationParameters.BackBufferWidth, device.PresentationParameters.BackBufferHeight);
                device.SetRenderTarget(target);
                Frame();
                device.SetRenderTarget(null);
                using var file = File.Create(Path.Combine(folder, name + ".png"));
                target.SaveAsPng(file, target.Width, target.Height);
            }
            game.Receive(new() { Welcome = new() { Slot = 0, PlayerCount = 2 } });
            game.Receive(new() { Phase = new() { Phase = Phase.Room, RoomIndex = 1, RoomCount = 3, RoomKind = RoomKind.Elite, Difficulty = Difficulty.Normal, RunId = "run" } });
            game.Receive(new() { State = Fight(HeroLife.Up) });
            game.Receive(new() { Targeted = new() { MonsterIndex = 0, Damage = 1234 } });
            foreach (var (w, h, wide) in new[] { (420, 760, false), (1440, 900, true) })
            {
                Size(w, h);
                Frame();
                Shot($"fight-{w}x{h}");
                Require(HasLabel("ROOM 2/3 · ELITE · NORMAL") && HasLabel("SCORE 8,202") && HasLabel("1:05"),
                    $"Missing the room header's room, score or clock at {w}×{h}");
                Require(game.labels.Any(l => l.Text == "CHARGE ON YOU"), $"Missing the telegraph banner at {w}×{h}");
                Require(game.buttons.Any(b => b.Name == "INTERRUPT"), $"Missing INTERRUPT at {w}×{h}");
                Require(game.buttons.Any(b => b.Name.StartsWith("Vex,")) && game.buttons.Any(b => b.Name.StartsWith("You,"))
                    && !game.buttons.Any(b => b.Name.StartsWith("Mira,")), $"The party must show only the others and a You card at {w}×{h}");
                Require(game.buttons.Any(b => b.Name == "Health Potion"), $"Missing the belt potion at {w}×{h}");
                Require(game.buttons.All(b => b.Name != BackName) && game.FighterLocked, $"Back must not leave a seated Raid fight at {w}×{h}");
                var interrupt = game.buttons.Single(b => b.Name == "INTERRUPT").Box;
                Require(wide == (game.raidStage.Right < interrupt.Left), $"Wrong fight layout at {w}×{h}");
                Require(game.buttons.All(b => b.Box.Bottom <= game.menuHeight && b.Box.Top >= 0), $"A fight control is off screen at {w}×{h}");
            }
            game.buttons.Single(b => b.Name == "INTERRUPT").Press();
            Require(seat.Sent.Count == 1 && seat.Sent[0].Cast is { CardId: var card, Target.MonsterIndex: 0 } && card == game.catalog.Interrupt,
                "INTERRUPT must cast the run's Interrupt on the winding-up monster");
            game.Receive(new() { CastResult = new() { CastId = seat.Sent[0].Cast.CastId, Outcome = CastOutcome.Ok } });
            game.Receive(new() { State = Fight(HeroLife.Up) });
            game.selected = 0;
            game.raidTargeted = null;
            var state = Fight(HeroLife.Up);
            state.Monsters[0].Ability = 0;
            game.Receive(new() { State = state });
            Frame();
            Require(HasLabel("INTERRUPTED! The ability is cancelled"), "The cast result must show in the Message card");
            game.buttons.Single(b => b.Name.StartsWith("Shield Wall")).Press();
            Frame();
            game.buttons.Single(b => b.Name.StartsWith("You,")).Press();
            Require(seat.Sent[^1].Cast is { CardId: 104, Target: null }, "A self card tapped onto the You card goes on yourself");
            game.Receive(new() { Hurt = new() { MonsterIndex = 0, Damage = 1500 } });
            Frame();
            Require(HasLabel("Hit! -1,500"), "A hit must read as on Swift with grouped damage");
            game.Receive(new() { State = Fight(HeroLife.Dead) });
            Frame();
            Shot("dead");
            Require(game.buttons.Any(b => b.Name == "WATCH") && game.buttons.Any(b => b.Name == "LEAVE")
                && game.buttons.All(b => !b.Name.StartsWith("Cleave")) && HasLabel("YOU DIED"), "A dead hero gets the YOU DIED panel, not the hand");
            game.buttons.Single(b => b.Name == "WATCH").Press();
            Frame();
            Require(game.buttons.All(b => b.Name != "LEAVE") && game.FighterLocked, "WATCH keeps watching the raid");
            seat.Seated = false;
            Require(!game.FighterLocked, "A table that is gone must not trap the player");
            seat.Seated = true;
            // The peer Arena: Back is off while a match waits, counts down or is live, back once it has a result.
            game.page = Page.Arena;
            Require(game.FighterLocked, "Back must not leave an Arena match");
            game.outcome = "Victory";
            Require(!game.FighterLocked, "The Arena result leads back");
            game.outcome = "";
            game.page = Page.Raid;
            // The host: NEW CODE and END RAID ask first; each bot keeps the skill it was added with.
            game.Start(Page.Raid, () => new RaidTable(game.profile, Path.Combine(directory.FullName, "host")));
            if (!SpinWait.SpinUntil(() => game.shutdown.Drained.IsCompleted, TimeSpan.FromSeconds(15)))
                throw new TimeoutException("Could not release the player seat for the host check");
            game.CompleteNavigation();
            var table = (RaidTable)game.session!;
            void Press(string name)
            {
                Frame();
                var hit = game.buttons.LastOrDefault(b => b.Name == name);
                Require(hit.Press != null, $"Missing {name} on the host");
                hit.Press();
            }
            string code = table.Code;
            Press("New code");
            Frame();
            Require(game.buttons.All(b => b.Name != "Start Raid") && table.Code == code, "NEW CODE must ask before changing the code");
            Press("Cancel");
            Require(table.Code == code, "Cancel keeps the join code");
            Press("New code");
            Press("New join code");
            Require(table.Code != code && table.Code.Length == 4, "NEW CODE must make a new 4-letter code");
            Press("Bot skill · good");
            Press("+ Warrior");
            Press("Bot skill · expert");
            Press("+ Mage");
            Require(table.BotSkills.SequenceEqual(["expert", "casual"]), "Each host bot keeps the skill it was added with");
            Press("Start Raid");
            Require(SpinWait.SpinUntil(() =>
            {
                table.Poll();
                while (table.Messages.TryDequeue(out var message)) game.Receive(message);
                return game.raid?.Monsters.Count > 0;
            }, TimeSpan.FromSeconds(15)), "The host room did not start");
            Frame();
            Require(game.labels.Any(l => l.Text.StartsWith("SCORE ")) && game.labels.Any(l => l.Text.StartsWith("ROOM 1/")) && game.FighterLocked,
                "The host scene must show the room, clock and score, and Back must not leave a live table");
            Press("End Raid");
            Frame();
            Require(table.Playing && game.buttons.Any(b => b.Name == "End raid"), "END RAID must ask first");
            Press("Cancel");
            Require(table.Playing, "Cancel keeps the raid going");
            Shot("host");
            Console.WriteLine("Raid fight header, clock, score, Message card, telegraph INTERRUPT, party, You card, belt, YOU DIED and the seated Back guard passed.");
        }
        finally { directory.Delete(true); }
    }
}
