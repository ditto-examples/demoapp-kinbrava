using System.Runtime.InteropServices;
using System.Text.Json.Nodes;
using Microsoft.Win32.SafeHandles;

namespace RuneRaid;

internal sealed partial class NativeArenaHero : SafeHandleZeroOrMinusOneIsInvalid
{
    [StructLayout(LayoutKind.Sequential)]
    internal struct Config
    {
        public int Hp, HandSize, MaxPower, StartingPower, Refill, WeaknessMultiplier, ReflectPct;
        public long GlowMs, DarkMs, PoisonTickMs;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct Card
    {
        public int Id, Cost, Damage, Element, Attack, AlwaysWeak, MarkPct, PoisonPerTick;
        public int SelfHealPct, SoloHealPct, PartyHealPct, Siphon;
        public long BlockMs, DodgeMs, TauntMs, PoisonMs;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct View
    {
        public int Hp, MaxHp, PowerMilli, Weakness, Glowing, Shielded, Reflecting, Poisoned, Marked;
        public int DamageDealt, WeaknessHits;
    }

    [StructLayout(LayoutKind.Sequential)]
    internal struct Hit { public int Damage, Weak, KnockedOut, Blocked, Reflected; }

    [LibraryImport("rrrules")] private static unsafe partial nint rr_arena_create(in Config config, Card* cards,
        int cardCount, int* deck, int deckCount, int* weaknesses, int weaknessCount, long start);
    [LibraryImport("rrrules")] private static partial void rr_arena_destroy(nint hero);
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

    internal static unsafe NativeArenaHero Create(Config config, Card[] cards, int[] deck, int[] weaknesses, long start)
    {
        fixed (Card* c = cards)
        fixed (int* d = deck, w = weaknesses)
        {
            var handle = rr_arena_create(in config, c, cards.Length, d, deck.Length, w, weaknesses.Length, start);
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

internal sealed class ArenaNumbers
{
    static readonly Lazy<JsonObject> file = new(() => JsonNode.Parse(File.ReadAllText(
        Path.Combine(AppContext.BaseDirectory, "Assets", "balance.json")))!.AsObject());
    static readonly Lazy<ArenaNumbers> peer = new(() => new(file.Value));
    static readonly Lazy<ArenaNumbers> duel = new(() => Tournament(2));
    static readonly Lazy<ArenaNumbers> teams = new(() => Tournament(4));
    internal static ArenaNumbers Current => peer.Value;
    internal static ArenaNumbers ForRoom(int slots) => slots == 4 ? teams.Value : duel.Value;

    static ArenaNumbers Tournament(int slots)
    {
        var root = file.Value.DeepClone().AsObject();
        foreach (string group in slots == 4 ? new[] { "tournament", "twoVTwo" } : new[] { "tournament" })
        {
            if (root[group] is not JsonObject changes) continue;
            if (changes["arena"] is JsonObject clock) Overlay(root["arena"]!.AsObject(), clock);
            foreach (string column in new[] { "classes", "cards" })
            {
                if (changes[column] is not JsonObject overrides) continue;
                foreach (var row in root[column]!.AsArray())
                    if (overrides[(string)row!["id"]!] is JsonObject values) Overlay(row.AsObject(), values);
            }
        }
        return new(root, slots == 4);
    }
    static void Overlay(JsonObject target, JsonObject changes)
    {
        foreach (var (key, value) in changes)
            if (value != null) target[key] = value.DeepClone();
    }
    internal static readonly string[] Elements = ["physical", "fire", "ice", "holy", "poison"];
    readonly NativeArenaHero.Config config;
    readonly NativeArenaHero.Card[] cards;
    readonly Dictionary<string, int> wireIds;
    readonly Dictionary<string, JsonObject> classes;
    public long MatchMs { get; }
    public long CountdownMs { get; }

    internal NativeArenaRoom.RoomCard[] RoomCards { get; }
    internal NativeArenaRoom.Config RoomConfig { get; }
    readonly bool teamDeck;

    ArenaNumbers(JsonObject root, bool teamDeck = false)
    {
        this.teamDeck = teamDeck;
        var arena = root["arena"]!;
        var power = root["power"]!;
        var effects = root["effects"]!;
        MatchMs = (long)arena["matchMs"]!;
        CountdownMs = (long)arena["countdownMs"]!;
        config = new()
        {
            HandSize = (int)root["raid"]!["handSize"]!, MaxPower = (int)power["max"]!,
            StartingPower = (int)power["start"]!, Refill = (int)power["refillPerSecond"]!,
            WeaknessMultiplier = (int)root["weakness"]!["multiplier"]!, ReflectPct = (int)effects["reflectPct"]!,
            GlowMs = (long)arena["glowMs"]!, DarkMs = (long)arena["darkMs"]!, PoisonTickMs = (long)effects["poisonTickMs"]!
        };
        var definitions = root["cards"]!.AsArray().Select(n => n!.AsObject()).ToArray();
        wireIds = definitions.ToDictionary(c => (string)c["id"]!, c => (int)c["wireId"]!);
        cards = definitions.Select(c => new NativeArenaHero.Card
        {
            Id = (int)c["wireId"]!, Cost = (int)c["cost"]!, Damage = (int?)c["damage"] ?? 0,
            Element = Array.IndexOf(Elements, (string?)c["element"]), Attack = ((string?)c["target"] ?? "monster") == "monster" ? 1 : 0,
            AlwaysWeak = (bool?)c["alwaysWeakness"] == true ? 1 : 0, MarkPct = (int?)c["markPct"] ?? 0,
            PoisonPerTick = (int?)c["poisonPerTick"] ?? 0, SelfHealPct = (int?)c["selfHealPct"] ?? 0,
            SoloHealPct = (int?)c["soloHealPct"] ?? 0, PartyHealPct = (int?)c["partyHealPct"] ?? 0,
            Siphon = (bool?)c["siphon"] == true ? 1 : 0, BlockMs = (long?)c["blockMs"] ?? 0,
            DodgeMs = (long?)c["dodgeMs"] ?? 0, TauntMs = (long?)c["tauntMs"] ?? 0, PoisonMs = (long?)c["poisonMs"] ?? 0
        }).ToArray();
        RoomCards = definitions.Select((c, i) => new NativeArenaRoom.RoomCard {
            Hero = cards[i], Ally = (string?)c["target"] == "ally" ? 1 : 0,
            AllyOrSelf = (string?)c["target"] == "allyOrSelf" ? 1 : 0, Self = (string?)c["target"] == "self" ? 1 : 0,
            Revive = (bool?)c["revive"] == true ? 1 : 0, HealCatch = (bool?)c["healCatch"] == true ? 1 : 0,
            PowerGift = (int?)c["powerGift"] ?? 0, TargetsAll = (bool?)c["targetsAll"] == true ? 1 : 0,
            GuardMs = (long?)c["guardMs"] ?? 0
        }).ToArray();
        RoomConfig = new() { MaxPower = config.MaxPower, GuardDamagePct = (int)effects["guardDamagePct"]!,
            ReviveHpPct = (int?)root["twoVTwo"]?["arenaReviveHpPct"] ?? 25, Duration = MatchMs };
        classes = root["classes"]!.AsArray().Select(n => n!.AsObject()).ToDictionary(c => (string)c["id"]!);
    }

    internal int MaxHp(string id) => (int)classes[id]["arenaHp"]!;
    internal NativeArenaHero Hero(string id, long start)
    {
        var hero = classes[id];
        var setup = config;
        setup.Hp = MaxHp(id);
        var source = teamDeck && hero["arena2v2Deck"] is JsonArray { Count: > 0 } four ? four : hero["arenaDeck"]!.AsArray();
        var deck = source.Select(c => wireIds[(string)c!]).ToArray();
        var elements = hero["arenaWeaknesses"]!.AsArray().Select(e => Array.IndexOf(Elements, (string)e!)).ToArray();
        return NativeArenaHero.Create(setup, cards, deck, elements, start);
    }
}
