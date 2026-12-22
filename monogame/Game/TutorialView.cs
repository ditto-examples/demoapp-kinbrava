using Microsoft.Xna.Framework.Input;
using Microsoft.Xna.Framework;
using System.Text.Json.Nodes;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    JsonNode tutorial = null!;

    void OpenTutorial(string route)
    {
        bool continuing = tutorial?["tickMs"] != null && route.StartsWith("spar/") && !route.EndsWith('/');
        tutorial = GameRules.Call(new { op = "tutorial", balance = GameBalance.Data, route });
        if (!continuing || tutorial["award"] != null) tutorialOpened = clock;
        if (tutorial["award"] is JsonNode award)
            sound?.Cue(award["lost"]?.GetValue<bool>() == true ? "sting.defeat" : "sting.victory");
        heldPracticeCard = null;
        practiceHand.Clear();
        page = Page.Tutorial;
        menuScroll = menuScrollLimit = 0;
        focus = -1;
    }

    void DrawGuideCard(JsonNode card, Rectangle box)
    {
        int x = box.X + 18, y = box.Y + 16, width = box.Width - 36;
        Art(Text(card, "art"), new(x, y, 64, 64));
        MenuText(Text(card, "label"), new(x + 78, y, width - 78, 32), 21, MenuGold, true);
        MenuText(Text(card, "detail"), new(x + 78, y + 32, width - 78, 30), 17, LobbyText);
        y += 70;
        foreach (var effect in card["effects"]!.AsArray())
        {
            Art(Text(effect, "icon"), new(x, y + 3, 24, 24));
            MenuText(Text(effect, "text"), new(x + 32, y, width - 32, 30), 17, LobbyText, true);
            y += 30;
        }
        Fill(new(x, y + 5, width, 1), LobbyText * .25f);
        var modes = card["modes"]!.AsArray();
        int slot = Math.Min(148, width / modes.Count);
        foreach (var mode in modes)
        {
            Art(Text(mode, "icon"), new(x, y + 14, 21, 21));
            MenuText(Text(mode, "text"), new(x + 26, y + 10, slot - 30, 28), 14, LobbyText);
            x += slot;
        }
    }

    readonly List<(Rectangle Box, JsonNode Item)> practiceHand = [];
    JsonNode? heldPracticeCard;
    Point practiceStart;
    bool practiceMoved;
    readonly Dictionary<string, Rectangle> practiceTargets = [];
    double tutorialOpened;

    static string? PracticeDrop(JsonNode card, string target, JsonNode fight) =>
        (string?)card["drops"]?[target] ?? (Text(fight, "target") == target ? (string?)card["drop"] : null);

    bool HandlePracticePointer(ButtonState previous, ButtonState current)
    {
        if (page != Page.Tutorial || tutorial["award"] != null || tutorial["fight"] is not JsonNode fight) return false;
        if (previous == ButtonState.Released && current == ButtonState.Pressed)
        {
            foreach (var (box, item) in practiceHand)
            {
                if (!box.Contains(pointer)) continue;
                heldPracticeCard = item;
                practiceStart = pointer;
                practiceMoved = false;
                sound?.Cue("ui.card.pickup");
                return true;
            }
        }
        if (heldPracticeCard is not JsonNode card) return false;
        if (!practiceMoved && (pointer - practiceStart).ToVector2().LengthSquared() >= 64)
        {
            practiceMoved = true;
            sound?.Cue("ui.card.drag");
        }
        if (current == ButtonState.Released)
        {
            string? drop = null;
            foreach (var (key, box) in practiceTargets)
                if (box.Contains(pointer)) drop = PracticeDrop(card, key, fight);
            bool landed = drop != null;
            if (practiceMoved) sound?.Cue(landed ? "ui.card.cast" : "ui.card.return");
            OpenTutorial(!practiceMoved ? Text(card, "action") : drop ?? Text(fight, "miss"));
        }
        return true;
    }

    void DrawPractice(JsonNode fight)
    {
        var rows = tutorial["rows"]!.AsArray();
        var monster = rows[0]![0]!;
        bool arena = fight["arena"]?.GetValue<bool>() == true;
        var hero = rows[^2]![0]!;
        int width = Math.Min(ContentWidth, 960), left = (menuWidth - width) / 2;
        bool wide = width >= 740 && width > menuHeight;
        int side = wide ? (width - 16) / 2 : Math.Min(width, 580);
        if (!wide) left = (menuWidth - side) / 2;
        int right = wide ? left + side + 16 : left;
        int footer = menuHeight - 58;
        int cardHeight = Math.Clamp(menuHeight / 4, 110, 200);
        var you = new Rectangle(right, footer - 80, side, 70);
        int cardTop = you.Top - cardHeight - 12;
        string prompt = WrapSettingText(Text(tutorial, "prompt"), side - 32, 15);
        int promptHeight = wide ? 100 : 112;
        int roomTop = 72 + promptHeight;
        var room = new Rectangle(left, roomTop, side, (wide ? footer + 44 : cardTop - 14) - roomTop - (rows.Count == 5 || fight["ally"] != null ? 52 : 0));
        practiceTargets.Clear();
        void Control(JsonNode item, Rectangle box)
        {
            var action = Text(item, "action");
            var title = Text(item, "label");
            if (item != monster && item != hero && item != fight["other"] && item != fight["ally"])
            {
                DrawFrame(Text(item, "frame"), box, 28, 28, 24, 24, .30f, Color.White);
                Art(Text(item, "art"), new(box.X + 12, box.Y + 9, 26, 26));
                MenuText(title, new(box.X + 40, box.Y + 5, box.Width - 52, 34), 16,
                         (bool)item["focus"]! ? Ink : MenuGold, true, 0);
            }
            buttons.Add((box, () => OpenTutorial(action), title));
        }
        Fill(new(0, 0, menuWidth, menuHeight), LobbyBackground);
        DrawFrame("message_frame", new(left, 64, side, promptHeight), 35, 35, 29, 29, .32f, Color.White);
        MenuText(prompt, new(left + 16, 74, side - 32, promptHeight - 20), 15, LobbyText, true, 0);
        Art("background_" + ((string?)fight["wing"] ?? "training_hall"), room, true);
        void Target(string key, JsonNode item, Rectangle box)
        {
            if (tutorial["award"] != null) return;
            Control(item, box);
            practiceTargets.Add(key, box);
            bool over = heldPracticeCard != null && box.Contains(pointer) && PracticeDrop(heldPracticeCard, key, fight) != null;
            if (!over && Text(fight, "target") != key && !(bool)item["focus"]!) return;
            var color = over ? Color.LightGreen : MenuGold;
            Fill(new(box.X, box.Y, box.Width, 2), color);
            Fill(new(box.X, box.Bottom - 2, box.Width, 2), color);
            Fill(new(box.X, box.Y, 2, box.Height), color);
            Fill(new(box.Right - 2, box.Y, 2, box.Height), color);
        }
        if (tutorial["award"] is JsonNode award)
        {
            Fill(room, Color.Black * .64f);
            double elapsed = clock - tutorialOpened;
            if (!reducedFx && elapsed < 3 && award["lost"]?.GetValue<bool>() != true)
            {
                for (int i = 0; i < 48; ++i)
                {
                    int y = (int)((elapsed - i % 10 * .09) * room.Height / 1.8);
                    if (y >= 0 && y < room.Height - 8)
                        Fill(new(left + i * 71 % (side - 5), room.Y + y, 5, 7), i % 2 == 0 ? MenuGold : Color.Turquoise);
                }
            }
            int medal = Math.Clamp(room.Height - 88, 12, 94);
            int size = reducedFx ? medal : Math.Max(1, (int)(medal * Math.Min(1, elapsed * 3)));
            Art(Text(award, "art"), new(room.Center.X - size / 2, room.Center.Y - 38 - size / 2, size, size));
            MenuText(Text(award, "detail"), new(left + 6, room.Center.Y + medal / 2 - 36, side - 12, 28), 21, MenuGold, true, 0);
            Control(award, new(left + side / 8, room.Center.Y + medal / 2 - 4, side * 3 / 4, 44));
        }
        else
        {
            int lanes = fight["other"] == null ? 1 : 2;
            int span = side / lanes;
            for (int i = 0; i < lanes; ++i)
            {
                var foe = i == 0 ? monster : fight["other"]!;
                int x = left + i * span;
                int size = Math.Min(span, Math.Max(1, room.Height - 49));
                if (arena)
                {
                    size = (int)(size * 0.8);
                    var portrait = new Rectangle(x + (span - size) / 2, room.Center.Y + 23 - size / 2, size, size);
                    var border = portrait;
                    border.Inflate(3, 3);
                    Fill(border, (bool)fight["ice"]! ? Color.Cyan : (bool)fight["fire"]! ? Color.OrangeRed : MenuMuted);
                    Art(Text(foe, "art"), portrait);
                }
                else if ((int)foe["meter"]! > 0) Art(Text(foe, "art"), new(x + (span - size) / 2, room.Y + 47, size, size));
                Fill(new(x, room.Top, span, 45), Color.Black * .8f);
                MenuText(Text(foe, "label"), new(x + 7, room.Top, span - 14, 20), 14, LobbyText, true, 0);
                MenuText(Text(foe, "detail"), new(x + 7, room.Top + 19, span - 14, 17), 13, MenuGold, true, 0);
                Fill(new(x + 8, room.Top + 37, (span - 16) * (int)foe["meter"]! / 100, 5), Color.IndianRed);
                Target(i == 0 ? "enemy" : "other", foe, new(x, room.Y, span, room.Height));
            }
        }
        if (fight["ally"] is JsonNode ally)
        {
            int span = rows.Count == 5 ? side / 2 - 3 : side;
            var mate = new Rectangle(left, room.Bottom + 6, span, 44);
            DrawFrame("you_card_frame", mate, 26, 25, 23, 23, .28f, Color.White);
            Art(Text(ally, "art"), new(left + 10, mate.Y + 7, 30, 30));
            MenuText(Text(ally, "label"), new(left + 44, mate.Y + 4, span - 54, 16), 13, MenuGold, true);
            MenuText(Text(ally, "detail"), new(left + 44, mate.Y + 19, span - 54, 15), 12, LobbyText);
            Fill(new(left + 44, mate.Y + 34, (span - 54) * (int)ally["meter"]! / 100, 4), Color.LightGreen);
            Target("ally", ally, mate);
        }
        if (rows.Count == 5)
        {
            int inset = fight["ally"] != null ? side / 2 + 3 : 0;
            Control(rows[1]![0]!, new(left + inset, room.Bottom + 6, side - inset, 44));
        }
        DrawFrame("you_card_frame", you, 26, 25, 23, 23, .3f, Color.White);
        Art(Text(hero, "art"), new(right + 14, you.Y + 13, 44, 44));
        MenuText(Text(hero, "label"), new(right + 66, you.Y + 6, side - 80, 22), 15, MenuGold, true);
        int power = (int)fight["power"]!, cap = (int)fight["cap"]!;
        MenuText(Text(hero, "detail"), new(right + 66, you.Y + 29, side - 80, 17), 13, LobbyText);
        Fill(new(right + 66, you.Y + 48, (side - 84) * (int)fight["hp"]! / (int)fight["maxHp"]!, 5), Color.LightGreen);
        int pip = (side - 84) / cap;
        for (int i = 0; i < cap; ++i)
            Fill(new(right + 66 + i * pip, you.Y + 56, pip - 2, 6), i < power ? (arena ? Color.DodgerBlue : Color.Orange) : Ink);
        Target("you", hero, you);
        for (int i = 0; i < 2; ++i)
            Control(rows[^1]![i]!, new(right + i * (side + 8) / 2, footer, (side - 8) / 2, 44));
        practiceHand.Clear();
        int w = (side - 24) / 4;
        foreach (var entry in rows[^3]!.AsArray())
        {
            var card = entry!;
            var box = new Rectangle(right + practiceHand.Count * (w + 8), cardTop, w, cardHeight);
            practiceHand.Add((box, card));
            if (tutorial["award"] == null) buttons.Add((box, () => OpenTutorial(Text(card, "action")), Text(card, "label")));
        }
        foreach (var (box, card) in practiceHand.OrderBy(pair => pair.Item == heldPracticeCard))
        {
            var drawn = box;
            if (card == heldPracticeCard && practiceMoved) drawn.Offset(pointer - practiceStart);
            DrawFightCard(drawn, (uint)(int)card["wireId"]!, power, tutorial["award"] != null, card["drop"] != null || (bool)card["focus"]!, (string?)card["summary"]);
        }
    }

    const string TutorialBackName = "Back to the tutorial";
    bool BackToTutorial => tutorial["backToTutorial"]?.GetValue<bool>() == true;

    void LeaveTutorialPage()
    {
        if (BackToTutorial) OpenTutorial("");
        else Home();
    }

    void DrawTutorial()
    {
        if (tutorial["fight"] is JsonNode fight) DrawPractice(fight);
        else DrawTutorialList();
        headerButtonStart = buttons.Count;
        Fill(new(0, 0, menuWidth, 56), LobbyBackground);
        DrawFrame("button_frame", new(16, 8, 40, 40), 28, 28, 24, 24, .28f, Color.White);
        var back = BackChevron(16, 8, LeaveTutorialPage, BackToTutorial ? TutorialBackName : BackName);
        DrawRaidHeader(8, back.Right + 8, 16, Text(tutorial, "title"));
    }

    void DrawTutorialList()
    {
        int width = Math.Min(ContentWidth, 640), left = (menuWidth - width) / 2, top = ContentTop;
        var window = new Rectangle(0, 0, menuWidth, menuHeight);
        Art("background_training_hall", window, crop: true);
        Fill(window, Color.Black * .66f);
        string prompt = WrapSettingText(Text(tutorial, "prompt"), width - 44, 17);
        int messageHeight = 30 + 25 * prompt.Split('\n').Length;
        DrawFrame("message_frame", new(left, top, width, messageHeight), 35, 35, 29, 29, .38f, Color.White);
        MenuText(prompt, new(left + 22, top + 12, width - 44, messageHeight - 24), 17, LobbyText, false, 0);
        top += messageHeight + 10;
        foreach (var entry in tutorial["rows"]!.AsArray())
        {
            var row = entry!.AsArray();
            bool hand = row.Count == 4;
            int w = (width + 8) / row.Count - 8;
            int height = row[0]!["effects"] is JsonArray effects ? 140 + effects.Count * 30
                : hand ? 134 : Text(row[0], "detail") == "" ? 48 : (int)row[0]!["meter"]! >= 0 ? 90 : 72;
            int x = left;
            foreach (var item in row)
            {
                string name = Text(item, "label"), detail = Text(item, "detail"), art = Text(item, "art");
                string action = Text(item, "action");
                bool highlight = (bool)item!["focus"]!, enemy = art.StartsWith("monster_");
                var box = new Rectangle(x, top, w, height);
                string frame = Text(item, "frame");
                var (l, r, t, b) = frame switch
                {
                    "you_card_frame" => (26, 25, 23, 23),
                    "card_frame_gold" => (19, 19, 19, 18),
                    "card_frame_fire" => (27, 27, 30, 26),
                    "card_frame_poison" => (32, 31, 29, 32),
                    _ when frame.StartsWith("card_frame_") => (27, 27, 26, 25),
                    _ => (28, 28, 24, 24)
                };
                DrawFrame(frame, box, l, r, t, b, .34f, Color.White);
                if (item["effects"] != null)
                {
                    DrawGuideCard(item, box);
                    continue;
                }
                if (action != "" && box.Contains(pointer))
                    Fill(new(x + 10, top + 9, w - 20, height - 18), MenuGold * .15f);
                int image = enemy ? 66 : hand ? 58 : Math.Min(height - 18, 52);
                Art(art, new(hand ? box.Center.X - image / 2 : x + 14, hand ? top + 12 : box.Center.Y - image / 2, image, image));
                int pad = hand ? 10 : image + 20;
                int labelTop = hand ? top + 70 : top + 8;
                int labelHeight = detail == "" ? height - 16 : hand ? 25 : height / 2 - 8;
                MenuText(name, new(x + pad, labelTop, w - pad - 12, labelHeight), 17, highlight ? Ink : MenuGold, true, 0);
                MenuText(detail, new(x + pad, labelTop + labelHeight, w - pad - 12, 24), 15, highlight ? Ink : LobbyText, hand, 0);
                int meter = (int)item["meter"]!;
                if (meter > 0) Fill(new(x + pad, top + height - 16, (w - pad - 16) * meter / 100, 4), enemy ? Color.IndianRed : highlight ? Ink : MenuGold);
                if (action != "") buttons.Add((box, () => OpenTutorial(action), name));
                x += w + 8;
            }
            top += height + 8;
        }
        FinishContent(top);
    }
}
