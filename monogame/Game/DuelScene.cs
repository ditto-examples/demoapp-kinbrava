using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

// The duel (practice, Arena, a tournament fight, a watched match and the booth's live match), drawn as Swift's
// DuelScene: one column of the Message card, the arena with its name, clock and the opponent(s), the hand (or who is
// watched) and the party with the power gauge, at the sizes ArenaDuelLayout gives.
internal sealed partial class DesktopGame
{
    static int LineHeight(float points) => (int)MathF.Ceiling(points * 1.5f);
    static readonly Lazy<JsonNode> TeamDuelWords = new(() => EventRpc.Tournament(new JsonObject { ["op"] = "teamDuelWords" }));
    readonly List<Rectangle> fxAnchors = [];
    // Where the column's parts were drawn (the layout checks read them).
    internal Rectangle duelMessageBox, duelBackdropBox, duelHandBox, duelPartyBox;
    internal readonly List<string> duelWords = [];

    void DuelLabel(string value, Rectangle box, float points, Color color, bool bold = false, int align = -1)
    {
        duelWords.Add(value);
        MenuText(value, box, points, color, bold, align);
    }

    void Outline(Rectangle r, int t, Color c)
    {
        Fill(new(r.Left, r.Top, r.Width, t), c); Fill(new(r.Left, r.Bottom - t, r.Width, t), c);
        Fill(new(r.Left, r.Top, t, r.Height), c); Fill(new(r.Right - t, r.Top, t, r.Height), c);
    }

    void Disc(Point center, int radius, int thickness, Color color)
    {
        int inner = thickness <= 0 ? 0 : Math.Max(0, radius - thickness);
        for (int y = -radius; y <= radius; y++)
        {
            int x = (int)Math.Sqrt(radius * radius - y * y);
            int hole = Math.Abs(y) < inner ? (int)Math.Sqrt(inner * inner - y * y) : 0;
            int cy = center.Y + y, cx = center.X;
            if (hole == 0) Fill(new(cx - x, cy, 2 * x + 1, 1), color);
            else { Fill(new(cx - x, cy, x - hole + 1, 1), color); Fill(new(cx + hole, cy, x - hole + 1, 1), color); }
        }
    }

    // An arena's art filling a box, zoomed from the bottom centre (the party area's look).
    void ArenaArt(string id, Rectangle box, float zoom = 1)
    {
        if (Texture(id) is not { } texture) { Fill(box, new Color(28, 26, 36)); return; }
        float factor = Math.Max((float)box.Width / texture.Width, (float)box.Height / texture.Height) * zoom;
        int w = Math.Max(1, (int)(box.Width / factor)), h = Math.Max(1, (int)(box.Height / factor));
        int sy = zoom > 1 ? texture.Height - h : (texture.Height - h) / 2;
        batch.Draw(texture, box, new Rectangle((texture.Width - w) / 2, Math.Clamp(sy, 0, Math.Max(0, texture.Height - h)), w, h), Color.White);
    }

    void HeroFace(int s, Rectangle box)
    {
        int portrait = s < portraits.Length && portraits[s] > 0 ? portraits[s] : !DuelRoster && s == (int)slot ? profile.Portrait : 0;
        if (portrait > 0) Face(portrait, box);
        else Art("class_" + (s < classes.Length ? classes[s] : ""), box);
    }

    void DuelMessageCard(Rectangle box, IReadOnlyList<string> lines, Color first, Color accent)
    {
        duelMessageBox = box;
        DrawFrame("message_frame", box, 35, 35, 29, 29, .3f, Color.White);
        Outline(new(box.X + 5, box.Y + 5, box.Width - 10, box.Height - 10), 2, accent * .8f);
        int inset = 16;
        if (lines.Count > 0 && lines[0].Length > 0)
            DuelLabel(lines[0], new(box.X + inset, box.Y + 8, box.Width - 2 * inset, 24), 16, first, true);
        if (lines.Count > 1 && lines[1].Length > 0)
            DuelLabel(lines[1], new(box.X + inset, box.Y + 34, box.Width - 2 * inset, 20), 15, DuelMuted);
    }

