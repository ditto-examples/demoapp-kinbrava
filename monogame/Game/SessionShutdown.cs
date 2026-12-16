namespace RuneRaid;

// Only the game thread changes ownership. The next screen may open the same Ditto store
// once every previous owner has released it, even if the user navigated again meanwhile.
internal sealed class SessionShutdown
{
    internal Task Drained { get; private set; } = Task.CompletedTask;

    internal void Retire(IAsyncDisposable? owner)
    {
        if (owner == null) return;
        var closing = CloseAsync(owner);
        Drained = Drained.IsCompleted ? closing : Task.WhenAll(Drained, closing);
    }

    static async Task CloseAsync(IAsyncDisposable owner)
    {
        try { await owner.DisposeAsync().ConfigureAwait(false); }
        catch (Exception e) { Console.Error.WriteLine($"Closing {owner.GetType().Name}: {e}"); }
    }

    internal static async ValueTask StopAsync(CancellationTokenSource stop, Task worker)
    {
        try
        {
            await stop.CancelAsync().ConfigureAwait(false);
            await worker.ConfigureAwait(false);
        }
        finally { stop.Dispose(); }
    }
}
