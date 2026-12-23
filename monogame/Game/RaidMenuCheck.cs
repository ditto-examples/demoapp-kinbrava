using System.Net;
using System.Net.Sockets;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    internal static void CheckRaidMenu()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-raid-menu-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        var listener = new TcpListener(IPAddress.Loopback, 0);
        listener.Start();
        int port = ((IPEndPoint)listener.LocalEndpoint).Port;
        listener.Stop();
        Environment.SetEnvironmentVariable("RR_TCP_LISTEN", port.ToString());
        Environment.SetEnvironmentVariable("RR_TCP_LISTEN_LOCAL", "1");
        Environment.SetEnvironmentVariable("RR_TCP_CONNECT", $"127.0.0.1:{port}");
        Environment.SetEnvironmentVariable("RR_HOST_CODE", "BOOK");
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            var boss = new Runeraid.V1.MonsterState { HpPct = 50, Setups = "Hunt +2 5s", Poisoned = true, Ability = 701, AbilityMs = 2000 };
            var hostDetails = game.MonsterDetails(boss, showAbility: true);
            var playerDetails = game.MonsterDetails(boss, showAbility: false);
            if (!hostDetails.Status.Contains($"{2.0:0.0}s") || !playerDetails.Status.Contains("Poison") ||
                hostDetails.Setups != boss.Setups || playerDetails.Setups != boss.Setups)
                throw new InvalidDataException("A combo must not hide monster status or the host countdown");
            void Frame() => game.Draw(new Microsoft.Xna.Framework.GameTime());
            void Press(string label)
            {
                Frame();
                var hit = game.buttons.SingleOrDefault(b => b.Name == label);
                if (hit.Press == null) throw new InvalidDataException($"Missing {label} on {game.page}");
                hit.Press();
            }
            var launchBounds = game.Window.ClientBounds;
            foreach (var (w, h) in new[] { (800, 360), (1024, 640), (1240, 740), (1440, 900), (2000, 1264), (600, 900), (420, 900) })
            {
                float dpi = game.windowsHandle == 0 ? 1 : DesktopDisplay.DpiScale(game.windowsHandle);
                game.graphics.PreferredBackBufferWidth = (int)(w * dpi);
                game.graphics.PreferredBackBufferHeight = (int)(h * dpi);
                game.graphics.ApplyChanges();
                Frame();
                bool rightColumn = game.buttons.All(b => b.Box.Left >= game.menuWidth / 2);
                // The home screen splits only on short, wide windows. Taller windows
                // use the centered, scrollable layout shared with the Apple player.
                if (rightColumn != (w == 800 && h == 360))
                    throw new InvalidDataException($"Main menu chose the wrong columns at {w}×{h}");
                if (game.buttons.Count != 7 || (rightColumn && game.menuScrollLimit > 0))
                    throw new InvalidDataException($"Missing or overflowing home actions at {w}×{h}");
                for (int index = 0; index < game.buttons.Count; ++index)
                {
                    game.RevealMenuButton(index);
                    Frame();
                    var box = game.buttons[index].Box;
                    if (box.Top < 0 || box.Bottom > game.menuHeight || box.Left < 0 || box.Right > game.menuWidth)
                        throw new InvalidDataException($"Cannot reach {game.buttons[index].Name} at {w}×{h}");
                }
                game.menuScroll = 0;
            }
            game.graphics.PreferredBackBufferWidth = launchBounds.Width;
            game.graphics.PreferredBackBufferHeight = launchBounds.Height;
            game.graphics.ApplyChanges();
            Press("RAID W/HOST");
            game.field = "BOOK";
            Press("CREATE YOUR HERO");
            game.CheckSpellbookSizes();
            game.field = "Mira";
            Press("Mage");
            Press("SAVE");
            if (game.page != Page.Join || game.field != "BOOK" || Profile.Load().Heroes.Single().Name != "Mira")
                throw new InvalidDataException("Saving the spellbook lost the host code or the new hero");
            Press("Edit Mira");
            game.field = "Cancelled";
            Press("CLOSE THE BOOK");
            if (game.profile.Name != "Mira" || game.profile.Class != HeroClass.Mage)
                throw new InvalidDataException("Closing the spellbook changed the selected hero");
            if (MeshSession.HasConfiguration)
            {
                using var host = new RaidTable(new Profile(), Path.Combine(folder.FullName, "host"));
                void Until(Func<bool> done, string message)
                {
                    long end = Environment.TickCount64 + 45000;
                    while (!done())
                    {
                        if (Environment.TickCount64 > end) throw new TimeoutException($"{message}. {host.Status}, {game.session?.Status}, {game.menuMesh?.Error}");
                        host.Poll();
                        game.Update(new(TimeSpan.FromMilliseconds(Environment.TickCount64), TimeSpan.FromMilliseconds(20)));
                        Thread.Sleep(20);
                    }
                }
                Until(() => game.CanJoinRaid, "JOIN did not enable");
                Press("JOIN");
                Until(() => game.SeatedLobby && game.raid?.Heroes.Any(h => h.Name == "Mira") == true, "No live lobby roster");
                Press("LEAVE");
                host.Dispose();
                host.Stopped.GetAwaiter().GetResult();
                if (game.page != Page.Join || game.field != "BOOK") throw new InvalidDataException("LEAVE lost the Raid entry screen");
                Console.WriteLine("Joined the loopback host, rendered the live hero roster and returned to the Raid shelf.");
            }
            Console.WriteLine("Raid menu, empty and saved hero shelves, class selection, save and cancel passed.");
        }
        finally { folder.Delete(true); }
    }
    void CheckSpellbookSizes()
    {
        var initial = Window.ClientBounds;
        float dpi = windowsHandle == 0 ? 1 : DesktopDisplay.DpiScale(windowsHandle);
        void Size(int width, int height)
        {
            graphics.PreferredBackBufferWidth = width;
            graphics.PreferredBackBufferHeight = height;
            graphics.ApplyChanges();
            Draw(new Microsoft.Xna.Framework.GameTime());
        }
        try
        {
            field = "Mira";
            var draft = bookDraft;
            foreach (var (width, height) in new[] { (420, 660), (1024, 640), (1440, 900), (2880, 1800) })
            {
                Size((int)(width * dpi), (int)(height * dpi));
                var face = buttons.Single(b => b.Name == faceNames.Values.First()).Box;
                var classes = catalog.Classes.Select(c => buttons.Single(b => b.Name == c.Name).Box).ToList();
                var calling = classes.Last();
                var save = buttons.Single(b => b.Name == "SAVE").Box;
                if (faceNames.Values.Any(name => buttons.Count(b => b.Name == name) != 1) ||
                    buttons.Any(b => b.Box.Left < 0 || b.Box.Right > menuWidth || b.Box.Width <= 0))
                    throw new InvalidDataException($"Missing or clipped spellbook controls at {width}×{height}");
                if (width >= 1024)
                {
                    if (classes.Any(tile => tile.Right > face.Left || tile.Bottom > save.Top) || save.Bottom > menuHeight || menuScrollLimit > 0 ||
                        face.Width * transform.M11 < 0.05f * GraphicsDevice.Viewport.Width)
                        throw new InvalidDataException($"Laptop layout did not fit at {width}×{height}: {menuWidth}×{menuHeight}, portrait {face}, save {save}, scroll {menuScrollLimit}");
                }
                else
                {
                    if (face.Top < calling.Bottom || menuScrollLimit == 0)
                        throw new InvalidDataException("Compact spellbook did not stack and scroll");
                    RevealMenuButton(buttons.FindIndex(b => b.Name == "CLOSE THE BOOK"));
                    Draw(new Microsoft.Xna.Framework.GameTime());
                    if (buttons.Single(b => b.Name == "CLOSE THE BOOK").Box.Bottom > menuHeight)
                        throw new InvalidDataException("Compact spellbook could not reach the last action");
                }
                if (field != "Mira" || bookDraft != draft)
                    throw new InvalidDataException("Resizing the spellbook changed the hero draft");
            }
            Console.WriteLine("Spellbook layout passed at 420×660, 1024×640, 1440×900 and 2880×1800.");
        }
        finally { Size(initial.Width, initial.Height); }
    }
}
