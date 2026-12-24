using System.Globalization;
using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

// The Raid fight as on the Swift player (PlayerView `battle`, `FightSection`): one column top to bottom
// Header · Message · Monsters · Party · Cards · Belt · You, or when wide the monsters on the left and
// Message, Party, Cards, Belt and You on the right. The party shows only the others; you have the You card.
internal sealed partial class DesktopGame
{
    static string WithProtection(string status, HeroState hero)
    {
        if (hero.Life != HeroLife.Up || hero.Away) return status;
        if (hero.RegenTicks > 0) status += $" +×{hero.RegenTicks}";
        if (hero.Ward > 0) status += $" W{hero.Ward}";
        return status.TrimStart();
    }

    static readonly Color FightWarn = new(255, 122, 69), FightBlood = new(217, 64, 64), FightOk = new(115, 217, 140),
        FightIce = new(115, 199, 255), FightHoly = new(255, 214, 94), FightMuted = new(186, 173, 209), FightText = new(242, 235, 217);
    static readonly Color[] SlotColors = [new(255, 107, 92), new(92, 173, 255), new(115, 224, 122), new(255, 204, 77)];
    const string IdleFightHint = "Drag attacks up to a monster · support onto a teammate or YOU";

    // Back, Escape and B never leave a seat in a live Raid table or a peer Arena match (Swift MainMenu.canGoBack:
    // `.raid: !seated`, `.arena: !inMatch`). The ways out are the screens' own: LEAVE in the lobby, on YOU DIED and
    // on the results; END RAID on the host; Cancel while an Arena match waits; the Arena result.
    bool MatchLocked => page switch
    {
        Page.Raid => raidConfirmFor != null && raidConfirmFor == session || session is { HoldsSeat: true } && !SeatedLobby,
        Page.Arena => session is { HoldsSeat: true } && outcome.Length == 0,
        _ => false
    };

    // The Message card's state: the latest other line (your last cast, the last hit on you, a heal, a potion), the
    // host's warning for the telegraph on you, and when the last State arrived (the clocks count down from it).
    string raidLine = "";
    Color raidLineColor = FightText;
    (uint Monster, uint Damage)? raidTargeted;
    long raidStateAt;
    uint raidRoom = uint.MaxValue;
    bool raidWatching;
    int raidBeltSlot = -1;
    uint raidInterruptCast;
    long raidInterruptAt;
    uint raidSeenCast, raidLastSelected;
    readonly Dictionary<uint, (uint Card, bool Interrupt)> raidCasts = [];
    Session? raidConfirmFor;
    string raidConfirm = "", raidBotSkill = "good";
    static readonly Dictionary<long, string> GroupedText = [], ClockText = [];
    static readonly Dictionary<string, string> RunHeaders = [];
    static readonly Dictionary<uint, string> AbilityCounters = [], TargetHints = [];

    static string Grouped(long value)
    {
        if (GroupedText.TryGetValue(value, out var text)) return text;
        text = GameRules.Call(new { op = "grouped", value }).GetValue<string>();
        if (GroupedText.Count < 4096) GroupedText[value] = text;
        return text;
    }

    static string Clock(long ms)
    {
        long seconds = (Math.Max(0, ms) + 999) / 1000;
        if (ClockText.TryGetValue(seconds, out var text)) return text;
        text = GameRules.Call(new { op = "clock", ms = seconds * 1000 }).GetValue<string>();
        if (ClockText.Count < 4096) ClockText[seconds] = text;
        return text;
    }

    static string Seconds(long ms) => (Math.Max(0, ms) / 1000.0).ToString("0.0", CultureInfo.InvariantCulture) + "s";

    string RaidName(uint heroSlot)
    {
        var hero = raid?.Heroes.FirstOrDefault(h => h.Slot == heroSlot);
        if (!string.IsNullOrWhiteSpace(hero?.Name)) return hero.Name.Trim();
        if (hero != null && heroSlot == slot && session is not RaidTable && profile.Name.Length > 0) return profile.Name;
        string cls = hero?.HeroClass.ToString() ?? "";
        return hero == null || hero.HeroClass == HeroClass.Unspecified ? "Hero" : cls;
    }

