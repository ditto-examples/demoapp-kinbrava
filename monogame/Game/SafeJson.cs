using System.Text.Json;
using System.Text.Json.Nodes;

namespace RuneRaid;

// Reads synced documents written by other peers. A missing field or a field of the wrong type reads as null, never throws,
// like Swift's `as?` guards, so one bad document is skipped instead of ending a session.
internal static class SafeJson
{
    internal static JsonNode? Parse(string json)
    {
        try { return JsonNode.Parse(json); }
        catch (JsonException) { return null; }
    }

    internal static JsonNode? Field(JsonNode? node, string key) =>
        node is JsonObject o && o.TryGetPropertyValue(key, out var value) ? value : null;

    internal static JsonObject? Object(JsonNode? node, string key) => Field(node, key) as JsonObject;

    internal static string? String(JsonNode? node, string key) =>
        Field(node, key) is JsonValue v && v.TryGetValue(out string? s) ? s : null;

    internal static bool? Bool(JsonNode? node, string key) =>
        Field(node, key) is JsonValue v && v.TryGetValue(out bool b) ? b : null;

    internal static long? Long(JsonNode? node, string key)
    {
        if (Field(node, key) is not JsonValue v) return null;
        if (v.TryGetValue(out long l)) return l;
        if (v.TryGetValue(out int i)) return i; // a value built in memory from an int (JsonValue<int>) is not a long
        if (v.TryGetValue(out double d) && double.IsFinite(d) && d == Math.Floor(d) && Math.Abs(d) < 9e18) return (long)d;
        return null;
    }

    internal static int? Int(JsonNode? node, string key) =>
        Long(node, key) is long l && l is >= int.MinValue and <= int.MaxValue ? (int)l : null;
}
