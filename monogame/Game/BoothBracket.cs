using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Microsoft.Xna.Framework.Input;

namespace RuneRaid;

// The booth bracket's geometry, Swift's BracketLayout (RRFormat): a column per round, each match a card centred between
// the two matches that feed it, and a right-angled line from each match's right middle to the left middle of the match
// its winner plays next, turning halfway across the gap. Match i of a round feeds match i / 2 of the next.
internal sealed class BracketLayout
{
    internal readonly RectangleF[][] Frames;
    internal readonly Vector2[][] Lines;
    internal readonly (int Round, int Match)[] Feeders;
    internal readonly Vector2 Size;

    // The smallest a big bracket's cards get: 70 % of their size. Up to 16 entrants it fits without scrolling.
    internal const float MinScale = .7f;
    internal const int FitEntrants = 16;

    internal BracketLayout(int[] matchesPerRound, Vector2 card, float columnGap, float rowGap)
    {
        var frames = new List<RectangleF[]>();
        for (int r = 0; r < matchesPerRound.Length; r++)
        {
            float x = r * (card.X + columnGap);
            var column = new RectangleF[Math.Max(0, matchesPerRound[r])];
            for (int i = 0; i < column.Length; i++)
            {
                float mid;
                if (r > 0 && 2 * i + 1 < frames[r - 1].Length) mid = (frames[r - 1][2 * i].MidY + frames[r - 1][2 * i + 1].MidY) / 2;
                else if (r > 0 && 2 * i < frames[r - 1].Length) mid = frames[r - 1][2 * i].MidY;
                else mid = i * (card.Y + rowGap) + card.Y / 2;
                column[i] = new(x, mid - card.Y / 2, card.X, card.Y);
            }
            frames.Add(column);
        }
        var lines = new List<Vector2[]>();
        var feeders = new List<(int, int)>();
        for (int r = 0; r + 1 < frames.Count; r++)
            for (int i = 0; i < frames[r].Length; i++)
            {
                if (i / 2 >= frames[r + 1].Length) continue;
                RectangleF from = frames[r][i], to = frames[r + 1][i / 2];
                float turn = from.Right + (to.X - from.Right) / 2;
                lines.Add([new(from.Right, from.MidY), new(turn, from.MidY), new(turn, to.MidY), new(to.X, to.MidY)]);
                feeders.Add((r, i));
            }
        Frames = [.. frames];
        Lines = [.. lines];
        Feeders = [.. feeders];
        var all = frames.SelectMany(c => c).ToArray();
        Size = new(all.Length == 0 ? 0 : all.Max(f => f.Right), all.Length == 0 ? 0 : all.Max(f => f.Bottom));
    }

    // The cards' scale for a bracket of this many round-1 slots: 1 up to 16, then 0.3 smaller per doubling, never under 0.7.
    internal static float Scale(int entrants) =>
        entrants <= FitEntrants ? 1f : Math.Max(MinScale, 1f - .3f * MathF.Log2((float)entrants / FitEntrants));

    // Swift's BoothBracketView.Fit: the largest scale (up to the booth's) at which the whole bracket fits; above 16
    // entrants never under MinScale of the booth's scale, and then it scrolls. Spare room widens the cards (up to a
    // quarter) and the gaps between rows.
    internal static (float F, BracketLayout Layout, bool Scrolls) Fit(int[] counts, Vector2 space, float s)
    {
        const float cardW = 220, cardH = 72, columnGap = 56, rowGap = 18, title = 24;
        float rounds = Math.Max(1, counts.Length), first = Math.Max(1, counts.FirstOrDefault(1));
        float w = Math.Max(1, space.X), h = Math.Max(1, space.Y - title * s);
        float fitW = w / (rounds * cardW + (rounds - 1) * columnGap), fitH = h / (first * cardH + (first - 1) * rowGap);
        int entrants = 2 * (int)first;
        float floor = entrants > FitEntrants ? s * Scale(entrants) : 0;
        float f = Math.Max(floor, Math.Min(s, Math.Min(fitW, fitH)));
        float titleH = title * f, colGap = columnGap * f;
        float width = Math.Max(cardW * f, Math.Min(cardW * f * 1.25f, (w - (rounds - 1) * colGap) / rounds));
        float height = cardH * f;
        float spareH = h + title * s - titleH - first * height;
        float gap = first > 1 ? Math.Max(rowGap * f, Math.Min(height * 2.5f, spareH / (first - 1))) : rowGap * f;
        var layout = new BracketLayout(counts, new(width, height), colGap, gap);
        bool scrolls = layout.Size.X > w + .5f || layout.Size.Y + titleH > space.Y + .5f;
        return (f, layout, scrolls);
    }
}