    int SecondsUp(long ms) => (int)Math.Max(1, (ms + 999) / 1000);

    void DrawDuel()
    {
        bool staff = session is TournamentBooth, observer = DuelObserver, two = classes.Length == 4;
        duelWords.Clear();
        Header(two ? "2v2 duel" : "1v1 duel");
        int me = observer ? 0 : (int)slot, myTeam = two ? me / 2 : 0;
        int[] party = two ? (observer ? [0, 1] : [me ^ 1, me]) : [observer ? 0 : me];
        int[] foes = two ? (myTeam == 0 ? [2, 3] : [0, 1]) : [observer ? 1 : me ^ 1];

        // The column (ArenaDuelLayout) in the window below the header.
        int top = 62, bottom = staff ? menuHeight - 164 : menuHeight - 10;
        int areaW = Math.Max(1, menuWidth - 32), areaH = Math.Max(1, bottom - top);
        bool wide = menuWidth >= 600 && menuWidth >= menuHeight * .85f, tight = menuHeight < (wide ? 520 : 720);
        var d = ArenaDuelLayout.Of(areaW, areaH, 1, 1, tight, party.Length, Math.Min(menuWidth, menuHeight) >= ArenaDuelLayout.TabletSwDp);
        int column = d.ColumnWidth, x0 = 16 + (areaW - column) / 2, gap = ArenaDuelLayout.GapDp;
        int messageH = ArenaDuelLayout.MessageCardHeight + 3;
        int handH = staff ? 0 : d.Split.Hand, partyH = d.Split.Party;
        int backdropTop = top + messageH + gap;
        int backdropH = Math.Max(0, areaH - messageH - 3 * gap - (d.Split.Actions + handH + partyH));
        int handTop = backdropTop + backdropH + gap + d.Split.Actions, partyTop = handTop + handH + gap;
        var backdrop = new Rectangle(x0, backdropTop, column, backdropH);
        duelBackdropBox = backdrop;
        duelHandBox = new(x0, handTop, column, handH);
        duelPartyBox = new(x0, partyTop, column, partyH);

        string stage = session is ArenaSession arenaSession && stages.Length > 0 ? stages[(uint)arenaSession.Seed % stages.Length] : stageId;
        string stageName = StageName(stage);
        bool arenaCountdown = session is ArenaSession && duel != null && duel.MsLeft > ArenaNumbers.MatchMs;
        bool tourneyCountdown = page == Page.Tournament && tournamentPhase == TourneyPhase.Countdown;
        bool live = duel != null && !arenaCountdown && !tourneyCountdown;

        // The Message card.
        string foeName = two ? DuelTeamName(foes[0] / 2) : DuelHeroName(foes[0]);
        if (tourneyCountdown)
            DuelMessageCard(new(x0, top, column - 3, ArenaDuelLayout.MessageCardHeight),
                [stageName, TourneyWord("startingIn").Replace("{n}", SecondsUp(countdownEndsAt - Environment.TickCount64).ToString())], DuelGold, DuelGold);
        else if (arenaCountdown)
            DuelMessageCard(new(x0, top, column - 3, ArenaDuelLayout.MessageCardHeight),
                [DuelWord("countdown", stageName, SecondsUp(duel!.MsLeft - ArenaNumbers.MatchMs))], DuelGold, DuelGold);
        else if (observer)
            DuelMessageCard(new(x0, top, column - 3, ArenaDuelLayout.MessageCardHeight), [watchLine ?? stageName], live ? DuelTextColor : DuelGold, DuelAmber);
        else
        {
            var newest = lastHitTaken is { } hit && (lastCastResult is not { } cast || cast.Seq <= hit.Seq) ? lastHitTaken : lastCastResult;
            bool isHit = newest != null && newest == lastHitTaken;
            Color color = newest is { } n ? (isHit ? DuelWarn : n.Good ? DuelGold : DuelWarn) : DuelMuted;
            string how = selected != 0 && !two ? DuelWord("tapOpponent") : DuelWord("dragOnto", foeName);
            DuelMessageCard(new(x0, top, column - 3, ArenaDuelLayout.MessageCardHeight),
                newest is { } line ? [line.Text, how] : [how], color, DuelAmber);
        }

        // The arena: its art, its name and the clock while live.
        ArenaArt("background_arena_" + stage, backdrop);
        int stripH = Math.Max(LineHeight(13), LineHeight(18));
        DuelLabel(stageName.ToUpperInvariant(), new(x0 + 10, backdropTop + 6, Math.Max(0, column - 90), stripH), 13, DuelTextColor, true);
        if (live && duel != null)
            DuelLabel(TimeSpan.FromMilliseconds(Math.Min(duel.MsLeft, ArenaNumbers.MatchMs)).ToString(@"m\:ss"),
                new(x0 + column - 80, backdropTop + 6, 70, stripH), 18, DuelGold, true, 1);

        heroTiles.Clear();
        fxAnchors.Clear();
        for (int i = 0; i < classes.Length; i++) { heroTiles.Add(Rectangle.Empty); fxAnchors.Add(Rectangle.Empty); }
        if (duel == null)
        {
            Outline(backdrop, 2, DuelEdge);
            var empty = new Rectangle(x0, partyTop, column, partyH);
            ArenaArt("background_arena_" + stage, empty, ArenaDuelLayout.Zoom);
            Fill(empty, Color.Black * ArenaDuelLayout.Shade);
            Outline(empty, 2, DuelEdge);
            if (!staff && !tourneyCountdown) DuelLabel(WaitText(), new(x0, backdropTop + backdropH / 2 - 14, column, 28), 16, DuelTextColor, true, 0);
            return;
        }
        TourneyHeroState? Hero(int s) => duel.Heroes.FirstOrDefault(h => h.Slot == s);

        // The opponent(s), standing at the bottom of the arena.
        bool compact = backdropH < 210, large = d.Large && backdropH >= 240, narrow = column < 560;
        int count = foes.Length;
        int cardW = count == 1 ? Math.Min(large ? 520 : 360, column - 24) : Math.Min(large ? 420 : 360, (column - 16 - 8 * (count - 1)) / count);
        if (count > 1) { compact |= narrow; large &= !narrow; }
        int cardH = OpponentHeight(compact, large);
        int cardTop = backdrop.Bottom - (compact ? 6 : 12) - cardH;
        int fx0 = x0 + (column - (cardW * count + 8 * (count - 1))) / 2;
        if (two)
            DuelLabel(DuelTeamName(foes[0] / 2), new(x0 + 8, cardTop - LineHeight(12) - 2, column - 16, LineHeight(12)), 12, DuelTextColor, true, 0);
        for (int i = 0; i < count; i++)
        {
            int s = foes[i];
            if (s >= classes.Length || Hero(s) is not { } h) continue;
            var box = new Rectangle(fx0 + i * (cardW + 8), cardTop, cardW, cardH);
            DrawOpponent(box, s, h, compact, large, two);
            var target = Rectangle.Intersect(box, backdrop);
            heroTiles[s] = target;
            targets.Add((target, s, true));
            if (!observer && !two)
                buttons.Add((target, () => { if (selected != 0) CastDuelCard(selected); },
                    $"{DuelHeroName(s)}, {DuelWord("hpSpoken", h.Hp, h.MaxHp)}"));
        }
        Outline(backdrop, 2, DuelEdge);

        // The hand, or while watching who is watched.
        if (!observer)
        {
            var hand = duel.Hand.ToArray();
            int n = Math.Max(1, hand.Length);
            int w = Math.Min(d.CardMaxWidth, (column - ArenaDuelLayout.CardGapDp * (n - 1)) / n);
            int minH = Math.Min(tight ? 92 : 120, d.CardMaxHeight);
            int h = Math.Max(minH, Math.Min(d.CardMaxHeight, handH - 12));
            int x = x0 + (column - (w * n + ArenaDuelLayout.CardGapDp * (n - 1))) / 2;
            foreach (uint card in hand)
            {
                PlayingCard(new(x, handTop + (handH - h) / 2, w, h), card, duel.PowerMilli / 1000f, two);
                x += w + ArenaDuelLayout.CardGapDp;
            }
        }
        else if (!staff)
        {
            string a = two ? DuelTeamName(0) : DuelHeroName(0), b = two ? DuelTeamName(1) : DuelHeroName(1);
            DuelLabel(TourneyWord("watchingRow").Replace("{a}", a).Replace("{b}", b), new(x0, handTop, column, handH), 16, DuelTextColor, true, 0);
        }

        // The party: the arena zoomed from below under its shade, the team's name, the cards stacked at the bottom.
        var area = new Rectangle(x0, partyTop, column, partyH);
        ArenaArt("background_arena_" + stage, area, ArenaDuelLayout.Zoom);
        Fill(area, Color.Black * ArenaDuelLayout.Shade);
        if (two) DuelLabel(DuelTeamName(myTeam), new(x0 + 10, partyTop + 4, column - 20, LineHeight(11)), 11, DuelGold, true);
        DrawParty(area, party.Where(s => s < classes.Length && Hero(s) != null).Select(s => Hero(s)!).ToArray(), me, observer, d.Large, two);
        Outline(area, 2, DuelEdge);

        fx.Layout(fxAnchors, observer ? -1 : (int)slot);
        fx.Draw(Primitive);
        // My cast cards' flights, over the effects (the card turns into the spell).
        for (int i = 0; i < DuelEffects.MaxCardFlights; i++)
            if (fx.FlightAt(i, out uint flying, out var flightBox, out float flightAlpha)) CardFlightFace(flightBox, flying, flightAlpha);
        if (outcome.Length > 0 && !staff) Result(outcome);
    }

