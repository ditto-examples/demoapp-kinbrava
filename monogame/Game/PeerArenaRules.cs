using System.Runtime.InteropServices;
using Runeraid.V1;

namespace RuneRaid;

// Polled by the Arena network worker, which owns both this state and the native heroes.
internal sealed partial class PeerArenaRules : IDisposable
{
    [StructLayout(LayoutKind.Sequential)]
    internal struct Stamp
    {
        internal long Ms;
        internal int Counter;
        internal readonly HlcStamp Wire() => new() { Ms = (ulong)Ms, Counter = (uint)Counter };
    }
    [StructLayout(LayoutKind.Sequential)]
    internal struct End { internal Stamp Stamp; internal int Dead, Hp; }

    [StructLayout(LayoutKind.Sequential)]
    struct StartFlow { internal long Target, Agreed, OwnTarget, Received, Countdown; internal int Owner, Counting, HasAgreed, Waiting, Started, Via; }

    [LibraryImport("rrrules")] private static partial int rr_arena_result(End mine, End theirs, int smallerKey);
    [LibraryImport("rrrules")] private static partial Stamp rr_stamp_wire(long ms, int counter);
    [LibraryImport("rrrules")] private static partial Stamp rr_stamp_limit(Stamp stamp, long now, long window, int futureOnly);
    [LibraryImport("rrrules")] private static unsafe partial void rr_offset_add(long* samples, long now, int rtt, long responder);
    [LibraryImport("rrrules")] private static unsafe partial int rr_offset_best(long* samples, out long offset);
    [LibraryImport("rrrules")] private static partial int rr_end_status(int mine, int theirs, long since, long now);
    [LibraryImport("rrrules")] private static partial Stamp rr_clock_tick(Stamp previous, long now);
    [LibraryImport("rrrules")] private static partial Stamp rr_clock_merge(Stamp previous, Stamp remote, long now);
    [LibraryImport("rrrules")] private static partial int rr_start_countdown(ref StartFlow flow, long now);
    [LibraryImport("rrrules")] private static partial int rr_start_receive(ref StartFlow flow, long agreed, long now, long offset, int hasOffset);
    [LibraryImport("rrrules")] private static partial int rr_start_tick(ref StartFlow flow, long now, long offset, int hasOffset);

    readonly string match, classId;
    readonly bool owner;
    readonly ArenaReplayWitness witness;
    readonly long[] offsetSamples = new long[33]; // RR_OFFSET_FIELDS
    readonly Dictionary<uint, uint> sent = new();
    readonly HashSet<uint> received = new();
    readonly Queue<Envelope> inbox = new();
    internal readonly Queue<Envelope> Messages = new();
    NativeArenaHero? hero;
    ArenaState remote;
    StartFlow flow;
    Stamp clock;
    End? mine, theirs;
    ArenaHit? finalBlow;
    ArenaKo? endPacket;
    long sinceEnd, lastEnd = -1000, lastPing = -1000, lastState = -100;
    long? offset;
    uint sequence;
    bool finished, provisional;

    internal PeerArenaRules(string match, string classId, string otherClass, bool owner)
    {
        this.match = match;
        this.classId = classId;
        this.owner = owner;
        flow = new() { Owner = owner ? 1 : 0, Countdown = ArenaNumbers.CountdownMs };
        var shadow = NativeArenaHero.Create(otherClass, 0, match + (owner ? "/1" : "/0"));
        uint hp = (uint)NativeArenaHero.rr_arena_snapshot(shadow, 0).MaxHp;
        remote = new() { Hp = hp, MaxHp = hp };
        witness = new(shadow);
    }

    internal bool AcceptsRegen(uint card) => hero != null && NativeArenaHero.rr_arena_accepts_regen(hero, (int)card) != 0;
    internal void Send(Envelope packet) => inbox.Enqueue(packet);
    long MatchClock(long now) => now + (owner ? 0 : offset ?? 0);
    static long Signed(ulong wire) => (long)Math.Min(wire, (ulong)long.MaxValue);
    static Stamp ReadStamp(HlcStamp wire, long now, bool isEnd) =>
        rr_stamp_limit(rr_stamp_wire(unchecked((long)wire.Ms), unchecked((int)wire.Counter)), now, 2000, isEnd ? 1 : 0);

    unsafe void ObserveClock(long now, Pong pong)
    {
        int rtt = unchecked((int)((uint)now - pong.ClientTimeMs));
        fixed (long* samples = offsetSamples)
        {
            rr_offset_add(samples, now, rtt, unchecked((long)pong.ResponderTimeMs));
            offset = rr_offset_best(samples, out long best) == 0 ? null : best;
        }
    }