internal readonly record struct RectangleF(float X, float Y, float Width, float Height)
{
    internal float Right => X + Width;
    internal float Bottom => Y + Height;
    internal float MidY => Y + Height / 2;
    internal Rectangle Round(float dx, float dy) =>
        new((int)MathF.Round(X + dx), (int)MathF.Round(Y + dy), (int)MathF.Round(Width), (int)MathF.Round(Height));
}

internal sealed partial class DesktopGame
{
    static readonly Color BoothFrame = new(138, 90, 43), BoothQuietFrame = new(77, 68, 102), BoothPanel = new(30, 20, 40),
        BoothChipEdge = new(58, 47, 82), BoothPlaceholder = new(125, 115, 150);
    float bracketScrollX;
    int bracketWheel = int.MinValue;
    string bracketPlay = "";

    // Swift's BoothBracketView: round titles over their columns, framed match cards with portraits, LIVE / UP tags, WIN
    // and faded losers, right-angled lines that turn gold once the winner went through. A correctable card is a button
    // outlined in dashed gold. Above 16 entrants the cards shrink to 0.7 and the bracket scrolls sideways (wheel, ‹ ›)
    // and down with the page, the round titles pinned under the header.
    int DrawBracket(JsonNode v, int x, int y, int w)
    {
        var rounds = Rows(v["ladder"]?["rounds"]).ToArray();
        if (rounds.Length == 0) return y;
        var counts = rounds.Select(r => Rows(r["matches"]).Count()).ToArray();
        int spaceH = Math.Max(300, menuHeight - 86);
        float s = Math.Clamp(Math.Min(w / 700f, spaceH / 620f), .8f, 1.8f);
        var (f, layout, _) = BracketLayout.Fit(counts, new(w, spaceH), s);
        float titleH = 24 * f;
        float limit = Math.Max(0, layout.Size.X - w);
        // Keep the match being played or called (else the next to call) in view when it changes.
        var all = rounds.SelectMany((r, ri) => Rows(r["matches"]).Select((m, mi) => (m, ri, mi))).ToArray();
        var play = all.FirstOrDefault(e => (bool?)e.m["live"] == true);
        if (play.m == null) play = all.FirstOrDefault(e => Text(e.m, "tag") != "");
        if (play.m == null) play = all.FirstOrDefault(e => (bool?)e.m["next"] == true);
        string playId = play.m == null ? "" : Text(play.m, "id");
        if (playId != bracketPlay)
        {
            bracketPlay = playId;
            if (play.m != null && play.ri < layout.Frames.Length && play.mi < layout.Frames[play.ri].Length)
                bracketScrollX = layout.Frames[play.ri][play.mi].X + layout.Frames[play.ri][play.mi].Width / 2 - w / 2f;
        }
        var viewport = new Rectangle(x, y, w, (int)MathF.Ceiling(titleH + layout.Size.Y) + 4);
        int wheel = Mouse.GetState().HorizontalScrollWheelValue;
        if (bracketWheel != int.MinValue && viewport.Contains(pointer) && !ModalOpen) bracketScrollX += (wheel - bracketWheel) / 120f * 64;
        bracketWheel = wheel;
        bracketScrollX = Math.Clamp(bracketScrollX, 0, limit);
        float left = x - bracketScrollX, top = y + titleH;
        var people = v["people"];

        batch.End();
        var oldClip = GraphicsDevice.ScissorRectangle;
        float scale = transform.M11;
        var visible = Rectangle.Intersect(viewport, new(x, 56, w, Math.Max(0, menuHeight - 56)));
        GraphicsDevice.ScissorRectangle = Rectangle.Intersect(GraphicsDevice.Viewport.Bounds,
            new((int)(visible.X * scale), (int)(visible.Y * scale), (int)(visible.Width * scale), (int)(visible.Height * scale)));
        batch.Begin(samplerState: SamplerState.PointClamp, rasterizerState: clipRasterizer, transformMatrix: transform);

        // Lines: a dark edge under each, then brown, then gold on top, so a gold line is never crossed by a brown one.
        float lineWidth = Math.Max(2, 3 * f);
        bool[] played = layout.Feeders.Select(p => p.Round < rounds.Length && Rows(rounds[p.Round]["matches"]).ElementAtOrDefault(p.Match) is { } m && Text(m, "winner") != "").ToArray();
        foreach (var line in layout.Lines) BracketLine(line, left, top, lineWidth * 2.2f, Color.Black * .75f);
        foreach (bool pass in new[] { false, true })
            for (int i = 0; i < layout.Lines.Length; i++)
                if (played[i] == pass) BracketLine(layout.Lines[i], left, top, lineWidth, pass ? MenuGold : BoothFrame);
        for (int r = 0; r < rounds.Length && r < layout.Frames.Length; r++)
        {
            var matches = Rows(rounds[r]["matches"]).ToArray();
            for (int i = 0; i < matches.Length && i < layout.Frames[r].Length; i++)
            {
                var m = matches[i];
                var box = layout.Frames[r][i].Round(left, top);
                if (!box.Intersects(visible)) continue;
                string id = Text(m, "id");
                bool correctable = v["corrections"]?[id] != null;
                BracketCard(m, box, f, people, correctable);
                if (correctable)
                    buttons.Add((Rectangle.Intersect(box, visible), () => correction = id,
                        $"{Text(m, "a")} against {Text(m, "b")}, {Text(v["corrections"]?[id], "title")}"));
            }
        }
        // The round titles, pinned under the header while the cards scroll up beneath them.
        int titleY = Math.Max(y, 58);
        if (titleY > y) Fill(new(x, titleY - 2, w, (int)titleH + 4), LobbyBackground * .85f);
        for (int r = 0; r < rounds.Length && r < layout.Frames.Length; r++)
        {
            if (layout.Frames[r].Length == 0) continue;
            var column = layout.Frames[r][0];
            MenuText(Text(rounds[r], "title"), new((int)(left + column.X), titleY, (int)column.Width, (int)titleH), 13 * f, MenuMuted, true);
        }
        batch.End();
        GraphicsDevice.ScissorRectangle = oldClip;
        batch.Begin(samplerState: SamplerState.PointClamp, transformMatrix: transform);
        if (limit > 0)
        {
            if (bracketScrollX > 0) PixelAction("‹", new(x, viewport.Bottom + 4, 44, 30), () => bracketScrollX = Math.Max(0, bracketScrollX - 240));
            if (bracketScrollX < limit) PixelAction("›", new(x + w - 44, viewport.Bottom + 4, 44, 30), () => bracketScrollX = Math.Min(limit, bracketScrollX + 240));
            return viewport.Bottom + 42;
        }
        return viewport.Bottom + 8;
    }

