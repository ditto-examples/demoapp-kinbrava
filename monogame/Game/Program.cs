using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal static class Program
{
    [STAThread]
    static void Main(string[] args)
    {
        if (OperatingSystem.IsWindows()) DesktopDisplay.EnablePerMonitorDpi();
        using var eventRules = EventRpc.Shared;
        if (args is ["--check-peer-rules"]) { PeerArenaCheck.Run(); return; }
        if (args is ["--check-event-rpc"]) { EventRpcCheck.Run().GetAwaiter().GetResult(); return; }
        if (args is ["--check-navigation"]) { DesktopGame.CheckNavigation(); return; }
        if (args is ["--check-duel-input"]) { DesktopGame.CheckDuelInput(); return; }
        if (args is ["--check-duel-look"]) { DesktopGame.CheckDuelLook(); return; }
        if (args is ["--check-splash"]) { DesktopGame.CheckSplash(); return; }
        if (args is ["--check-screen-layout"]) { DesktopGame.CheckScreenLayout(); return; }
        if (args is ["--check-settings"]) { DesktopGame.CheckSettings(); return; }
        if (args is ["--check-presence"]) { DesktopGame.CheckPresence(); return; }
        if (args is ["--check-sound"]) { SoundCheck.Run(); return; }
        if (args is ["--check-card-flight"]) { CardFlightCheck.Run(); return; }
        if (args is ["--check-mesh-lines"]) { MeshLinesCheck.Run(); return; }
        if (args is ["--check-shell"]) { ShellCheck.Run(); return; }
        if (args is ["--check-shell-window"]) { DesktopGame.CheckShellWindow(); return; }
        if (args is ["--check-mesh-graph"]) { MeshGraphCheck.Run(); return; }
        if (args is ["--check-mesh-view"]) { DesktopGame.CheckMeshView(); return; }
        if (args is ["--check-raid-results"]) { DesktopGame.CheckRaidResults(); return; }
        if (args is ["--check-raid-fight"]) { DesktopGame.CheckRaidFight(); return; }
        if (args is ["--check-raid-menu"]) { DesktopGame.CheckRaidMenu(); return; }
        if (args is ["--check-event-ui"]) { DesktopGame.CheckEventUi(); return; }
        if (args is ["--check-tournament-ui"]) { DesktopGame.CheckTournamentInput(); return; }
        if (args is ["--check-tournament", var format] && format is "1v1" or "2v2") { BoothCheck.Run(format == "1v1" ? 2 : 4).GetAwaiter().GetResult(); return; }
        if (args is ["--check-profile"]) { ProfileCheck.Run(); return; }
        if (args is ["--check-practice"]) { PracticeCheck.Run().GetAwaiter().GetResult(); return; }
        if (args is ["--check-host"]) { TableCheck.Host().GetAwaiter().GetResult(); return; }
        if (args is ["--check-player", var code]) { TableCheck.Play(code).GetAwaiter().GetResult(); return; }
        if (args is ["--check-native-arena-match"]) { ArenaCheck.Run(true, checkStores: false).GetAwaiter().GetResult(); return; }
        if (args is ["--check-arena-result"]) { ArenaCheck.Run(true).GetAwaiter().GetResult(); return; }
        if (args is ["--check-arena"]) { ArenaCheck.Run().GetAwaiter().GetResult(); return; }
        if (args is ["--check-table"]) { TableCheck.Run().GetAwaiter().GetResult(); return; }
        if (args is ["--check-streams"]) { StreamCheck.Run().GetAwaiter().GetResult(); return; }
        if (args is ["--check-fixtures", var directory])
        {
            var files = Directory.GetFiles(directory, "*.bin");
            if (files.Length == 0) throw new InvalidDataException("No fixtures found");
            foreach (var path in files)
            {
                var bytes = File.ReadAllBytes(path);
                var message = Envelope.Parser.ParseFrom(bytes);
                var expected = JsonParser.Default.Parse<Envelope>(File.ReadAllText(Path.ChangeExtension(path, ".expected.json")));
                if (!message.Equals(expected) || !message.ToByteArray().SequenceEqual(bytes))
                    throw new InvalidDataException(path);
            }
            Console.WriteLine($"{files.Length} protobuf fixtures passed");
            return;
        }
        using var game = new DesktopGame(showSplash: true, soundDevice: true);
        game.Run();
    }
}
