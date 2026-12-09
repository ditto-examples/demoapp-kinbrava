using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using DittoSDK;

namespace RuneRaid;

// Both Ditto writes may be repeated. The cleartext code stays local to the device that earned it.
internal static class ArenaOutbox
{
    sealed record Entry(PrizeCode? Prize, JsonObject Result, JsonObject Match, bool Confirmed = true);
    static readonly object gate = new();
    static string Key(string value) => Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(value)));
    static string Folder(Profile profile) => Path.Combine(Profile.Folder, "arena-outbox", Key(profile.DeviceId));

    public static void Stage(Profile profile, string matchId, PrizeCode? prize, JsonObject result, JsonObject match, bool confirmed = true)
    {
        var directory = Folder(profile);
        lock (gate)
        {
            Directory.CreateDirectory(directory);
            var path = Path.Combine(directory, Key(profile.HeroId + "/" + matchId) + ".pending");
            var ready = Path.ChangeExtension(path, ".json");
            var existing = File.Exists(path) ? Read(path) : File.Exists(ready) ? Read(ready) : null;
            // A late confirmed result replaces provisional attendance, even after a failed partial publish.
            if (existing == null || (confirmed && !existing.Confirmed))
            {
                var temp = Path.Combine(directory, Path.GetRandomFileName());
                try
                {
                    using (var file = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                    {
                        JsonSerializer.Serialize(file, new Entry(prize, result, match, confirmed));
                        file.Flush(flushToDisk: true);
                    }
                    File.Move(temp, path, true);
                }
                finally { File.Delete(temp); }
            }
            RestorePrizes(profile);
        }
    }

    public static void RestorePrizes(Profile profile)
    {
        lock (gate)
        {
            var directory = Folder(profile);
            if (!Directory.Exists(directory)) return;
            // A restored profile backup can predate an award that was ready to publish.
            foreach (var path in Directory.GetFiles(directory, "*.json").Concat(Directory.GetFiles(directory, "*.pending")))
            {
                bool pending = Path.GetExtension(path) == ".pending";
                var entry = Read(path);
                if (entry == null) continue;
                if (entry.Prize is { } prize)
                {
                    bool missing = !profile.Prizes.Contains(prize);
                    if (missing)
                    {
                        profile.Prizes.Add(prize);
                        if (profile.Prizes.Count > 100) profile.Prizes.RemoveAt(0);
                    }
                    // Retry an unfinished profile save even if this process already has the code in memory.
                    if (pending || missing) profile.Save();
                }
                if (pending) File.Move(path, Path.ChangeExtension(path, ".json"), true);
            }
        }
    }

    static Entry? Read(string path)
    {
        try
        {
            var entry = JsonSerializer.Deserialize<Entry>(File.ReadAllBytes(path));
            if (entry?.Result == null || entry.Match == null) throw new JsonException("Incomplete Arena award");
            return entry;
        }
        catch (JsonException e)
        {
            // Keep the original for recovery and continue loading the player's other awards.
            File.Move(path, path + ".damaged-" + Guid.NewGuid().ToString("N"));
            Console.Error.WriteLine("Damaged pending Arena award: " + e.Message);
            return null;
        }
    }

    public static Task<bool> Publish(Profile profile, Ditto ditto) => Publish(profile, async (collection, document) =>
    {
        using var result = await ditto.Store.ExecuteAsync($"INSERT INTO {collection} DOCUMENTS (:doc) ON ID CONFLICT DO UPDATE",
            new() { ["doc"] = Documents.Value(document)! });
    });

    internal static async Task<bool> Publish(Profile profile, Func<string, JsonObject, Task> write)
    {
        var directory = Folder(profile);
        if (!Directory.Exists(directory)) return true;
        bool sent = true;
        foreach (var path in Directory.GetFiles(directory, "*.json"))
        {
            try
            {
                // An unfinished upgrade takes precedence over its predecessor, including after restart.
                if (File.Exists(Path.ChangeExtension(path, ".pending"))) { sent = false; continue; }
                var entry = Read(path);
                if (entry == null) { sent = false; continue; }
                await write("arenaResults", entry.Result);
                await write("arenaMatches", entry.Match);
                File.Delete(path);
            }
            catch (Exception error)
            {
                sent = false;
                Console.Error.WriteLine("Pending Arena result: " + error.Message);
            }
        }
        return sent;
    }
}