    void BracketLine(Vector2[] points, float dx, float dy, float width, Color color)
    {
        int half = (int)MathF.Ceiling(width / 2);
        for (int i = 0; i + 1 < points.Length; i++)
        {
            var a = points[i] + new Vector2(dx, dy);
            var b = points[i + 1] + new Vector2(dx, dy);
            int left = (int)MathF.Round(Math.Min(a.X, b.X)) - half, top = (int)MathF.Round(Math.Min(a.Y, b.Y)) - half;
            Fill(new(left, top, (int)MathF.Round(Math.Abs(a.X - b.X)) + 2 * half, (int)MathF.Round(Math.Abs(a.Y - b.Y)) + 2 * half), color);
        }
    }

    // Swift's BoothMatchCard: two rows, each the side's portraits (both members in 2v2) and name; the winner gold with
    // WIN, the loser faded; a side not known yet the muted "Winner of …" placeholder with no portrait. The live match has
    // a gold border with a soft glow, the called match a gold border, the next to call a thin gold one, a match with
    // neither side known the quiet purple frame. The shared tag (UP / LIVE) sits on the top edge.
    void BracketCard(JsonNode m, Rectangle box, float f, JsonNode? people, bool correctable)
    {
        var a = Members(m["sideA"], people);
        var b = Members(m["sideB"], people);
        bool live = (bool?)m["live"] == true, tagged = Text(m, "tag") != "", next = (bool?)m["next"] == true;
        Color border = live || tagged ? MenuGold : next ? MenuGold * .6f : a == null && b == null ? BoothQuietFrame : BoothFrame;
        int width = (int)MathF.Max(1, MathF.Round((live || tagged ? 3 : 2) * f));
        int corner = (int)MathF.Max(2, 6 * f);
        if (live)
        {
            int glow = (int)MathF.Round(4 * f);
            var outer = new Rectangle(box.X - glow, box.Y - glow, box.Width + 2 * glow, box.Height + 2 * glow);
            RoundedPanel(outer, corner + glow, MenuGold * .18f);
            RoundedPanel(new(outer.X + glow / 2, outer.Y + glow / 2, outer.Width - glow, outer.Height - glow), corner + glow / 2, MenuGold * .2f);
        }
        RoundedPanel(new(box.X, box.Y + (int)MathF.Max(1, 2 * f), box.Width, box.Height), corner, Color.Black * .9f);
        RoundedPanel(box, corner, border);
        RoundedPanel(new(box.X + width, box.Y + width, box.Width - 2 * width, box.Height - 2 * width), Math.Max(1, corner - width), BoothPanel * .93f);
        int half = box.Height / 2;
        Fill(new(box.X + width, box.Y + half, box.Width - 2 * width, (int)MathF.Max(1, f)), BoothChipEdge);
        BracketSide(Text(m, "a"), a, Text(m, "winner"), "A", new(box.X, box.Y, box.Width, half), f);
        BracketSide(Text(m, "b"), b, Text(m, "winner"), "B", new(box.X, box.Y + half, box.Width, box.Height - half), f);
        if (correctable)
        {
            int pad = (int)MathF.Round(4 * f), dash = Math.Max(2, (int)(4 * f)), gap = Math.Max(2, (int)(3 * f));
            var o = new Rectangle(box.X - pad, box.Y - pad, box.Width + 2 * pad, box.Height + 2 * pad);
            for (int i = 0; i < o.Width; i += dash + gap)
            {
                Fill(new(o.X + i, o.Y, Math.Min(dash, o.Width - i), 2), MenuGold * .8f);
                Fill(new(o.X + i, o.Bottom - 2, Math.Min(dash, o.Width - i), 2), MenuGold * .8f);
            }
            for (int i = 0; i < o.Height; i += dash + gap)
            {
                Fill(new(o.X, o.Y + i, 2, Math.Min(dash, o.Height - i)), MenuGold * .8f);
                Fill(new(o.Right - 2, o.Y + i, 2, Math.Min(dash, o.Height - i)), MenuGold * .8f);
            }
        }
        if (tagged)
        {
            string tag = Text(m, "tag");
            float size = 12 * f * 1.2f;
            var measured = boldFonts.GetFont(size).MeasureString(tag);
            int tw = (int)(measured.X + 12 * f), th = (int)(measured.Y + 4 * f);
            var chip = new Rectangle(box.Right - (int)(6 * f) - tw, box.Y - (int)(9 * f), tw, th);
            RoundedPanel(chip, (int)MathF.Max(1, 3 * f), MenuGold);
            MenuText(tag, chip, 12 * f, LobbyBackground, true, 0);
        }
    }

