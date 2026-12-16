using System.Text.Json.Nodes;
using DittoSDK;

namespace RuneRaid;

internal sealed record RaidPrizeView(PrizeCode Prize, bool Registered, bool Ranked, string Claim);

// A locally generated code becomes visible only after the host's record contains its hash.
internal sealed class RaidPrizeWatch(Ditto ditto) : IDisposable
{
    readonly object gate = new();
    PrizeCode? selected;
    IDisposable? runs, claims;
    JsonArray runRows = [], claimRows = [];
    RaidPrizeView? view;
    internal RaidPrizeView? View => Volatile.Read(ref view);

    internal void Select(PrizeCode? prize)
    {
        lock (gate)
        {
            if (selected == prize) return;
            selected = prize;
            runRows = []; claimRows = [];
            Volatile.Write(ref view, prize == null ? null : new(prize, false, false, ""));
        }
        // Release subscriptions outside the callback lock.
        runs?.Dispose(); runs = null;
        claims?.Dispose(); claims = null;
        if (prize == null) return;
        runs = ditto.Store.RegisterObserver("SELECT * FROM runs WHERE _id.runId = :id",
            new Dictionary<string, object> { ["id"] = prize.RunId }, result =>
            {
                using (result) Update(prize, true, result.Items.Select(row => row.JsonString()));
            });
        claims = ditto.Store.RegisterObserver("SELECT * FROM claims WHERE _id.codeHash = :hash",
            new Dictionary<string, object> { ["hash"] = prize.Hash }, result =>
            {
                using (result) Update(prize, false, result.Items.Select(row => row.JsonString()));
            });
    }

    void Update(PrizeCode prize, bool isRun, IEnumerable<string> documents)
    {
        var rows = new JsonArray(documents.Select(s => JsonNode.Parse(s)).ToArray());
        lock (gate)
        {
            if (selected != prize) return;
            if (isRun) runRows = rows; else claimRows = rows;
            var status = new NativeRecords().Call(new() {
                ["action"] = "codeStatus", ["record"] = prize.RunId, ["lookupHash"] = prize.Hash,
                ["runs"] = runRows.DeepClone(), ["claims"] = claimRows.DeepClone()
            });
            Volatile.Write(ref view, new(prize, (bool)status["registered"]!, (bool)status["ranked"]!,
                (string?)status["claim"]?["state"] ?? ""));
        }
    }

    public void Dispose() => Select(null);
}
