using System.Globalization;
using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

// The duel's words and the Message card's feedback lines, as Swift's DuelText, ArenaMessage, ArenaChip and the
// feedback of ArenaClient / TourneyMatchClient say them. Every template comes from the shared C++ rules
// (rr_game_query "duelText"; the watched lines and team names from the tournament rules).
internal sealed partial class DesktopGame
{
    static readonly Lazy<JsonNode> DuelWords = new(() => GameRules.Call(new { op = "duelText" }));
    internal static string DuelWord(string key) => (string)DuelWords.Value[key]!;
    internal static string DuelWord(string key, params object[] args) => string.Format(CultureInfo.InvariantCulture, DuelWord(key), args);
    static readonly Lazy<JsonNode> TourneyPhoneWords = new(() => EventRpc.Tournament(new JsonObject { ["op"] = "words" }));
    static string TourneyWord(string key) => (string?)TourneyPhoneWords.Value[key] ?? "";

    static readonly Lazy<Dictionary<string, string>> StageNames = new(() =>
        JsonNode.Parse(File.ReadAllText(Path.Combine(AppContext.BaseDirectory, "Assets", "arenas.json")))!["items"]!.AsArray()
            .ToDictionary(a => (string)a!["id"]!, a => (string?)a!["name"] ?? (string)a["id"]!));
    static string StageName(string id) => StageNames.Value.GetValueOrDefault(id, id);

    // The duel's colours: Swift Palette and DuelColors.
    static readonly Color DuelTextColor = new(242, 235, 217), DuelMuted = new(186, 173, 209), DuelGold = new(255, 214, 94),
        DuelWarn = new(255, 122, 69), DuelOk = new(115, 217, 140), DuelPanel = new(33, 26, 46), DuelEdge = new(107, 74, 41),
        DuelAmber = new(224, 161, 59), DuelHpRed = new(217, 64, 64);

    internal static Color ElementColor(string element) => element switch
    {
        "fire" => new(255, 97, 61), "ice" => new(115, 199, 255), "holy" => new(255, 214, 94), "poison" => new(115, 224, 102),
        "nature" => new(82, 230, 182), "shadow" => new(200, 157, 255),
        _ => new(204, 199, 189)
    };
    static string CardFrameKind(string element) => element switch
    {
        "fire" or "ice" => element, "poison" or "nature" => "poison", "holy" => "gold", "physical" => "steel", _ => "support"
    };
    static string ElementLabel(string element) => element.Length == 0 ? "" : char.ToUpperInvariant(element[0]) + element[1..];
    static Color PowerColor(string classId) => classId switch { "mage" => ElementColor("ice"), "cleric" => ElementColor("holy"), _ => new(255, 165, 0) };

    string ClassTitle(string classId) =>
        catalog.Classes.FirstOrDefault(c => c.Id.ToString().Equals(classId, StringComparison.OrdinalIgnoreCase)).Name ??
        (classId.Length == 0 ? "" : char.ToUpperInvariant(classId[0]) + classId[1..]);

    // Swift PlayerLabel.name: the hero's name, else the class's name, else "Hero"; never a slot or a class id.
    internal static string PlayerLabel(string? name, string? classTitle)
    {
        foreach (var candidate in new[] { name, classTitle })
            if (!string.IsNullOrWhiteSpace(candidate)) return candidate.Trim();
        return "Hero";
    }

    bool DuelObserver => session is TournamentBooth || (events != null && spectating);
    bool DuelRoster => events != null || session is ArenaSession or TournamentBooth;

    string DuelHeroName(int s)
    {
        string? name = DuelRoster && s < names.Length ? names[s] : !DuelRoster && s == (int)slot ? profile.Name : null;
        return PlayerLabel(name, ClassTitle(s < classes.Length ? classes[s] : ""));
    }

    readonly Dictionary<string, string> teamNames = [];
    string DuelTeamName(int team)
    {
        var members = Enumerable.Range(0, classes.Length).Where(s => s / 2 == team).Select(DuelHeroName).ToArray();
        string key = string.Join("\n", members);
        if (!teamNames.TryGetValue(key, out var name))
        {
            try { name = (string?)EventRpc.Tournament(new JsonObject { ["op"] = "teamName", ["names"] = new JsonArray(members.Select(m => (JsonNode)m!).ToArray()) }) ?? ""; }
            catch (InvalidOperationException) { name = string.Join(" & ", members); }
            teamNames[key] = name;
        }
        return name;
    }

    // The Message card's newest lines: the last hit on me and my last cast result (ArenaFeedback.newest picks one), and
    // while watching the last watched hit.
    readonly record struct DuelLine(string Text, bool Good, int Seq);
    DuelLine? lastHitTaken, lastCastResult;
    string? watchLine;
    int duelFeedbackSeq;
    long incomingAt;
    readonly Dictionary<ulong, (uint Card, int Target)> duelCasts = [];

    void ResetDuelFeedback()
    {
        lastHitTaken = lastCastResult = null;
        watchLine = null;
        duelCasts.Clear();
        teamNames.Clear();
        incomingAt = 0;
    }

    string CardName(uint card) => card == 0 ? DuelWord("aCard") : catalog.Name(card);

