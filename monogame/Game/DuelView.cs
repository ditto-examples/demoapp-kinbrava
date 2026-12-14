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
            DrawDuel();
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
            string detail = matches.Length > 0 ? $"{matches.Length} open" : "None yet. Create one, or wait for someone nearby to.";
            if (arena.Status.Length > 0 && arena.Status != "Choose an opponent") detail = arena.Status;
            MessagePanel(new(x, y + 124, w, 62), "OPEN MATCHES NEARBY", detail);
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

    int HandHeight => Math.Clamp(menuHeight / 3, 144, 254);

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
            var box = new Rectangle(x, top + 28, w, HandHeight - 36);
            var rest = box;
            if (PlayingDuel && duelPress is { Dragging: true } drag && drag.Card == card)
                box.Offset(drag.Translation);
            x = box.X;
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
            MenuText(catalog.Cost(card).ToString(), new(picture.X, picture.Y, 22, 22), 14, MenuGold, true, 0);
            var banner = new Rectangle(picture.X, picture.Bottom, picture.Width, foot);
            Fill(banner, new Color(235, 214, 169));
            int nameHeight = Math.Min(24, foot / 2);
            MenuText(catalog.Name(card), new(banner.X + 2, banner.Y, banner.Width - 4, nameHeight), 14, BookInk, true, 0);
            string summary = WrapSettingText(catalog.Summary(card), banner.Width - 6, 12);
            Fill(new(banner.X, banner.Y + nameHeight, banner.Width, foot - nameHeight), new Color(247, 230, 194));
            MenuText(summary, new(banner.X + 3, banner.Y + nameHeight, banner.Width - 6, foot - nameHeight), 10, BookInk, false, 0);
            if (power < catalog.Cost(card)) Fill(box, Color.Black * .38f);
            if (page != Page.Raid) duelCards.Add((rest, card));
            buttons.Add((rest, () =>
            {
                if (page == Page.Raid) selected = draggedCard = card;
                else TapDuelCard(card);
            }, $"{catalog.Name(card)}, {catalog.Cost(card)} power"));
            x = rest.Right + 6;
        }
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

    void DrawDuel()
    {
        bool staff = session is TournamentBooth, observer = staff || (events != null && spectating);
        int partyHeight = Math.Clamp(menuHeight / 8, 60, 102);
        int stageBottom = observer ? (staff ? menuHeight - 164 : menuHeight - 12) : menuHeight - HandHeight - partyHeight - 10;
        int x = ContentLeft, w = ContentWidth;
        var stage = new Rectangle(x, 66, w, stageBottom - 66);
        Art("background_arena_" + (session is ArenaSession a ? stages[(uint)a.Seed % stages.Length] : stageId), stage, true);
        Header(classes.Length == 4 ? "2v2 duel" : "1v1 duel");
        if (duel == null)
        {
            MessagePanel(new(x, 76, w, 62), WaitText());
            return;
        }
        var time = TimeSpan.FromMilliseconds(duel.MsLeft).ToString(@"m\:ss");
        int owner = observer ? -1 : (int)slot;
        MessagePanel(new(x + 8, stage.Y + 6, w - 16, 44), incomingCard > 0 ? "INCOMING · " + catalog.Name(incomingCard) : "ARENA   ·   " + time);
        bool roster = events != null || session is ArenaSession or TournamentBooth;
        heroTiles.Clear();
        for (int i = 0; i < classes.Length; i++) heroTiles.Add(Rectangle.Empty);
        foreach (var h in duel.Heroes)
        {
            int s = (int)h.Slot, teamSize = Math.Max(1, classes.Length / 2);
            if (s >= classes.Length) continue;
            bool ally = s / teamSize == Math.Max(owner, 0) / teamSize;
            int bw = Math.Min(356, (w - 24 - (teamSize - 1) * 8) / teamSize);
            int left = stage.Center.X - (teamSize * (bw + 8) - 8) / 2 + s % teamSize * (bw + 8);
            int bh = Math.Clamp((stage.Height - 62) / 3, 50, 114);
            int top = ally ? stage.Bottom - 10 - bh : stage.Y + 58;
            if (!observer && ally)
            {
                top = menuHeight - partyHeight;
                bh = partyHeight - 6;
            }
            var box = new Rectangle(left, top, bw, bh);
            heroTiles[s] = box;
            targets.Add((box, s, true));
            string name = roster && s < names.Length ? names[s] : s == 0 ? profile.Name : classes[s];
            string image = roster && s < portraits.Length && portraits[s] > 0 ? $"portrait_{portraits[s]:00}" : s == owner ? $"portrait_{profile.Portrait:00}" : "class_" + classes[s];
            var flags = new List<string>();
            if (h.KnockedOut) flags.Add("K.O.");
            if (h.Shielded) flags.Add("Shield");
            if (h.Guarded) flags.Add("Guard");
            if (h.Reflecting) flags.Add("Reflect");
            if (h.Poisoned) flags.Add("Poison");
            if (h.Marked) flags.Add("Marked");
            if (h.Glowing) flags.Add(h.Weakness);
            FighterCard(box, image, name, string.Join(" · ", flags), h.Hp, h.MaxHp, ally);
            if (!observer && classes.Length == 2 && !ally) buttons.Add((box, () => { if (selected != 0) CastDuelCard(selected); }, $"{name}, {h.Hp} of {h.MaxHp} health"));
        }
        fx.Layout(heroTiles, owner);
        if (!observer) DrawHand(duel.Hand, duel.PowerMilli / 1000f, partyHeight);
        foreach (var aim in duel.Aims.Where(a => a.CardId > 0 && a.TargetSlot < heroTiles.Count))
        {
            var tile = heroTiles[(int)aim.TargetSlot];
            MenuText(catalog.Name(aim.CardId), new(tile.X, tile.Bottom - 2, tile.Width, 22), 14, MenuGold, true, 0);
        }
        fx.Draw(Primitive);
        if (outcome.Length > 0 && !staff) Result(outcome);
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
