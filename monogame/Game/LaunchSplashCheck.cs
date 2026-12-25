using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Input;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    internal static void CheckSplash()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-splash-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        // These checks only draw and exercise input. Leave production Ditto credentials and stores out.
        var config = Path.Combine(folder.FullName, "ditto.properties");
        File.WriteAllText(config, "");
        Environment.SetEnvironmentVariable("RR_DITTO_PROPERTIES", config);
        Environment.SetEnvironmentVariable("DITTO_DATABASE_ID", null);
        Environment.SetEnvironmentVariable("RR_SPLASH", "1");
        try
        {
            using (var game = new DesktopGame(showSplash: true))
            {
                game.RunOneFrame();
                game.clock = 1;
                game.Draw(new GameTime());
                var skip = game.buttons.Single();
                if (!skip.Name.Contains("Skip intro", StringComparison.Ordinal) || skip.Box.Width != game.menuWidth ||
                    skip.Box.Height != game.menuHeight || game.splashGradient == null)
                    throw new InvalidDataException("Splash did not cover the game and replace its actions");
                if (!game.HandleSplashInput(1, new(Keys.Enter), default, default) ||
                    !game.HandleSplashInput(1.41, new(Keys.Enter), default, default) || game.splashVisible ||
                    !game.keyboard.IsKeyDown(Keys.Enter) || game.page != Page.Home)
                    throw new InvalidDataException("Skip input reached the menu or did not dismiss the splash");
                game.splashDismissAt = 2.4;
                game.splashVisible = true;
                game.HandleSplashInput(2.6, default, default, default);
                if (!game.splashVisible) throw new InvalidDataException("Splash ended before the fade");
                game.HandleSplashInput(2.81, default, default, default);
                if (game.splashVisible) throw new InvalidDataException("Timed splash stayed on screen");
            }
            Environment.SetEnvironmentVariable("RR_SPLASH", "0");
            using var skipped = new DesktopGame(showSplash: true);
            skipped.RunOneFrame();
            if (skipped.splashVisible || !skipped.buttons.Any(b => b.Name == "RAID W/HOST"))
                throw new InvalidDataException("RR_SPLASH=0 did not launch directly into the menu");
            skipped.reducedFx = false;
            skipped.clock = 1;
            skipped.Draw(new GameTime());
            var castle = skipped.castlePixels ?? throw new InvalidDataException("Missing title animation");
            var first = castle.ToArray();
            skipped.clock = 2;
            skipped.Draw(new GameTime());
            if (castle.SequenceEqual(first) || castle[50 * 432 + 124] != first[50 * 432 + 124])
                throw new InvalidDataException("Castle stopped or flagpole moved");
            skipped.reducedFx = true;
            skipped.clock = 3;
            var tick = skipped.castleTick;
            skipped.Draw(new GameTime());
            if (skipped.castleTick != tick) throw new InvalidDataException("Reduced menu kept drawing frames");
            Console.WriteLine("Cold-launch splash, focus/input isolation, skip, timing and RR_SPLASH=0 passed.");
        }
        finally { folder.Delete(true); }
    }
}
