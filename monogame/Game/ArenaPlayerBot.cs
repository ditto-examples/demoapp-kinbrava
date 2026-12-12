using System.Diagnostics;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class NativeArenaBot : SafeHandleZeroOrMinusOneIsInvalid
{
    [LibraryImport("rrrules")] private static unsafe partial nint rr_bot_create(int* cards, int fields, int power, int stale);
    [LibraryImport("rrrules")] private static partial void rr_bot_destroy(nint bot);
    [LibraryImport("rrrules")] private static unsafe partial int rr_bot_pick(NativeArenaBot bot, int* views, int seats, int slot, int* hand, int count, int solo);
    [LibraryImport("rrrules")] private static unsafe partial int rr_bot_target(NativeArenaBot bot, int* views, int seats, int slot, int card);

    internal unsafe NativeArenaBot(ArenaNumbers numbers) : base(true)
    {
        var fields = new List<int>();
        foreach (var c in numbers.RoomCards)
        {
            int aim = c.Hero.Attack != 0 ? 0 : c.Self != 0 ? 1 : c.Ally != 0 ? 2 : c.AllyOrSelf != 0 ? 3 : 4;
            int support = c.Hero.SoloHealPct > 0 || c.HealCatch != 0 ? 1 : c.GuardMs > 0 ? 2 :
                c.Hero.BlockMs > 0 ? 3 : c.PowerGift > 0 ? 4 : 0;
            fields.AddRange([c.Hero.Id, c.Hero.Cost, c.Hero.Damage, c.Hero.Element, aim, c.Revive, support]);
        }
        fixed (int* data = fields.ToArray()) SetHandle(rr_bot_create(data, fields.Count, numbers.RoomConfig.MaxPower, 5));
        if (IsInvalid) throw new InvalidDataException("Invalid Arena bot configuration");
    }

    protected override bool ReleaseHandle() { rr_bot_destroy(handle); return true; }

    internal unsafe (int Card, int Target)? Choose(TourneyState state, int slot)
    {
        int count = state.Heroes.Count;
        if (count is not (2 or 4) || (uint)slot >= count || state.Hand.Count == 0) return null;
        Span<int> views = stackalloc int[6 * count];
        uint seen = 0;
        foreach (var h in state.Heroes)
        {
            if (h.Slot >= count || (seen & (1u << (int)h.Slot)) != 0) return null;
            seen |= 1u << (int)h.Slot;
            int i = (int)h.Slot * 6;
            views[i] = h.MaxHp == 0 ? 0 : (int)((long)h.Hp * 1000 / h.MaxHp);
            views[i + 1] = h.Slot == slot ? (int)state.PowerMilli : 0;
            views[i + 2] = h.Glowing ? Array.IndexOf(ArenaNumbers.Elements, h.Weakness) : -1;
            views[i + 3] = h.KnockedOut ? 1 : 0;
            views[i + 4] = h.Shielded ? 1 : 0;
            views[i + 5] = h.Guarded ? 1 : 0;
        }
        int[] hand = state.Hand.Select(id => (int)id).ToArray();
        fixed (int* v = views, h = hand)
        {
            int card = rr_bot_pick(this, v, count, slot, h, hand.Length, 0);
            int target = rr_bot_target(this, v, count, slot, card);
            return target < 0 ? null : (card, target);
        }
    }
}

internal sealed class ArenaPlayerBot : RulesSession
{
    readonly Stopwatch clock = Stopwatch.StartNew();
    readonly NativeArenaBot bot = new(ArenaNumbers.Current);
    long nextCast;
    ulong castId;

    public override void Send(Envelope message)
    {
        if (message.TourneyState is not { } state || clock.ElapsedMilliseconds < nextCast) return;
        if (bot.Choose(state, (int)message.Slot) is not { } move) return;
        Messages.Enqueue(new() { Slot = message.Slot, TourneyCast = new() {
            CardId = (uint)move.Card, TargetSlot = (uint)move.Target, CastId = ++castId } });
        nextCast = clock.ElapsedMilliseconds + 1500;
    }
    public override void Dispose() => bot.Dispose();
}
