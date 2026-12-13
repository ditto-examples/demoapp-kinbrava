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
                if (!previous.Closing || obsoleteOpened || game.buttons.All(b => b.Name != "Back"))
                    throw new InvalidDataException("Leaving a store did not draw a cancellable transition");
                game.buttons.Single(b => b.Name == "Back").Press();
                game.Start(Page.Mesh, () => replacement);
                game.CompleteNavigation();
                if (game.session != null) throw new InvalidDataException("Two screens opened the same store");
                previous.Closed.SetResult();
                if (!SpinWait.SpinUntil(() => game.shutdown.Drained.IsCompleted, TimeSpan.FromSeconds(15)))
                    throw new TimeoutException("Previous store did not close");
                game.CompleteNavigation();
                if (obsoleteOpened || game.session != replacement || game.page != Page.Mesh)
                    throw new InvalidDataException("A superseded page reopened after a delayed shutdown");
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
