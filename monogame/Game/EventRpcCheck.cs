using System.Text.Json.Nodes;

namespace RuneRaid;

internal static class EventRpcCheck
{
    internal static async Task Run()
    {
        using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(45));
        var token = deadline.Token;
        var queries = Enumerable.Range(0, 12).Select(_ => EventRpc.Shared.Call(new() { ["action"] = "rank" }, token));
        foreach (var actual in await Task.WhenAll(queries))
            if (actual["arena"] is not JsonArray { Count: 0 }) throw new InvalidDataException("Empty Arena board expected");
        using var cancelled = new CancellationTokenSource();
        cancelled.Cancel();
        await Expect<OperationCanceledException>(EventRpc.Shared.Call(new() { ["action"] = "rank" }, cancelled.Token));
        await CheckClaimQueries(token);
        Console.WriteLine("Native event rankings, cancellation and prize lookups passed");
    }

    static async Task CheckClaimQueries(CancellationToken token)
    {
        // Public cross-platform vectors in android/core ClaimCodeTest.
        const string code = "RR-7KQ4-2M9X-PA7", otherCode = "RR-ABCD-EFGH-JKS";
        const string hash = "043bbb05e5b249499cfb0c28e0a9e35ce0b34daec8756630f10159ffa7f5409c";
        const string otherHash = "0126de20736977b9320d925ccf8e901a3d70941058f865b73187d065433897f7";
        var result = JsonNode.Parse("""
            {"_id":{"matchId":"M1","heroId":"hero"},"v":1,"playedAtMs":1,"deviceCode":"LAB1",
             "characterName":"Vex","classId":"mage","portraitId":1,"outcome":"win","hpLeft":50,
             "damageDealt":90,"hasBots":false,
             "opponent":{"heroId":"other","deviceCode":"LAB2","characterName":"Mara","classId":"rogue","portraitId":2}}
            """)!.AsObject();
        result["codeHash"] = hash;
        var second = result.DeepClone();
        second["_id"]!["matchId"] = "M2";
        second["codeHash"] = otherHash;
        var request = new JsonObject { ["action"] = "lookup", ["method"] = "code", ["arena"] = new JsonArray(result, second) };
        async Task Check(string query, string record, string expectedState)
        {
            request["query"] = query;
            var hits = await EventRpc.Shared.Call(request, token);
            if (hits is not JsonArray { Count: 1 } || (string?)hits[0]?["record"] != record ||
                (string?)hits[0]?["state"] != expectedState)
                throw new InvalidDataException($"Expected {record} to be {expectedState} for fixture query");
        }
        await Check(code, "M1", "UNCLAIMED");
        var mark = request.DeepClone().AsObject();
        mark["action"] = "claim";
        mark["record"] = "M1";
        mark["hash"] = hash;
        mark["hostCode"] = "LAB1";
        var claim = await EventRpc.Shared.Call(mark, token);
        request["claims"] = new JsonArray(claim.DeepClone());
        await Check("7kq4 2m9x pa7", "M1", "CLAIMED");
        var wallet = request.DeepClone().AsObject();
        wallet["action"] = "prizeStatuses";
        wallet["codes"] = new JsonArray(
            new JsonObject { ["record"] = "M1", ["hash"] = hash },
            new JsonObject { ["record"] = "M2", ["hash"] = hash },
            new JsonObject { ["record"] = "M3", ["hash"] = otherHash });
        var statuses = await EventRpc.Shared.Call(wallet, token);
        if ((bool?)statuses["M1"]?[hash]?["registered"] != true ||
            (string?)statuses["M1"]?[hash]?["claim"]?["state"] != "CLAIMED" ||
            statuses["M2"] != null || statuses["M3"] != null)
            throw new InvalidDataException("Prize visibility must match both the saved hash and its synced record");
        wallet["arena"] = new JsonArray();
        if ((await EventRpc.Shared.Call(wallet, token)).AsObject().Count != 0)
            throw new InvalidDataException("An unsynced prize must remain pending");
        request["claims"] = new JsonArray();
        await Check(code, "M1", "UNCLAIMED");
        await Check(otherCode, "M2", "UNCLAIMED");
        request["query"] = "RR-ABCD-EFGH-JKZ"; // Wrong check character.
        await Expect<InvalidOperationException>(EventRpc.Shared.Call(request, token));
        await Check(code, "M1", "UNCLAIMED");
    }

    static async Task Expect<T>(Task operation) where T : Exception
    {
        try { await operation; }
        catch (T) { return; }
        throw new InvalidDataException("Expected " + typeof(T).Name);
    }
}