    // The five toast lines the Raid used to show become the Message card's other row, worded as on Swift
    // (TableClient's Hurt, Healed, ItemAwarded and CastResult lines).
    void ReceiveRaidFeedback(Envelope e)
    {
        // My own hero's sound moments (a seat at a table or the practice Raid); the host's screen plays the room instead.
        if (session is MeshSession or RaidSession)
        {
            if (!ReferenceEquals(session, raidSoundSession)) { raidSounds.Reset(); raidSoundSession = session; raidSeated = false; }
            if (RaidSoundFeeds(ref raidSeated, e))
                sound?.Raid(raidSounds.Feed(e, slot, profile.Hello.Hello.PlayerId, RaidCastElement, Environment.TickCount64));
        }
        if (e.State != null) raidStateAt = Environment.TickCount64;
        if (e.Phase is { } p && (p.Phase == Phase.Lobby || p.RoomIndex != raidRoom))
        {
            raidRoom = p.Phase == Phase.Lobby ? uint.MaxValue : p.RoomIndex;
            raidLine = ""; raidTargeted = null; raidBeltSlot = -1; raidInterruptCast = 0;
        }
        if (e.Targeted is { } targeted) raidTargeted = (targeted.MonsterIndex, targeted.Damage);
        if (e.Hurt is { } hurt)
        {
            bool guarded = hurt.GuardSlot > 0, iGuarded = guarded && hurt.GuardSlot - 1 == slot;
            string? ability = hurt.Ability == 0 ? null : catalog.Name(hurt.Ability).ToUpperInvariant();
            string damage = Grouped(hurt.Damage);
            raidLine = hurt.Dodged ? (ability == null ? "Dodged!" : $"Dodged {ability}!")
                : hurt.Blocked ? (ability == null ? "Blocked!" : $"Blocked {ability}!")
                : iGuarded ? $"You took {ability ?? "a hit"} for a teammate: -{damage}"
                : guarded ? $"{RaidName(hurt.GuardSlot - 1)} took {ability ?? "the hit"} for you"
                : ability != null ? (hurt.KnockedDown ? $"{ability} knocked you down!" : $"{ability}! -{damage}")
                : hurt.KnockedDown ? "Knocked down!" : $"Hit! -{damage}";
            raidLineColor = hurt.Dodged || hurt.Blocked || guarded && !iGuarded ? FightHoly : FightWarn;
        }
        if (e.Healed is { Amount: > 0 } heal)
        {
            string tail = heal.Quality switch { CatchQuality.Perfect => " · PERFECT", CatchQuality.Missed => " · missed", _ => "" };
            string plus = "+" + Grouped(heal.Amount);
            raidLine = heal.ToSlot == slot ? $"Healed {plus}{tail}" : $"Your heal on {RaidName(heal.ToSlot)}: {plus}{tail}";
            raidLineColor = FightHoly;
        }
        if (e.ItemAwarded is { } item)
        {
            bool mine = item.PlayerId == profile.Hello.Hello.PlayerId;
            string name = catalog.Name(item.ItemType);
            raidLine = mine ? $"You got {name}! +50" : $"Someone else grabbed {name}";
            raidLineColor = mine ? FightHoly : FightWarn;
        }
        if (e.CastResult is { } result)
        {
            var pending = raidCasts.GetValueOrDefault(result.CastId);
            raidCasts.Remove(result.CastId);
            if (result.CastId == raidInterruptCast && result.Outcome != CastOutcome.Ok) raidInterruptCast = 0;
            string name = pending.Card != 0 ? catalog.Name(pending.Card) : pending.Interrupt ? "Interrupt" : "Cast";
            bool attack = pending.Card != 0 && catalog.IsAttack(pending.Card);
            if (pending.Interrupt)
                raidLine = result.Outcome == CastOutcome.Ok ? "INTERRUPTED! The ability is cancelled"
                    : PlayerText.CastRefused(result.Outcome, "Interrupt", interrupt: true);
            else raidLine = result.Outcome switch
            {
                CastOutcome.Ok when !attack => $"{name}!",
                CastOutcome.Ok => $"{name} {Grouped(result.Damage)}" + (result.Weakness ? " · WEAKNESS ×3" : "")
                    + (result.Combos.Count == 0 ? "" : " · " + string.Join(" ", result.Combos.Select(ComboTitle)))
                    + (result.Kills > 1 ? $" · {result.Kills} KILLS" : result.Kill ? " · KILL" : ""),
                _ => PlayerText.CastRefused(result.Outcome, pending.Card != 0 ? name : null,
                    pending.Card != 0 ? catalog.Target(pending.Card) : null)
            };
            raidLineColor = result.Combo ? FightIce : result.Outcome == CastOutcome.Ok ? FightHoly : FightWarn;
        }
    }

    readonly RaidPhoneSounds raidSounds = new();
    Session? raidSoundSession;
    // Seated at this session's table: set by its Welcome, cleared by a JoinRefused, Home() and a new session.
    bool raidSeated;

    /// Whether this message goes to my Raid sound detector, as Swift's TableClient feeds State only `case .connected`: a
    /// State only while seated (before a Welcome it may be another seat's view); every other message always. Updates
    /// `seated` on a Welcome (seated) and a JoinRefused (not).
    internal static bool RaidSoundFeeds(ref bool seated, Envelope e)
    {
        if (e.Welcome != null) seated = true;
        if (e.JoinRefused != null) seated = false;
        return e.State == null || seated;
    }

    // My card's element for its CastResult; an interrupt, a potion or a cast this player didn't send has none.
    int? RaidCastElement(uint castId)
    {
        var pending = raidCasts.GetValueOrDefault(castId);
        if (pending.Interrupt || !catalog.IsCard(pending.Card)) return null;
        return SoundNative.rrsfx_element_from(catalog.Element(pending.Card) is { Length: > 0 } element ? element : "none");
    }

    static string ComboTitle(Combo combo) => combo switch
    {
        Combo.Shatter => "SHATTER!", Combo.SteamBurst => "STEAM BURST!", Combo.ToxicFlare => "TOXIC FLARE!", Combo.Judgment => "JUDGMENT!", _ => ""
    };

    // One Cast on the ctrl topic, remembered so its CastResult can name the card.
    void RaidSend(uint card, Target? target, bool interrupt = false)
    {
        if (session == null || outcome.Length > 0) return;
        uint id = ++castId;
        raidSeenCast = castId;
        raidCasts[id] = (interrupt ? 0 : card, interrupt);
        if (interrupt) { raidInterruptCast = id; raidInterruptAt = Environment.TickCount64; }
        var cast = new Cast { CardId = card, CastId = id };
        if (target != null) cast.Target = target;
        session.Send(new() { Slot = slot, Cast = cast });
    }

    // A card dragged onto a target goes out through CastAt: name it from the card that was picked.
    void TrackDraggedCasts()
    {
        if (castId != raidSeenCast)
        {
            if (raidLastSelected != 0) raidCasts[castId] = (raidLastSelected, false);
            raidSeenCast = castId;
        }
        if (selected != 0) raidLastSelected = selected;
        if (raidCasts.Count > 64) raidCasts.Remove(raidCasts.Keys.Min());
    }

    static bool MonsterAlive(MonsterState m) => m.HpPct > 0;

    MonsterState? Telegraph(out int index)
    {
        index = -1;
        if (raid == null) return null;
        for (int i = 0; i < raid.Monsters.Count; i++)
            if (raid.Monsters[i].Ability != 0 && MonsterAlive(raid.Monsters[i])) { index = i; return raid.Monsters[i]; }
        return null;
    }

    string CardTarget(uint card) => (string?)catalog.Item(card)?["target"] ?? "monster";
    static bool CanDropOnYou(string target) => target is "self" or "allyOrSelf";

    string TargetHint(uint card)
    {
        if (!TargetHints.TryGetValue(card, out var hint) && catalog.Item(card) is { } item)
            TargetHints[card] = hint = GameRules.Call(new { op = "targetHint", card = item }).GetValue<string>();
        return hint ?? "a monster";
    }

    string Counters(uint ability)
    {
        if (!AbilityCounters.TryGetValue(ability, out var text) && catalog.Item(ability) is { } item)
            AbilityCounters[ability] = text = GameRules.Call(new { op = "abilityCounters", ability = item }).GetValue<string>();
        return text ?? "";
    }

