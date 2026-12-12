using Microsoft.Win32.SafeHandles;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace RuneRaid;

internal static class GameBalance
{
    internal static byte[] Bytes { get; } = File.ReadAllBytes(Path.Combine(AppContext.BaseDirectory, "Assets", "balance.json"));
    internal static JsonObject Data { get; } = JsonNode.Parse(Bytes)!.AsObject();
}

internal sealed partial class RaidRoom : SafeHandleZeroOrMinusOneIsInvalid
{
    [LibraryImport("rrrules")] private static unsafe partial nint rr_raid_create(byte* balance, int size, long seed);
    [LibraryImport("rrrules")] private static unsafe partial nint rr_raid_command(RaidRoom room, byte* request, int size);
    [LibraryImport("rrrules")] private static partial void rr_raid_free(nint reply);
    [LibraryImport("rrrules")] private static partial void rr_raid_destroy(nint room);

    internal unsafe RaidRoom(long seed) : base(true)
    {
        byte[] balance = GameBalance.Bytes;
        fixed (byte* p = balance) SetHandle(rr_raid_create(p, balance.Length, seed));
        if (IsInvalid) throw new InvalidDataException("The Raid engine could not load the game balance");
    }
    protected override bool ReleaseHandle() { rr_raid_destroy(handle); return true; }

    internal unsafe JsonNode? Call<T>(T command)
    {
        byte[] data = JsonSerializer.SerializeToUtf8Bytes(command);
        fixed (byte* p = data)
        {
            var reply = rr_raid_command(this, p, data.Length);
            if (reply == 0) throw new OutOfMemoryException();
            try
            {
                var result = JsonNode.Parse(Marshal.PtrToStringUTF8(reply)!)!.AsObject();
                if (result["error"] is JsonValue error) throw new InvalidOperationException((string?)error);
                return result["value"];
            }
            finally { rr_raid_free(reply); }
        }
    }
}

internal static partial class GameRules
{
    [LibraryImport("rrrules")] private static unsafe partial nint rr_game_query(byte* request, int size);
    [LibraryImport("rrrules")] private static partial void rr_game_free(nint response);

    internal static JsonNode Call<T>(T request) => CallOptional(request) ?? throw new InvalidDataException("Missing game rule result");

    internal static unsafe JsonNode? CallOptional<T>(T request)
    {
        var bytes = JsonSerializer.SerializeToUtf8Bytes(request);
        fixed (byte* input = bytes)
        {
            var reply = rr_game_query(input, bytes.Length);
            if (reply == 0) throw new OutOfMemoryException();
            try
            {
                var envelope = JsonNode.Parse(Marshal.PtrToStringUTF8(reply)!)!;
                if (envelope["error"] != null) throw new InvalidDataException((string?)envelope["error"]);
                return envelope["value"];
            }
            finally { rr_game_free(reply); }
        }
    }
}
