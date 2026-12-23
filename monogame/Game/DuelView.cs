using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    string WaitText() => string.IsNullOrEmpty(session?.Status) ? "Starting game…" : session.Status;

    void DrawArena()
    {
        if (session is not ArenaSession arena) return;
        if (arena.Opponent is { } opponent && duel != null)
        {
            classes = [profile.ClassId, opponent.Class];
            names = [profile.Name, opponent.Name];
            portraits = [profile.Portrait, opponent.Portrait];
            if (outcome.Length > 0) DrawArenaResult(arena, opponent);
            else DrawDuel();
            return;
        }
        int x = ContentLeft, w = ContentWidth, y = ContentTop;
        if (arena.MatchId.Length == 0)
        {
            DrawHeroShelf(x, y, w);
            y += profile.Heroes.Count == 0 ? 108 : shelfLimit > 0 ? 250 : 220;
            PixelAction("CREATE A 1V1 MATCH", new(x, y, w, 52), profile.Heroes.Count == 0 ? null : () => arena.Choose(""));
            // The Swift peer lobby reserves this action for future peer-hosted 2v2. Tournaments support live 2v2.
            PixelAction("CREATE A 2V2 MATCH", new(x, y + 60, w, 52), null);
            var matches = arena.Listings;
            string detail = matches.Length > 0 ? $"{matches.Length} open" : DuelWord("lobbyNone");
            if (arena.Status.Length > 0 && arena.Status != "Choose an opponent") detail = arena.Status;
            MessagePanel(new(x, y + 124, w, 62), DuelWord("lobbyTitle"), detail);
            y += 196;
            foreach (var match in matches)
            {
                var box = new Rectangle(x, y, w, 56);
                RecordRow(box, match.Name, $"Match {match.Id}");
                if (profile.Heroes.Count > 0) Button(new(box.Right - 82, y + 7, 72, 42), "Join", () => arena.Choose(match.Id));
                y += 64;
            }
        }
        else
        {
            MessagePanel(new(x, y, w, 88), "ARENA · " + arena.MatchId, arena.Status);
            y += 98;
            // Back is off while the match waits (MatchLocked); Cancel gives it up and returns to the Arena lobby.
            if (arena.Opponent == null) { PixelAction("CANCEL", new(x, y, w, 48), () => Start(Page.Arena, () => new ArenaSession(profile))); y += 56; }
        }
        FinishContent(y);
        ScrollHeader("Arena PvP · No host");
    }

    // The Arena result (Swift ArenaView.result): the Message card with both HPs, the prize code, then Back to the lobby.
    void DrawArenaResult(ArenaSession arena, ArenaFighter opponent)
    {
        int w = Math.Min(560, ContentWidth), x = (menuWidth - w) / 2, y = ContentTop + 16;
        string first = outcome switch { "Victory" => DuelWord("won"), "Defeat" => DuelWord("lost"), "Draw" => DuelWord("draw"), _ => "" };
        Color color = outcome switch { "Victory" => DuelGold, "Defeat" => DuelWarn, _ => DuelTextColor };
        var mine = duel?.Heroes.FirstOrDefault(h => h.Slot == 0);
        var theirs = duel?.Heroes.FirstOrDefault(h => h.Slot == 1);
        string name = PlayerLabel(opponent.Name, ClassTitle(opponent.Class));
        string second = mine != null && theirs != null ? DuelWord("resultDetail", mine.Hp, mine.MaxHp, name, theirs.Hp, theirs.MaxHp) : "";
        if (first.Length == 0) { first = DuelWord("noResult", name); second = ""; color = DuelWarn; }
        DuelMessageCard(new(x, y, w, ArenaDuelLayout.MessageCardHeight), [first, second], color, outcome == "Draw" ? DuelAmber : color);
        y += ArenaDuelLayout.MessageCardHeight + 15;
        if (!profile.AutoPlay && arena.ResultPrize is { } prize)
        {
            if (prize.Registered) y = DrawRaidPrize(prize, x, y, w) + 4;
            else
            {
                RoundedPanel(new(x, y, w, 76), 12, DuelPanel);
                MenuText(DuelWord("prizeSaving"), new(x + 12, y + 8, w - 24, 28), 15, DuelMuted, true, 0);
                MenuText(DuelWord("prizeSavingArena"), new(x + 12, y + 40, w - 24, 26), 12, DuelMuted, false, 0);
                y += 88;
            }
        }
        Button(new(x + (w - Math.Min(w, 300)) / 2, y, Math.Min(w, 300), 48), DuelWord("backToLobby"),
            () => Start(Page.Arena, () => new ArenaSession(profile)), true);
        y += 58;
        FinishContent(y);
        ScrollHeader("Arena PvP · No host");
    }

    int HandHeight => Math.Clamp(menuHeight / 3, 144, 254);

    // The Raid hand: the caption and power bar over a row of cards.
    void DrawHand(IEnumerable<uint> hand, float power, int bottomInset = 0)
    {
        var cards = hand.ToArray();
        int top = menuHeight - HandHeight - bottomInset;
        int w = Math.Min(192, (ContentWidth - 6 * Math.Max(0, cards.Length - 1)) / Math.Max(1, cards.Length));
        int x = (menuWidth - cards.Length * (w + 6) + 6) / 2;
        int costBar = Math.Min(142, ContentWidth / 3);
        MenuText(selected == 0 ? "CHOOSE A CARD" : catalog.Name(selected) + " · Choose a target",
            new(ContentLeft, top, ContentWidth - costBar - 8, 24), 14, MenuGold, true);
        int barX = ContentLeft + ContentWidth - costBar;
        MenuText($"{catalog.PowerName(profile.ClassId)}  {power:0.0}", new(barX, top - 2, costBar, 19), 13, Jade, true, 1);
        for (int i = 0; i < catalog.MaxPower; i++)
        {
            int segment = barX + i * costBar / catalog.MaxPower;
            int length = barX + (i + 1) * costBar / catalog.MaxPower - segment - 2;
            Fill(new(segment, top + 18, length, 5), LobbyPanel);
            Fill(new(segment, top + 18, (int)(length * Math.Clamp(power - i, 0, 1)), 5), Jade);
        }
        foreach (uint card in cards)
        {
            PlayingCard(new(x, top + 28, w, HandHeight - 36), card, power);
            x += w + 6;
        }
    }

    // One card of a hand: the kind's frame, picture, cost, name banner and rules text; dim while it costs too much.
    void PlayingCard(Rectangle rest, uint card, float power, bool? team = null)
    {
        var (rules, cost) = team is bool doubles ? catalog.DuelFace(card, doubles) : (catalog.Summary(card), catalog.Cost(card));
        var box = rest;
        if (PlayingDuel && duelPress is { Dragging: true } drag && drag.Card == card)
            box.Offset(drag.Translation);
        int w = box.Width, x = box.X;
        string kind = catalog.Element(card) switch { "fire" => "fire", "ice" => "ice", "poison" => "poison", "holy" => "gold", "physical" => "steel", _ => "support" };
        var (left, right, upper, lower) = kind switch { "gold" => (19, 19, 19, 18), "fire" => (27, 27, 30, 26), "poison" => (32, 31, 29, 32), _ => (27, 27, 26, 25) };
        float scale = Math.Clamp(w / 220f, .25f, .65f);
        if (selected == card)
        {
            var glow = box;
            glow.Inflate(3, 3);
            Fill(glow, MenuGold);
        }
        DrawFrame("card_frame_" + kind, box, left, right, upper, lower, scale, Color.White);
        int inset = Math.Max(6, (int)(left * scale) - 1), foot = Math.Clamp(box.Height / 3, 36, 66);
        var picture = new Rectangle(x + inset, box.Y + (int)(upper * scale), w - 2 * inset, box.Height - foot - (int)((upper + lower) * scale));
        Art("card_" + catalog.Art(card), picture, true);
        Fill(new(picture.X, picture.Y, 22, 22), Ink);
        MenuText(cost.ToString(), new(picture.X, picture.Y, 22, 22), 14, MenuGold, true, 0);
        var banner = new Rectangle(picture.X, picture.Bottom, picture.Width, foot);
        Fill(banner, new Color(235, 214, 169));
        int nameHeight = Math.Min(24, foot / 2);
        MenuText(catalog.Name(card), new(banner.X + 2, banner.Y, banner.Width - 4, nameHeight), 14, BookInk, true, 0);
        string summary = WrapSettingText(rules, banner.Width - 6, 12);
        Fill(new(banner.X, banner.Y + nameHeight, banner.Width, foot - nameHeight), new Color(247, 230, 194));
        MenuText(summary, new(banner.X + 3, banner.Y + nameHeight, banner.Width - 6, foot - nameHeight), 10, BookInk, false, 0);
        if (power < cost) Fill(box, Color.Black * .38f);
        if (page != Page.Raid) { duelCards.Add((rest, card)); cardHomes[card] = rest; }
        buttons.Add((rest, () =>
        {
            if (page == Page.Raid) PickUpRaidCard(card);
            else TapDuelCard(card);
        }, $"{catalog.Name(card)}, {catalog.Cost(card)} power"));
    }

    // Where each duel card was last drawn at rest: a card flight leaves from there, though its card may have left the hand.
    readonly Dictionary<uint, Rectangle> cardHomes = [];

    // My card's hit or partner card was received: it flies to its target unless a drag let it go there or it is the same
    // cast again (cpp/fx cardFlies, with the card's drag mark, used up here, and the last time this cast came), from where it
    // is drawn in the hand (this view neither lifts nor scales a picked card: its rest box). Swift
    // DuelScene.startCardFlight, Cocos ArenaShellScene.startCardFlight.
    void StartCardFlight(Envelope e)
    {
        int source, caster, target;
        uint card;
        bool poison = false;
        if (e.TourneyHit is { } hit) { source = 4; caster = (int)hit.CasterSlot; target = (int)hit.TargetSlot; card = hit.CardId; poison = hit.Poison; }
        else if (e.TourneyAssist is { } assist) { source = 5; caster = (int)assist.CasterSlot; target = (int)assist.TargetSlot; card = assist.CardId; }
        else return;
        int mine = DuelObserver ? -1 : (int)slot;
        if (!fx.CardFlies(source, caster, mine, poison, -1, -1)) return; // only a cast of my card counts, and uses its mark up
        long now = duelNow();
        float mark = dragMarks.Remove(card, out long markedAt) ? now - markedAt : -1;
        float since = sameCasts.TryGetValue((card, caster), out long last) && now >= last ? now - last : -1;
        sameCasts[(card, caster)] = now;
        if (!fx.CardFlies(source, caster, mine, poison, mark, since) || !cardHomes.TryGetValue(card, out var home)) return;
        fx.Fly(card, home, target);
    }

    // A flying card's face (decorative: no words, so nothing reaches the screen reader): the kind's frame, the picture and
    // the cost and name bands, at `alpha`.
    void CardFlightFace(Rectangle box, uint card, float alpha)
    {
        string kind = catalog.Element(card) switch { "fire" => "fire", "ice" => "ice", "poison" => "poison", "holy" => "gold", "physical" => "steel", _ => "support" };
        var (left, right, upper, lower) = kind switch { "gold" => (19, 19, 19, 18), "fire" => (27, 27, 30, 26), "poison" => (32, 31, 29, 32), _ => (27, 27, 26, 25) };
        float scale = Math.Clamp(box.Width / 220f, .1f, .65f);
        DrawFrame("card_frame_" + kind, box, left, right, upper, lower, scale, Color.White * alpha);
        int inset = Math.Max(2, (int)(left * scale) - 1), foot = Math.Clamp(box.Height / 3, 6, 66);
        var picture = new Rectangle(box.X + inset, box.Y + (int)(upper * scale), box.Width - 2 * inset,
            Math.Max(1, box.Height - foot - (int)((upper + lower) * scale)));
        Art("card_" + catalog.Art(card), picture, true, tint: Color.White * alpha);
        Fill(new(picture.X, picture.Bottom, picture.Width, foot), new Color(235, 214, 169) * alpha);
    }

    void HealthBar(Rectangle box, uint hp, uint max, Color tint)
    {
        Fill(box, Ink);
        Fill(new(box.X + 1, box.Y + 1, (int)((box.Width - 2) * Math.Clamp(hp / (float)Math.Max(1u, max), 0, 1)), box.Height - 2), tint);
    }

    void FighterCard(Rectangle box, string image, string name, string status, uint hp, uint max, bool ally)
    {
        if (ally) DrawFrame("you_card_frame", box, 26, 25, 23, 23, .36f, Color.White);
        else DrawFrame("hero_card_frame", box, 42, 42, 51, 47, .24f, Color.White);
        int size = Math.Max(18, Math.Min(box.Height - 24, box.Width / 3));
        var portrait = new Rectangle(box.X + 10, box.Center.Y - size / 2, size, size);
        if (image.StartsWith("portrait_", StringComparison.Ordinal) && int.TryParse(image.AsSpan(9), out int number))
            Face(number, portrait);
        else Art(image, portrait);
        int left = box.X + size + 17, w = box.Right - left - 10;
        MenuText(name, new(left, box.Y + 8, w, (box.Height - 19) / 2), 17, ally ? Jade : MenuGold, true);
        MenuText(status.Length == 0 ? $"{hp} / {max}" : status, new(left, box.Center.Y - 3, w, box.Height / 3), 13, LobbyText);
        HealthBar(new(left, box.Bottom - 17, w, 7), hp, max, ally ? Jade : Gold);
    }

    void Result(string title)
    {
        var box = Dialog(500, 202);
        MenuText(title, new(box.X + 18, box.Y + 24, box.Width - 36, 74), 30, MenuGold, true, 0);
        var action = new Rectangle(box.X + 20, box.Bottom - 70, box.Width - 40, 48);
        if (session is RaidTable table) Button(action, "Back to lobby", table.BackToLobby, true);
        else if (page == Page.Tournament) Button(action, "Tournament ladder", DismissTournamentResult, true);
        else Button(action, "Return to menu", Home, true);
    }
}
