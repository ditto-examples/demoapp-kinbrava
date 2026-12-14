using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    // Graphical: the window's minimum size and the main menu's single centred column on a landscape window.
    internal static void CheckShellWindow()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-shell-window-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        Environment.SetEnvironmentVariable("RR_SPLASH", "0");
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            var (minWidth, minHeight) = DesktopDisplay.MinimumWindowSize(game.Window.Handle);
            if (minWidth < MinWindowWidth || minHeight < MinWindowHeight)
                throw new InvalidDataException($"Minimum window size {minWidth}×{minHeight}, expected at least {MinWindowWidth}×{MinWindowHeight}");
            game.Home();
            foreach (var (width, height) in new[] { (1651, 913), (1180, 820), (2560, 1440) })
            {
                game.graphics.PreferredBackBufferWidth = width;
                game.graphics.PreferredBackBufferHeight = height;
                game.graphics.ApplyChanges();
                using var surface = new RenderTarget2D(game.GraphicsDevice, width, height);
                game.GraphicsDevice.SetRenderTarget(surface);
                try
                {
                    game.Draw(new GameTime());
                    var rows = game.buttons.Where(b => b.Name is "RAID W/HOST" or "SETTINGS" or "PRESENCE VIEWER").ToArray();
                    if (rows.Length != 3 || rows.Any(r => Math.Abs(r.Box.Center.X - game.menuWidth / 2) > 1) || rows.Any(r => r.Box.Width > 340))
                        throw new InvalidDataException($"The main menu at {width}×{height} is not one centred column of buttons at most 340 wide");
                }
                finally { game.GraphicsDevice.SetRenderTarget(null); }
            }
            Console.WriteLine($"Minimum window {minWidth}×{minHeight}; the main menu is one centred column on landscape windows.");
        }
        finally { folder.Delete(true); }
    }
}
