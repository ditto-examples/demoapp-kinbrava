using Microsoft.Win32.SafeHandles;
using System.Runtime.InteropServices;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class ArenaReplayWitness : SafeHandleZeroOrMinusOneIsInvalid
{
    readonly NativeArenaHero shadow;
    internal ArenaReplayWitness(NativeArenaHero shadow) : base(true)
    {
        this.shadow = shadow;
        SetHandle(rr_witness_create(shadow));
        if (IsInvalid) { shadow.Dispose(); throw new OutOfMemoryException(); }
    }
    [LibraryImport("rrrules")] private static partial nint rr_witness_create(NativeArenaHero shadow);
    [LibraryImport("rrrules")] private static partial void rr_witness_destroy(nint witness);
    [LibraryImport("rrrules")] private static partial nint rr_witness_dispute(ArenaReplayWitness w);
    [LibraryImport("rrrules")] private static partial void rr_witness_sent(ArenaReplayWitness w, uint id, int card, float multiplier, long now);
    [LibraryImport("rrrules")] private static partial void rr_witness_answered(ArenaReplayWitness w, uint id, NativeArenaHero.Hit hit, long now);
    [LibraryImport("rrrules")] private static partial void rr_witness_cast(ArenaReplayWitness w, uint seq, long at, uint id, int card, long now);
    [LibraryImport("rrrules")] private static partial NativeArenaHero.Hit rr_witness_took(ArenaReplayWitness w, uint seq, long at, uint id, NativeArenaHero.Hit hit, long now);
    [LibraryImport("rrrules")] private static partial void rr_witness_record(ArenaReplayWitness w, uint seq, long at, uint id, long now);
    [LibraryImport("rrrules")] private static partial PeerArenaRules.End rr_witness_end(ArenaReplayWitness w, uint seq, long at, PeerArenaRules.End end, long now, long offset, int known);

    internal string? Dispute => Marshal.PtrToStringUTF8(rr_witness_dispute(this));
    internal void Sent(uint id, uint card, long now) => rr_witness_sent(this, id, (int)card, 1, now);
    internal void Answered(uint id, NativeArenaHero.Hit hit, long now) => rr_witness_answered(this, id, hit, now);
    internal void Cast(uint seq, uint at, uint id, uint card, long now) => rr_witness_cast(this, seq, at, id, (int)card, now);
    internal void Took(ArenaHit p, NativeArenaHero.Hit hit, long now) => rr_witness_took(this, p.LogSeq, p.AtMs, p.CastId, hit, now);
    internal void Record(ArenaNote p, long now) => rr_witness_record(this, p.LogSeq, p.AtMs, p.CastId, now);
    internal void Finish(ArenaKo p, PeerArenaRules.End end, long now, long offset, bool known) =>
        rr_witness_end(this, p.LogSeq, p.AtMs, end, now, offset, known ? 1 : 0);
    protected override bool ReleaseHandle() { rr_witness_destroy(handle); shadow.Dispose(); return true; }
}
