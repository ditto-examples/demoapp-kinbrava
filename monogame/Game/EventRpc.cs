using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace RuneRaid;

// Each query computes a result from one snapshot of the synced documents.
// Store reads and writes remain the responsibility of the C# session which requested it.
internal sealed partial class EventRpc : IDisposable
{
    internal static EventRpc Shared { get; } = new();
    readonly NativeRecords records = new();
    readonly SemaphoreSlim exchange = new(1);
    volatile bool disposed;

    [LibraryImport("rrrules")] private static unsafe partial nint rr_tournament_query(byte* request, int size);
    [LibraryImport("rrrules")] private static partial void rr_tournament_free(nint reply);

    public async Task<JsonNode> Call(JsonObject request, CancellationToken token)
    {
        await exchange.WaitAsync(token).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(disposed, this);
            var result = await Task.Run(() => (string?)request["action"] is "code" or "rank" or "lookup" or "claim" or "prizeStatuses"
                ? records.Call(request) : Tournament(request), token).ConfigureAwait(false);
            token.ThrowIfCancellationRequested();
            return result;
        }
        finally { exchange.Release(); }
    }

    // Registration needs class labels, the rules version and the length of a match.
    static readonly Lazy<JsonObject> tournamentBalance = new(() =>
    {
        var balance = GameBalance.Data;
        var arena = balance["arena"]!;
        var classes = new JsonArray();
        foreach (var hero in balance["classes"]!.AsArray())
            classes.Add(new JsonObject { ["id"] = (string?)hero!["id"], ["name"] = (string?)hero["name"] });
        return new JsonObject
        {
            ["version"] = balance["version"]!.DeepClone(),
            ["classes"] = classes,
            ["arena"] = new JsonObject
            {
                ["countdownMs"] = arena["countdownMs"]!.DeepClone(),
                ["matchMs"] = arena["matchMs"]!.DeepClone()
            }
        };
    });

    internal static unsafe JsonNode Tournament(JsonObject original)
    {
        var request = original.DeepClone().AsObject();
        request["now"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        request["balance"] = tournamentBalance.Value.DeepClone();
        request["protocol"] = 13;
        if ((string?)request["action"] == "booth/open")
        {
            request["newId"] = Guid.NewGuid().ToString();
            request["newSeed"] = RandomNumberGenerator.GetInt32(1, int.MaxValue);
        }
        byte[] data = JsonSerializer.SerializeToUtf8Bytes(request);
        fixed (byte* p = data)
        {
            var reply = rr_tournament_query(p, data.Length);
            if (reply == 0) throw new OutOfMemoryException();
            try
            {
                var result = JsonNode.Parse(Marshal.PtrToStringUTF8(reply)!)!.AsObject();
                return result["value"] ?? throw new InvalidOperationException((string?)result["error"]);
            }
            finally { rr_tournament_free(reply); }
        }
    }
    public void Dispose() => disposed = true;
}
