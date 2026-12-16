using System.Diagnostics;

namespace RuneRaid;

// Integration checks start a new deadline only at an explicit workflow transition.
internal sealed class CheckStage
{
    readonly Func<string> diagnostic;
    readonly CancellationToken overall;
    TimeSpan limit;
    readonly Stopwatch elapsed = Stopwatch.StartNew();
    string name;

    internal CheckStage(string name, Func<string> diagnostic, int seconds = 90, CancellationToken overall = default)
    {
        this.name = name;
        this.diagnostic = diagnostic;
        this.overall = overall;
        limit = TimeSpan.FromSeconds(seconds);
        Console.WriteLine($"Checking {name}");
    }

    internal void Next(string next, int seconds = 90)
    {
        CheckTime();
        name = next;
        limit = TimeSpan.FromSeconds(seconds);
        elapsed.Restart();
        Console.WriteLine($"Checking {name}");
    }

    internal void CheckTime()
    {
        if (overall.IsCancellationRequested)
            throw new TimeoutException($"Overall check deadline reached during {name}. {diagnostic()}");
        if (elapsed.Elapsed >= limit)
            throw new TimeoutException($"{name} exceeded {limit.TotalSeconds:0}s. {diagnostic()}");
    }

    internal async Task Until(Func<bool> reached)
    {
        while (true)
        {
            CheckTime();
            if (reached()) return;
            await Task.Delay(35);
        }
    }
}
