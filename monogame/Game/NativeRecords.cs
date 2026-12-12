using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json.Nodes;

namespace RuneRaid;

internal sealed partial class NativeRecords
{
    [LibraryImport("rrrules")] private static unsafe partial nint rr_records_query(byte* request, int size);
    [LibraryImport("rrrules")] private static partial void rr_records_free(nint response);
    string? lastCode, lastHash;

    internal JsonNode Call(JsonObject original)
    {
        var q = original.DeepClone().AsObject();
        string? action = (string?)q["action"];
        string query = ((string?)q["query"] ?? "").Trim();
        if (action is "lookup" or "claim" && (string?)q["method"] == "code")
        {
            if (query != lastCode)
            {
                lastCode = lastHash = null;
                lastHash = ClaimCodes.Hash(query);
                lastCode = query;
            }
            q["lookupHash"] = lastHash;
        }
        else lastCode = lastHash = null;
        if (action == "code") return ClaimCodes.Generate();
        q["now"] = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        q["query"] = query;
        q["event"] = ((string?)q["event"] ?? "").Trim();
        var folded = new JsonObject();
        void Fold(JsonNode? value)
        {
            if (value is JsonValue v && v.TryGetValue<string>(out var s) && s.Any(c => c > 127))
                folded[s] = string.Concat(s.Select(c => char.ToLowerInvariant(char.ToUpperInvariant(c))));
        }
        Fold(q["query"]); Fold(q["event"]);
        if (q["arena"] is JsonArray arena)
            foreach (var item in arena.OfType<JsonObject>())
            {
                Fold(item["eventName"]); Fold(item["characterName"]);
                if (item["opponent"] is JsonObject other) Fold(other["characterName"]);
            }
        if (q["runs"] is JsonArray runs)
            foreach (var item in runs.OfType<JsonObject>())
            {
                Fold(item["eventName"]);
                if (item["players"] is JsonObject players)
                    foreach (var player in players.Select(p => p.Value).OfType<JsonObject>()) Fold(player["characterName"]);
            }
        q["fold"] = folded;
        byte[] encoded = Encoding.UTF8.GetBytes(q.ToJsonString());
        string reply;
        unsafe
        {
            fixed (byte* input = encoded)
            {
                var result = rr_records_query(input, encoded.Length);
                if (result == 0) throw new OutOfMemoryException();
                try { reply = Marshal.PtrToStringUTF8(result)!; } finally { rr_records_free(result); }
            }
        }
        var envelope = JsonNode.Parse(reply)!.AsObject();
        return envelope["value"] ?? throw new InvalidOperationException((string?)envelope["error"]);
    }
}
