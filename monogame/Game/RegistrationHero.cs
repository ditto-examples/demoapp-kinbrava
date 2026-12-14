using System.Text.Json.Nodes;
using DittoSDK;

namespace RuneRaid;

// An open registration follows the saved hero selection.
internal sealed class RegistrationHero(Profile profile)
{
    readonly string player = EventSession.PlayerId(profile);
    readonly string device = profile.DeviceId[..4].ToUpperInvariant();
    readonly HeroProfile hero = new(profile.HeroId, profile.Name, profile.Class, profile.Portrait);

    internal bool Different(JsonNode? row) =>
        row != null && SafeJson.String(SafeJson.Object(row, "_id"), "playerId") == player && SafeJson.Bool(row, "withdrawn") != true &&
        (SafeJson.String(row, "heroId") != hero.Id || SafeJson.String(row, "name") != hero.Name ||
         SafeJson.String(row, "heroClass") != hero.Class.ToString().ToLowerInvariant() || SafeJson.Int(row, "portraitId") != hero.Portrait);

    public async Task FollowFromMenu(Ditto ditto, EventRpc rules, CancellationToken token)
    {
        using var own = await ditto.Store.ExecuteAsync("SELECT * FROM tournamentEntries WHERE _id.playerId = :player",
            new() { ["player"] = player });
        var entries = new JsonArray(own.Items.Select(row => SafeJson.Parse(row.JsonString())).ToArray());
        if (!entries.Any(Different)) return;
        using var open = await ditto.Store.ExecuteAsync("SELECT * FROM tournaments WHERE status = 'registration'");
        if (open.Items.Count == 0) return;
        var request = new JsonObject
        {
            ["entries"] = entries,
            ["tournaments"] = new JsonArray(open.Items.Select(row => SafeJson.Parse(row.JsonString())).ToArray())
        };
        await Reconcile(ditto, rules, request, token);
    }

    public async Task<bool> Reconcile(Ditto ditto, EventRpc rules, JsonObject request, CancellationToken token)
    {
        if (request["entries"] is not JsonArray entries || !entries.Any(Different)) return false;
        var changes = await rules.Call(new()
        {
            ["action"] = "followHero", ["player"] = player,
            ["hero"] = new JsonObject
            {
                ["heroId"] = hero.Id, ["name"] = hero.Name, ["heroClass"] = hero.Class.ToString().ToLowerInvariant(),
                ["portraitId"] = hero.Portrait, ["peerKey"] = ditto.Presence.Graph.LocalPeer.PeerKey, ["deviceCode"] = device
            },
            ["entries"] = entries.DeepClone(), ["tournaments"] = request["tournaments"]!.DeepClone()
        }, token);
        foreach (var entry in changes.AsArray())
        {
            using var saved = await ditto.Store.ExecuteAsync("INSERT INTO tournamentEntries DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
                new() { ["doc"] = Documents.Value(entry)! });
        }
        return changes.AsArray().Count > 0;
    }
}
