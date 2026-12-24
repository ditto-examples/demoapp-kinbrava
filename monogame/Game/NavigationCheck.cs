using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    // A real screen transition with the previous store held open until the test releases it.
    sealed class HeldSession : Session
    {
        internal readonly TaskCompletionSource Closed = new(TaskCreationOptions.RunContinuationsAsynchronously);
        internal bool Closing { get; private set; }
        public override void Send(Envelope message) { }
        public override void Dispose() => throw new InvalidOperationException("Screen navigation blocked on Dispose");
        public override ValueTask DisposeAsync()
        {
            Closing = true;
            return new(Closed.Task);
        }
    }

    // The one Back control a top-level screen draws: Swift's chevron, top left, no BACK button on the right.
    Rectangle StandardBack(string screen)
    {
        var backs = buttons.Where(b => b.Name == BackName).ToArray();
        if (backs.Length != 1) throw new InvalidDataException($"{screen} drew {backs.Length} Back controls");
        var box = backs[0].Box;
        if (box.X > 20 || box.Y > 20 || box.Width != 40 || box.Height != 40)
            throw new InvalidDataException($"{screen}'s Back is not the 40×40 chevron at the top left: {box}");
        if (buttons.Any(b => b.Name is "Back" or "BACK"))
            throw new InvalidDataException($"{screen} still draws a BACK button");
        return box;
    }

    void CheckPracticeDrag()
    {
        void Press(string title)
        {
            Draw(new GameTime());
            buttons.Single(b => b.Name == title).Press();
        }
        void Drag(string name, string target)
        {
            Draw(new GameTime());
            pointer = buttons.Single(b => b.Name == name).Box.Center;
            if (!HandlePracticePointer(ButtonState.Released, ButtonState.Pressed))
                throw new InvalidDataException($"Could not pick up {name}");
            pointer = buttons.Single(b => b.Name == target).Box.Center;
            HandlePracticePointer(ButtonState.Pressed, ButtonState.Pressed);
            Draw(new GameTime());
            HandlePracticePointer(ButtonState.Pressed, ButtonState.Released);
        }
        OpenTutorial("");
        Press("Learn Raid");
        Drag("Cleave", "YOU / Warrior");
        Drag("Cleave", "Skeleton Archer");
        Drag("Shield Wall", "YOU / Warrior");
        Press("INTERRUPT");
        Press("Skip 4 seconds");
        Drag("Flame Brand", "Skeleton Archer");
        Drag("Shatter Strike", "Ghoul");
        Drag("Cleave", "Count Vharos");
        if (Text(tutorial, "title") != "VICTORY" || session != null)
            throw new InvalidDataException("Practice should finish without a session");
        Press("Play full Raid");
        Drag("Heal", "Bram / Bot");
        if (tutorial["tick"] == null || (int)tutorial["fight"]!["ally"]!["meter"]! != 100)
            throw new InvalidDataException("Healing Bram should start the Raid clock");
        Drag("Smite", "Werewolf");
        Press("Class guide");
        Press(TutorialBackName);
        if (page != Page.Tutorial || Text(tutorial, "title") != "TUTORIAL")
            throw new InvalidDataException("Class guide should return to the Tutorial options");
        Draw(new GameTime());
        StandardBack("Tutorial");
        Press("Learn 1v1 PvP");
        Drag("Firebolt", "Pip / Rogue bot");
        Drag("Mana Shield", Text(tutorial["rows"]![2]![0], "label"));
        for (int i = 0; i < 4; ++i) OpenTutorial(Text(tutorial, "tick"));
        Drag("Frost Lance", "Pip / Rogue bot");
        if (session != null || tutorial["tick"] == null || (int)tutorial["fight"]!["power"]! != 1)
            throw new InvalidDataException("Arena practice should reach a local duel");
        Press("Restart");
        Press("Class guide");
        if (!Text(tutorial, "title").Contains("Mage")) throw new InvalidDataException("Wrong duel class guide");
        Press(TutorialBackName);
        Press("Practice 1v1 PvP");
        Press("Warrior");
        Press("Cleric");
        for (int i = 0; i < 6; ++i) OpenTutorial(Text(tutorial, "tick"));
        var attack = tutorial["rows"]![1]!.AsArray().First(face => face!["drops"]!["enemy"] != null);
        int remaining = (int)tutorial["fight"]!["power"]! - int.Parse(Text(attack, "detail"));
        Drag(Text(attack, "label"), "Pip / Cleric bot");
        if (session != null || (int)tutorial["fight"]!["power"]! != remaining)
            throw new InvalidDataException("Arena practice should allow a free opening cast");
        Press("New matchup");
        if (Text(tutorial, "prompt") != "Choose your class") throw new InvalidDataException("Missing class picker");
        Console.WriteLine("Learn and Practice 1v1 PvP passed, including class selection, casting and rematch setup.");
        Home();
        Console.WriteLine("Practice Raid: missed drop, boss, victory, bot heal and class guide passed.");
    }

    internal static void CheckNavigation()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-navigation-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        Environment.SetEnvironmentVariable("RR_SPLASH", "0");
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            game.CheckPracticeDrag();
            var previous = new HeldSession();
            var replacement = new HeldSession();
            bool obsoleteOpened = false;
            try
            {
                game.session = previous;
                game.Start(Page.Arena, () => { obsoleteOpened = true; return replacement; });
                game.Draw(new GameTime());
                if (!previous.Closing || obsoleteOpened || game.buttons.All(b => b.Name != BackName))
                    throw new InvalidDataException("Leaving a store did not draw a cancellable transition");
                var arenaBack = game.StandardBack("Arena");
                game.buttons.Single(b => b.Name == BackName).Press();
                game.Start(Page.Mesh, () => replacement);
                game.CompleteNavigation();
                if (game.session != null) throw new InvalidDataException("Two screens opened the same store");
                previous.Closed.SetResult();
                if (!SpinWait.SpinUntil(() => game.shutdown.Drained.IsCompleted, TimeSpan.FromSeconds(15)))
                    throw new TimeoutException("Previous store did not close");
                game.CompleteNavigation();
                if (obsoleteOpened || game.session != replacement || game.page != Page.Mesh)
                    throw new InvalidDataException("A superseded page reopened after a delayed shutdown");
                // Raid w/Host and Arena share one way back, as Swift's PlayerView header: the gold chevron, top left.
                game.page = Page.Join; game.session = null;
                game.Draw(new GameTime());
                var raidBack = game.StandardBack("Raid w/Host");
                if (raidBack != arenaBack) throw new InvalidDataException($"Back sits at {raidBack} on Raid w/Host but {arenaBack} on Arena");
            }
            finally
            {
                previous.Closed.TrySetResult();
                replacement.Closed.TrySetResult();
            }
            Console.WriteLine("Navigation drew and handled Back during a delayed shutdown, then opened only the latest store owner.");
        }
        finally { folder.Delete(true); }
    }
}
