using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    static readonly Color LobbyBackground = new(20, 15, 28), LobbyPanel = new(33, 26, 46),
        LobbyText = new(242, 235, 217), LobbyWarn = new(255, 122, 69);
    bool SeatedLobby => page == Page.Raid && session is MeshSession && (phase == null || phase.Phase == Phase.Lobby);
    bool PlayerMenuPage => page is Page.Home or Page.Join or Page.Hero or Page.Settings || SeatedLobby;
    bool CanJoinRaid => this.field.Length == 4 && profile.Heroes.Any(h => h.Id == profile.HeroId)
        && (menuMesh?.Ready == true || session is MeshSession mesh && (mesh.Stopped.IsCompleted || joinError.Length > 0));
    string returnCode = "", joinError = "";
    int shelfOffset, shelfLimit;
    Rectangle shelfViewport;

    void OpenRaidJoin(string code)
    {
        field = code; editing = true; page = Page.Join; focus = -1;
        menuScroll = menuScrollLimit = 0; joinError = "";
        shelfOffset = Math.Max(0, profile.Heroes.FindIndex(h => h.Id == profile.HeroId) * 146);
    }

    void ScrollPlayerPage(float delta)
    {
        if (!Scrolls || ModalOpen || delta == 0 || (page == Page.Settings && (clearPrompt || clearingPlayers != null || !settingsViewport.Contains(pointer)))) return;
        if ((page is Page.Join or Page.Arena or Page.Tournament) && shelfLimit > 0 && shelfViewport.Contains(pointer))
            shelfOffset = Math.Clamp(shelfOffset + (int)delta, 0, shelfLimit);
        else menuScroll = Math.Clamp(menuScroll + delta, 0, menuScrollLimit);
    }

    void SetScrollExtent(int height)
    {
        menuScrollLimit = Math.Max(0, height - menuHeight);
        menuScroll = Math.Clamp(menuScroll, 0, menuScrollLimit);
    }

    void MenuText(string value, Rectangle box, float points, Color color, bool bold = false, int align = -1)
    {
        var fontsToUse = bold ? boldFonts : fonts;
        float size = FontSizes.Snap(points * 1.2f);
        var measured = fontsToUse.GetFont(size).MeasureString(value);
        if (box.Width <= 0 || box.Height <= 0 || value.Length == 0) return;
        float fit = Math.Min(box.Width / Math.Max(1, measured.X), box.Height / Math.Max(1, measured.Y));
        if (fit < 1)
        {
            size = FontSizes.SnapDown(size * fit);
            measured = fontsToUse.GetFont(size).MeasureString(value);
        }
        float x = align == 0 ? box.Center.X - measured.X / 2 : align == 1 ? box.Right - measured.X : box.Left;
        Label(value, x, box.Center.Y - measured.Y / 2, size, color, bold);
    }

    void PixelAction(string title, Rectangle box, Action? action)
    {
        Color tint = action == null ? Color.White * .46f : Color.White;
        DrawFrame("button_frame", box, 28, 28, 24, 24, .4f, tint);
        MenuText(title, new(box.X + 10, box.Y, box.Width - 20, box.Height), box.Height >= 56 ? 20 : 16,
            action == null ? MenuGold * .46f : MenuGold, true, 0);
        if (action != null) buttons.Add((box, action, title));
    }

    void RoundedPanel(Rectangle box, int radius, Color color)
    {
        Fill(new(box.X, box.Y + radius, box.Width, box.Height - 2 * radius), color);
        for (int i = 0; i < radius; i++)
        {
            int inset = radius - (int)MathF.Round(MathF.Sqrt(radius * radius - MathF.Pow(radius - i - .5f, 2)));
            Fill(new(box.X + inset, box.Y + i, box.Width - 2 * inset, 1), color);
            Fill(new(box.X + inset, box.Bottom - i - 1, box.Width - 2 * inset, 1), color);
        }
    }

    // Swift PlayerView's accessibility label for the header chevron.
    const string BackName = "Back to the main screen";

    // The one way back on a top-level screen, as Swift PlayerView's header: a gold chevron in a 40×40 box, top left.
    Rectangle BackChevron(int x, int y, Action go, string name = BackName)
    {
        var back = new Rectangle(x, y, 40, 40);
        for (int i = 0; i < 10; i++)
        {
            Fill(new(back.X + 15 + i, y + 19 - i, 3, 3), MenuGold);
            Fill(new(back.X + 15 + i, y + 19 + i, 3, 3), MenuGold);
        }
        buttons.Add((back, () => { pressSound = "ui.back"; go(); }, name));
        return back;
    }

    void DrawRaidHeader(int y, int logoLeft, int rightInset, string title = "RAID · WITH A HOST")
    {
        const int titleSize = 16;
        int titleWidth = (int)MathF.Ceiling(boldFonts.GetFont(titleSize * 1.2f).MeasureString(title).X);
        int wordmarkLeft = logoLeft + 34;
        int wordmarkWidth = Math.Min(100, (menuWidth - titleWidth) / 2 - 8 - wordmarkLeft);
        Art("emblem", new(logoLeft, y + 2, 30, 36));
        int brandRight = logoLeft + 30;
        if (wordmarkWidth >= 60)
        {
            Art("wordmark-stacked", new(wordmarkLeft, y + 2, wordmarkWidth, 36));
            brandRight = wordmarkLeft + wordmarkWidth;
        }
        int inset = Math.Max(brandRight + 8, rightInset);
        MenuText(title, new(inset, y, menuWidth - 2 * inset, 40), titleSize, MenuGold, bold: true, align: 0);
    }

    void DrawJoin()
    {
        Fill(new(0, 0, menuWidth, menuHeight), LobbyBackground);
        bool split = menuWidth >= 600 && menuWidth >= .85f * menuHeight && menuHeight < 520;
        int pad = split ? 8 : 16, w = split ? (menuWidth - 48) / 2 : menuWidth - 32;
        var pending = session as MeshSession;
        string error = joinError.Length > 0 ? joinError : menuMesh?.Error ?? "";
        if (pending == null && !MeshSession.HasConfiguration) error = "Configure Ditto to join a host.";
        int cardHeight = error.Length > 0 ? 144 : 116;
        int shelfTop = pad + 52 + (split ? 0 : cardHeight + 12);
        SetScrollExtent(Math.Max(pad + 52 + cardHeight, shelfTop + (profile.Heroes.Count == 0 ? 102 : 249)) + pad);
        int y = pad - (int)menuScroll;
        // The header sits where every screen's does (Header: 8 from the top), whatever the page padding.
        int headerY = 8 - (int)menuScroll;
        var back = BackChevron(16, headerY, Home);
        DrawRaidHeader(headerY, logoLeft: back.Right + 8, rightInset: 16);
        int top = y + 52;
        var panel = new Rectangle(16, top, w, cardHeight);
        RoundedPanel(panel, 10, new(92, 80, 105));
        RoundedPanel(new(17, top + 1, w - 2, cardHeight - 2), 9, LobbyPanel);
        MenuText("HOST", new(28, top + 9, w - 24, 17), 12, MenuMuted, true);
        var code = new Rectangle(28, top + 32, w - 110, 44);
        MenuText(field.Length == 0 ? "CODE" : field, code, 32, field.Length == 0 ? new(88, 77, 97) : MenuGold, true);
        buttons.Add((code, () => { if (session != null) { string old = field; Home(); OpenRaidJoin(old); } editing = true; focus = -1; }, "Host code"));
        PixelAction("JOIN", new(panel.Right - 90, top + 31, 78, 46), CanJoinRaid ? Join : null);
        string phaseLine = pending?.Status ?? (menuMesh?.Ready == true || error.Length > 0 ? "Enter the code on the host screen." : "Starting Ditto…");
        MenuText(phaseLine, new(28, top + 83, w - 24, 22), 16, LobbyText);
        if (error.Length > 0) MenuText(error, new(28, top + 108, w - 24, 24), 15, LobbyWarn);
        DrawHeroShelf(split ? 32 + w : 16, shelfTop - (int)menuScroll, w);
    }

    void DrawHeroShelf(int x, int y, int w)
    {
        shelfViewport = new(x, y + 27, w, 185);
        shelfLimit = Math.Max(0, profile.Heroes.Count * 146 + 104 - w);
        shelfOffset = Math.Clamp(shelfOffset, 0, shelfLimit);
        if (profile.Heroes.Count == 0)
        {
            MenuText("Every adventure starts with a hero.", new(x, y, w, 22), 16, MenuMuted);
            var create = new Rectangle(x, y + 30, w, 62);
            DrawMenuFrame(create);
            const string title = "CREATE YOUR HERO";
            int textWidth = (int)boldFonts.GetFont(24).MeasureString(title).X;
            int start = create.Center.X - (textWidth + 26) / 2;
            for (int i = -7; i <= 7; i++)
                Fill(new(start + 8 - (7 - Math.Abs(i)) / 2, create.Center.Y + i, 1 + 2 * ((7 - Math.Abs(i)) / 2), 1), MenuGold);
            Fill(new(start + 16, create.Center.Y - 8, 3, 5), MenuGold);
            MenuText(title, new(start + 26, create.Y, textWidth + 1, create.Height), 20, MenuGold, true);
            buttons.Add((create, () => OpenBook(null), title));
            return;
        }
        MenuText("YOUR HEROES", new(x, y, w / 2, 24), 12, MenuMuted, true);
        var edit = new Rectangle(x + w / 2, y, w - w / 2, 24);
        MenuText("Edit " + profile.Name, edit, 12, MenuGold, true, 1);
        buttons.Add((edit, () => OpenBook(profile.Heroes.FirstOrDefault(h => h.Id == profile.HeroId)), "Edit " + profile.Name));
        // Clip the moving shelf, including its touch targets, to its own column.
        batch.End();
        var oldClip = GraphicsDevice.ScissorRectangle;
        float scale = transform.M11;
        var clip = new Rectangle((int)(x * scale), (int)(shelfViewport.Top * scale), (int)(w * scale), (int)(185 * scale));
        GraphicsDevice.ScissorRectangle = Rectangle.Intersect(GraphicsDevice.Viewport.Bounds, clip);
        batch.Begin(samplerState: SamplerState.PointClamp, rasterizerState: clipRasterizer, transformMatrix: transform);
        int left = x - shelfOffset;
        foreach (var hero in profile.Heroes)
        {
            var tile = new Rectangle(left, y + 36, 136, 168);
            bool selectedHero = hero.Id == profile.HeroId;
            if (tile.Intersects(shelfViewport))
            {
                DrawHeroTile(tile, hero.Name, hero.Class, hero.Portrait, selectedHero);
                buttons.Add((Rectangle.Intersect(tile, shelfViewport), () =>
                {
                    if (profile.HeroId == hero.Id) return;
                    var origin = page;
                    string code = field;
                    profile.SelectHero(hero); profile.SavePreferences(); StopMenuMesh();
                    ReturnToShelf(origin, code);
                },
                    hero.Name + ", " + hero.Class + (selectedHero ? ", playing" : "")));
            }
            left += 146;
        }
        var add = new Rectangle(left, y + 44, 104, 150);
        if (add.Intersects(shelfViewport))
        {
            for (int i = 4; i < add.Width - 4; i += 11)
            {
                Fill(new(left + i, add.Top, 6, 2), MenuGold * .6f);
                Fill(new(left + i, add.Bottom - 2, 6, 2), MenuGold * .6f);
            }
            for (int i = 4; i < add.Height - 4; i += 11)
            {
                Fill(new(left, add.Top + i, 2, 6), MenuGold * .6f);
                Fill(new(add.Right - 2, add.Top + i, 2, 6), MenuGold * .6f);
            }
            MenuText("+", new(left, add.Y + 32, 104, 42), 28, MenuGold, true, 0);
            MenuText("NEW\nHERO", new(left, add.Y + 77, 104, 38), 14, MenuGold, true, 0);
            buttons.Add((Rectangle.Intersect(add, shelfViewport), () => OpenBook(null), "Create a new hero"));
        }
        batch.End();
        GraphicsDevice.ScissorRectangle = oldClip;
        batch.Begin(samplerState: SamplerState.PointClamp, transformMatrix: transform);
        if (shelfLimit > 0)
        {
            int rowY = y + 212;
            if (shelfOffset > 0) PixelAction("‹", new(x, rowY, 44, 30), () => shelfOffset = Math.Max(0, shelfOffset - 146));
            if (shelfOffset < shelfLimit) PixelAction("›", new(x + w - 44, rowY, 44, 30), () => shelfOffset = Math.Min(shelfLimit, shelfOffset + 146));
        }
    }

    readonly RasterizerState clipRasterizer = new() { ScissorTestEnable = true, CullMode = CullMode.None };

    void DrawHeroTile(Rectangle box, string name, HeroClass cls, int portrait, bool playing)
    {
        DrawFrame("hero_card_frame", box, 42, 42, 51, 47, .5f, playing ? Color.White : Color.White * .8f);
        Face(portrait, new(box.Center.X - 32, box.Y + 24, 64, 64));
        MenuText(name, new(box.X + 12, box.Y + 92, box.Width - 24, 28), 15, playing ? MenuGold : LobbyText, true, 0);
        Art("class_" + cls.ToString().ToLowerInvariant(), new(box.X + 29, box.Y + 124, 18, 18));
        MenuText(cls.ToString(), new(box.X + 51, box.Y + 124, 68, 18), 12, MenuMuted);
        if (!playing) return;
        var badge = new Rectangle(box.Center.X - 30, box.Top - 5, 60, 17);
        RoundedPanel(badge, 8, MenuGold);
        MenuText("PLAYING", badge, 10, LobbyBackground, true, 0);
    }

    void Face(int id, Rectangle box)
    {
        string key = $"face-{id}";
        if (!textures.TryGetValue(key, out var face))
        {
            if (Texture($"portrait_{id:00}") is not { } source) return;
            int side = Math.Min(source.Width, source.Height);
            var pixels = new Color[side * side];
            source.GetData(0, new Rectangle((source.Width - side) / 2, (source.Height - side) / 2, side, side), pixels, 0, pixels.Length);
            float r = side / 2f;
            for (int row = 0; row < side; row++)
                for (int col = 0; col < side; col++)
                    if (MathF.Pow(row + .5f - r, 2) + MathF.Pow(col + .5f - r, 2) > r * r) pixels[row * side + col] = Color.Transparent;
            face = new(GraphicsDevice, side, side);
            face.SetData(pixels);
            textures[key] = face;
        }
        batch.Draw(face, box, Color.White);
    }
}