    static int OpponentHeight(bool compact, bool large)
    {
        int pad = compact ? 8 : large ? 16 : 12, box = (compact ? 40 : large ? 96 : 64) + 12;
        int textH = LineHeight(compact ? 14 : large ? 22 : 16) + 2 * LineHeight(large ? 15 : 12);
        int card = 2 * pad + Math.Max(box, textH);
        return 10 + card + (compact ? 3 : 5) + 8 + 10 + 2 + LineHeight(10);
    }

    // The opponent card (Swift OpponentCardNode): portrait ringed in a glowing weakness, name, class line, weakness line,
    // then the HP strip; INCOMING! across the top.
    void DrawOpponent(Rectangle box, int s, TourneyHeroState h, bool compact, bool large, bool two)
    {
        int pad = compact ? 8 : large ? 16 : 12, side = compact ? 40 : large ? 96 : 64, portraitBox = side + 12;
        float nameSize = compact ? 14 : large ? 22 : 16, small = large ? 15 : 12;
        int nameH = LineHeight(nameSize), smallH = LineHeight(small), textH = nameH + 2 * smallH;
        int cardH = 2 * pad + Math.Max(portraitBox, textH);
        var card = new Rectangle(box.X, box.Y + 10, box.Width, cardH);
        uint incoming = IncomingCard(s);
        Color? ring = incoming != 0 ? ElementColor(catalog.Element(incoming)) : !two && selected != 0 && !DuelObserver ? DuelGold : null;
        RoundedPanel(card, 12, DuelPanel * .88f);
        if (ring is { } r) Outline(card, 3, r); else Outline(card, 1, DuelMuted * .5f);
        var center = new Point(card.X + pad + portraitBox / 2, card.Y + cardH / 2);
        if (h.Glowing) Disc(center, portraitBox / 2 - 1, 5, ElementColor(h.Weakness));
        HeroFace(s, new(center.X - side / 2, center.Y - side / 2, side, side));
        AnchorFx(s, center, side);
        int tx = card.X + pad + portraitBox + (compact ? 8 : 12), tw = Math.Max(0, box.Width - pad - portraitBox - (compact ? 8 : 12) - pad);
        int ty = card.Y + (cardH - textH) / 2;
        DuelLabel(DuelHeroName(s), new(tx, ty, tw, nameH), nameSize, DuelTextColor, true);
        string guarded = (string?)TeamDuelWords.Value["guarded"] ?? "GUARDED";
        string classLine = ClassTitle(s < classes.Length ? classes[s] : "") + (h.Shielded ? DuelWord("separator") + DuelWord("shielded") : "") +
            (two && h.Guarded ? DuelWord("separator") + guarded : "") +
            (h.Effects.Length > 0 ? DuelWord("separator") + h.Effects : "");
        DuelLabel(classLine, new(tx, ty + nameH, tw, smallH), small, h.Shielded || two && h.Guarded ? DuelGold : DuelMuted);
        if (h.Glowing) DuelLabel(DuelWord("weak", ElementLabel(h.Weakness).ToUpperInvariant()), new(tx, ty + nameH + smallH, tw, smallH), small, ElementColor(h.Weakness), true);
        else DuelLabel(h.KnockedOut ? DuelWord("knockedOut") : DuelWord("noWeak"), new(tx, ty + nameH + smallH, tw, smallH), small, DuelMuted);
        var strip = new Rectangle(box.X, card.Bottom + (compact ? 3 : 5), box.Width, 8 + 10 + 2 + LineHeight(10));
        RoundedPanel(strip, 6, Color.Black * .55f);
        var bar = new Rectangle(strip.X + 8, strip.Y + 4, strip.Width - 16, 10);
        Fill(bar, Color.Black * .5f);
        Fill(new(bar.X, bar.Y, (int)(bar.Width * Math.Clamp(h.Hp / (float)Math.Max(1u, h.MaxHp), 0, 1)), bar.Height), DuelHpRed);
        DuelLabel(DuelWord("hp", h.Hp, h.MaxHp), new(strip.X + 8, bar.Bottom + 2, strip.Width - 16, LineHeight(10)), 10, DuelTextColor, false, 1);
        if (incoming != 0)
        {
            string element = catalog.Element(incoming);
            string text = element.Length == 0 ? DuelWord("incoming", catalog.Name(incoming)) : DuelWord("incomingElement", catalog.Name(incoming), ElementLabel(element));
            int size = compact ? 11 : 13, ph = size + 4;
            int pw = Math.Min(box.Width - 24, (int)boldFonts.GetFont(size * 1.2f).MeasureString(text).X + 20);
            var pill = new Rectangle(box.Center.X - pw / 2, box.Y + 10 - ph / 2, pw, ph);
            RoundedPanel(pill, ph / 2, ElementColor(element));
            DuelLabel(text, new(pill.X + 8, pill.Y, pill.Width - 16, pill.Height), size, LobbyBackground, true, 0);
        }
        DrawAimBadges(s, new(box.Right - 6, box.Y + 14));
        if (two && h.KnockedOut) Fill(new(box.X, box.Y + 10, box.Width, box.Height - 10), LobbyBackground * .45f);
    }