    internal void Poll(long now)
    {
        if (now - lastPing >= 500)
        {
            Messages.Enqueue(new() { Ping = new() { ClientTimeMs = (uint)now } });
            lastPing = now;
        }
        while (inbox.TryDequeue(out var e))
        {
            if (e.Pong is { } pong) ObserveClock(now, pong);
            if (e.Ping is { } ping)
                Messages.Enqueue(new() { Pong = new() { ClientTimeMs = ping.ClientTimeMs, ResponderTimeMs = (ulong)now } });
            if (e.ArenaHello is { ProtocolVersion: 14 } hello && hello.MatchId == match && rr_start_countdown(ref flow, now) != 0)
                Messages.Enqueue(new() { ArenaStart = new() { StartMatchMs = (ulong)flow.Agreed } });
            if (e.ArenaStart is { } start)
                rr_start_receive(ref flow, Signed(start.StartMatchMs), now, offset ?? 0, offset.HasValue ? 1 : 0);
            if (e.ArenaState != null) remote = e.ArenaState;
            if (hero != null) ReceiveLive(e, hero, now);
        }
        if (hero == null && rr_start_tick(ref flow, now, offset ?? 0, offset.HasValue ? 1 : 0) != 0)
            hero = NativeArenaHero.Create(classId, flow.Target, match + (owner ? "/0" : "/1"));
        if (hero == null) return;
        var view = NativeArenaHero.rr_arena_snapshot(hero, now);
        if (!mine.HasValue && (view.Hp == 0 || now - flow.Target >= ArenaNumbers.MatchMs || theirs.HasValue))
        {
            var end = new End { Dead = view.Hp == 0 ? 1 : 0, Hp = (int)((long)view.Hp * 1000 / view.MaxHp) };
            if (end.Dead != 0) end.Stamp = clock = rr_clock_tick(clock, MatchClock(now));
            NativeArenaHero.rr_arena_seal(hero, now);
            mine = end;
            sinceEnd = now;
            endPacket = new() { Standing = end.Dead == 0, HpPerMille = (uint)end.Hp, AtMs = (uint)(now - flow.Target), LogSeq = sequence };
            if (end.Dead != 0) endPacket.Hlc = end.Stamp.Wire();
        }
        if (endPacket != null && now - lastEnd >= 300)
        {
            Messages.Enqueue(new() { ArenaKo = endPacket });
            lastEnd = now;
        }
        int? verdict = null;
        if (!finished && mine is { } a && theirs is { } b)
        {
            verdict = rr_arena_result(a, b, owner ? 1 : 0);
            if (a.Dead != 0 && b.Dead != 0)
            {
                if (verdict > 0) NativeArenaHero.rr_arena_void_knockout(hero);
                if (verdict < 0 && finalBlow != null) NativeArenaHero.rr_arena_void_blow(hero, -finalBlow.HpChange, finalBlow.Weakness ? 1 : 0);
                view = NativeArenaHero.rr_arena_snapshot(hero, now);
            }
        }
        if (verdict.HasValue || now - lastState >= 100) PublishState(view, now);
        if (!provisional && rr_end_status(mine.HasValue ? 1 : 0, theirs.HasValue ? 1 : 0, sinceEnd, now) == 2)
        {
            Messages.Enqueue(new() { TourneyMatch = new() { MatchId = match, Phase = TourneyPhase.Finished } });
            provisional = true;
        }
        if (verdict.HasValue)
        {
            var outcome = new TourneyOutcome { WinnerSlot = verdict == 0 ? -1 : verdict > 0 ? 0 : 1 };
            outcome.DamageDealt.Add([(uint)view.DamageDealt, 0u]);
            outcome.HpPerMille.Add([(uint)((long)view.Hp * 1000 / view.MaxHp), (uint)((ulong)remote.Hp * 1000 / Math.Max(1u, remote.MaxHp))]);
            Messages.Enqueue(new() { TourneyMatch = new() { MatchId = match, Phase = TourneyPhase.Finished, Outcome = outcome } });
            finished = true;
        }
    }