    // "ROOM 2/3 · ELITE · NORMAL", "BOSS · ROOM 1/1 · DITTO OFFICE" (Swift roomHeader + Stats.RunLabel.header).
    string RoomTitle()
    {
        if (phase == null) return "RAID";
        string room = $"ROOM {phase.RoomIndex + 1}" + (phase.RoomCount > 0 ? $"/{phase.RoomCount}" : "");
        string title = phase.RoomKind == RoomKind.Boss ? "BOSS · " + room
            : room + (phase.RoomKind is RoomKind.Normal or RoomKind.Unspecified ? "" : " · " + phase.RoomKind.ToString().ToUpperInvariant());
        string difficulty = phase.Difficulty == Runeraid.V1.Difficulty.Unspecified ? "" : phase.Difficulty.ToString().ToUpperInvariant();
        string key = phase.SpecialRun + "|" + difficulty;
        if (!RunHeaders.TryGetValue(key, out var label) && phase.SpecialRun.Length == 0) RunHeaders[key] = label = difficulty;
        if (label == null)
        {
            var reply = new NativeRecords().Call(new JsonObject
            {
                ["action"] = "runLabel", ["style"] = "header", ["id"] = phase.SpecialRun.ToUpperInvariant(),
                ["fallback"] = difficulty.Length == 0 ? null : difficulty
            });
            RunHeaders[key] = label = reply is JsonValue v && v.TryGetValue<string>(out var s) ? s : "";
        }
        return label.Length == 0 ? title : title + " · " + label;
    }

    // The room clock: m:ss, warn colour in the last 10 s; ENRAGED! blinking once it ran out (Swift RoomClock).
    (string Text, Color Color)? RoomClockText()
    {
        if (raid == null) return null;
        bool cleared = raid.Monsters.Count > 0 && raid.Monsters.All(m => !MonsterAlive(m));
        if (raid.Enraged && !cleared)
            return ("ENRAGED!", FightBlood * ((int)(Environment.TickCount64 * 3 / 1000) % 2 == 0 ? 1f : .55f));
        if (raid.Monsters.Count == 0 || raid.RoomMsLeft == 0 || cleared) return null;
        long ms = Math.Max(0, raid.RoomMsLeft - (Environment.TickCount64 - raidStateAt));
        return (Clock(ms), ms <= 10_000 ? FightWarn : FightMuted);
    }

    void DrawFightHeader(int height)
    {
        Fill(new(0, 0, menuWidth, height), LobbyBackground);
        int right = menuWidth - 12, left = 16;
        if (!FighterLocked) left = BackChevron(16, (height - 40) / 2, Home).Right + 8;
        void Right(string text, Color color, float size, bool bold)
        {
            var font = (bold ? boldFonts : fonts).GetFont(size * 1.2f);
            int width = (int)MathF.Ceiling(font.MeasureString(text).X) + 2;
            MenuText(text, new(right - width, 0, width, height), size, color, bold, 1);
            right -= width + 14;
        }
        if (session is MeshSession mesh) Right(mesh.LastRtt > 0 ? $"{mesh.LastRtt} ms" : "—", FightMuted, 12, false);
        if (raid != null) Right("SCORE " + Grouped(raid.Score), FightHoly, 14, true);
        if (RoomClockText() is { } clockText) Right(clockText.Text, clockText.Color, 14, true);
        var kind = phase?.RoomKind ?? RoomKind.Unspecified;
        MenuText(RoomTitle(), new(left, 0, Math.Max(40, right - left), height), 14,
            kind == RoomKind.Boss ? FightHoly : kind == RoomKind.Elite ? FightWarn : FightMuted, true);
    }

    void DrawRaidFight(string backdrop)
    {
        var state = raid!;
        TrackDraggedCasts();
        var me = state.Heroes.FirstOrDefault(h => h.Slot == slot);
        bool dead = me?.Life == HeroLife.Dead, down = me != null && me.Life == HeroLife.Unconscious;
        if (!dead) raidWatching = false;
        if (raidBeltSlot >= state.Belt.Count || dead) raidBeltSlot = -1;
        if (raidInterruptCast != 0 && Environment.TickCount64 - raidInterruptAt > 3000) raidInterruptCast = 0;
        var others = state.Heroes.Where(h => h.Slot != slot).OrderBy(h => h.Slot).ToArray();
        bool wide = menuWidth >= 600 && menuWidth >= menuHeight * .85f;
        bool tight = menuHeight < (wide ? 520 : 720);
        const int headerHeight = 44, gap = 8, messageHeight = 64;
        DrawFightHeader(headerHeight);
        int youHeight = tight ? 58 : 68, beltHeight = dead ? 0 : 40;
        Rectangle message, monsters, party, cards, belt, you;
        if (wide)
        {
            int side = Math.Min(460, Math.Max(300, (int)(menuWidth * .46f)));
            int x = menuWidth - 12 - side, y = headerHeight + 4, bottom = menuHeight - 12;
            monsters = new(12, y, x - 12 - 16, bottom - y);
            message = new(x, y, side, messageHeight);
            y = message.Bottom + gap;
            int columns = 2, rows = (others.Length + columns - 1) / columns;
            int partyCard = tight || others.Length > 2 ? 54 : 70;
            party = new(x, y, side, rows == 0 ? 0 : rows * (partyCard + 6) - 6);
            you = new(x, bottom - youHeight, side, youHeight);
            belt = new(x, you.Y - gap - beltHeight, side, beltHeight);
            int cardsBottom = (beltHeight > 0 ? belt.Y : you.Y) - gap;
            int cardsTop = Math.Max(party.Bottom + gap, cardsBottom - Math.Min(240, (int)((side - 24) / 4f * 1.55f)));
            cards = new(x, cardsTop, side, cardsBottom - cardsTop);
        }
        else
        {
            int x = ContentLeft, w = ContentWidth, y = headerHeight + 4, bottom = menuHeight - 10;
            message = new(x, y, w, messageHeight);
            you = new(x, bottom - youHeight, w, youHeight);
            belt = new(x, you.Y - gap - beltHeight, w, beltHeight);
            int cardsBottom = (beltHeight > 0 ? belt.Y : you.Y) - gap;
            int cardHeight = Math.Clamp((int)((w - 24) / 4f * 1.45f), tight ? 92 : 120, tight ? 150 : 210);
            cards = new(x, cardsBottom - cardHeight, w, cardHeight);
            int partyCard = tight ? 54 : 64;
            party = new(x, cards.Y - gap - (others.Length == 0 ? 0 : partyCard), w, others.Length == 0 ? 0 : partyCard);
            int monstersTop = message.Bottom + gap;
            monsters = new(x, monstersTop, w, Math.Max(60, (others.Length == 0 ? cards.Y : party.Y) - gap - monstersTop));
        }
        raidStage = monsters;
        DrawFightMonsters(monsters, backdrop, state);
        DrawFightParty(party, others, wide ? 2 : Math.Max(1, others.Length), state);
        if (dead && !raidWatching) DrawDeadPanel(cards);
        else if (!dead) DrawFightHand(cards, state, down);
        if (phase?.Phase == Phase.Doors && !dead)
        {
            int width = cards.Width / Math.Max(1, phase.Doors.Count);
            for (int i = 0; i < phase.Doors.Count; i++)
            {
                uint door = (uint)i;
                Button(new(cards.X + i * width, cards.Y - 44, width - 4, 40), phase.Doors[i].ToString(),
                    () => session?.Send(new() { Slot = slot, Vote = new() { DoorIndex = door } }));
            }
        }
        if (!dead) DrawFightBelt(belt, state);
        if (me != null) DrawYouCard(you, me, state, tight);
        // Last, so INTERRUPT and the heal catch win the clicks over the monster panel under them.
        DrawMessageCard(message, state, me);
    }

