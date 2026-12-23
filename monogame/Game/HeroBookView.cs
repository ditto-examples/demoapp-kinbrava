using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    HeroProfile bookDraft = null!;
    bool newBook;
    Page bookOrigin;
    string bookProblem = "";
    readonly Dictionary<int, string> faceNames = [];
    static readonly Color BookInk = new(59, 38, 23), BookFaded = new(107, 79, 51), BookBrass = new(184, 133, 31);

    void OpenBook(HeroProfile? hero)
    {
        bookOrigin = page;
        returnCode = field;
        Home();
        newBook = hero == null;
        bookDraft = hero ?? new(Guid.NewGuid().ToString(), "", HeroClass.Warrior, Random.Shared.Next(1, 29));
        field = bookDraft.Name; editing = true; page = Page.Hero;
        bookProblem = ""; menuScroll = 0; focus = -1;
    }

    void CloseBook()
    {
        ReturnToShelf(bookOrigin, returnCode);
    }

    void ReturnToShelf(Page origin, string code)
    {
        if (origin == Page.Arena) Start(Page.Arena, () => new ArenaSession(profile));
        else if (origin == Page.Tournament) EventPage(Page.Tournament, "tournament");
        else { Home(); OpenRaidJoin(code); }
    }

    void SaveHero()
    {
        string name = Profile.CleanName(field).TrimEnd();
        if (Profile.NameProblem(name) is { } reason) { bookProblem = reason; menuScroll = 0; focus = -1; return; }
        profile.SelectHero(bookDraft with { Name = name });
        profile.Save();
        StopMenuMesh();
        CloseBook();
    }

    void DrawHero()
    {
        Fill(new(0, 0, menuWidth, menuHeight), LobbyBackground);
        if (faceNames.Count == 0)
            foreach (var entry in JsonNode.Parse(File.ReadAllText(Path.Combine(assets, "portraits.json")))!["portraits"]!.AsArray())
                faceNames[(int)entry!["id"]!] = (string)entry["name"]!;
        bool spread = menuWidth >= 880 && menuWidth >= menuHeight;
        // Fit four rows of classes and five rows of portraits on a 640-point laptop.
        bool shortBook = spread && menuHeight < 760;
        int inset = shortBook ? 12 : Math.Clamp(menuWidth / 50, 8, 28);
        int w = Math.Min(menuWidth - 2 * inset, Math.Max(880, menuHeight * 2));
        int x = (menuWidth - w) / 2;
        int margin = Math.Clamp(w / 22, 26, 55), body = w - 2 * margin, left = x + margin;
        int gutter = spread ? Math.Clamp(body / 24, 28, 52) : 0;
        int details = spread ? (body - gutter) * 39 / 100 : body;
        int gallery = spread ? body - details - gutter : body;
        int galleryLeft = left + (spread ? details + gutter : 0);
        int columns = spread ? 6 : Math.Clamp((gallery + 8) / 78, 3, 6);
        int rows = (faceNames.Count + columns - 1) / columns;
        int cell = gallery / columns;
        int headingTop = shortBook ? 24 : 40, detailsTop = shortBook ? 104 : 130;
        int callingTop = detailsTop + (shortBook ? 100 : 109);
        int classColumns = details >= 280 ? 2 : 1;
        int classHeight = spread && !shortBook ? 68 : 54;
        int detailsEnd = callingTop + 32 + ((catalog.Classes.Count + classColumns - 1) / classColumns) * (classHeight + 10);
        int galleryTop = spread ? detailsTop : detailsEnd + 8;
        int firstFaceY = galleryTop + 34;
        int footerHeight = (spread ? 60 : 120) + 32;
        int gallerySpace = menuHeight - 2 * inset - firstFaceY - 16 - footerHeight;
        int faceSize = Math.Min(cell - 10, spread ? Math.Clamp(gallerySpace / rows - 10, 56, Math.Max(104, w / 18)) : 78);
        int stride = faceSize + 10;
        int controlsTop = Math.Max(detailsEnd, firstFaceY + rows * stride) + 16;
        bool canDelete = !newBook && profile.Heroes.Count > 1;
        int bookHeight = controlsTop + footerHeight;
        SetScrollExtent(bookHeight + 2 * inset);
        int top = Math.Max(inset, (menuHeight - bookHeight) / 2) - (int)menuScroll;
        var paper = new Rectangle(x, top, w, bookHeight);
        Fill(new(x + 12, top + 12, w - 24, bookHeight - 24), new(232, 212, 172));
        DrawFrame("spellbook_page", paper, 62, 62, 64, 64, 1, Color.White);
        MenuText(newBook ? "A NEW HERO" : "THE BOOK OF " + bookDraft.Name.ToUpperInvariant(),
            new(left, top + headingTop, body, 40), spread ? 32 : 26, BookInk, true, 0);
        MenuText("Write your name, choose your calling, and show your face.", new(left, top + headingTop + 43, body, 28), 15, BookFaded, false, 0);
        void Section(string name, int start, int width, int y)
        {
            float labelWidth = boldFonts.GetFont(16.8f).MeasureString(name).X;
            Fill(new(start, y + 11, 14, 2), BookBrass);
            MenuText(name, new(start + 22, y, width - 22, 24), 14, BookBrass, true);
            int end = start + 30 + (int)labelWidth;
            if (end < start + width) Fill(new(end, y + 11, start + width - end, 2), BookBrass * .55f);
        }
        Section("NAME", left, details, top + detailsTop);
        var nameBox = new Rectangle(left, top + detailsTop + 28, details, 38);
        MenuText(field.Length == 0 ? "your hero’s name" : field, nameBox, 26, field.Length == 0 ? BookFaded : BookInk, true);
        buttons.Add((nameBox, () => { editing = true; focus = -1; }, "Hero name"));
        Fill(new(left, nameBox.Bottom, details, 2), BookInk);
        MenuText(bookProblem.Length == 0 ? "Up to 12 letters. Everyone at the table sees it." : bookProblem,
            new(left, nameBox.Bottom + 3, details, 22), 14, bookProblem.Length == 0 ? BookFaded : Color.DarkRed);
        Section("CALLING", left, details, top + callingTop);
        int i = 0, classWidth = (details - (classColumns - 1) * 10) / classColumns;
        foreach (var cls in catalog.Classes)
        {
            var tile = new Rectangle(left + (i % classColumns) * (classWidth + 10), top + callingTop + 32 + (i / classColumns) * (classHeight + 10), classWidth, classHeight);
            bool chosen = cls.Id == bookDraft.Class;
            RoundedPanel(tile, 8, chosen ? BookBrass : BookFaded);
            int edge = chosen ? 3 : 1;
            RoundedPanel(new(tile.X + edge, tile.Y + edge, tile.Width - edge * 2, tile.Height - edge * 2),
                7, chosen ? new(220, 188, 133) : new(232, 212, 172));
            Art("class_" + cls.Id.ToString().ToLowerInvariant(), new(tile.X + 7, tile.Center.Y - 22, 44, 44));
            MenuText(cls.Name, new(tile.X + 56, tile.Center.Y - 22, classWidth - 62, 25), 19, BookInk, true);
            MenuText(cls.Role, new(tile.X + 56, tile.Center.Y + 4, classWidth - 62, 18), 14, BookFaded);
            buttons.Add((tile, () => bookDraft = bookDraft with { Class = cls.Id }, cls.Name));
            i++;
        }
        Section("FACE · " + faceNames.GetValueOrDefault(bookDraft.Portrait, ""), galleryLeft, gallery, top + galleryTop);
        i = 0;
        foreach (var (id, name) in faceNames)
        {
            var tile = new Rectangle(galleryLeft + (2 * (i % columns) + 1) * gallery / (2 * columns) - faceSize / 2,
                top + firstFaceY + (i / columns) * stride, faceSize, faceSize);
            if (id == bookDraft.Portrait)
                RoundedPanel(new(tile.X - 3, tile.Y - 3, faceSize + 6, faceSize + 6), (faceSize + 6) / 2, BookBrass);
            Face(id, tile);
            buttons.Add((tile, () => bookDraft = bookDraft with { Portrait = id }, name));
            i++;
        }
        int bottom = top + controlsTop;
        int count = canDelete ? 3 : 2;
        int actionWidth = spread ? (body - (count - 1) * 10) / count : body;
        PixelAction("SAVE", new(left, bottom, actionWidth, 52), SaveHero);
        int closeX = spread ? left + actionWidth + 10 : left;
        int closeY = spread ? bottom : bottom + 60;
        int closeWidth = !spread && canDelete ? (body - 10) / 2 : actionWidth;
        PixelAction("CLOSE THE BOOK", new(closeX, closeY, closeWidth, 52), CloseBook);
        if (canDelete)
            PixelAction("DELETE", new(closeX + closeWidth + 10, closeY, closeWidth, 52), () =>
            {
                profile.Heroes.RemoveAll(h => h.Id == bookDraft.Id);
                if (profile.HeroId == bookDraft.Id) profile.SelectHero(profile.Heroes[0]);
                profile.SavePreferences(); StopMenuMesh(); CloseBook();
            });
    }
}
