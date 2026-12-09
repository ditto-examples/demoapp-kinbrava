using System.Text.Json.Nodes;

namespace RuneRaid;

// The SDK accepts CLR maps, arrays and scalar values. Keep integer timestamps as integers.
internal static class Documents
{
    internal static object? Value(JsonNode? node) => node switch
    {
        null => null,
        JsonObject doc => doc.ToDictionary(pair => pair.Key, pair => Value(pair.Value)),
        JsonArray array => array.Select(Value).ToArray(),
        JsonValue scalar when scalar.TryGetValue<string>(out var s) => s,
        JsonValue scalar when scalar.TryGetValue<bool>(out var b) => b,
        JsonValue scalar when scalar.TryGetValue<long>(out var n) => n,
        JsonValue scalar when scalar.TryGetValue<double>(out var d) => d,
        _ => throw new InvalidDataException("Unsupported Ditto document value")
    };
}
