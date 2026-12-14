using Microsoft.Xna.Framework;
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
