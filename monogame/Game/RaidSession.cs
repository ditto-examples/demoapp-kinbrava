using System.Collections.Concurrent;
using System.Diagnostics;
using System.Text.Json.Nodes;
using Runeraid.V1;

namespace RuneRaid;

internal sealed class RaidSession : RulesSession
{
    readonly ConcurrentQueue<Envelope> input = new();
    readonly ConcurrentQueue<uint> hostContinues = new();
    readonly CancellationTokenSource stop = new();
    readonly Task worker;
    readonly RaidRoom room;
    readonly RaidWire wire;
    readonly RaidPlayerBot?[] bots;
    readonly string[] ids;
    readonly JsonObject? config;
    readonly long startedAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
    // The room's sound moments, one per rules event that has any (host bots included), filled on the worker thread, only
    // for a table (a configuration): its host plays them (RaidTable.RoomSounds). A practice room makes none: its player
    // path plays its hero's moments.
    internal readonly ConcurrentQueue<SoundNative.HostEvent> RoomSounds = new();

    internal RaidSession(string[] classes, string? configuration)
    {
        config = configuration == null ? null : JsonNode.Parse(configuration)!.AsObject();
        ids = config?["seats"]?.AsArray().Select(s => (string)s!["playerId"]!).ToArray() ??
            Enumerable.Range(0, classes.Length).Select(s => $"seat-{s}").ToArray();
        long seed = BitConverter.ToInt64(System.Security.Cryptography.RandomNumberGenerator.GetBytes(8));
        room = new RaidRoom(seed);
        bots = new RaidPlayerBot?[classes.Length];
        wire = new RaidWire(room, ids, Deliver);
        if (config != null)
            wire.RoomEvent = e =>
            {
                var sound = RaidHostSounds.From(e);
                if (sound.Type >= 0) RoomSounds.Enqueue(sound);
            };
        try
        {
            var botSeats = config == null ? Enumerable.Range(1, classes.Length - 1).ToHashSet() :
                config["botSlots"]!.AsArray().Select(i => (int)i!).ToHashSet();
            for (int s = 0; s < classes.Length; ++s)
            {
                // The host picks each bot's skill when it adds the bot (Swift HostBotsSection's SKILL).
                string skill = (string?)config?["botSkills"]?[s] is { Length: > 0 } chosen ? chosen : "good";
                if (botSeats.Contains(s)) bots[s] = new RaidPlayerBot(classes[s], seed ^ s, skill, automatic:false);
                if ((bool?)room.Call(new { op = "addPlayer", id = ids[s], classId = classes[s], nowMs = 0 }) != true)
                    throw new InvalidDataException("The Raid rules refused a configured seat");
                Deliver(s, new() { Welcome = new() { Slot = (uint)s, PlayerCount = (uint)ids.Length } }, 0);
            }
            if (config != null)
            {
                var votes = config["votes"]!.AsArray();
                for (int s = 0; s < Math.Min(votes.Count,ids.Length); ++s)
                    if (Enum.TryParse<Difficulty>((string?)votes[s], true, out var d) && d != Difficulty.Unspecified)
                        room.Call(new { op = "vote", id = ids[s], difficulty = d.ToString().ToLowerInvariant() });
                if ((string?)config["difficulty"] is { } pick && pick != "vote") room.Call(new { op = "setHostDifficulty", pick });
                if ((bool?)config["office"] == true) room.Call(new { op = "requestDittoOffice" });
            }
            room.Call(new { op = "startRoom", nowMs = 0, roomKind = (string?)null });
            Broadcast(wire.PhasePacket(Properties()), 0);
            worker = Task.Run(Run);
        }
        catch
        {
            foreach (var bot in bots) bot?.Dispose();
            room.Dispose(); stop.Dispose();
            throw;
        }
    }

