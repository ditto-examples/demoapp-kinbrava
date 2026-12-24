using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using Microsoft.Win32.SafeHandles;
using Runeraid.V1;

namespace RuneRaid;

// Numeric operation values are part of cpp/rules/include/rrraid_bot.h.
internal enum RaidBotOp { Welcome = 11, Refused, Phase, State, Ack, Results, Catch, Reset, Tick }

internal sealed partial class NativeRaidBot : SafeHandleZeroOrMinusOneIsInvalid
{
    [LibraryImport("rrrules")] private static unsafe partial nint rr_raid_bot_create(byte* balance, int size, int skill,
        byte* classId, long seed, int perfect, int player);
    [LibraryImport("rrrules")] private static partial void rr_raid_bot_destroy(nint bot);
    [LibraryImport("rrrules")] private static unsafe partial nint rr_raid_bot_step(NativeRaidBot bot, RaidBotOp op,
        long now, long a, long b, long c, long* fields, int length, out int count);

    internal unsafe NativeRaidBot(string classId, string skill, long seed) : base(true)
    {
        int level = skill.ToLowerInvariant() switch {
            "masher" => 0, "casual" => 1, "good" => 2, "expert" => 3,
            _ => throw new ArgumentException("Unknown Raid bot skill", nameof(skill))
        };
        byte[] json = GameBalance.Bytes;
        byte[] id = Encoding.UTF8.GetBytes(classId + '\0');
        fixed (byte* config = json, hero = id)
            SetHandle(rr_raid_bot_create(config, json.Length, level, hero, seed, 0, 1));
        if (IsInvalid) throw new InvalidDataException("Invalid Raid bot configuration");
    }

    protected override bool ReleaseHandle() { rr_raid_bot_destroy(handle); return true; }

    internal unsafe long[] Step(RaidBotOp op, long now, long a = 0, long b = 0, long c = 0, ReadOnlySpan<long> fields = default)
    {
        fixed (long* input = fields)
        {
            nint result = rr_raid_bot_step(this, op, now, a, b, c, input, fields.Length, out int count);
            if (count < 0) throw new InvalidDataException($"Invalid Raid bot operation {op}");
            long[] copy = new ReadOnlySpan<long>((void*)result, count).ToArray();
            GC.KeepAlive(this);
            return copy;
        }
    }
}

internal sealed class RaidPlayerBot : RulesSession
{
    readonly NativeRaidBot native;
    readonly Stopwatch clock = Stopwatch.StartNew();
    readonly object gate = new();
    readonly CancellationTokenSource stop = new();
    readonly Task? worker;
    bool disposed;

    internal RaidPlayerBot(string classId, long? seed = null, string skill = "good", bool automatic = true)
    {
        native = new(classId, skill, seed ?? Random.Shared.NextInt64());
        if (automatic) worker = Task.Run(Run);
    }

    async Task Run()
    {
        using var timer = new PeriodicTimer(TimeSpan.FromMilliseconds(50));
        try
        {
            while (await timer.WaitForNextTickAsync(stop.Token).ConfigureAwait(false))
                Advance(clock.ElapsedMilliseconds);
        }
        catch (OperationCanceledException) when (stop.IsCancellationRequested) { }
    }

    public override void Send(Envelope message) => Observe(message, clock.ElapsedMilliseconds);

    internal void Observe(Envelope message, long now)
    {
        lock (gate)
        {
            if (disposed) return;
            if (message.Welcome is { } welcome) native.Step(RaidBotOp.Welcome, now, welcome.Slot);
            else if (message.JoinRefused != null) native.Step(RaidBotOp.Refused, now);
            else if (message.Phase is { } phase) native.Step(RaidBotOp.Phase, now, (int)phase.Phase, phase.RoomIndex, (int)phase.Difficulty);
            else if (message.State is { } state) native.Step(RaidBotOp.State, now, state.Tick, Flag(state.Enraged), fields: Snapshot(state));
            else if (message.CastResult is { } cast) native.Step(RaidBotOp.Ack, now, cast.CastId);
            else if (message.RoomResults is { } results)
                native.Step(RaidBotOp.Results, now, results.RoomIndex, Flag(results.LastRoom),
                    fields: results.Heroes.Where(h => h.Continued).Select(h => (long)h.Slot).ToArray());
            else if (message.CatchPrompt is { } prompt) native.Step(RaidBotOp.Catch, now, prompt.CatchId, prompt.WindowMs);
        }
    }