    // Each side's people by the ladder's player ids; null for a side not known yet, or when an id has no person.
    static JsonNode[]? Members(JsonNode? ids, JsonNode? people)
    {
        var list = Rows(ids).Select(id => people?[id.ToString()]).ToArray();
        return list.Length == 0 || list.Any(p => p == null) ? null : list!;
    }

    void BracketSide(string name, JsonNode[]? members, string winner, string side, Rectangle row, float f)
    {
        bool won = winner == side, lost = winner != "" && !won;
        float alpha = lost ? .45f : 1;
        Color color = (members == null ? BoothPlaceholder : won ? MenuGold : LobbyText) * alpha;
        int pad = (int)MathF.Round(7 * f), left = row.X + pad;
        int portrait = (int)MathF.Round(26 * f);
        if (members != null)
        {
            foreach (var person in members)
            {
                if (Texture($"portrait_{PortraitNumber(person):00}") is { } texture)
                {
                    int sideLength = Math.Min(texture.Width, texture.Height);
                    batch.Draw(texture, new Rectangle(left, row.Center.Y - portrait / 2, portrait, portrait),
                        new Rectangle((texture.Width - sideLength) / 2, (texture.Height - sideLength) / 2, sideLength, sideLength), Color.White * alpha);
                }
                left += portrait + (int)MathF.Round(2 * f);
            }
            left += (int)MathF.Round(4 * f);
        }
        int winWidth = 0;
        if (won)
        {
            string word = BracketWin;
            winWidth = (int)boldFonts.GetFont(13 * f * 1.2f).MeasureString(word).X + (int)(4 * f);
            MenuText(word, new(row.Right - pad - winWidth, row.Y, winWidth, row.Height), 13 * f, MenuGold, true, 1);
        }
        MenuText(name, new(left, row.Y + 1, Math.Max(1, row.Right - pad - winWidth - left), row.Height - 2), (members == null ? 12 : 15) * f, color, members != null);
    }

    // The shared bracket word (HostText.bracketWin, cpp/rules Words.cpp).
    static readonly Lazy<string> bracketWin = new(() =>
        (string?)EventRpc.Shared.Call(new JsonObject { ["op"] = "words", ["host"] = true }, CancellationToken.None).GetAwaiter().GetResult()["bracketWin"] ?? "WIN");
    static string BracketWin => bracketWin.Value;
}
