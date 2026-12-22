using Microsoft.Xna.Framework;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    int headerButtonStart = -1;
    int ContentWidth => Math.Min(menuWidth - 32, 1120);
    int ContentLeft => (menuWidth - ContentWidth) / 2;
    int ContentTop => 70 - (int)menuScroll;
    bool Scrolls => PlayerMenuPage || page switch
    {
        Page.Arena => duel == null,
        Page.Tournament => duel == null && !FighterLocked,
        Page.Raid => results != null || phase?.Phase == Runeraid.V1.Phase.Results || session is RaidTable { Playing: false },
        Page.Booth => duel == null || Text((session as TournamentBooth)?.View, "phase") != "live",
        Page.Tutorial or Page.Leaderboard or Page.Claims or Page.Prizes => true,
        _ => false
    };
    bool ModalOpen => claim != null || shownCode.Length > 0 || staffAsk != null || correction.Length > 0 || (outcome.Length > 0 && page != Page.Raid);

    void FinishContent(int bottom)
    {
        SetScrollExtent(bottom + (int)menuScroll + 16);
    }

    void MessagePanel(Rectangle box, string title, string detail = "")
    {
        DrawFrame("message_frame", box, 35, 35, 29, 29, .34f, Color.White);
        int first = detail.Length == 0 ? box.Height : box.Height / 2;
        MenuText(title, new(box.X + 16, box.Y + 2, box.Width - 32, first - 2), 16, MenuGold, true);
        if (detail.Length > 0)
            MenuText(detail, new(box.X + 16, box.Y + first - 2, box.Width - 32, box.Height - first - 4), 14, LobbyText);
    }

    Rectangle Dialog(int width, int height)
    {
        buttons.Clear();
        targets.Clear();
        labels.Clear();
        headerButtonStart = -1;
        Fill(new(0, 0, menuWidth, menuHeight), Color.Black * .83f);
        width = Math.Min(width, menuWidth - 24);
        height = Math.Min(height, menuHeight - 24);
        var box = new Rectangle((menuWidth - width) / 2, (menuHeight - height) / 2, width, height);
        Fill(box, LobbyBackground);
        DrawFrame("message_frame", box, 35, 35, 29, 29, .46f, Color.White);
        return box;
    }

    void DialogActions(Rectangle box, string cancel, Action dismiss, string confirm, Action accept)
    {
        int w = (box.Width - 46) / 2;
        Button(new(box.X + 18, box.Bottom - 64, w, 44), cancel, dismiss);
        Button(new(box.Right - 18 - w, box.Bottom - 64, w, 44), confirm, accept, true);
    }

    void RecordRow(Rectangle box, string title, string detail = "")
    {
        RoundedPanel(box, 8, LobbyPanel);
        MenuText(title, new(box.X + 12, box.Y, box.Width - 24, detail == "" ? box.Height : box.Height / 2 + 4), 16, LobbyText, true);
        if (detail.Length > 0)
            MenuText(detail, new(box.X + 12, box.Center.Y, box.Width - 24, box.Height / 2), 13, MenuMuted);
    }

    void ScrollHeader(string title)
    {
        // Keep the full geometry for keyboard scrolling. The header owns pointer hits in its band.
        headerButtonStart = buttons.Count;
        Header(title);
    }
}