    static long Flag(bool value) => value ? 1L : 0L;
    static long[] Snapshot(State state)
    {
        var drops = state.Loot.Where(l => !l.Claimed).Select(l => (long)l.LootId).ToArray();
        var fields = new List<long>(11 + 14 * state.Monsters.Count + 9 * state.Heroes.Count + state.Hand.Count + state.Belt.Count + drops.Length);
        fields.AddRange([-1, state.YourPowerTenths * 100L, -1, 0, Flag(state.InterruptReady), 0,
            state.Monsters.Count, state.Heroes.Count, state.Hand.Count, state.Belt.Count, drops.Length]);
        for (int i = 0; i < state.Monsters.Count; ++i)
        {
            var m = state.Monsters[i];
            fields.AddRange([i, Flag(m.HpPct > 0), m.HpPct, (int)m.Glow, Flag(m.Frozen), Flag(m.Poisoned),
                Flag(m.Marked), m.Ability, m.AbilityMs, (long)m.AbilityTarget - 1, Flag(m.Boss), 0, m.Id, m.Setups.Length]);
            foreach (char c in m.Setups) fields.Add(c);
        }
        foreach (var h in state.Heroes)
            fields.AddRange([h.Slot, h.Hp, h.MaxHp, h.Life == HeroLife.Unspecified ? (int)HeroLife.Up : (int)h.Life,
                Flag(h.Away), Flag(h.Shielded), Flag(h.Taunting), Flag(h.Guarded), h.RegenTicks]);
        foreach (uint card in state.Hand) fields.Add(card);
        foreach (uint item in state.Belt) fields.Add(item);
        fields.AddRange(drops);
        return fields.ToArray();
    }

    internal void Advance(long now)
    {
        lock (gate)
        {
            if (disposed) return;
            long[] output = native.Step(RaidBotOp.Tick, now);
            for (int i = 0; i < output.Length; i += 7)
            {
                var message = new Envelope { Seq = (uint)output[i + 1], Slot = (uint)output[i + 2] };
                uint id = (uint)output[i + 3];
                long a = output[i + 4], b = output[i + 5], c = output[i + 6];
                switch (output[i])
                {
                    case 0:
                        message.Aim = new() { CardId = id, X = BitConverter.Int32BitsToSingle((int)a), Y = BitConverter.Int32BitsToSingle((int)b) };
                        break;
                    case 1:
                        message.Cast = new() { CastId = id, CardId = (uint)a };
                        if (b >= 0) message.Cast.Target = new() { MonsterIndex = (uint)b };
                        else if (c >= 0) message.Cast.Target = new() { HeroSlot = (uint)c };
                        break;
                    case 2: message.ItemClaim = new() { ItemId = id, TapTimeMs = a }; break;
                    case 3: message.CatchResult = new() { CatchId = id, Success = a != 0, Accuracy = BitConverter.Int32BitsToSingle((int)b) }; break;
                    case 4: message.ContinueRoom = new() { RoomIndex = id }; break;
                    default: throw new InvalidDataException("Unknown Raid bot output");
                }
                Messages.Enqueue(message);
            }
        }
    }

    public override void Dispose()
    {
        lock (gate)
        {
            if (disposed) return;
            disposed = true;
            stop.Cancel();
        }
        try { worker?.GetAwaiter().GetResult(); }
        finally { native.Dispose(); stop.Dispose(); }
    }
}