    void AnchorFx(int s, Point center, int side)
    {
        if (s >= fxAnchors.Count) return;
        int w = (int)(side / .64f);
        fxAnchors[s] = new(center.X - w / 2, center.Y - w / 2, w, w);
    }

    // The casters aiming at this hero (2v2): their portraits, ringed in the card's element colour.
    void DrawAimBadges(int target, Point topRight)
    {
        if (classes.Length != 4 || duel == null) return;
        int i = 0;
        foreach (var aim in duel.Aims.Where(a => a.CardId != 0 && a.TargetSlot == target && a.Slot != target).Take(3))
        {
            var center = new Point(topRight.X - 9 - i++ * 21, topRight.Y + 9);
            Disc(center, 10, 3, ElementColor(catalog.Element(aim.CardId)) * (.45f + .55f * Math.Clamp(aim.Progress / 1000f, 0, 1)));
            HeroFace((int)aim.Slot, new(center.X - 7, center.Y - 7, 14, 14));
        }
    }

    readonly record struct MemberLook(int Slot, bool IsMe, bool ShowsPower, List<(string Text, Color Color)> Chips);

    List<(string, Color)> Chips(TourneyHeroState h, bool team)
    {
        var chips = new List<(string, Color)>();
        if (team && h.KnockedOut) chips.Add((DuelWord("knockedOut"), DuelWarn));
        if (h.Glowing) chips.Add((DuelWord("chipWeak", ElementLabel(h.Weakness).ToUpperInvariant()), ElementColor(h.Weakness)));
        if (h.Effects.Length > 0) chips.Add((h.Effects, DuelGold));
        if (h.Shielded) chips.Add((DuelWord("chipShield"), DuelGold));
        if (h.Reflecting) chips.Add((DuelWord("chipTaunt"), DuelGold));
        if (h.Poisoned) chips.Add((DuelWord("chipPoisoned"), DuelWarn));
        if (h.Marked) chips.Add((DuelWord("chipMarked"), DuelWarn));
        if (team && h.Guarded) chips.Add(((string?)TeamDuelWords.Value["guarded"] ?? "GUARDED", DuelGold));
        return chips;
    }

