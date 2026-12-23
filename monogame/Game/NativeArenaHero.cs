using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace RuneRaid;

internal sealed partial class NativeArenaHero : SafeHandleZeroOrMinusOneIsInvalid
{
    [StructLayout(LayoutKind.Sequential)]
    internal struct View
    {
        public int Hp, MaxHp, PowerMilli, Weakness, Glowing, Shielded, Reflecting, Poisoned, Marked;
        public int DamageDealt, WeaknessHits;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct Hit { public int Damage, Weak, KnockedOut, Blocked, Reflected; }

    [LibraryImport("rrrules", StringMarshalling = StringMarshalling.Utf8)]
    private static unsafe partial nint rr_game_hero(byte* balance, int size, string classId, long start, string? deckJson);
    [LibraryImport("rrrules")] private static partial void rr_arena_destroy(nint hero);
    [LibraryImport("rrrules")] internal static partial nint rr_arena_effects(NativeArenaHero hero, long now);
    [LibraryImport("rrrules")] internal static partial int rr_arena_accepts_regen(NativeArenaHero hero, int card);
    [LibraryImport("rrrules")] internal static partial void rr_arena_seal(NativeArenaHero hero, long now);
    [LibraryImport("rrrules")] internal static partial View rr_arena_snapshot(NativeArenaHero hero, long now);
    [LibraryImport("rrrules")] private static unsafe partial int rr_arena_hand(NativeArenaHero hero, int* output, int capacity);
    [LibraryImport("rrrules")] internal static partial int rr_arena_cast(NativeArenaHero hero, int card, long now, int payOnly);
    [LibraryImport("rrrules")] internal static partial Hit rr_arena_land(NativeArenaHero hero, int card, float multiplier, long now, int weakOverride);
    [LibraryImport("rrrules")] internal static partial void rr_arena_record(NativeArenaHero hero, int card, in Hit hit, long now);
    [LibraryImport("rrrules")] internal static partial void rr_arena_void_knockout(NativeArenaHero hero);
    [LibraryImport("rrrules")] internal static partial void rr_arena_void_blow(NativeArenaHero hero, int damage, int weak);
    [LibraryImport("rrrules")] internal static partial int rr_arena_attack(NativeArenaHero hero, int card);

    NativeArenaHero(nint pointer) : base(true) => SetHandle(pointer);
    protected override bool ReleaseHandle() { rr_arena_destroy(handle); return true; }

    internal static unsafe NativeArenaHero Create(string classId, long start, string? drawKey = null)
    {
        var bytes = GameBalance.Bytes;
        fixed (byte* data = bytes)
        {
            var handle = rr_game_hero(data, bytes.Length, classId, start, drawKey == null ? null : System.Text.Json.JsonSerializer.Serialize(new { drawKey }));
            if (handle == 0) throw new InvalidDataException("Invalid Arena hero configuration");
            return new(handle);
        }
    }

    internal unsafe int[] Hand()
    {
        var result = new int[rr_arena_hand(this, null, 0)];
        fixed (int* p = result) rr_arena_hand(this, p, result.Length);
        return result;
    }
}

internal static class ArenaNumbers
{
    // Zero-based native order in cpp/rules/src/catalog/Factories.cpp.
    internal static readonly string[] Elements = ["physical", "fire", "ice", "holy", "poison", "nature", "shadow"];
    internal static long MatchMs => (long)GameBalance.Data["arena"]!["matchMs"]!;
    internal static long CountdownMs => (long)GameBalance.Data["arena"]!["countdownMs"]!;
}
