using System.Text.Json.Nodes;
using DittoSDK;

namespace RuneRaid;

// The editor mutates Profile while the form is open. Only a saved selection follows existing registrations.
internal sealed class RegistrationHero(Profile profile, HeroProfile? savedHero = null)
{
    readonly string player = EventSession.PlayerId(profile);
    readonly string device = profile.DeviceId[..4].ToUpperInvariant();
    readonly HeroProfile hero = savedHero ?? new(profile.HeroId, profile.Name, profile.Class, profile.Portrait);

    bool Different(JsonNode? row) =>
        row != null && (string?)row["_id"]?["playerId"] == player && (bool?)row["withdrawn"] != true &&
        ((string?)row["heroId"] != hero.Id || (string?)row["name"] != hero.Name ||
         (string?)row["heroClass"] != hero.Class.ToString().ToLowerInvariant() || (int?)row["portraitId"] != hero.Portrait);

    public async Task FollowFromMenu(Ditto ditto, Func<EventRpc> rules, CancellationToken token)
    {
        using var own = await ditto.Store.ExecuteAsync("SELECT * FROM tournamentEntries WHERE _id.playerId = :player",
            new() { ["player"] = player });
        var entries = new JsonArray(own.Items.Select(row => JsonNode.Parse(row.JsonString())).ToArray());
        if (!entries.Any(Different)) return;
        using var open = await ditto.Store.ExecuteAsync("SELECT * FROM tournaments WHERE status = 'registration'");
        if (open.Items.Count == 0) return;
        var request = new JsonObject
        {
            ["entries"] = entries,
            ["tournaments"] = new JsonArray(open.Items.Select(row => JsonNode.Parse(row.JsonString())).ToArray())
        };
        await Reconcile(ditto, rules(), request, token);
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
