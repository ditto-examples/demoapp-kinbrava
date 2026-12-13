using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    internal static void CheckScreenLayout()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-screen-layout-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            game.Home();
            game.page = Page.Duel;
            game.classes = ["mage", "cleric", "rogue", "warrior"];
            game.duel = new TourneyState { Hand = { 201, 202, 203, 204 }, MsLeft = 60000 };
            for (uint i = 0; i < 4; i++) game.duel.Heroes.Add(new TourneyHeroState { Slot = i, Hp = 100, MaxHp = 100 });

            foreach (var (width, height, density) in new[] { (420, 660, 1), (1440, 900, 1), (1920, 1080, 2) })
            {
                game.graphics.PreferredBackBufferWidth = width;
                game.graphics.PreferredBackBufferHeight = height;
                game.graphics.ApplyChanges();
                using var surface = new RenderTarget2D(game.GraphicsDevice, width * density, height * density);
                game.GraphicsDevice.SetRenderTarget(surface);
                try
                {
                    game.Draw(new GameTime());
                    var bounds = new Rectangle(0, 0, game.menuWidth, game.menuHeight);
                    if (game.buttons.Any(b => b.Box.Width <= 0 || b.Box.Height <= 0 || !bounds.Contains(b.Box)))
                        throw new InvalidDataException($"Duel hit target outside the {width}×{height} layout");
                    var cards = game.buttons.Where(b => b.Name.EndsWith(" power", StringComparison.Ordinal)).ToArray();
                    if (cards.Length != 4 || game.heroTiles.Count != 4 ||
                        game.heroTiles[2].Bottom > cards[0].Box.Top || game.heroTiles[0].Top < cards[0].Box.Bottom)
                        throw new InvalidDataException("Opponent, hand and party rows overlap or are missing");
                    foreach (var target in game.targets)
                    {
                        var client = Vector2.Transform(target.Box.Center.ToVector2(), game.transform) / game.clientToBuffer;
                        var hit = Vector2.Transform(client * game.clientToBuffer, Matrix.Invert(game.transform)).ToPoint();
                        if (!target.Box.Contains(hit)) throw new InvalidDataException("Pointer missed its target on a scaled display");
                    }
                    if (game.heroTiles[0].Bottom < bounds.Height * .88f)
                        throw new InvalidDataException("Duel letterboxed the party into a fixed landscape canvas");
                }
                finally
                {
                    game.GraphicsDevice.SetRenderTarget(null);
                }
            }
            Console.WriteLine("Duel party, opponents, hand and pointer geometry passed at 420×660, 1440×900 and 3840×2160.");
            if (game.retinaView != 0)
            {
                game.RunOneFrame();
                var bounds = game.Window.ClientBounds;
                var backing = MacDesktop.BackingSize(game.retinaView, bounds.Width, bounds.Height);
                if (game.GraphicsDevice.Viewport.Width != (int)Math.Round(backing.Width) ||
                    game.GraphicsDevice.Viewport.Height != (int)Math.Round(backing.Height))
                    throw new InvalidDataException("Viewport does not cover the macOS OpenGL backing surface");
                Console.WriteLine($"Native drawable {backing.Width}×{backing.Height} for a {bounds.Width}×{bounds.Height} point window.");
            }
        }
        finally
        {
            folder.Delete(true);
        }
    }
}