    // The player has a separate wind-up panel. On the host the countdown
    // lives here, and a combo timer must never replace it.
    (string Status, string Setups) MonsterDetails(MonsterState m, bool showAbility)
    {
        if (!MonsterAlive(m)) return ("Defeated", "");
        string status = string.Join(" · ", new[] {
            showAbility && m.Ability > 0 ? $"{catalog.Name(m.Ability)} {m.AbilityMs / 1000f:0.0}s" : null,
            m.Frozen ? "Frozen" : null, m.Poisoned ? "Poison" : null, m.Marked ? "Marked" : null
        }.Where(s => s != null));
        if (status.Length == 0 && !showAbility && m.Boss) status = "BOSS";
        return status.Length == 0 ? (m.Setups, "") : (status, m.Setups);
    }

    void DrawFightMonsters(Rectangle panel, string backdrop, State state)
    {
        bool office = phase?.Wing == Wing.OfficeCubes && state.Monsters.Count == 1;
        if (office) Fill(panel, LobbyPanel);
        else Art(backdrop, panel, true);
        bool armed = selected != 0 && catalog.IsAttack(selected);
        int count = Math.Max(1, state.Monsters.Count);
        int cell = panel.Width / count;
        for (int i = 0; i < state.Monsters.Count; i++)
        {
            var m = state.Monsters[i];
            int index = i;
            var box = new Rectangle(panel.X + i * cell + 3, panel.Y + 8, cell - 6, panel.Height - 8);
            var (detail, setups) = MonsterDetails(m, showAbility: false);
            int labelW = Math.Min(box.Width, 220), tagHeight = setups.Length > 0 ? 53 : 40;
            var tag = new Rectangle(box.Center.X - labelW / 2, box.Y, labelW, tagHeight);
            var art = new Rectangle(box.X, tag.Bottom + 2, box.Width, Math.Max(8, box.Bottom - tag.Bottom - 2));
            if (m.Id == boss.Monster)
            {
                var frame = boss.Frame(art, Environment.TickCount64, reducedFx);
                Art(frame.Sheet, frame.Destination, source: frame.Source);
            }
            else Art("monster_" + m.Id, art);
            if (!MonsterAlive(m)) Fill(art, Color.Black * .45f);
            RoundedPanel(tag, 6, Ink * .91f);
            MenuText(catalog.Name(m.Id), new(tag.X + 3, tag.Y + 2, labelW - 6, detail == "" ? 26 : 18), 15, MenuGold, true, 0);
            if (detail.Length > 0) MenuText(detail, new(tag.X + 3, tag.Y + 19, labelW - 6, 12), 11, m.Boss && detail == "BOSS" ? FightHoly : LobbyText, false, 0);
            if (setups.Length > 0) MenuText(setups, new(tag.X + 3, tag.Y + 32, labelW - 6, 12), 11, Jade, false, 0);
            FightBar(new(tag.X + 7, tag.Bottom - 7, labelW - 14, 5), m.HpPct, 100, Gold);
            if (armed && MonsterAlive(m)) Outline(box, 2, FightWarn * .8f);
            targets.Add((box, index, false));
            buttons.Add((box, () =>
            {
                if (selected != 0 && catalog.IsAttack(selected))
                {
                    uint card = selected;
                    selected = 0;
                    RaidSend(card, new Target { MonsterIndex = (uint)index });
                }
            }, catalog.Name(m.Id)));
        }
        Outline(panel, 3, new Color(107, 74, 41));
        Outline(panel, 1, Color.Black);
    }

    void FightBar(Rectangle box, uint hp, uint max, Color tint)
    {
        Fill(box, Ink);
        Fill(new(box.X + 1, box.Y + 1, (int)((box.Width - 2) * Math.Clamp(hp / (float)Math.Max(1u, max), 0, 1)), box.Height - 2), tint);
    }

    // The hero a charge is winding up on (its party card or the You card gets a TARGET! tag).
    int ChargeTarget()
    {
        var m = Telegraph(out _);
        return m != null && (string?)catalog.Item(m.Ability)?["kind"] == "charge" && m.AbilityTarget > 0 ? (int)m.AbilityTarget - 1 : -1;
    }

    void RaidTapHero(uint heroSlot)
    {
        if (raid == null) return;
        if (raidBeltSlot >= 0 && raidBeltSlot < raid.Belt.Count)
        {
            uint item = raid.Belt[raidBeltSlot];
            raidBeltSlot = -1;
            RaidSend(item, heroSlot == slot ? null : new Target { HeroSlot = heroSlot });
            return;
        }
        if (selected == 0 || catalog.IsAttack(selected)) return;
        if (heroSlot == slot && !CanDropOnYou(CardTarget(selected))) return;
        uint card = selected;
        selected = 0;
        RaidSend(card, heroSlot == slot ? null : new Target { HeroSlot = heroSlot });
    }

    void Portrait(HeroState h, Rectangle box)
    {
        if (h.PortraitId > 0) Face((int)h.PortraitId, box);
        else if (h.Slot == slot && session is not RaidTable) Face(profile.Portrait, box);
        else Art("class_" + h.HeroClass.ToString().ToLowerInvariant(), box);
        if (h.Life != HeroLife.Up) Fill(box, Color.Black * .5f);
    }

