using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    sealed class DuelInputRecorder : Session
    {
        internal readonly List<TourneyCast> Casts = [];
        public override void Send(Envelope message)
        {
            if (message.TourneyCast is { } cast) Casts.Add(cast);
        }
        public override void Dispose() { }
    }

    internal static void CheckDuelInput()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-duel-input-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        // These checks only draw and exercise input. Leave production Ditto credentials and stores out.
        var config = Path.Combine(folder.FullName, "ditto.properties");
        File.WriteAllText(config, "");
        Environment.SetEnvironmentVariable("RR_DITTO_PROPERTIES", config);
        Environment.SetEnvironmentVariable("DITTO_DATABASE_ID", null);
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            game.Home();
            var wire = new DuelInputRecorder();
            game.session = wire;
            game.page = Page.Duel;
            double now = 1;
            void Setup(int count)
            {
                game.ResetDuelInput();
                game.classes = count == 4 ? ["mage", "cleric", "rogue", "warrior"] : ["mage", "cleric"];
                game.duel = new TourneyState { PowerMilli = 6000, Hand = { 201, 105, 404, 406 } };
                for (uint i = 0; i < count; i++)
                    game.duel.Heroes.Add(new TourneyHeroState { Slot = i, Hp = 100, MaxHp = 100 });
                game.Draw(new GameTime());
            }
            Point Card(uint id) => game.duelCards.Single(c => c.Card == id).Box.Center;
            void Gesture(Point start, Point end, double duration)
            {
                if (!game.HandleDuelPointer(start, ButtonState.Released, ButtonState.Pressed, now))
                    throw new InvalidDataException("The duel did not capture the press");
                game.HandleDuelPointer(end, ButtonState.Pressed, ButtonState.Pressed, now + duration);
                game.HandleDuelPointer(end, ButtonState.Pressed, ButtonState.Released, now + duration + .001);
                now += duration + 1;
            }
            void Tap(uint id) => Gesture(Card(id), Card(id), .05);
            void Expect(uint id, uint target)
            {
                if (wire.Casts.Count != 1 || wire.Casts[0].CardId != id || wire.Casts[0].TargetSlot != target)
                    throw new InvalidDataException($"Expected one cast of {id} to seat {target}");
                wire.Casts.Clear();
            }
            void Quiet()
            {
                if (wire.Casts.Count != 0) throw new InvalidDataException("An invalid or unfinished gesture sent a cast");
            }

            Setup(2);
            Tap(201);
            if (game.selected != 201) throw new InvalidDataException("1v1 tap did not pick card");
            Tap(201);
            if (game.selected != 0) throw new InvalidDataException("1v1 second tap did not put card down");
            Quiet();
            Tap(201);
            var enemy = game.heroTiles[1].Center;
            Gesture(enemy, enemy, .03);
            Expect(201, 1);
            Gesture(Card(201), Card(201) + new Point(12, 0), .10);
            Quiet();
            Gesture(Card(201), Card(201) + new Point(0, -38), .018);
            Expect(201, 1);
            Gesture(Card(201), Card(201) + new Point(0, -94), .7);
            Expect(201, 1);

            Setup(4);
            Gesture(Card(201), game.heroTiles[3].Center, .6);
            Expect(201, 3);
            Tap(201);
            Expect(201, 3);
            game.duel!.Heroes[3].KnockedOut = true;
            Tap(201);
            Expect(201, 2);
            Tap(105);
            Expect(105, 1);
            Tap(404);
            Expect(404, 0);
            Gesture(Card(404), game.heroTiles[1].Center, .6);
            Expect(404, 1);
            Gesture(Card(201), game.heroTiles[1].Center, .6);
            Tap(406);
            Quiet();
            game.duel.Heroes[1].KnockedOut = true;
            Tap(406);
            Expect(406, 1);
            Tap(105);
            Quiet();

            // The card flight (cpp/fx cardFlies): my tapped cast flies once its hit comes back; a drag-released one doesn't.
            Setup(4);
            game.fx.Configure(false);
            Tap(201);
            Expect(201, 2);
            game.Receive(new Envelope { TourneyHit = new TourneyHit { CasterSlot = 0, TargetSlot = 2, CardId = 201, Damage = 5 } });
            if (game.fx.Flying != 1) throw new InvalidDataException("A tapped cast's card did not fly");
            game.Draw(new GameTime());
            game.fx.Step(.3f);
            if (game.fx.Flying != 0) throw new InvalidDataException("A card flight outlived its 240 ms");
            Gesture(Card(201), game.heroTiles[3].Center, .6);
            Expect(201, 3);
            game.Receive(new Envelope { TourneyHit = new TourneyHit { CasterSlot = 0, TargetSlot = 3, CardId = 201, Damage = 5 } });
            if (game.fx.Flying != 0) throw new InvalidDataException("A drag-released cast's card flew");
            game.Receive(new Envelope { TourneyHit = new TourneyHit { CasterSlot = 2, TargetSlot = 0, CardId = 105, Damage = 5 } });
            if (game.fx.Flying != 0) throw new InvalidDataException("An opponent's cast flew");
            // The drag mark outlives the bolt origin's 600 ms: a drag-released cast whose hit comes back at 800 ms doesn't fly.
            long clock = 10_000;
            game.duelNow = () => clock;
            Gesture(Card(201), game.heroTiles[2].Center, .6);
            Expect(201, 2);
            clock += 800;
            game.Receive(new Envelope { TourneyHit = new TourneyHit { CasterSlot = 0, TargetSlot = 2, CardId = 201, Damage = 5 } });
            if (game.fx.Flying != 0) throw new InvalidDataException("A drag-released cast flew when its hit came back at 800 ms");
            // An "all" card's two hits in two frames: one flight (the same cast within 100 ms).
            clock += 500;
            Tap(201);
            Expect(201, 2);
            game.Receive(new Envelope { TourneyHit = new TourneyHit { CasterSlot = 0, TargetSlot = 2, CardId = 201, Damage = 5 } });
            game.fx.Step(.016f);
            clock += 16;
            game.Receive(new Envelope { TourneyHit = new TourneyHit { CasterSlot = 0, TargetSlot = 3, CardId = 201, Damage = 5 } });
            if (game.fx.Flying != 1) throw new InvalidDataException($"An all card's second hit flew again ({game.fx.Flying})");
            game.fx.Step(.3f);
            game.duelNow = static () => Environment.TickCount64;
            game.fx.Configure(game.reducedFx);

            game.page = Page.Tournament;
            game.spectating = true;
            if (game.HandleDuelPointer(Card(201), ButtonState.Released, ButtonState.Pressed, now))
                throw new InvalidDataException("Spectator captured duel input");
            Quiet();
            Console.WriteLine("Duel tap, toggle, drop, flick, target memory, support/revive, card flight and spectator checks passed.");
        }
        finally { folder.Delete(true); }
    }
}