    static int MemberHeight(MemberLook m, bool roomy, bool chipsLine, bool large, bool watched)
    {
        bool big = m.IsMe;
        int vpad = large ? 10 : roomy ? 8 : 6, side = big && large ? 72 : big && roomy ? 52 : big ? 40 : 34;
        int row1 = Math.Max(LineHeight(big && large ? 18 : big ? 14 : 12), LineHeight(large ? 13 : 11));
        int chipsRow = m.Chips.Count > 0 && chipsLine ? LineHeight(10) : 0;
        int hpRow = Math.Max(large ? 10 : 8, LineHeight(large ? 13 : 11));
        int pip = big && large ? ArenaDuelLayout.GaugeLargeDp : big ? ArenaDuelLayout.GaugeDp : ArenaDuelLayout.GaugeDp / 2;
        int caption = LineHeight(12);
        int gauge = !watched && m.ShowsPower ? (roomy ? caption + 3 + pip : Math.Max(caption, pip)) : 0;
        int stack = row1 + (chipsRow > 0 ? 3 + chipsRow : 0) + 3 + hpRow + (gauge > 0 ? 3 + gauge : 0);
        return 2 * vpad + Math.Max(side, stack);
    }

    void DrawParty(Rectangle area, TourneyHeroState[] heroes, int me, bool watched, bool large, bool team)
    {
        var all = heroes.Select(h => new MemberLook((int)h.Slot, !watched && h.Slot == me, !watched && h.Slot == me, Chips(h, team))).ToList();
        const int pad = 6, gap = 6;
        int width = area.Width - 2 * pad;
        (List<MemberLook> Members, int[] Heights, bool Roomy, bool ChipsLine) chosen = ([], [], false, false);
        for (int drop = 0; drop < Math.Max(1, all.Count); drop++)
        {
            var list = all.Skip(drop).ToList();
            int n = Math.Max(1, list.Count);
            float share = (area.Height - pad * 2 - gap * (n - 1)) / (float)n;
            bool roomy = share >= (large ? 71 + 54 : 57 + 50), chipsLine = share >= (large ? 74 + 72 : 60 + 66);
            var heights = list.Select(m => MemberHeight(m, roomy, chipsLine, large, watched)).ToArray();
            chosen = (list, heights, roomy, chipsLine);
            if (heights.Sum() + gap * (n - 1) + 2 * pad <= area.Height) break;
        }
        int total = chosen.Heights.Sum() + gap * Math.Max(0, chosen.Members.Count - 1);
        int vpad = total + 2 * pad <= area.Height ? pad : Math.Min(pad, Math.Max(1, (area.Height - total) / 2));
        int y = area.Y + Math.Max(0, area.Height - vpad - total);
        for (int i = 0; i < chosen.Members.Count; i++)
        {
            var m = chosen.Members[i];
            var box = new Rectangle(area.X + pad, y, width, chosen.Heights[i]);
            DrawMember(box, m, heroes.First(h => h.Slot == m.Slot), chosen.Roomy, chosen.ChipsLine, large, watched);
            heroTiles[m.Slot] = box;
            targets.Add((box, m.Slot, true));
            y += box.Height + gap;
        }
    }