    void DrawFightParty(Rectangle area, HeroState[] others, int columns, State state)
    {
        if (others.Length == 0 || area.Height <= 0) return;
        int rows = (others.Length + columns - 1) / columns;
        int cardWidth = (area.Width - (columns - 1) * 6) / columns, cardHeight = (area.Height - (rows - 1) * 6) / rows;
        string target = selected != 0 ? CardTarget(selected) : "";
        bool armed = raidBeltSlot >= 0 || selected != 0 && !catalog.IsAttack(selected) && target is "ally" or "allyOrSelf";
        int charge = ChargeTarget();
        for (int i = 0; i < others.Length; i++)
        {
            var h = others[i];
            var box = new Rectangle(area.X + i % columns * (cardWidth + 6), area.Y + i / columns * (cardHeight + 6), cardWidth, cardHeight);
            DrawFrame("hero_card_frame", box, 42, 42, 51, 47, .2f, Color.White);
            int size = Math.Max(18, box.Height - 16);
            Portrait(h, new(box.X + 8, box.Y + 8, size, size));
            int left = box.X + size + 14, w = box.Right - left - 8;
            var color = SlotColors[h.Slot % SlotColors.Length];
            string name = RaidName(h.Slot) + (h.Bot ? " · BOT" : "");
            string status = h.Away ? "AWAY" : h.Life == HeroLife.Dead ? "DEAD" : h.Life == HeroLife.Unconscious ? $"DOWN {Math.Ceiling(h.DownMs / 1000f)}s"
                : h.Shielded ? "SHIELD" : h.Guarded ? "GUARDED" : h.Taunting ? "TAUNT" : $"{Grouped(h.Hp)} / {Grouped(h.MaxHp)}";
            int line = Math.Max(12, (box.Height - 22) / 2);
            MenuText(name, new(left, box.Y + 5, w, line), 14, color, true);
            MenuText(WithProtection(status, h), new(left, box.Y + 5 + line, w, line), 11, h.Life == HeroLife.Up ? LobbyText : FightBlood);
            FightBar(new(left, box.Bottom - 12, w, 6), h.Hp, h.MaxHp, h.Life == HeroLife.Up ? FightOk : FightBlood);
            if (armed && h.Life != HeroLife.Dead) Outline(new(box.X - 3, box.Y - 3, box.Width + 6, box.Height + 6), 2, FightOk);
            if (charge == (int)h.Slot && h.Life == HeroLife.Up) TargetTag(box);
            uint s = h.Slot;
            targets.Add((box, (int)s, true));
            buttons.Add((box, () => RaidTapHero(s), $"{RaidName(s)}, {h.Hp} of {h.MaxHp} HP"));
        }
    }

    void TargetTag(Rectangle box)
    {
        var tag = new Rectangle(box.Center.X - 34, box.Y - 9, 68, 18);
        RoundedPanel(tag, 4, FightBlood);
        MenuText("TARGET!", tag, 11, Color.White, true, 0);
    }

    void DrawYouCard(Rectangle box, HeroState me, State state, bool compact)
    {
        string target = selected != 0 ? CardTarget(selected) : "";
        bool armed = raidBeltSlot >= 0 || selected != 0 && !catalog.IsAttack(selected) && CanDropOnYou(target);
        DrawFrame("you_card_frame", box, 26, 25, 23, 23, .3f, Color.White);
        int size = compact ? 32 : 40;
        Portrait(me, new(box.X + 13, box.Center.Y - size / 2, size, size));
        int left = box.X + size + 22, w = box.Right - left - 13;
        string title = "YOU" + (RaidName(me.Slot) is { Length: > 0 } n && n != "Hero" ? " · " + n.ToUpperInvariant() : "");
        int chips = box.Right - 13;
        void Chip(string text, Color color)
        {
            int width = 8 + text.Length * 7;
            var r = new Rectangle(chips - width, box.Y + 9, width, 14);
            RoundedPanel(r, 3, color);
            MenuText(text, r, 9, LobbyBackground, true, 0);
            chips -= width + 4;
        }
        if (me.Taunting) Chip("TAUNT", FightWarn);
        if (me.Guarded) Chip("GUARDED", new Color(255, 165, 0));
        if (me.Shielded) Chip("SHIELD", FightHoly);
        if (me.RegenTicks > 0) Chip($"+×{me.RegenTicks}", FightOk);
        if (me.Ward > 0) Chip($"W{me.Ward}", FightIce);
        MenuText(title, new(left, box.Y + 7, Math.Max(20, chips - left), 18), 12, SlotColors[me.Slot % SlotColors.Length], true);
        int barW = w;
        var hpBar = new Rectangle(left, box.Y + 28, barW, 8);
        FightBar(hpBar, me.Hp, me.MaxHp, me.Life == HeroLife.Up ? FightOk : FightBlood);
        string hp = me.Life == HeroLife.Unconscious ? $"DOWN {Math.Ceiling(me.DownMs / 1000f)}s" : me.Life == HeroLife.Dead ? "DEAD" : $"{Grouped(me.Hp)} / {Grouped(me.MaxHp)} HP";
        float power = state.YourPowerTenths / 10f;
        int powerTop = box.Bottom - (compact ? 16 : 20);
        MenuText(hp, new(left, hpBar.Bottom + 1, barW / 2, powerTop - hpBar.Bottom - 1), 10, LobbyText);
        MenuText($"{catalog.PowerName(profile.ClassId).ToUpperInvariant()} {power.ToString("0.0", CultureInfo.InvariantCulture)}",
            new(left + barW / 2, hpBar.Bottom + 1, barW / 2, powerTop - hpBar.Bottom - 1), 10, Jade, false, 1);
        for (int i = 0; i < catalog.MaxPower; i++)
        {
            int segment = left + i * barW / catalog.MaxPower;
            int length = left + (i + 1) * barW / catalog.MaxPower - segment - 2;
            Fill(new(segment, powerTop + 2, length, 6), LobbyPanel);
            Fill(new(segment, powerTop + 2, (int)(length * Math.Clamp(power - i, 0, 1)), 6), Jade);
        }
        if (armed) Outline(new(box.X - 3, box.Y - 3, box.Width + 6, box.Height + 6), 2, FightOk);
        if (ChargeTarget() == (int)me.Slot && me.Life == HeroLife.Up) TargetTag(box);
        if (armed || draggedCard != 0 && CanDropOnYou(CardTarget(draggedCard))) targets.Add((box, (int)me.Slot, true));
        string life = me.Life == HeroLife.Up ? $"{Grouped(me.Hp)} of {Grouped(me.MaxHp)} HP" : me.Life == HeroLife.Dead ? "dead" : "knocked down";
        buttons.Add((box, () => RaidTapHero(me.Slot), $"You, {life}"));
    }

