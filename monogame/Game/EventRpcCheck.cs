using System.Diagnostics;
using System.Text.Json.Nodes;

namespace RuneRaid;

internal static class EventRpcCheck
{
    // Re-execute the published app as a line-oriented child so cancellation can be tested
    // after a request has reached stdin and before the child writes its reply, on either OS.
    internal static void Child(string directory)
    {
        while (Console.ReadLine() is { } line)
        {
            var request = JsonNode.Parse(line)!;
            string key = (string)request["key"]!;
            switch ((string?)request["action"])
            {
                case "exit": return;
                case "fail":
                    Console.WriteLine("""{"error":"expected refusal"}""");
                    continue;
                case "malformed":
                    Console.WriteLine("[]");
                    continue;
                case "hold":
                    if (key is not ("owner" or "abandoned")) throw new InvalidDataException("Unknown test barrier");
                    File.WriteAllText(Path.Combine(directory, key + ".ready"), "");
                    var limit = Environment.TickCount64 + 120_000;
                    while (!File.Exists(Path.Combine(directory, key + ".release")))
                    {
                        if (Environment.TickCount64 >= limit) return;
                        Thread.Sleep(10);
                    }
                    break;
            }
            Console.WriteLine(new JsonObject { ["value"] = key }.ToJsonString());
        }
    }

    internal static async Task Run()
    {
        using var deadline = new CancellationTokenSource(TimeSpan.FromMinutes(2));
        var token = deadline.Token;
        var directory = Directory.CreateTempSubdirectory("kinbrava-event-rpc-");
        int starts = 0;
        ProcessStartInfo Command()
        {
            Interlocked.Increment(ref starts);
            var info = new ProcessStartInfo(Environment.ProcessPath!)
            {
                UseShellExecute = false, CreateNoWindow = true, RedirectStandardInput = true,
                RedirectStandardOutput = true, RedirectStandardError = true
            };
            if (Path.GetFileNameWithoutExtension(info.FileName).Equals("dotnet", StringComparison.OrdinalIgnoreCase))
                info.ArgumentList.Add(typeof(EventRpcCheck).Assembly.Location);
            info.ArgumentList.Add("--check-event-rpc-child");
            info.ArgumentList.Add(directory.FullName);
            return info;
        }
        try
        {
            using var rpc = new EventRpc(Command);
            Task<JsonNode> Send(string action, string key, CancellationToken cancellation) =>
                rpc.Call(new() { ["action"] = action, ["key"] = key }, cancellation);
            async Task Ready(string key)
            {
                while (!File.Exists(Path.Combine(directory.FullName, key + ".ready")))
                    await Task.Delay(10, token);
            }
            async Task Echo(string key)
            {
                if ((string?)await Send("echo", key, token) != key)
                    throw new InvalidDataException("Event worker replies crossed between callers");
            }
            if (starts != 0) throw new InvalidDataException("Event worker started before its first request");
            await Task.WhenAll(Enumerable.Range(0, 12).Select(i => Echo("request-" + i)));
            await Expect<InvalidOperationException>(Send("fail", "invalid", token));
            await Echo("after-validation-error");
            if (starts != 1) throw new InvalidDataException("A valid worker was replaced after an action error");

            var owner = Send("hold", "owner", token);
            await Ready("owner");
            using var waiting = CancellationTokenSource.CreateLinkedTokenSource(token);
            var queued = Send("echo", "waiting", waiting.Token);
            waiting.Cancel();
            await Expect<OperationCanceledException>(queued.WaitAsync(token));
            File.WriteAllText(Path.Combine(directory.FullName, "owner.release"), "");
            if ((string?)await owner != "owner" || starts != 1)
                throw new InvalidDataException("Canceling a waiter interrupted the owner");

            using var active = CancellationTokenSource.CreateLinkedTokenSource(token);
            var abandoned = Send("hold", "abandoned", active.Token);
            await Ready("abandoned");
            var successor = Echo("successor");
            active.Cancel();
            await Expect<OperationCanceledException>(abandoned.WaitAsync(token));
            await successor.WaitAsync(token);
            if (starts != 2) throw new InvalidDataException("Canceled exchange kept its blocked child");

            await Expect<IOException>(Send("exit", "eof", token));
            await Echo("after-eof");
            if (starts != 3) throw new InvalidDataException("Next request did not recover from EOF");
            await Expect<InvalidDataException>(Send("malformed", "wrong-shape", token));
            await Echo("after-malformed");
            if (starts != 4) throw new InvalidDataException("Next request did not recover from a malformed reply");
            rpc.Dispose();
            await Expect<ObjectDisposedException>(Echo("after-disposal"));
            if (starts != 4) throw new InvalidDataException("Disposed worker restarted");

            var actual = await EventRpc.Shared.Call(new() { ["action"] = "rank" }, token);
            if (actual["arena"] is not JsonArray { Count: 0 }) throw new InvalidDataException("Bundled rules returned no Arena board");
            await CheckClaimQueries(token);
            Console.WriteLine("Event worker serialized concurrent callers, isolated cancellation, recovered from broken replies and checked prize lookups");
        }
        finally { directory.Delete(true); }
    }

    static async Task CheckClaimQueries(CancellationToken token)
    {
        // Public cross-platform vectors in shared ClaimCodeTest.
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