    // A party member's card (Swift MemberCardNode): portrait, "Name (you)", class or status words, HP, the power gauge.
    void DrawMember(Rectangle box, MemberLook m, TourneyHeroState h, bool roomy, bool chipsLine, bool large, bool watched)
    {
        bool big = m.IsMe;
        int vpad = large ? 10 : roomy ? 8 : 6, hpad = large ? 18 : 14, side = big && large ? 72 : big && roomy ? 52 : big ? 40 : 34;
        float nameSize = big && large ? 18 : big ? 14 : 12, classSize = large ? 13 : 11, hpSize = large ? 13 : 11;
        int row1 = Math.Max(LineHeight(nameSize), LineHeight(classSize)), chipsRow = m.Chips.Count > 0 && chipsLine ? LineHeight(10) : 0;
        int hpBarH = large ? 10 : 8, hpRow = Math.Max(hpBarH, LineHeight(hpSize));
        int pip = big && large ? ArenaDuelLayout.GaugeLargeDp : big ? ArenaDuelLayout.GaugeDp : ArenaDuelLayout.GaugeDp / 2, caption = LineHeight(12);
        int gauge = !watched && m.ShowsPower ? (roomy ? caption + 3 + pip : Math.Max(caption, pip)) : 0;
        int stack = row1 + (chipsRow > 0 ? 3 + chipsRow : 0) + 3 + hpRow + (gauge > 0 ? 3 + gauge : 0);
        DrawFrame("you_card_frame", box, 26, 25, 23, 23, .28f, Color.White);
        var center = new Point(box.X + hpad + side / 2, box.Center.Y);
        if (h.Shielded) Disc(center, side / 2 + 3, 3, DuelGold);
        HeroFace(m.Slot, new(center.X - side / 2, center.Y - side / 2, side, side));
        AnchorFx(m.Slot, center, side);
        int sx = box.X + hpad + side + (large ? 14 : 10), sw = Math.Max(0, box.Right - hpad - sx), y = box.Y + (box.Height - stack) / 2;
        string name = DuelHeroName(m.Slot), shown = m.IsMe && !watched ? DuelWord("you", name) : name;
        int nameW = Math.Min(sw, (int)boldFonts.GetFont(nameSize * 1.2f).MeasureString(shown).X);
        DuelLabel(shown, new(sx, y, sw, row1), nameSize, m.IsMe ? DuelGold : DuelTextColor, true);
        string classTitle = ClassTitle(m.Slot < classes.Length ? classes[m.Slot] : "");
        if (m.Chips.Count == 0 || chipsLine)
        {
            if (sw - nameW - 6 >= 12) DuelLabel(classTitle, new(sx + nameW + 6, y, sw - nameW - 6, row1), classSize, DuelMuted);
        }
        else DrawChips(m.Chips, sx + nameW + 6, y, row1, box.Right - hpad);
        y += row1;
        if (chipsRow > 0) { y += 3; DrawChips(m.Chips, sx, y, chipsRow, box.Right - hpad); y += chipsRow; }
        y += 3;
        string hp = DuelWord("hp", h.Hp, h.MaxHp);
        int hpW = (int)boldFonts.GetFont(hpSize * 1.2f).MeasureString(hp).X;
        var bar = new Rectangle(sx, y + (hpRow - hpBarH) / 2, Math.Max(10, sw - 8 - hpW), hpBarH);
        Fill(bar, Ink * .75f);
        Fill(new(bar.X, bar.Y, (int)(bar.Width * Math.Clamp(h.Hp / (float)Math.Max(1u, h.MaxHp), 0, 1)), bar.Height), DuelOk);
        DuelLabel(hp, new(sx, y, sw, hpRow), hpSize, DuelTextColor, true, 1);
        y += hpRow;
        if (gauge > 0 && duel != null) DrawGauge(new(sx, y + 3, sw, gauge), m.Slot < classes.Length ? classes[m.Slot] : "", duel.PowerMilli / 1000f, roomy, pip);
        if (h.KnockedOut && classes.Length == 4) Fill(box, LobbyBackground * .45f);
    }

