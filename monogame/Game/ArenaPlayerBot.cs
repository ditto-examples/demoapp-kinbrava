using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json;
using Microsoft.Win32.SafeHandles;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class NativeArenaBot : SafeHandleZeroOrMinusOneIsInvalid
{
    [LibraryImport("rrrules")] private static unsafe partial nint rr_game_arena_bot(byte* balance, int size, int stale);
    [LibraryImport("rrrules")] private static partial void rr_bot_destroy(nint bot);
    [LibraryImport("rrrules")] private static unsafe partial int rr_bot_pick(NativeArenaBot bot, int* views, int seats, int slot, int* hand, int count, int solo);
    [LibraryImport("rrrules")] private static unsafe partial int rr_bot_target(NativeArenaBot bot, int* views, int seats, int slot, int card);

    [LibraryImport("rrrules")] private static partial int rr_bot_tap(NativeArenaBot bot, int card);
    internal enum CardAim { Unknown = -1, Opponent, Partner, Revive, Me, MeOrPartner }
    internal CardAim Aim(uint card) => (CardAim)rr_bot_tap(this, (int)card);

    static readonly Lazy<byte[]> singles = new(() => TournamentBalance("tournamentBalance"));
    static readonly Lazy<byte[]> doubles = new(() => TournamentBalance("twoVTwoBalance"));
    static byte[] TournamentBalance(string op) => JsonSerializer.SerializeToUtf8Bytes(
        GameRules.Call(new { op, balance = GameBalance.Data }));

    internal unsafe NativeArenaBot(int seats, bool tournament) : base(true)
    {
        var bytes = !tournament ? GameBalance.Bytes : seats == 4 ? doubles.Value : singles.Value;
        fixed (byte* data = bytes) SetHandle(rr_game_arena_bot(data, bytes.Length, 5));
        if (IsInvalid) throw new InvalidDataException("Invalid Arena bot configuration");
    }

    protected override bool ReleaseHandle() { rr_bot_destroy(handle); return true; }

    static bool ReadViews(TourneyState state, int slot, Span<int> views)
    {
        int count = state.Heroes.Count;
        if (count is not (2 or 4) || (uint)slot >= count) return false;
        uint seen = 0;
        foreach (var h in state.Heroes)
        {
            if (h.Slot >= count || (seen & (1u << (int)h.Slot)) != 0) return false;
            seen |= 1u << (int)h.Slot;
            int i = (int)h.Slot * 6;
            views[i] = h.MaxHp == 0 ? 0 : (int)((long)h.Hp * 1000 / h.MaxHp);
            views[i + 1] = h.Slot == slot ? (int)state.PowerMilli : 0;
            views[i + 2] = h.Glowing ? Array.IndexOf(ArenaNumbers.Elements, h.Weakness) : -1;
            views[i + 3] = h.KnockedOut ? 1 : 0;
            views[i + 4] = h.Shielded ? 1 : 0;
            views[i + 5] = h.Guarded ? 1 : 0;
        }
        return true;
    }

    internal unsafe int Target(TourneyState state, int slot, uint card)
    {
        Span<int> views = stackalloc int[24];
        if (!ReadViews(state, slot, views)) return -1;
        fixed (int* v = views) return rr_bot_target(this, v, state.Heroes.Count, slot, (int)card);
    }

    internal unsafe (int Card, int Target)? Choose(TourneyState state, int slot)
    {
        int count = state.Heroes.Count;
        Span<int> views = stackalloc int[24];
        if (state.Hand.Count == 0 || !ReadViews(state, slot, views)) return null;
        int[] hand = state.Hand.Where(id => !state.BlockedCards.Contains(id)).Select(id => (int)id).ToArray();
        if (hand.Length == 0) return null;
        fixed (int* v = views, h = hand)
        {
            int card = rr_bot_pick(this, v, count, slot, h, hand.Length, 0);
            int target = rr_bot_target(this, v, count, slot, card);
            return target < 0 ? null : (card, target);
        }
    }
}

internal sealed class ArenaPlayerBot(bool tournament = true) : RulesSession
{
    readonly Stopwatch clock = Stopwatch.StartNew();
    NativeArenaBot? bot;
    int seats;
    long nextCast;
    ulong castId;

    public override void Send(Envelope message)
    {
        if (message.TourneyState is not { } state || clock.ElapsedMilliseconds < nextCast) return;
        if (bot == null || seats != state.Heroes.Count)
        {
            seats = state.Heroes.Count;
            bot?.Dispose();
            bot = new NativeArenaBot(seats, tournament);
        }
        if (bot.Choose(state, (int)message.Slot) is not { } move) return;
        Messages.Enqueue(new() { Slot = message.Slot, TourneyCast = new() {
            CardId = (uint)move.Card, TargetSlot = (uint)move.Target, CastId = ++castId } });
        nextCast = clock.ElapsedMilliseconds + 1500;
    }
    public override void Dispose() => bot?.Dispose();
}
