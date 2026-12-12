using Runeraid.V1;

namespace RuneRaid;

internal static class PracticeCheck
{
    internal static async Task Run()
    {
        foreach (var (mode, classes) in new[] {
            ("raid", new[] { "mage", "warrior" }),
            ("duel", new[] { "mage", "warrior" }),
            ("duel", new[] { "mage", "cleric", "warrior", "rogue" }) })
        {
            using var engine = RulesSession.Create(mode, classes);
            using RulesSession bot = mode == "raid" ? RulesSession.Create("raid-bot", [classes[0]]) : new ArenaPlayerBot();
            using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(22));
            bool accepted = false;
            while (!accepted && !deadline.IsCancellationRequested)
            {
                while (engine.Messages.TryDequeue(out var message))
                {
                    if (message.CastResult?.Outcome == CastOutcome.Ok ||
                        message.TourneyCastResult?.Status == TourneyCastStatus.TourneyCastOk) accepted = true;
                    bot.Send(message);
                }
                while (bot.Messages.TryDequeue(out var move)) engine.Send(move);
                await Task.Delay(30);
            }
            if (!accepted) throw new InvalidDataException($"{mode} with {classes.Length} seats: {engine.Status} {bot.Status}");
            Console.WriteLine($"Shared player bot cast successfully in {mode} with {classes.Length} seats");
        }
    }
}