    string SharedHitLine(TourneyHit h)
    {
        var hit = new JsonObject
        {
            ["damage"] = h.Damage, ["weakness"] = h.Weakness, ["blocked"] = h.Blocked, ["reflected"] = h.Reflected,
            ["knockedOut"] = h.KnockedOut, ["poison"] = h.Poison, ["selfCast"] = false,
            ["aimed"] = h.HasAimedSlot ? h.AimedSlot : null
        };
        return (string?)EventRpc.Tournament(new JsonObject
        {
            ["op"] = "hitLine", ["hit"] = hit, ["casterName"] = DuelHeroName((int)h.CasterSlot),
            ["targetName"] = DuelHeroName((int)h.TargetSlot), ["cardName"] = CardName(h.CardId),
            ["aimedName"] = h.HasAimedSlot ? DuelHeroName((int)h.AimedSlot) : null
        }) ?? "";
    }

    string SharedAssistLine(TourneyAssist a) => (string?)EventRpc.Tournament(new JsonObject
    {
        ["op"] = "assistLine",
        ["hit"] = new JsonObject { ["revived"] = a.Revived, ["guarded"] = a.Guarded, ["shielded"] = a.Shielded, ["power"] = a.Power, ["healed"] = a.Healed },
        ["casterName"] = DuelHeroName((int)a.CasterSlot), ["targetName"] = DuelHeroName((int)a.TargetSlot), ["cardName"] = CardName(a.CardId)
    }) ?? "";

    void NoteDuelCast(TourneyCast cast) => duelCasts[cast.CastId] = (cast.CardId, (int)cast.TargetSlot);

    // As TourneyMatchClient.feedback and ArenaClient.handle: what the last hit or cast did, in the Message card.
    void NoteDuelFeedback(Envelope e)
    {
        if (page is not (Page.Duel or Page.Arena or Page.Tournament or Page.Booth)) return;
        if (e.ArenaAim is { CardId: > 0 }) incomingAt = Environment.TickCount64;
        bool two = classes.Length == 4;
        int me = (int)slot;
        if (DuelObserver)
        {
            if (e.TourneyHit is { } watched) watchLine = SharedHitLine(watched);
            if (e.TourneyAssist is { } helped) watchLine = SharedAssistLine(helped);
            return;
        }
        string Them(int caster) => two ? DuelHeroName(caster) : classes.Length > 1 ? DuelHeroName(me ^ 1) : DuelWord("theirFallback");
        if (e.TourneyHit is { } h)
        {
            int caster = (int)h.CasterSlot, target = (int)h.TargetSlot;
            bool mine = caster == me && !h.Poison, onMe = target == me;
            if (!mine && !onMe && !(h.HasAimedSlot && h.AimedSlot == me)) return;
            string card = CardName(h.CardId);
            if (two && h.HasAimedSlot)
            {
                var line = new DuelLine(SharedHitLine(h), onMe ? h.Blocked : !mine, ++duelFeedbackSeq);
                if (onMe) lastHitTaken = line; else lastCastResult = line;
                return;
            }
            if (onMe && h.Poison) lastHitTaken = new(DuelWord("poisonTaken", h.Damage), false, ++duelFeedbackSeq);
            else if (onMe && !mine)
                lastHitTaken = new(h.Blocked ? DuelWord("blockedTheirs", Them(caster), card) :
                    DuelWord("hitYou", Them(caster), card, h.Damage) + (h.Weakness ? DuelWord("weaknessTaken") : "") + (h.Reflected ? DuelWord("reflected") : ""),
                    h.Blocked, ++duelFeedbackSeq);
            else if (mine)
                lastCastResult = new(h.Blocked ? DuelWord("myBlocked", card) :
                    DuelWord("myHit", card, h.Damage) + (h.Weakness ? DuelWord("weaknessDealt") : "") + (h.Reflected ? DuelWord("reflectedBack") : "") +
                    (h.KnockedOut ? DuelWord("ko") : ""), !h.Blocked, ++duelFeedbackSeq);
        }
        if (e.TourneyAssist is { } a && (a.CasterSlot == me || a.TargetSlot == me))
            lastCastResult = new(SharedAssistLine(a), true, ++duelFeedbackSeq);
        if (e.TourneyCastResult is { } result && duelCasts.Remove(result.CastId, out var cast))
        {
            string card = CardName(cast.Card);
            if (result.Status == TourneyCastStatus.TourneyCastNoPower) lastCastResult = new(DuelWord("noPower", card), false, ++duelFeedbackSeq);
            else if (result.Status != TourneyCastStatus.TourneyCastOk) lastCastResult = new(DuelWord("notNow", card), false, ++duelFeedbackSeq);
            else if (!catalog.IsAttack(cast.Card) && (!two || cast.Target == me))
                lastCastResult = new(DuelWord("selfCast", card), true, ++duelFeedbackSeq);
        }
    }

    // INCOMING!: the card an opponent is aiming at me, while fresh (the Arena's aim, or a host-run match's aim lines).
    uint IncomingCard(int opponent)
    {
        if (DuelObserver || duel == null) return 0;
        if (session is ArenaSession)
            return opponent == ((int)slot ^ 1) && incomingCard != 0 && Environment.TickCount64 - incomingAt < 600 ? incomingCard : 0;
        return duel.Aims.FirstOrDefault(a => a.Slot == opponent && a.TargetSlot == slot && a.CardId != 0)?.CardId ?? 0;
    }
}
