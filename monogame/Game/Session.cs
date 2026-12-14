using System.Collections.Concurrent;
using System.Diagnostics;
using Runeraid.V1;

namespace RuneRaid;

internal abstract class Session : IDisposable, IAsyncDisposable
{
    public readonly ConcurrentQueue<Envelope> Messages = new();
    public string Status => Volatile.Read(ref status);
    protected string status = "";
    public abstract void Send(Envelope message);
    public abstract void Dispose();
    // A seat in a live Raid table or a peer Arena match: Back must not leave it (Swift MainMenu.canGoBack).
    internal virtual bool HoldsSeat => false;

    // Synchronous native rooms can drain their outstanding tick away from the render thread.
    public virtual ValueTask DisposeAsync() => new(Task.Run(Dispose));
}

// Reliable delivery can repeat a cast. Each seated player has an independent window.
internal sealed class RecentCastIds
{
    readonly Queue<ulong> ids = new(64);

    public bool Remember(ulong id)
    {
        if (ids.Contains(id)) return false;
        if (ids.Count == 64) ids.Dequeue();
        ids.Enqueue(id);
        return true;
    }

    public void Clear() => ids.Clear();
}

internal abstract class RulesSession : Session
{
    internal static RulesSession Create(string mode, string[] classes, string? tableConfig = null, string? matchId = null, string? botSeats = null)
    {
        if (mode is "duel" or "booth")
        {
            uint bots = 0;
            IEnumerable<int> seats = mode == "duel" ? Enumerable.Range(1, classes.Length - 1) :
                (botSeats ?? "").Split(',', StringSplitOptions.RemoveEmptyEntries).Select(int.Parse);
            foreach (int seat in seats)
                if ((uint)seat < classes.Length) bots |= 1u << seat;
            return new DuelSession(classes, bots, matchId ?? "local");
        }
        return mode switch
        {
            "raid" or "table" => new RaidSession(classes, tableConfig),
            "raid-bot" => new RaidPlayerBot(classes.Single()),
            _ => throw new ArgumentException("Unknown rules session " + mode, nameof(mode))
        };
    }
}

internal sealed class DuelSession : RulesSession
{
    readonly NativeArenaRoom room;
    readonly ConcurrentQueue<Envelope> input = new();
    readonly CancellationTokenSource stop = new();
    readonly Task worker;

    internal DuelSession(string[] classes, uint botMask, string match)
    {
        room = new(classes, botMask, match);
        worker = Task.Run(async () =>
        {
            var clock = Stopwatch.StartNew();
            var batch = new List<Envelope>();
            try
            {
                while (!stop.IsCancellationRequested)
                {
                    while (input.TryDequeue(out var packet)) batch.Add(packet);
                    room.Update(clock.ElapsedMilliseconds, batch, Messages.Enqueue);
                    batch.Clear();
                    await Task.Delay(50, stop.Token);
                }
            }
            catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
            catch (Exception e) { status = e.Message; }
        });
    }
    public override void Send(Envelope message) => input.Enqueue(message);
    public override void Dispose()
    {
        stop.Cancel();
        worker.GetAwaiter().GetResult();
        room.Dispose();
        stop.Dispose();
    }
}
