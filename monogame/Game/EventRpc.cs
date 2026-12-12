using System.Diagnostics;
using System.Text.Json.Nodes;

namespace RuneRaid;

// Event calculations are independent requests. Match engines use a separate RulesSession per game.
internal sealed class EventRpc(Func<ProcessStartInfo> command) : IDisposable
{
    internal static EventRpc Shared { get; } = new(() => RulesCommand.Create(["events"]));

    readonly NativeRecords records = new();
    readonly SemaphoreSlim exchange = new(1, 1);
    readonly object lifecycle = new();
    Process? worker;
    bool disposed;

    Process GetWorker()
    {
        lock (lifecycle)
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            if (worker is { HasExited: false }) return worker;
            worker?.Dispose();
            worker = null;
            var child = new Process { StartInfo = command() };
            try
            {
                child.Start();
                child.ErrorDataReceived += (_, e) => { if (e.Data != null) Console.Error.WriteLine(e.Data); };
                child.BeginErrorReadLine();
                worker = child;
                return child;
            }
            catch
            {
                Terminate(child);
                throw;
            }
        }
    }

    public async Task<JsonNode> Call(JsonObject request, CancellationToken token)
    {
        await exchange.WaitAsync(token).ConfigureAwait(false);
        try
        {
            token.ThrowIfCancellationRequested();
            if (ReferenceEquals(this, Shared) && (string?)request["action"] is "code" or "rank" or "lookup" or "claim")
            {
                ObjectDisposedException.ThrowIf(disposed, this);
                return await Task.Run(() => records.Call(request), token).ConfigureAwait(false);
            }
            string payload = request.ToJsonString();
            var child = GetWorker();
            string? refusal;
            try
            {
                // Killing an interrupted exchange also unblocks platforms whose pipe reads cannot be cancelled.
                using var interrupt = token.Register(() => Retire(child));
                await child.StandardInput.WriteLineAsync(payload.AsMemory(), token).ConfigureAwait(false);
                await child.StandardInput.FlushAsync(token).ConfigureAwait(false);
                var line = await child.StandardOutput.ReadLineAsync(token).ConfigureAwait(false)
                    ?? throw new EndOfStreamException("Event rules stopped");
                if (JsonNode.Parse(line) is not JsonObject { Count: 1 } reply)
                    throw new InvalidDataException("Invalid event rules reply");
                if (reply["value"] is { } value) return value;
                if (reply["error"] is not JsonValue error || !error.TryGetValue<string>(out refusal))
                    throw new InvalidDataException("Expected a value or an error string from event rules");
            }
            catch
            {
                Retire(child);
                token.ThrowIfCancellationRequested();
                throw;
            }
            // A rejected action is a complete reply. Other clients can keep using this process.
            throw new InvalidOperationException(refusal);
        }
        finally { exchange.Release(); }
    }

    void Retire(Process child)
    {
        lock (lifecycle)
        {
            if (worker != child) return;
            worker = null;
        }
        Terminate(child);
    }

    static void Terminate(Process child)
    {
        try
        {
            if (!child.HasExited)
            {
                child.Kill(entireProcessTree: true);
                child.WaitForExit(1000);
            }
        }
        catch (InvalidOperationException) { } // Failed start or exit between the check and the kill.
        finally { child.Dispose(); }
    }

    public void Dispose()
    {
        Process? child;
        lock (lifecycle)
        {
            disposed = true;
            child = worker;
            worker = null;
        }
        if (child != null) Terminate(child);
    }
}
