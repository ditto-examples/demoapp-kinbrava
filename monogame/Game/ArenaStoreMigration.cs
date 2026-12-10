using System.Text.Json.Nodes;
using DittoSDK;

namespace RuneRaid;

internal static class ArenaStoreMigration
{
    // Earlier desktop builds kept Arena's results and synchronized claim receipts in a separate store.
    // Import locally before sync starts. Leave the source intact for recovery if a write fails.
    internal static async Task Import(Ditto destination, string folder)
    {
        var legacyFolder = Path.Combine(Path.GetDirectoryName(Path.GetFullPath(folder))!, "arena");
        var marker = Path.Combine(folder, "arena-awards-imported-v1");
        if (!Directory.Exists(legacyFolder) || File.Exists(marker)) return;

        using var legacy = MeshSession.OpenStore(legacyFolder);
        foreach (var collection in new[] { "arenaResults", "claims" })
        {
            using var rows = await legacy.Store.ExecuteAsync($"SELECT * FROM {collection}").ConfigureAwait(false);
            foreach (var row in rows.Items)
            {
                var document = JsonNode.Parse(row.JsonString())!.AsObject();
                await destination.Store.TransactionAsync(async tx =>
                {
                    var conflict = "DO NOTHING";
                    // A confirmed human result can follow provisional attendance for the same match.
                    if (collection == "arenaResults" && !string.IsNullOrEmpty((string?)document["codeHash"]))
                    {
                        using var existing = await tx.ExecuteAsync("SELECT * FROM arenaResults WHERE _id = :id",
                            new() { ["id"] = Documents.Value(document["_id"])! });
                        var prior = existing.Items.FirstOrDefault();
                        if (prior != null && string.IsNullOrEmpty((string?)JsonNode.Parse(prior.JsonString())?["codeHash"]))
                            conflict = "DO UPDATE";
                    }
                    using var inserted = await tx.ExecuteAsync($"INSERT INTO {collection} DOCUMENTS (:doc) ON ID CONFLICT {conflict}",
                        new() { ["doc"] = Documents.Value(document)! });
                }).ConfigureAwait(false);
            }
        }
        // The marker follows every committed document. An interrupted import can safely run again.
        using var completed = File.Create(marker);
    }
}