    JsonNode Properties() => room.Call(new { op = "properties" })!;
    void Deliver(int slot, Envelope packet, long now)
    {
        if ((uint)slot >= ids.Length) return;
        packet.Slot = (uint)slot;
        if (config != null && packet.Phase != null) packet.Phase.RunId = (string)config["runId"]!;
        if (bots[slot] == null || (config != null && slot == 0)) Messages.Enqueue(packet);
        bots[slot]?.Observe(packet, now);
    }
    void Broadcast(Envelope e, long now)
    {
        for (int s = 0; s < ids.Length; ++s) Deliver(s,e.Clone(),now);
    }
    async Task Run()
    {
        var clock = Stopwatch.StartNew();
        long lastState = -100;
        try
        {
            while (!stop.IsCancellationRequested)
            {
                long now = clock.ElapsedMilliseconds;
                while (input.TryDequeue(out var e)) Handle(e,now);
                while (hostContinues.TryDequeue(out uint roomIndex))
                    room.Call(new { op = "hostContinue", roomIndex, nowMs = now });
                for (int s = 0; s < bots.Length; ++s) if (bots[s] is { } bot)
                {
                    bot.Advance(now);
                    while (bot.Messages.TryDequeue(out var motion)) wire.Handle(s,motion,now);
                }
                bool advanced = (bool?)room.Call(new { op = "tick", nowMs = now }) == true;
                var p = Properties();
                if (advanced) Broadcast(wire.PhasePacket(p),now);
                wire.Events(now);
                if (now - lastState >= 100) { wire.States(now); lastState = now; }
                if ((bool?)p["lost"] == true || (bool?)p["ended"] == true || (bool?)p["won"] == true)
                {
                    if (config != null) WriteRecord();
                    var outcome = (bool?)p["won"] == true ? RaidOutcome.Victory :
                        (bool?)p["lost"] == true ? RaidOutcome.Defeat : RaidOutcome.Ended;
                    Broadcast(new() { Phase = new() { Phase = Phase.Results, Outcome = outcome, Score = RaidWire.Count(p["score"]),
                        RoomCount = RaidWire.Count(p["roomCount"]), RoomsCleared = RaidWire.Count(p["roomsCleared"]) } }, now);
                    break;
                }
                await Task.Delay(50,stop.Token).ConfigureAwait(false);
            }
        }
        catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
        catch (Exception e) { status = e.Message; }
    }
    void Handle(Envelope e, long now)
    {
        int slot = (int)e.Slot;
        if ((uint)slot >= ids.Length) return;
        if (config != null && e.Phase?.Phase == Phase.Results) room.Call(new { op = "end" });
        else if (config != null && e.Hello is { } hello)
        {
            var seat = config["seats"]![slot]!;
            if (hello.BotMode) { seat["isBot"] = true; seat["codeHash"] = null; }
            else if ((bool?)seat["isBot"] != true && hello.HeroId == (string?)seat["heroId"] && hello.CodeHash.Length > 0)
                seat["codeHash"] = hello.CodeHash;
        }
        else if (config != null && e.State is { Heroes.Count: > 0 } state)
            room.Call(new { op = "setAway", id = ids[slot], away = state.Heroes[0].Away, nowMs = now });
        else wire.Handle(slot,e,now);
    }

    void WriteRecord()
    {
        var cfg = config!;
        string run = (string)cfg["runId"]!;
        string directory = (string)cfg["directory"]!;
        var record = room.Call(new
        {
            op = "runRecord", document = true, runId = run, startedAtMs = startedAt,
            endedAtMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds(), hostCode = cfg["hostCode"],
            tableLabel = cfg["tableLabel"], eventName = cfg["eventName"], seats = cfg["seats"]
        });
        if (record == null) return;
        Directory.CreateDirectory(directory);
        string path = Path.Combine(directory,run + ".partial");
        File.WriteAllText(path,record.ToJsonString());
        File.Move(path,Path.Combine(directory,run + ".json"),true);
    }
    internal void HostContinue(uint roomIndex) => hostContinues.Enqueue(roomIndex);

    public override void Send(Envelope message) => input.Enqueue(message);
    public override void Dispose()
    {
        stop.Cancel();
        worker.GetAwaiter().GetResult();
        foreach (var bot in bots) bot?.Dispose();
        room.Dispose(); stop.Dispose();
    }
}
