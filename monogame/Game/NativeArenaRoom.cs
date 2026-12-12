using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class NativeArenaRoom : SafeHandleZeroOrMinusOneIsInvalid
{
    [StructLayout(LayoutKind.Sequential)]
    internal struct Config { internal int MaxPower, GuardDamagePct, ReviveHpPct; internal long Duration; }
    [StructLayout(LayoutKind.Sequential)]
    internal struct RoomCard
    {
        internal NativeArenaHero.Card Hero;
        internal int Ally, AllyOrSelf, Self, Revive, HealCatch, PowerGift, TargetsAll;
        internal long GuardMs;
    }
    [StructLayout(LayoutKind.Sequential)]
    struct RoomEvent { internal int Kind, Caster, Target, Aimed, Card, Damage, Weak, Blocked, Reflected, KnockedOut, Healed, Power, Revived, Shielded, Guarded; internal long At; }
    [StructLayout(LayoutKind.Sequential)]
    struct Result { internal int Ended, Winner, Reason; internal long At; }
    [LibraryImport("rrrules")] private static unsafe partial nint rr_room_create(in Config config, nint* heroes, int count, RoomCard* cards, int cardCount, uint bots, long start);
    [LibraryImport("rrrules")] private static partial void rr_room_destroy(nint room);
    [LibraryImport("rrrules")] private static partial int rr_room_cast(NativeArenaRoom room, int slot, int card, int target, long now);
    [LibraryImport("rrrules")] private static partial void rr_room_tick(NativeArenaRoom room, long now);
    [LibraryImport("rrrules")] private static partial NativeArenaHero.View rr_room_view(NativeArenaRoom room, int slot, long now);
    [LibraryImport("rrrules")] private static partial int rr_room_guarded(NativeArenaRoom room, int slot);
    [LibraryImport("rrrules")] private static partial int rr_room_damage(NativeArenaRoom room, int slot);
    [LibraryImport("rrrules")] private static unsafe partial int rr_room_hand(NativeArenaRoom room, int slot, int* hand, int count);
    [LibraryImport("rrrules")] private static partial int rr_room_event_next(NativeArenaRoom room, out RoomEvent ev);
    [LibraryImport("rrrules")] private static partial long rr_room_remaining(NativeArenaRoom room);
    [LibraryImport("rrrules")] private static partial Result rr_room_result_of(NativeArenaRoom room);
    readonly int slots;
    readonly string match;
    bool finished;
    internal unsafe NativeArenaRoom(string[] classes, uint bots, string match) : base(true)
    {
        this.match = match;
        slots = classes.Length;
        var numbers = ArenaNumbers.ForRoom(slots);
        var initial = new List<NativeArenaHero>(slots);
        try
        {
            foreach (var id in classes) initial.Add(numbers.Hero(id, 0));
            var handles = initial.Select(h => h.DangerousGetHandle()).ToArray();
            fixed (nint* h = handles)
            fixed (RoomCard* cards = numbers.RoomCards)
                SetHandle(rr_room_create(numbers.RoomConfig, h, slots, cards, numbers.RoomCards.Length, bots, 0));
        }
        finally { foreach (var h in initial) h.Dispose(); }
        if (IsInvalid) throw new InvalidDataException("Invalid tournament setup");
    }
    protected override bool ReleaseHandle() { rr_room_destroy(handle); return true; }

    internal void Update(long now, IEnumerable<Envelope> input, Action<Envelope> emit)
    {
        if (finished) return;
        foreach (var message in input)
        {
            if (message.TourneyCast is not { } cast) continue;
            int status = rr_room_cast(this, (int)message.Slot, (int)cast.CardId, (int)cast.TargetSlot, now);
            emit(new() { Slot = message.Slot, TourneyCastResult = new() { CastId = cast.CastId, Status = (TourneyCastStatus)(status + 1) } });
        }
        rr_room_tick(this, now);
        while (rr_room_event_next(this, out var e) != 0)
        {
            if (e.Kind == 1)
            {
                var hit = new TourneyHit { CasterSlot = (uint)e.Caster, TargetSlot = (uint)e.Target, CardId = (uint)e.Card,
                    Damage = (uint)e.Damage, Weakness = e.Weak != 0, Blocked = e.Blocked != 0, Reflected = e.Reflected != 0, KnockedOut = e.KnockedOut != 0 };
                if (e.Target != e.Aimed) hit.AimedSlot = (uint)e.Aimed;
                emit(new() { TourneyHit = hit });
            }
            if (e.Kind == 2) emit(new() { TourneyAssist = new() { CasterSlot = (uint)e.Caster, TargetSlot = (uint)e.Target,
                CardId = (uint)e.Card, Healed = (uint)e.Healed, Power = (uint)e.Power, Revived = e.Revived != 0,
                Shielded = e.Shielded != 0, Guarded = e.Guarded != 0 } });
            if (e.Kind == 3) emit(new() { TourneyHit = new() { TargetSlot = (uint)e.Target, Damage = (uint)e.Damage, Poison = true } });
        }
        var heroes = new TourneyHeroState[slots];
        var views = new NativeArenaHero.View[slots];
        for (int slot = 0; slot < slots; ++slot)
        {
            var v = views[slot] = rr_room_view(this, slot, now);
            heroes[slot] = new() { Slot = (uint)slot, Hp = (uint)v.Hp, MaxHp = (uint)v.MaxHp, Weakness = ArenaNumbers.Elements[v.Weakness],
                Glowing = v.Glowing != 0, KnockedOut = v.Hp == 0, Shielded = v.Shielded != 0, Reflecting = v.Reflecting != 0,
                Poisoned = v.Poisoned != 0, Marked = v.Marked != 0, Guarded = rr_room_guarded(this, slot) != 0 };
        }
        for (int seat = 0; seat < (match == "local" ? 1 : slots); ++seat)
        {
            var state = new TourneyState { MatchId = match, MsLeft = (uint)rr_room_remaining(this), PowerMilli = (uint)views[seat].PowerMilli };
            state.Heroes.Add(heroes);
            state.Hand.Add(Hand(seat).Select(id => (uint)id));
            emit(new() { Slot = (uint)seat, TourneyState = state });
        }
        var result = rr_room_result_of(this);
        if (result.Ended == 0) return;
        var outcome = new TourneyOutcome { WinnerSlot = slots == 2 ? result.Winner : 0, WinnerTeam = slots == 4 ? result.Winner : 0,
            End = (TourneyEnd)result.Reason };
        for (int s = 0; s < slots; ++s)
        {
            outcome.HpPerMille.Add((uint)((long)views[s].Hp * 1000 / views[s].MaxHp));
            outcome.DamageDealt.Add((uint)rr_room_damage(this, s));
        }
        emit(new() { TourneyMatch = new() { MatchId = match, Phase = TourneyPhase.Finished, Outcome = outcome } });
        finished = true;
    }
    unsafe int[] Hand(int seat)
    {
        var hand = new int[rr_room_hand(this, seat, null, 0)];
        fixed (int* p = hand) rr_room_hand(this, seat, p, hand.Length);
        return hand;
    }
}