    void ReceiveLive(Envelope e, NativeArenaHero h, long now)
    {
        uint at = (uint)(now - flow.Target);
        if (e.TourneyCast is { } cast && !mine.HasValue)
        {
            int status = NativeArenaHero.rr_arena_cast(h, (int)cast.CardId, now, 0);
            if (status == 0)
            {
                if (NativeArenaHero.rr_arena_attack(h, (int)cast.CardId) != 0)
                {
                    uint id = (uint)cast.CastId;
                    sent[id] = cast.CardId;
                    clock = rr_clock_tick(clock, MatchClock(now));
                    witness.Sent(id, cast.CardId, now);
                    Messages.Enqueue(new() { ArenaCast = new() { CastId = id, CardId = cast.CardId, Multiplier = 1,
                        Hlc = clock.Wire(), AtMs = at, LogSeq = ++sequence } });
                }
                else Messages.Enqueue(new() { ArenaNote = new() { AtMs = at, LogSeq = ++sequence, CardId = cast.CardId } });
            }
            Messages.Enqueue(new() { TourneyCastResult = new() { CastId = cast.CastId, Status = status switch {
                0 => TourneyCastStatus.TourneyCastOk, 1 => TourneyCastStatus.TourneyCastNoPower, _ => TourneyCastStatus.TourneyCastInvalid } } });
        }
        if (e.ArenaCast is { } attack && !mine.HasValue && received.Add(attack.CastId))
        {
            long matchNow = MatchClock(now);
            if (attack.Hlc != null) clock = rr_clock_merge(clock, ReadStamp(attack.Hlc, matchNow, false), matchNow);
            witness.Cast(attack.LogSeq, attack.AtMs, attack.CastId, attack.CardId, now);
            var hit = NativeArenaHero.rr_arena_land(h, (int)attack.CardId, attack.Multiplier, now, -1);
            witness.Answered(attack.CastId, hit, now);
            Messages.Enqueue(new() { ArenaHit = new() { CastId = attack.CastId, HpChange = -hit.Damage, Weakness = hit.Weak != 0,
                KnockedOut = hit.KnockedOut != 0, Blocked = hit.Blocked != 0, Reflected = (uint)hit.Reflected, AtMs = at, LogSeq = ++sequence } });
            EmitHit(1, attack.CardId, hit);
        }
        if (e.ArenaHit is { } answer && sent.Remove(answer.CastId, out uint card))
        {
            var hit = new NativeArenaHero.Hit { Damage = (int)Math.Clamp(-(long)answer.HpChange, 0, int.MaxValue), Weak = answer.Weakness ? 1 : 0,
                KnockedOut = answer.KnockedOut ? 1 : 0, Blocked = answer.Blocked ? 1 : 0, Reflected = (int)Math.Min(int.MaxValue, answer.Reflected) };
            witness.Took(answer, hit, now);
            NativeArenaHero.rr_arena_record(h, (int)card, in hit, now);
            if (answer.KnockedOut && answer.HpChange < 0) finalBlow = answer;
            if (!mine.HasValue) Messages.Enqueue(new() { ArenaNote = new() { AtMs = at, LogSeq = ++sequence, CastId = answer.CastId } });
            EmitHit(0, card, hit);
        }
        if (e.ArenaNote is { } note)
        {
            if (note.CardId != 0) witness.Cast(note.LogSeq, note.AtMs, 0, note.CardId, now);
            else witness.Record(note, now);
        }
        if (e.ArenaKo is { } ko && !theirs.HasValue)
        {
            bool dead = !ko.Standing && ko.Hlc != null;
            var end = new End { Dead = dead ? 1 : 0, Hp = dead ? 0 : (int)Math.Min(ko.HpPerMille, 1000u),
                Stamp = dead ? ReadStamp(ko.Hlc!, MatchClock(now), true) : default };
            witness.Finish(ko, end, now, MatchClock(now) - now, owner || offset.HasValue);
            if (witness.Dispute != null) Console.Error.WriteLine($"Arena {match} disputed: {witness.Dispute}");
            theirs = end;
        }
    }

    void EmitHit(uint caster, uint card, NativeArenaHero.Hit hit) =>
        Messages.Enqueue(new() { TourneyHit = new() { CasterSlot = caster, TargetSlot = 1 - caster, CardId = card,
            Damage = (uint)hit.Damage, Weakness = hit.Weak != 0, Blocked = hit.Blocked != 0, Reflected = hit.Reflected != 0,
            KnockedOut = hit.KnockedOut != 0 } });

    void PublishState(NativeArenaHero.View v, long now)
    {
        lastState = now;
        string effects = System.Runtime.InteropServices.Marshal.PtrToStringUTF8(NativeArenaHero.rr_arena_effects(hero!, now)) ?? "";
        var glow = (Element)(v.Weakness + 1);
        Messages.Enqueue(new() { ArenaState = new() { Hp = (uint)v.Hp, MaxHp = (uint)v.MaxHp, PowerTenths = (uint)(v.PowerMilli / 100),
            Glow = v.Glowing != 0 ? glow : Element.Unspecified, KnockedOut = v.Hp == 0, Shielded = v.Shielded != 0, Effects = effects } });
        var state = new TourneyState { MatchId = match, MsLeft = (uint)Math.Max(0, ArenaNumbers.MatchMs - (now - flow.Target)), PowerMilli = (uint)v.PowerMilli };
        state.Heroes.Add(new TourneyHeroState { Hp = (uint)v.Hp, MaxHp = (uint)v.MaxHp, Weakness = ArenaNumbers.Elements[v.Weakness],
            Glowing = v.Glowing != 0, KnockedOut = v.Hp == 0, Shielded = v.Shielded != 0, Reflecting = v.Reflecting != 0, Effects = effects });
        state.Heroes.Add(new TourneyHeroState { Slot = 1, Hp = remote.Hp, MaxHp = remote.MaxHp, Glowing = remote.Glow != Element.Unspecified,
            Weakness = remote.Glow != Element.Unspecified ? remote.Glow.ToString().ToLowerInvariant() : "", KnockedOut = remote.KnockedOut, Shielded = remote.Shielded, Effects = remote.Effects });
        state.Hand.Add(hero!.Hand().Select(id => (uint)id));
        Messages.Enqueue(new() { TourneyState = state });
    }

    public void Dispose() { hero?.Dispose(); witness.Dispose(); }
}
