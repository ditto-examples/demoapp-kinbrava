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
            void Frame() => game.Draw(new Microsoft.Xna.Framework.GameTime());
            void Press(string label)
            {
                Frame();
                var hit = game.buttons.SingleOrDefault(b => b.Name == label);
                if (hit.Press == null) throw new InvalidDataException($"Missing {label} on {game.page}");
                hit.Press();
            }
            Press("RAID W/HOST");
            game.field = "BOOK";
            Press("CREATE YOUR HERO");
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
}
