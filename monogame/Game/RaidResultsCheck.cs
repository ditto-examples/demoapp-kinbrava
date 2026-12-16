using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    sealed class RaidAnswerRecorder : Session
    {
        internal readonly List<Envelope> Sent = [];
        public override void Send(Envelope message) => Sent.Add(message);
        public override void Dispose() { }
    }

    internal static void CheckRaidResults()
    {
        var directory = Directory.CreateTempSubdirectory("kinbrava-raid-results-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", directory.FullName);
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        Environment.SetEnvironmentVariable("RR_SPLASH", "0");
        // A German Mac groups with "." under the current culture; the shared rule always reads 8,202.
        var culture = System.Globalization.CultureInfo.CurrentCulture;
        System.Globalization.CultureInfo.CurrentCulture = new("de-DE");
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            var answers = new RaidAnswerRecorder();
            game.Start(Page.Raid, () => answers);
            if (!SpinWait.SpinUntil(() => game.shutdown.Drained.IsCompleted, TimeSpan.FromSeconds(15)))
                throw new TimeoutException("Could not release the menu store for the Raid UI check");
            game.CompleteNavigation();
            game.graphics.PreferredBackBufferWidth = 420;
            game.graphics.PreferredBackBufferHeight = 660;
            game.graphics.ApplyChanges();
            void Frame()
            {
                game.nextAccess = 0;
                game.Draw(new GameTime());
            }
            void Require(bool ok, string description)
            {
                if (!ok) throw new InvalidDataException(description);
            }
            bool HasLabel(string text) => game.labels.Any(label => label.Text == text);
            game.Receive(new() { Phase = new() { Phase = Phase.Room, RunId = "test-run" } });
            game.Receive(new() { State = new() { Heroes = {
                new HeroState { Slot = 0, Name = "Mira", HeroClass = HeroClass.Cleric },
                new HeroState { Slot = 1, Name = "Vex", HeroClass = HeroClass.Mage } } } });
            var board = new RoomResults { RoomIndex = 0, RoomCount = 3, Ready = 0, Needed = 1, MsLeft = 30000,
                RoomPoints = 1200, Score = 8202, RoomMs = 65000, Combos = 3,
                Heroes = { new HeroResult { Slot = 0, Room = new() { Damage = 8202 }, Run = new() { Damage = 99 } },
                    new HeroResult { Slot = 1, Away = true, Room = new(), Run = new() } } };
            game.Receive(new() { CatchPrompt = new() { CatchId = 7, FromSlot = 0, WindowMs = 1000 } });
            Frame();
            Require(game.buttons.Any(b => b.Name == "Heal from Mira"), "Missing combat catch");
            game.Receive(new() { RoomResults = board });
            Frame();
            Require(game.buttons.Any(b => b.Name == "Heal from Mira") && HasLabel("AWAY") && HasLabel("8,202"), "Missing result catch, away or room damage");
            Require(HasLabel("+1,200 POINTS · SCORE 8,202") && HasLabel("ROOM TIME 1:05 · COMBOS 3"),
                "Room results must use the shared grouped numbers and the Swift wording");
            game.AnswerCatch(7, game.catchStart + 600);
            game.AnswerCatch(7, game.catchStart + 1100);
            Require(answers.Sent.Count == 1 && answers.Sent[0].CatchResult is { Success: true, Accuracy: 1 }, "Perfect catch must land once at 60%");
            game.Receive(new() { CatchPrompt = new() { CatchId = 8, WindowMs = 1000 } });
            game.AnswerCatch(8, game.catchStart + 1000);
            Require(answers.Sent[^1].CatchResult is { Success: false, Accuracy: 0 }, "Late catch must miss");
            game.Receive(new() { CatchPrompt = new() { CatchId = 9, WindowMs = 1 } });
            game.catchStart = Environment.TickCount64 - 2;
            game.Update(new GameTime());
            Require(answers.Sent[^1].CatchResult is { CatchId: 9, Success: false }, "Expired heal must send a miss");
            board.Heroes[0].Continued = true;
            Frame();
            Require(HasLabel("WAITING FOR OTHERS…") && game.buttons.All(b => b.Name != "Continue"), "Continue must stop on acknowledgement");
            board.LastRoom = true;
            game.Receive(new() { RoomResults = board });
            game.Receive(new() { Phase = new() { Phase = Phase.Results, Outcome = RaidOutcome.Victory, RunId = "test-run", Score = 250 } });
            Frame();
            Require(HasLabel("VICTORY · WHOLE RUN") && HasLabel("99") && !HasLabel("8,202") && HasLabel("RUN TIME 0:00 · COMBOS 0") && game.buttons.Any(b => b.Name == "Leave"),
                "Final results must preserve whole-run totals after VICTORY");
            using var room = new RaidRoom(1234);
            room.Call(new { op = "addPlayer", id = "p1", classId = "cleric", nowMs = 0 });
            room.Call(new { op = "startRoom", nowMs = 0, roomKind = (string?)null });
            room.Call(new { op = "clearRoomForTest", nowMs = 5 });
            Require((bool?)room.Call(new { op = "hostContinue", roomIndex = 1, nowMs = 10 }) == false &&
                    (bool?)room.Call(new { op = "hostContinue", roomIndex = 0, nowMs = 10 }) == true &&
                    (bool?)room.Call(new { op = "tick", nowMs = 11 }) == true, "Host must advance only the displayed room");
            Console.WriteLine("Raid result render, room/run totals, readiness, timed catches, expiry, final board retention and staff force-continue passed.");
        }
        finally { System.Globalization.CultureInfo.CurrentCulture = culture; directory.Delete(true); }
    }
}