    void DrawChips(List<(string Text, Color Color)> chips, int x, int y, int height, int maxX)
    {
        for (int i = 0; i < chips.Count; i++)
        {
            foreach (var (text, color) in (i > 0 ? new[] { (DuelWord("separator"), DuelMuted) } : []).Append(chips[i]))
            {
                int w = (int)boldFonts.GetFont(10 * 1.2f).MeasureString(text).X;
                if (x + w > maxX) return;
                DuelLabel(text, new(x, y, w + 1, height), 10, color, true);
                x += w;
            }
        }
    }

    // The power gauge (Swift PowerGaugeNode): the power's name and "4 / 10" over a row of pips, or all in one row.
    void DrawGauge(Rectangle box, string classId, float power, bool roomy, int pipHeight)
    {
        int max = Math.Max(1, catalog.MaxPower), caption = LineHeight(12);
        string name = catalog.PowerName(classId).ToUpperInvariant();
        string numbers = DuelWord("power", (int)power, max);
        Color color = PowerColor(classId);
        int nameW = (int)fonts.GetFont(12 * 1.2f).MeasureString(name).X, numW = (int)boldFonts.GetFont(12 * 1.2f).MeasureString(numbers).X;
        int pipsX, pipsY, pipsW;
        if (roomy)
        {
            DuelLabel(name, new(box.X, box.Y, box.Width / 2, caption), 12, DuelMuted);
            DuelLabel(numbers, new(box.X + box.Width / 2, box.Y, box.Width / 2, caption), 12, color, true, 1);
            pipsX = box.X; pipsY = box.Y + caption + 3; pipsW = box.Width;
        }
        else
        {
            DuelLabel(name, new(box.X, box.Y, nameW + 2, box.Height), 12, DuelMuted);
            DuelLabel(numbers, new(box.Right - numW - 2, box.Y, numW + 2, box.Height), 12, color, true, 1);
            pipsX = box.X + nameW + 8; pipsY = box.Y + (box.Height - pipHeight) / 2; pipsW = Math.Max(0, box.Width - nameW - numW - 16);
        }
        int pipW = Math.Max(1, (pipsW - 3 * (max - 1)) / max);
        for (int i = 0; i < max; i++)
        {
            var pip = new Rectangle(pipsX + i * (pipW + 3), pipsY, pipW, pipHeight);
            Fill(pip, Ink * .6f);
            Fill(new(pip.X, pip.Y, (int)(pip.Width * Math.Clamp(power - i, 0, 1)), pip.Height), color);
        }
    }
}
