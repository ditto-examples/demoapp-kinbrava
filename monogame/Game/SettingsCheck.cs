using System.Net;
using System.Net.Sockets;
using Microsoft.Xna.Framework;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    internal static void CheckSettings()
    {
        var folder = Directory.CreateTempSubdirectory("kinbrava-settings-");
        Environment.SetEnvironmentVariable("RR_DESKTOP_DATA", folder.FullName);
        Environment.SetEnvironmentVariable("RR_TRANSPORTS", "none");
        try
        {
            using var game = new DesktopGame();
            game.RunOneFrame();
            void Frame() => game.Draw(new GameTime());
            void Press(string name)
            {
                Frame();
                int index = game.buttons.FindIndex(b => b.Name == name);
                if (index < 0) throw new InvalidDataException("Missing settings control: " + name);
                if (game.page == Page.Settings)
                {
                    game.RevealMenuButton(index);
                    Frame();
                    var box = game.buttons[index].Box;
                    if (!game.settingsSheet.Contains(box.Center) || game.buttons[index].Name != name)
                        throw new InvalidDataException("Could not reach " + name);
                }
                game.buttons[index].Press();
            }
            void Expect(bool condition, string message)
            {
                if (!condition) throw new InvalidDataException(message);
            }
            // A Mac or PC window: the sheet uses the room, every section shows without scrolling and CLOSE is in the
            // title bar, not under the last section.
            game.graphics.PreferredBackBufferWidth = 1440;
            game.graphics.PreferredBackBufferHeight = 900;
            game.graphics.ApplyChanges();
            Press("SETTINGS");
            Frame();
            Expect(game.menuScrollLimit == 0, $"Settings needs {game.menuScrollLimit} points of scrolling on a {game.menuWidth}×{game.menuHeight} window");
            Expect(game.settingsSheet.Width > 1000, $"The settings sheet is only {game.settingsSheet.Width} wide on a {game.menuWidth} window");
            // The choices are the pixel button: button_frame, and button_frame_on (gold face) for the selected one.
            game.framesDrawn = []; Frame();
            foreach (var (name, on) in new[] { ("AUTO", true), ("FULL", false), ("HUMAN", true), ("BOT", false), ("OFF", true), ("ON", false) })
            {
                var box = game.buttons.First(b => b.Name == name).Box;
                string want = on ? "button_frame_on" : "button_frame";
                Expect(game.framesDrawn.Any(f => f.Id == want && f.Box == box), $"{name} is not drawn as {want}");
            }
            game.framesDrawn = null;
            var topClose = game.buttons.Single(b => b.Name == "CLOSE").Box;
            Expect(topClose.Top < game.settingsViewport.Top, $"CLOSE is not in the title bar: {topClose} under {game.settingsViewport}");
            // Exercise all radio combinations independently of the test machine’s available radios.
            game.StopMenuMesh();
            Press("Bluetooth, on"); Press("P2P Wi-Fi, on"); Press("Wi-Fi, on");
            Expect(game.settingRadios == Radios.Wifi && game.radioHint.Length > 0, "Allowed switching off the last radio");
            Press("Bluetooth, off");
            Press("REDUCED"); Press("BOT"); Press("EXPERT"); Press("CODE");
            Frame();
            Expect(!game.buttons.Any(b => b.Name == "START BOT"), "Empty code enabled START BOT");
            game.botCode = "ABCD"; Frame();
            Expect(game.buttons.Any(b => b.Name == "START BOT"), "Four-letter code did not enable START BOT");
            Press("HUMAN"); Press("ON"); Press("EVENT NAME");
            foreach (char c in "DevCon") game.TypeSetting(c);
            Press("CLEAR PLAYERS FROM DEVICE"); Press("CANCEL");
            Press("CLOSE");
            var saved = Profile.Load();
            Expect(saved.SharedEventName == "DevCon" && saved.EffectsChoice == "reduced" && !saved.BotMode &&
                DesktopMesh.RadiosFor(saved.Transport) == (Radios.Wifi | Radios.Bluetooth), "Settings did not survive close");
            Press("SETTINGS"); Press("OFF"); Press("DESKTOP OPTIONS"); Press("TABLE LABEL");
            foreach (char c in "Table 4") game.TypeSetting(c);
            Press("CLOSE");
            saved = Profile.Load();
            Expect(saved.SharedEventName == "" && saved.EventName == "DevCon" && saved.TableLabel == "Table 4",
                "Turning off event mode lost its saved labels");
            game.graphics.PreferredBackBufferWidth = 420;
            game.graphics.PreferredBackBufferHeight = 660;
            game.graphics.ApplyChanges();
            Press("SETTINGS"); Frame();
            var compactClose = game.buttons.Single(b => b.Name == "CLOSE").Box;
            Expect(compactClose.Bottom <= game.menuHeight && compactClose.Top < game.settingsViewport.Top,
                $"CLOSE is not visible at the top of a compact window: {compactClose}");
            Press("DESKTOP OPTIONS"); Frame();
            Expect(game.buttons.All(b => b.Box.Width > 0 && b.Box.Left >= game.settingsViewport.Left && b.Box.Right <= game.settingsViewport.Right),
                "A compact settings control overflowed the sheet");
            Press("MY CODES");
            Expect(game.page == Page.Prizes, "MY CODES did not open the prize screen");
            game.Home();
            if (MeshSession.HasConfiguration)
            {
                var listener = new TcpListener(IPAddress.Loopback, 0);
                listener.Start();
                int port = ((IPEndPoint)listener.LocalEndpoint).Port;
                listener.Stop();
                Environment.SetEnvironmentVariable("RR_TCP_LISTEN", port.ToString());
                Environment.SetEnvironmentVariable("RR_TCP_LISTEN_LOCAL", "1");
                Environment.SetEnvironmentVariable("RR_TCP_CONNECT", $"127.0.0.1:{port}");
                Environment.SetEnvironmentVariable("RR_HOST_CODE", "SETS");
                foreach (bool nearest in new[] { false, true })
                {
                    using var table = new RaidTable(new(), Path.Combine(folder.FullName, nearest ? "nearest" : "code"));
                    Press("SETTINGS"); Press("BOT"); Press("CASUAL"); Press("MAGE");
                    if (nearest) Press("NEAREST");
                    else
                    {
                        Press("CODE");
                        Press("Table code");
                        foreach (char c in "sets") game.TypeSetting(c);
                    }
                    Press(game.profile.BotMode ? "RESTART BOT" : "START BOT");
                    long deadline = Environment.TickCount64 + 30_000;
                    while (!game.SeatedLobby && Environment.TickCount64 < deadline)
                    {
                        table.Poll();
                        game.Update(new GameTime(TimeSpan.FromMilliseconds(Environment.TickCount64), TimeSpan.FromMilliseconds(20)));
                        Thread.Sleep(20);
                    }
                    Expect(game.SeatedLobby && game.session is MeshSession { TableCode: "SETS" } && game.profile.Name == "Bot Mage" &&
                        game.profile.BotSkill == "casual", "Bot from Settings did not reach the loopback lobby");
                    game.Home();
                    table.Dispose(); table.Stopped.GetAwaiter().GetResult();
                }
                Console.WriteLine("Settings START BOT and RESTART BOT joined the loopback host by code and nearest table.");
            }
            Console.WriteLine("Settings passed: radio combinations, last-radio guard, graphics, bot setup, event editing, clear cancellation, prizes and scrolling.");
        }
        finally { folder.Delete(true); }
    }
}
