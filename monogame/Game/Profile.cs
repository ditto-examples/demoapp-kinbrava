using System.Text.Json;
using System.Text.Json.Nodes;
using Google.Protobuf;
using Runeraid.V1;

namespace RuneRaid;

internal sealed record HeroProfile(string Id, string Name, HeroClass Class, int Portrait);
internal sealed record PrizeCode(string RunId, string Code, string Hash, string HeroId);
internal sealed class Profile
{
    internal static readonly string Folder = Environment.GetEnvironmentVariable("RR_DESKTOP_DATA") ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData, Environment.SpecialFolderOption.Create), "KinbravaMesh");
    static readonly string FilePath = Path.Combine(Folder, "desktop.json");
    static readonly string BackupPath = FilePath + ".bak";
    static readonly JsonSerializerOptions ReadOptions = new() { RespectNullableAnnotations = true };
    internal string? RecoveryNotice { get; private set; }
    public string DeviceId { get; set; } = Guid.NewGuid().ToString();
    public string HeroId { get; set; } = Guid.NewGuid().ToString();
    public string Name { get; set; } = "Adventurer";
    public HeroClass Class { get; set; } = HeroClass.Warrior;
    public int Portrait { get; set; } = 1;
    public List<HeroProfile> Heroes { get; set; } = [];
    public List<PrizeCode> Prizes { get; set; } = [];
    public string NextCode { get; set; } = "";
    public string CurrentRun { get; set; } = "";
    public string NextHash { get; set; } = "";
    public bool ReducedEffects { get; set; } // Read profiles written before the Auto option.
    public string BotSkill { get; set; } = "good";
    public HeroClass BotClass { get; set; } = HeroClass.Mage;
    public string BotCode { get; set; } = "";
    public bool BotMode { get; set; }
    internal bool AutoPlay => Environment.GetEnvironmentVariable("RR_AUTOPLAY") switch { "1" => true, "0" => false, _ => BotMode };
    public string? Effects { get; set; }
    internal string EffectsChoice => Effects ?? (ReducedEffects ? "reduced" : "auto");
    public string Code { get; set; } = "";
    public string Transport { get; set; } = "all";
    public string EventName { get; set; } = "";
    public bool? EventEnabled { get; set; }
    internal bool UsesEvent => EventEnabled ?? (EventName.Length > 0 || TableLabel.Length > 0);
    internal string SharedEventName => UsesEvent ? EventName : "";
    internal string SharedTableLabel => UsesEvent ? TableLabel : "";
    public string TableLabel { get; set; } = "";
    // SOUND ({"on","master","music","effects"}); missing in a profile written before it. Each field is read on its own: a
    // missing, mistyped or out-of-range one (rrsfx_pct_valid) falls back to its default and never marks the profile damaged.
    public JsonObject? Sound { get; set; }
    internal SoundSettings SoundSettings
    {
        get
        {
            var d = SoundSettings.Default;
            static int Pct(JsonObject? o, string key, int fallback) =>
                SafeJson.Int(o, key) is int v && SoundNative.rrsfx_pct_valid(v) != 0 ? v : fallback;
            return new(SafeJson.Bool(Sound, "on") ?? d.On, Pct(Sound, "master", d.Master), Pct(Sound, "music", d.Music),
                Pct(Sound, "effects", d.Effects));
        }
        set => Sound = new JsonObject { ["on"] = value.On, ["master"] = value.Master, ["music"] = value.Music, ["effects"] = value.Effects };
    }
    internal string ClassId => Class.ToString().ToLowerInvariant();
    internal Envelope Hello => new()
    {
        Hello = new Hello
        {
            PlayerId = ByteString.CopyFromUtf8(DeviceId),
            HeroId = HeroId,
            ProtocolVersion = 14,
            HeroClass = Class,
            PortraitId = (uint)Portrait,
            BotMode = AutoPlay,
            CodeHash = AutoPlay ? "" : NextHash
        }
    };

    internal static Profile Load()
    {
        Profile? profile = ReadProfile(FilePath, out bool damaged);
        if (profile == null)
        {
            profile = ReadProfile(BackupPath, out bool damagedBackup);
            bool restored = profile != null;
            profile ??= new Profile();
            if (restored)
            {
                // A previous snapshot can contain a code that has since been spent.
                profile.NextCode = profile.NextHash = profile.CurrentRun = "";
                profile.RecoveryNotice = "Your previous profile was recovered.";
            }
            else if (damaged || damagedBackup)
                profile.RecoveryNotice = "A new profile was created. Your damaged profile was kept in the data folder.";
            profile.WriteProfile(keepPrevious: true);
        }
        ArenaOutbox.RestorePrizes(profile);
        return profile;
    }

    static Profile? ReadProfile(string path, out bool damaged)
    {
        damaged = false;
        if (!File.Exists(path)) return null;
        try
        {
            var p = JsonSerializer.Deserialize<Profile>(File.ReadAllText(path), ReadOptions);
            if (p == null || p.DeviceId.Length < 8 || !uint.TryParse(p.DeviceId.AsSpan(0, 8),
                    System.Globalization.NumberStyles.AllowHexSpecifier, System.Globalization.CultureInfo.InvariantCulture, out _) || string.IsNullOrWhiteSpace(p.HeroId) ||
                p.Heroes.Any(h => h == null) || p.Prizes.Any(prize => prize == null))
                throw new JsonException("Invalid saved profile");
            p.Name = RestoredName(p.Name);
            for (int i = 0; i < p.Heroes.Count; ++i)
            {
                var hero = p.Heroes[i];
                p.Heroes[i] = hero with { Name = RestoredName(hero.Name) };
            }
            return p;
        }
        catch (JsonException)
        {
            File.Move(path, path + ".damaged-" + Guid.NewGuid().ToString("N"));
            damaged = true;
            return null;
        }
    }

    internal static string CleanName(string raw) => GameRules.Call(new { op = "cleanName", raw }).GetValue<string>();
    internal static string? NameProblem(string clean) => (string?)GameRules.CallOptional(new { op = "nameProblem", raw = clean });

    static string RestoredName(string raw)
    {
        string clean = CleanName(raw).TrimEnd();
        return NameProblem(clean) == null ? clean : "Adventurer";
    }

    internal void SelectHero(HeroProfile hero)
    {
        HeroId = hero.Id; Name = hero.Name; Class = hero.Class; Portrait = hero.Portrait;
    }
    internal async Task GenerateCode(EventRpc rules, CancellationToken token)
    {
        var next = await rules.Call(new() { ["action"] = "code" }, token);
        NextCode = (string)next["code"]!; NextHash = (string)next["hash"]!; CurrentRun = "";
        SavePreferences();
    }

    internal async Task NotePhase(PhaseChange phase, EventRpc rules, CancellationToken token)
    {
        if (AutoPlay) return;
        string id = phase.RunId;
        if (phase.Phase == Phase.Lobby && CurrentRun != "") { await GenerateCode(rules, token); return; }
        if (id == "") return;
        if (phase.Phase == Phase.Results)
        { if (CurrentRun == id) await GenerateCode(rules, token); return; }
        if (CurrentRun == id) return;
        if (CurrentRun != "") await GenerateCode(rules, token);
        var existing = Prizes.LastOrDefault(p => p.RunId == id && p.HeroId == HeroId);
        if (existing != null) { NextCode = existing.Code; NextHash = existing.Hash; }
        else AddPrize(id, NextCode, NextHash);
        CurrentRun = id;
        SavePreferences();
    }

    static readonly JsonSerializerOptions PrizeOptions = new() { PropertyNamingPolicy = JsonNamingPolicy.CamelCase };
    List<PrizeCode>? viewedPrizes;
    string? viewedHero;
    List<PrizeCode> heroPrizes = [];

    internal List<PrizeCode> PrizesForHero()
    {
        if (ReferenceEquals(Prizes, viewedPrizes) && HeroId == viewedHero) return heroPrizes;
        heroPrizes = PrizeRule("localForHero");
        heroPrizes.Reverse();
        viewedPrizes = Prizes;
        viewedHero = HeroId;
        return heroPrizes;
    }

    internal void AddPrize(string id, string code, string hash) => AddPrize(new PrizeCode(id, code, hash, HeroId));
    internal void AddPrize(PrizeCode prize) => Prizes = PrizeRule("localUpsert", prize);

    List<PrizeCode> PrizeRule(string action, PrizeCode? entry = null)
    {
        var q = new JsonObject {
            ["action"] = action, ["list"] = JsonSerializer.SerializeToNode(Prizes, PrizeOptions),
            ["heroId"] = HeroId, ["entry"] = JsonSerializer.SerializeToNode(entry, PrizeOptions)
        };
        return new NativeRecords().Call(q).Deserialize<List<PrizeCode>>(PrizeOptions)!;
    }
    internal void ClearPlayers()
    {
        Heroes.Clear(); Prizes = []; BotMode = false;
        DeviceId = Guid.NewGuid().ToString(); HeroId = Guid.NewGuid().ToString();
        Name = "Adventurer"; Class = HeroClass.Warrior; Portrait = 1;
        NextCode = NextHash = CurrentRun = Code = "";
        WriteProfile(keepPrevious: false);
    }
    internal void SavePreferences() => WriteProfile(keepPrevious: true);

    internal void Save()
    {
        int index = Heroes.FindIndex(h => h.Id == HeroId);
        var current = new HeroProfile(HeroId, Name, Class, Portrait);
        if (index < 0) Heroes.Add(current); else Heroes[index] = current;
        SavePreferences();
    }

    void WriteProfile(bool keepPrevious)
    {
        Directory.CreateDirectory(Folder);
        var temp = Path.Combine(Folder, Path.GetRandomFileName());
        try
        {
            using (var stream = new FileStream(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
            {
                JsonSerializer.Serialize(stream, this);
                stream.Flush(flushToDisk: true);
            }
            if (keepPrevious && File.Exists(FilePath))
                File.Replace(temp, FilePath, BackupPath);
            else
            {
                if (!keepPrevious) File.Delete(BackupPath);
                File.Move(temp, FilePath, true);
            }
        }
        finally { File.Delete(temp); }
    }
}

internal sealed class Catalog
{
    readonly Dictionary<uint, JsonNode> items = [];
    readonly Dictionary<uint, string> summaries = [];
    readonly Dictionary<(uint Id, bool Team), (string Summary, int Cost)> duelFaces = [];
    internal (string Summary, int Cost) DuelFace(uint id, bool team) =>
        duelFaces.GetValueOrDefault((id, team), (Summary(id), Cost(id)));
    readonly Dictionary<string, string> powerNames = [];
    internal int MaxPower { get; }
    internal string Summary(uint id) => summaries.GetValueOrDefault(id, "");
    internal string PowerName(string cls) => powerNames.GetValueOrDefault(cls, "Power");
    readonly HashSet<uint> attacks = [];
    public uint Interrupt { get; }
    public int BeltSlots { get; }
    public Dictionary<Difficulty, int> ReviveSeconds { get; } = [];
    public List<(HeroClass Id, string Name, string Role)> Classes { get; } = [];
    public Catalog(string file)
    {
        var balance = JsonNode.Parse(File.ReadAllText(file))!;
        foreach (bool team in new[] { false, true })
        {
            var rules = team ? GameRules.Call(new { op = "twoVTwoBalance", balance }) : balance;
            foreach (var card in rules["cards"]!.AsArray())
            {
                string face = GameRules.Call(new { op = "cardSummary", card, heal = rules["heal"], duel = true, solo = !team }).GetValue<string>();
                duelFaces[((uint)card!["wireId"]!, team)] = (face, (int)card["cost"]!);
            }
        }
        MaxPower = (int)balance["power"]!["max"]!;
        foreach (var (id, ms) in balance["raid"]!["reviveWindowMs"]!.AsObject())
            ReviveSeconds[Enum.Parse<Difficulty>(id, true)] = (int)ms! / 1000;
        foreach (var cls in balance["classes"]!.AsArray())
        {
            powerNames[(string)cls!["id"]!] = (string)cls["powerName"]!;
            Classes.Add((Enum.Parse<HeroClass>((string)cls!["id"]!, true), (string)cls["name"]!, (string)cls["role"]!));
        }
        foreach (var group in new[] { "cards", "loot", "monsters", "abilities" })
            foreach (var item in balance[group]!.AsArray())
            {
                uint id = (uint)item!["wireId"]!;
                items[id] = item;
                if (group == "cards")
                {
                    if ((bool)GameRules.Call(new { op = "cardFacts", card = item })["isAttack"]!) attacks.Add(id);
                    summaries[id] = GameRules.Call(new { op = "cardSummary", card = item, heal = balance["heal"] }).GetValue<string>();
                }
            }
        Interrupt = (uint)balance["raid"]!["interruptWireId"]!;
        BeltSlots = (int?)balance["raid"]!["beltSlots"] ?? 2;
        items[Interrupt] = new JsonObject { ["name"] = "Interrupt", ["id"] = "interrupt" };
    }
    public string Name(uint id) => items.GetValueOrDefault(id)?["name"]?.ToString() ?? id.ToString();
    public bool IsAttack(uint id) => attacks.Contains(id);
    // A card (not a loot item or the interrupt): every card has a summary.
    public bool IsCard(uint id) => summaries.ContainsKey(id);
    public string Art(uint id) => items.GetValueOrDefault(id)?["id"]?.ToString() ?? "";
    public int Cost(uint id) => (int?)items.GetValueOrDefault(id)?["cost"] ?? 0;
    public string Element(uint id) => items.GetValueOrDefault(id)?["element"]?.ToString() ?? "";
    public string Target(uint id) => items.GetValueOrDefault(id)?["target"]?.ToString() ?? "";
    // The balance entry of a card, loot item, monster or ability (the Raid fight's warnings and hints).
    public JsonNode? Item(uint id) => items.GetValueOrDefault(id);
}