    // Potions you grabbed (tap one, then a party card or YOU), drawn as the Swift belt: framed slots with a flask.
    void DrawFightBelt(Rectangle area, State state)
    {
        if (area.Height <= 0) return;
        MenuText("BELT", new(area.X, area.Y, 52, area.Height), 12, FightMuted, true);
        int x = area.X + 56;
        for (int i = 0; i < catalog.BeltSlots; i++)
        {
            var box = new Rectangle(x, area.Y + 2, 40, 36);
            DrawFrame("button_frame", box, 28, 28, 24, 24, .3f, i < state.Belt.Count ? Color.White : Color.White * .45f);
            if (i < state.Belt.Count)
            {
                uint item = state.Belt[i];
                Flask(box, item == 601 ? FightBlood : FightHoly);
                if (raidBeltSlot == i) Outline(new(box.X - 2, box.Y - 2, box.Width + 4, box.Height + 4), 3, FightHoly);
                int index = i;
                buttons.Add((box, () =>
                {
                    selected = 0;
                    raidBeltSlot = raidBeltSlot == index ? -1 : index;
                }, catalog.Name(item)));
            }
            x += 46;
        }
    }

    void Flask(Rectangle slotBox, Color color)
    {
        int cx = slotBox.Center.X, cy = slotBox.Center.Y;
        Fill(new(cx - 2, cy - 10, 5, 6), Color.Black);
        Fill(new(cx - 1, cy - 9, 3, 5), color * .8f);
        Fill(new(cx - 4, cy - 11, 9, 2), color);
        for (int row = 0; row < 11; row++)
        {
            int half = Math.Min(7, 2 + row);
            Fill(new(cx - half - 1, cy - 4 + row, 2 * half + 3, 1), Color.Black);
            Fill(new(cx - half, cy - 4 + row, 2 * half + 1, 1), color);
        }
        Fill(new(cx - 7, cy + 7, 15, 1), Color.Black);
    }

    void DrawFightCard(Rectangle box, uint card, float power, bool down, bool lifted, string? rulesOverride = null)
    {
        int w = box.Width;
        string kind = CardFrameKind(catalog.Element(card));
        var (left, right, upper, lower) = kind switch { "gold" => (19, 19, 19, 18), "fire" => (27, 27, 30, 26), "poison" => (32, 31, 29, 32), _ => (27, 27, 26, 25) };
        float scale = Math.Clamp(w / 220f, .25f, .65f);
        var drawn = box;
        if (lifted) drawn.Offset(0, -6);
        if (lifted)
        {
            var glow = drawn;
            glow.Inflate(3, 3);
            Fill(glow, MenuGold);
        }
        DrawFrame("card_frame_" + kind, drawn, left, right, upper, lower, scale, Color.White);
        int inset = Math.Max(6, (int)(left * scale) - 1), foot = Math.Clamp(drawn.Height / 3, 30, 66);
        var picture = new Rectangle(drawn.X + inset, drawn.Y + (int)(upper * scale), w - 2 * inset, drawn.Height - foot - (int)((upper + lower) * scale));
        Art("card_" + catalog.Art(card), picture, true);
        Fill(new(picture.X, picture.Y, 22, 22), Ink);
        MenuText(catalog.Cost(card).ToString(CultureInfo.InvariantCulture), new(picture.X, picture.Y, 22, 22), 14, MenuGold, true, 0);
        var banner = new Rectangle(picture.X, picture.Bottom, picture.Width, foot);
        Fill(banner, new Color(235, 214, 169));
        int nameHeight = Math.Min(22, foot / 2);
        MenuText(catalog.Name(card), new(banner.X + 2, banner.Y, banner.Width - 4, nameHeight), 13, BookInk, true, 0);
        Fill(new(banner.X, banner.Y + nameHeight, banner.Width, foot - nameHeight), new Color(247, 230, 194));
        MenuText(WrapSettingText(rulesOverride ?? catalog.Summary(card), banner.Width - 6, 11), new(banner.X + 3, banner.Y + nameHeight, banner.Width - 6, foot - nameHeight), 9, BookInk, false, 0);
        if (power < catalog.Cost(card) || down) Fill(drawn, Color.Black * (down ? .6f : .38f));
    }

    void DrawFightHand(Rectangle area, State state, bool down)
    {
        var hand = state.Hand.ToArray();
        if (hand.Length == 0 || area.Height <= 20) return;
        float power = state.YourPowerTenths / 10f;
        int spacing = 8, w = Math.Min((int)((area.Height - 8) / 1.42f), (area.Width - 8 - spacing * (hand.Length - 1)) / hand.Length);
        int x = area.Center.X - (hand.Length * (w + spacing) - spacing) / 2;
        foreach (uint card in hand)
        {
            var box = new Rectangle(x, area.Y + 4, w, area.Height - 8);
            x += w + spacing;
            DrawFightCard(box, card, power, down, selected == card);
            if (down) continue;
            buttons.Add((box, () =>
            {
                raidBeltSlot = -1;
                // Put down again: no sound (Swift's tap that deselects). Picked up: ui.card.pickup, and the press may drag.
                if (selected == card) { selected = 0; pressSound = null; return; }
                PickUpRaidCard(card);
            }, $"{catalog.Name(card)}, {catalog.Cost(card)} power"));
        }
    }

