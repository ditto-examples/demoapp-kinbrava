using System.Reflection;
using Microsoft.Xna.Framework;
using Microsoft.Xna.Framework.Graphics;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    // Layout and art match MainMenuView (Swift) and the MENU route in PlayerPage (Cocos).
    static readonly Color MenuGold = new(255, 214, 94), MenuMuted = new(186, 173, 209);
    // FontStash sizes the full ascent + descent. Pixelify Sans has 1200 vertical units per 1000-unit em.
    const float MenuTitleSize = 18 * 1.2f, DeviceCodeSize = 16 * 1.2f, CreditSize = 12 * 1.2f;
    static readonly string clientVersion = typeof(DesktopGame).Assembly.GetCustomAttributes<AssemblyMetadataAttribute>()
        .Single(attribute => attribute.Key == "ClientVersion").Value!;
    int menuWidth, menuHeight;
    float menuScroll, menuScrollLimit;

    [System.Runtime.InteropServices.LibraryImport("rrfx")]
    private static unsafe partial void rrfx_menu_frame(Color* source, Color* destination, double seconds);

    Color[]? castleArt, castlePixels;
    Texture2D? castleTexture;
    long castleTick = -1;

    unsafe void DrawCastle(Rectangle window)
    {
        if (Texture("background_menu") is not { } art) return;
        var image = art;
        if (!reducedFx && art.Width == 432 && art.Height == 576)
        {
            if (castleTexture == null)
            {
                castleArt = new Color[art.Width * art.Height];
                art.GetData(castleArt);
                castlePixels = new Color[castleArt.Length];
                castleTexture = new Texture2D(GraphicsDevice, art.Width, art.Height);
            }
            long tick = (long)(clock * 15);
            if (castleTick != tick)
            {
                fixed (Color* source = castleArt, destination = castlePixels)
                    rrfx_menu_frame(source, destination, clock);
                castleTexture.SetData(castlePixels!);
                castleTick = tick;
            }
            image = castleTexture;
        }
        // Aspect fill, keeping the sky visible on wide screens.
        float scale = Math.Max((float)window.Width / image.Width, (float)window.Height / image.Height);
        int w = Math.Max(1, (int)Math.Round(window.Width / scale));
        int h = Math.Max(1, (int)Math.Round(window.Height / scale));
        batch.Draw(image, window, new Rectangle((image.Width - w) / 2, 0, w, h), Color.White);
    }


    void SetViewportTransform()
    {
        var view = GraphicsDevice.Viewport;
        var bounds = Window.ClientBounds;
        clientToBuffer = new((float)Math.Max(1, view.Width) / Math.Max(1, bounds.Width),
            (float)Math.Max(1, view.Height) / Math.Max(1, bounds.Height));
        float systemScale = windowsHandle != 0 ? DesktopDisplay.DpiScale(windowsHandle) :
            OperatingSystem.IsLinux() && clientToBuffer.X < 1.1f ? DesktopDisplay.LinuxScale(Window.Handle) : 1f;
        float windowScale = WindowScale(bounds.Width, bounds.Height);
        float density = clientToBuffer.X * Math.Max(systemScale, windowScale);
        float minimumHeight = PlayerMenuPage ? 220 :
            page == Page.Tutorial && tutorial["fight"] != null && view.Width < view.Height * 1.5f ? 720 : 520;
        density = Math.Clamp(density, .01f, Math.Max(.01f, Math.Min(view.Width / 320f, view.Height / minimumHeight)));
        menuWidth = Math.Max(1, (int)MathF.Round(view.Width / density));
        menuHeight = Math.Max(1, (int)MathF.Round(view.Height / density));
        transform = Matrix.CreateScale(density);
    }

    // A large window gets more room, not larger controls: like the Swift Mac window, never above one point per point.
    internal static float WindowScale(int width, int height) => Math.Min(1f, Math.Min(width / 1180f, height / 820f));

    // PlayerLayout (PlayerView.swift): wide is at least 600 wide and not much taller than wide; tight is short for that shape.
    internal static bool WideLayout(int width, int height) => width >= 600 && width >= .85f * height;
    internal static bool TightLayout(int width, int height) => height < (WideLayout(width, height) ? 520 : 720);
    // MainMenuView.swift: the brand beside the menu only on a short window (a phone on its side); otherwise one centred column.
    internal static bool HomeSplits(int width, int height) => WideLayout(width, height) && TightLayout(width, height);

    void RevealMenuButton(int index)
    {
        var box = buttons[index].Box;
        var area = page == Page.Settings ? settingsViewport : new Rectangle(0, 0, menuWidth, menuHeight);
        if (headerButtonStart >= 0 && index >= headerButtonStart) return;
        int top = headerButtonStart >= 0 ? 56 : area.Top;
        int adjustment = Math.Min(0, box.Top - top - 8) + Math.Max(0, box.Bottom - area.Bottom + 8);
        menuScroll = Math.Clamp(menuScroll + adjustment, 0, menuScrollLimit);
    }

    void DrawHome()
    {
        var window = new Rectangle(0, 0, menuWidth, menuHeight);
        DrawCastle(window);
        batch.Draw(menuScrim, window, Color.White);

        const int rowCount = 7, footerHeight = 66;
        bool large = Math.Min(menuWidth, menuHeight) >= 600;
        int wordWidth = large ? 230 : 190;
        int wordHeight = (int)Math.Round(wordWidth * 197.0 / 525);
        int emblem = large ? 210 : TightLayout(menuWidth, menuHeight) ? 120 : 160;
        int trim = (int)Math.Round(emblem * .07);
        bool split = HomeSplits(menuWidth, menuHeight);
        int rowGap = split ? Math.Clamp((menuHeight - 24 - rowCount * 48) / (rowCount - 1), 4, 8) : 8;
        int rowHeight = split ? Math.Clamp((menuHeight - 24 - (rowCount - 1) * rowGap) / rowCount, 40, 56) : 56;
        int rowsHeight = rowCount * rowHeight + (rowCount - 1) * rowGap;
        if (split)
        {
            emblem = Math.Min(large ? 210 : 150, Math.Max(40, menuHeight - wordHeight - footerHeight - 26));
            trim = (int)Math.Round(emblem * .07);
        }
        int brandHeight = wordHeight + emblem - 2 * trim;
        int padding = split ? 8 : 16;
        int contentHeight = split ? rowsHeight + 8 : brandHeight + rowsHeight + footerHeight + 28;
        int available = menuHeight - 2 * padding;
        menuScrollLimit = Math.Max(0, contentHeight - available);
        menuScroll = Math.Clamp(menuScroll, 0, menuScrollLimit);
        int top = padding + Math.Max(0, (available - contentHeight) / 2) - (int)menuScroll;
        int columnWidth = split ? (menuWidth - 56) / 2 : menuWidth - 32;
        int brandX = split ? 16 + columnWidth / 2 : menuWidth / 2;
        int menuX = split ? menuWidth - brandX : brandX;
        int brandTop = split ? (menuHeight - brandHeight - 10 - footerHeight) / 2 : top;
        Art("wordmark-stacked", new(brandX - wordWidth / 2, brandTop + 3, wordWidth, wordHeight), tint: Ink);
        Art("wordmark-stacked", new(brandX - wordWidth / 2, brandTop, wordWidth, wordHeight));
        Art("emblem", new(brandX - emblem / 2, brandTop + wordHeight - trim, emblem, emblem));
        if (collectLabels)
            labels.Add(("Kinbrava Mesh", new(brandX - wordWidth / 2, brandTop, wordWidth, brandHeight)));
        int y = split ? top + 4 : top + brandHeight + 14;
        int buttonWidth = Math.Min(340, columnWidth);

        void Row(string title, string icon, Action? action)
        {
            var box = new Rectangle(menuX - buttonWidth / 2, y, buttonWidth, rowHeight);
            DrawMenuFrame(box);
            int iconSize = Math.Min(38, rowHeight - 10);
            Art(icon, new(box.X + 41 - iconSize / 2, box.Center.Y - iconSize / 2, iconSize, iconSize));
            Label(title, box.X + 72, y + (rowHeight - boldFonts.GetFont(MenuTitleSize).MeasureString(title).Y) / 2, MenuTitleSize, MenuGold, bold: true);
            if (action != null) buttons.Add((box, action, title));
            y += rowHeight + rowGap;
        }
        Row("TUTORIAL", "menu_demo", () => OpenTutorial(""));
        Row("RAID W/HOST", "mode_raid", () => OpenRaidJoin(profile.Code));
        Row("ARENA PVP", "mode_arena", () => Start(Page.Arena, () => new ArenaSession(profile)));
        Row("TOURNAMENT", "menu_tournament", () => EventPage(Page.Tournament, "tournament"));
        Row("LEADERBOARDS", "menu_leaderboards", () => EventPage(Page.Leaderboard, "leaderboard"));
        Row("SETTINGS", "cog", OpenSettings);
        Row("PRESENCE VIEWER", "presence", OpenPresence);

        int footerY = split ? brandTop + brandHeight + 10 : y - rowGap + 14;
        string device = $"DEVICE CODE · #{profile.DeviceId[..4].ToUpperInvariant()}";
        Label(device, brandX - boldFonts.GetFont(DeviceCodeSize).MeasureString(device).X / 2, footerY, DeviceCodeSize, MenuMuted, bold: true);
        const string credit = "Powered by";
        int width = (int)fonts.GetFont(CreditSize).MeasureString(credit).X;
        int start = brandX - (width + 8 + 66) / 2;
        Label(credit, start, footerY + 28, CreditSize);
        var logo = new Rectangle(start + width + 8, footerY + 28, 66, 18);
        Art("ditto-white", logo);
        if (collectLabels) labels.Add(("Ditto", logo));
        const float versionSize = 11 * 1.2f;
        Label(clientVersion, brandX - fonts.GetFont(versionSize).MeasureString(clientVersion).X / 2,
              footerY + 50, versionSize, MenuMuted);
    }

    void DrawMenuFrame(Rectangle box)
    {
        DrawFrame("button_frame", box, 28, 28, 24, 24, .4f, Color.White);
    }

    /// Checks only: every 9-slice frame drawn while this is not null.
    internal List<(string Id, Rectangle Box)>? framesDrawn;

    void DrawFrame(string id, Rectangle box, int left, int right, int top, int bottom, float scale, Color tint)
    {
        framesDrawn?.Add((id, box));
        if (Texture(id) is not { } frame) return;
        int capX(int cap) => Math.Min(box.Width / 2, (int)MathF.Round(cap * scale));
        int capY(int cap) => Math.Min(box.Height / 2, (int)MathF.Round(cap * scale));
        ReadOnlySpan<int> srcX = [0, left, frame.Width - right, frame.Width];
        ReadOnlySpan<int> srcY = [0, top, frame.Height - bottom, frame.Height];
        ReadOnlySpan<int> dstX = [box.Left, box.Left + capX(left), box.Right - capX(right), box.Right];
        ReadOnlySpan<int> dstY = [box.Top, box.Top + capY(top), box.Bottom - capY(bottom), box.Bottom];
        for (int row = 0; row < 3; row++)
            for (int col = 0; col < 3; col++)
                batch.Draw(frame,
                    new Rectangle(dstX[col], dstY[row], dstX[col + 1] - dstX[col], dstY[row + 1] - dstY[row]),
                    new Rectangle(srcX[col], srcY[row], srcX[col + 1] - srcX[col], srcY[row + 1] - srcY[row]), tint);
    }

    void OpenPresence()
    {
        Start(Page.Mesh, () => new MeshViewer(profile));
        field = ""; editing = true; ResetMesh();
    }
}