    // Dead: watch the rest of the raid (no hand) or leave for the Raid join screen (Swift DeadPanel).
    void DrawDeadPanel(Rectangle area)
    {
        var box = new Rectangle(area.X, area.Y + Math.Max(0, (area.Height - 150) / 2), area.Width, Math.Min(area.Height, 150));
        RoundedPanel(box, 12, FightBlood);
        RoundedPanel(new(box.X + 2, box.Y + 2, box.Width - 4, box.Height - 4), 10, LobbyPanel);
        MenuText("YOU DIED", new(box.X + 12, box.Y + 10, box.Width - 24, 34), 26, FightBlood, true, 0);
        MenuText("Nobody saved you in time. Watch the rest of the raid, or leave.", new(box.X + 12, box.Y + 48, box.Width - 24, 36), 13, FightText, false, 0);
        int buttonWidth = Math.Min(150, (box.Width - 48) / 2);
        PixelAction("WATCH", new(box.Center.X - buttonWidth - 6, box.Bottom - 52, buttonWidth, 42), () => raidWatching = true);
        PixelAction("LEAVE", new(box.Center.X + 6, box.Bottom - 52, buttonWidth, 42), LeaveRaid);
    }

    // LEAVE on YOU DIED and on the results: give up the seat and go back to the Raid join screen (Swift client.leave).
    void LeaveRaid()
    {
        if (session is MeshSession) LeaveRaidLobby();
        else Home();
    }

    // The Message card (Swift messageCard): always two rows tall; most urgent first (FightMessage.rows): the room's
    // warning with INTERRUPT, a heal catch, then the latest other line. While a catch is up the card is its target.
    void DrawMessageCard(Rectangle box, State state, HeroState? me)
    {
        var warning = Telegraph(out int monsterIndex);
        var ability = warning != null ? catalog.Item(warning.Ability) : null;
        if (ability == null) warning = null;
        var pending = prompt;
        string other = OtherLine(state, me, out var otherColor);
        var rows = new List<string>();
        if (warning != null) rows.Add("warning");
        if (pending != null) rows.Add("catch");
        if (other.Length > 0) rows.Add("other");
        if (rows.Count > 2) rows.RemoveAt(2);
        string kind = (string?)ability?["kind"] ?? "";
        Color accent = warning != null
            ? warning.Frozen ? FightIce : kind == "heal" ? FightOk : (bool?)ability?["signature"] == true ? FightHoly : FightWarn
            : pending != null ? FightOk : new Color(224, 161, 59);
        Fill(new(box.X + 4, box.Y + 4, box.Width - 8, box.Height - 8), LobbyBackground);
        DrawFrame("message_frame", box, 35, 35, 29, 29, .3f, Color.White);
        Fill(new(box.X + 10, box.Y + 6, 4, box.Height - 12), accent);
        var inner = new Rectangle(box.X + 20, box.Y + 8, box.Width - 34, box.Height - 16);
        if (pending != null)
        {
            string label = RaidLabel("heal", RaidName(pending.FromSlot));
            buttons.Add((box, () => AnswerCatch(pending.CatchId, Environment.TickCount64), label));
        }
        if (rows.Count == 0)
        {
            MenuText(IdleFightHint, inner, 13, FightMuted);
            return;
        }
        int first = inner.Height * 26 / 48;
        for (int i = 0; i < rows.Count; i++)
        {
            var row = i == 0 ? new Rectangle(inner.X, inner.Y, inner.Width, first) : new Rectangle(inner.X, inner.Y + first + 2, inner.Width, inner.Height - first - 2);
            switch (rows[i])
            {
                case "warning": DrawTelegraphBanner(row, warning!, monsterIndex, ability!, accent, me, state); break;
                case "catch": DrawCatchRow(row, pending!); break;
                default: MenuText(other, row, i == 0 ? 14 : 12, otherColor, true); break;
            }
        }
    }

    string OtherLine(State state, HeroState? me, out Color color)
    {
        color = FightText;
        bool cleared = state.Monsters.Count > 0 && state.Monsters.All(m => !MonsterAlive(m));
        if (cleared) { color = FightOk; return "ROOM CLEARED"; }
        if (me?.Life == HeroLife.Dead) { color = FightBlood; return "YOU DIED · YOUR PARTY FIGHTS ON"; }
        if (me?.Life == HeroLife.Unconscious)
        {
            color = FightBlood;
            return $"YOU'RE DOWN · {(int)Math.Ceiling(me.DownMs / 1000.0)} S FOR A TEAMMATE TO SAVE YOU";
        }
        if (raidBeltSlot >= 0 && raidBeltSlot < state.Belt.Count)
        {
            color = FightHoly;
            return $"{catalog.Name(state.Belt[raidBeltSlot])}: tap a party card or YOU";
        }
        if (selected != 0)
        {
            color = FightHoly;
            return $"{catalog.Name(selected)}: tap {TargetHint(selected)}";
        }
        if (raidLine.Length > 0) { color = raidLineColor; return raidLine; }
        return "";
    }

    void DrawCatchRow(Rectangle row, CatchPrompt pending)
    {
        string label = "HEAL FROM " + RaidName(pending.FromSlot).ToUpperInvariant();
        int split = row.Width * 11 / 20;
        MenuText(label, new(row.X, row.Y, split - 8, row.Height), 14, FightOk, true);
        var bar = new Rectangle(row.X + split, row.Center.Y - 5, row.Width - split, 10);
        Fill(bar, LobbyPanel);
        int sweet = bar.X + (int)(CatchSweet.Value * bar.Width);
        Fill(new(sweet - bar.Width / 10, bar.Y, Math.Max(3, bar.Width / 5), bar.Height), Gold);
        double progress = Math.Clamp((Environment.TickCount64 - catchStart) / (double)Math.Max(1u, pending.WindowMs), 0, 1);
        Fill(new(bar.X + (int)(progress * (bar.Width - 3)), bar.Y - 3, 3, bar.Height + 6), Color.White);
    }

    // One line: "! ALWAYS ROCK ON YOU  SHIELD · DODGE · … -96 HP  1.8s [INTERRUPT]" (Swift TelegraphBanner oneLine).
    void DrawTelegraphBanner(Rectangle row, MonsterState m, int monsterIndex, JsonNode ability, Color color, HeroState? me, State state)
    {
        string kind = (string?)ability["kind"] ?? "", name = catalog.Name(m.Ability).ToUpperInvariant();
        bool onMe = kind is "slam" or "heal" || m.AbilityTarget > 0 && m.AbilityTarget - 1 == slot;
        string text = !onMe ? $"{name} ON {(m.AbilityTarget > 0 ? (m.AbilityTarget - 1 == slot ? "YOU" : RaidName(m.AbilityTarget - 1).ToUpperInvariant()) : "A HERO")}"
            : kind == "slam" ? $"{name} · EVERYONE" : kind == "heal" ? $"{name} · IT HEALS" : $"{name} ON YOU";
        uint damage = onMe && raidTargeted is { } t && t.Monster == monsterIndex ? t.Damage : 0;
        string details = onMe ? Counters(m.Ability) + (damage > 0 ? $" · -{Grouped(damage)} HP" : "") : "";
        long ms = m.Frozen ? m.AbilityMs : Math.Max(0, m.AbilityMs - (Environment.TickCount64 - raidStateAt));
        if (ms < 1000 && (int)(Environment.TickCount64 * 6 / 1000) % 2 == 0) Fill(row, color * .28f);
        int right = row.Right;
        bool ready = state.InterruptReady && raidInterruptCast == 0;
        if (!state.InterruptReady)
        {
            MenuText("USED", new(right - 40, row.Y, 40, row.Height), 10, FightMuted, true, 1);
            right -= 46;
        }
        else if (me?.Life == HeroLife.Up)
        {
            var button = new Rectangle(right - 104, row.Center.Y - 16, 104, 32);
            DrawFrame("button_frame", button, 28, 28, 24, 24, .25f, ready ? Color.White : Color.White * .5f);
            MenuText("INTERRUPT", new(button.X + 8, button.Y, button.Width - 16, button.Height), 12, ready ? FightWarn : FightWarn * .5f, true, 0);
            if (ready) buttons.Add((button, () => RaidSend(catalog.Interrupt, new Target { MonsterIndex = (uint)monsterIndex }, interrupt: true), "INTERRUPT"));
            right = button.X - 8;
        }
        string countdown = m.Frozen ? "FROZEN" : Seconds(ms);
        var font = boldFonts.GetFont(14 * 1.2f);
        int countWidth = (int)MathF.Ceiling(font.MeasureString(countdown).X) + 2;
        MenuText(countdown, new(right - countWidth, row.Y, countWidth, row.Height), 14, FightText, true, 1);
        right -= countWidth + 8;
        // The warning sign, then the title (shrinks to fit), then the counters only if they fit at their size.
        int tx = row.X + 2, cy = row.Center.Y;
        for (int i = 0; i < 6; i++) Fill(new(tx + 6 - i, cy - 6 + 2 * i, 2 * i + 1, 2), color);
        MenuText("!", new(tx, cy - 5, 13, 11), 8, LobbyBackground, true, 0);
        int textLeft = tx + 18;
        int titleWidth = (int)MathF.Ceiling(font.MeasureString(text).X);
        int detailWidth = details.Length == 0 ? 0 : (int)MathF.Ceiling(boldFonts.GetFont(10 * 1.2f).MeasureString(details).X);
        bool showDetails = details.Length > 0 && textLeft + titleWidth + 8 + detailWidth <= right;
        int titleRoom = showDetails ? titleWidth : right - textLeft;
        MenuText(text, new(textLeft, row.Y, Math.Max(20, titleRoom), row.Height), 14, color, true);
        if (showDetails) MenuText(details, new(textLeft + titleWidth + 8, row.Y, detailWidth, row.Height), 10, FightHoly, true);
        float fraction = m.AbilityWindupMs > 0 ? Math.Min(1, ms / (float)m.AbilityWindupMs) : 0;
        Fill(new(row.X, row.Bottom, (int)(row.Width * fraction), 2), color);
    }

    // The host's room line during combat (Swift RaidScene): the room, its clock or ENRAGED!, the score, and the
    // centre line ROOM CLEARED! or PARTY DOWN….
    void DrawHostRoomLine(Rectangle stage)
    {
        if (raid == null) return;
        var bar = new Rectangle(stage.X + 8, stage.Y + 6, stage.Width - 16, 30);
        RoundedPanel(bar, 6, Ink * .82f);
        var kind = phase?.RoomKind ?? RoomKind.Unspecified;
        MenuText(RoomTitle(), new(bar.X + 10, bar.Y, bar.Width / 2, bar.Height), 14,
            kind == RoomKind.Elite ? FightWarn : kind is RoomKind.Treasure or RoomKind.Boss ? FightHoly : Color.White, true);
        if (RoomClockText() is { } clockText) MenuText(clockText.Text, new(bar.Center.X - 60, bar.Y, 120, bar.Height), 16, clockText.Color, true, 0);
        MenuText("SCORE " + Grouped(raid.Score), new(bar.Right - 170, bar.Y, 160, bar.Height), 14, FightHoly, true, 1);
        bool cleared = raid.Monsters.Count > 0 && raid.Monsters.All(m => !MonsterAlive(m));
        bool partyDown = raid.Heroes.Count > 0 && raid.Heroes.All(h => h.Life != HeroLife.Up);
        string centre = cleared ? "ROOM CLEARED!" : partyDown ? "PARTY DOWN…" : "";
        if (centre.Length > 0)
        {
            var line = new Rectangle(stage.X, stage.Center.Y - 26, stage.Width, 52);
            Fill(line, Color.Black * .45f);
            MenuText(centre, line, 28, cleared ? FightOk : FightWarn, true, 0);
        }
        if (raid.Enraged && !cleared) Fill(stage, FightBlood * .12f);
    }

    // END RAID and NEW CODE ask first, as the Swift host's confirmation dialogs.
    void AskRaid(string kind) { raidConfirm = kind; raidConfirmFor = session; }

    void DrawRaidConfirm()
    {
        if (raidConfirmFor == null) return;
        if (raidConfirmFor != session || session is not RaidTable table) { raidConfirmFor = null; return; }
        bool end = raidConfirm == "end";
        var box = Dialog(520, 236);
        MenuText(end ? "End this raid?" : "Generate a new join code?", new(box.X + 24, box.Y + 22, box.Width - 48, 40), 22, MenuGold, true, 0);
        MenuText(WrapSettingText(end ? "Everyone sees the results, then you can take the table back to the lobby."
                : "Players already at the table stay connected. Anyone joining from now on needs the new code; the old one stops working.",
            box.Width - 48, 14), new(box.X + 24, box.Y + 66, box.Width - 48, 80), 14, LobbyText, false, 0);
        void Close() { raidConfirmFor = null; raidConfirm = ""; }
        DialogActions(box, "Cancel", Close, end ? "End raid" : "New join code", () =>
        {
            Close();
            if (end) table.EndMatch();
            else table.NewCode();
        });
    }
}
