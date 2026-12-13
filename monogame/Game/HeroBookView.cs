using System.Text.Json.Nodes;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    HeroProfile bookDraft = null!;
    bool newBook;
    string bookProblem = "";
    readonly Dictionary<int, string> faceNames = [];
    static readonly Color BookInk = new(59, 38, 23), BookFaded = new(107, 79, 51), BookBrass = new(184, 133, 31);

    void OpenBook(HeroProfile? hero)
    {
        returnCode = field;
        if (session != null) Home();
        newBook = hero == null;
        bookDraft = hero ?? new(Guid.NewGuid().ToString(), "", HeroClass.Warrior, Random.Shared.Next(1, 25));
        field = bookDraft.Name; editing = true; page = Page.Hero;
        bookProblem = ""; menuScroll = 0; focus = -1;
    }

    void CloseBook()
    {
        OpenRaidJoin(returnCode);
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
        int w = Math.Min(650, menuWidth - 16), x = (menuWidth - w) / 2;
        int margin = Math.Min(40, w / 8), body = w - 2 * margin, left = x + margin;
        int faceSize = Math.Min(52, (body - 32) / 5);
        int facesHeight = ((faceNames.Count + 4) / 5) * (faceSize + 8);
        int height = 449 + facesHeight + 155;
        SetScrollExtent(height + 24);
        int top = 12 - (int)menuScroll;
        var paper = new Rectangle(x, top, w, height);
        Fill(new(x + 12, top + 12, w - 24, height - 24), new(232, 212, 172));
        DrawFrame("spellbook_page", paper, 62, 62, 64, 64, 1, Color.White);
        MenuText(newBook ? "A NEW HERO" : "THE BOOK OF " + bookDraft.Name.ToUpperInvariant(),
            new(left, top + 44, body, 34), 24, BookInk, true, 0);
        MenuText("Write your name, choose your calling, and show your face.", new(left, top + 86, body, 24), 13, BookFaded, false, 0);
        void Section(string name, int y)
        {
            float labelWidth = boldFonts.GetFont(14.4f).MeasureString(name).X;
            Fill(new(left, y + 11, 14, 2), BookBrass);
            MenuText(name, new(left + 22, y, body - 22, 24), 12, BookBrass, true);
            int end = left + 30 + (int)labelWidth;
            if (end < left + body) Fill(new(end, y + 11, left + body - end, 2), BookBrass * .55f);
        }
        Section("NAME", top + 121);
        var nameBox = new Rectangle(left, top + 149, body, 38);
        MenuText(field.Length == 0 ? "your hero’s name" : field, nameBox, 26, field.Length == 0 ? BookFaded : BookInk, true);
        buttons.Add((nameBox, () => { editing = true; focus = -1; }, "Hero name"));
        Fill(new(left, nameBox.Bottom, body, 2), BookInk);
        MenuText(bookProblem.Length == 0 ? "Up to 12 letters. Everyone at the table sees it." : bookProblem,
            new(left, nameBox.Bottom + 3, body, 20), 12, bookProblem.Length == 0 ? BookFaded : Color.DarkRed);
        Section("CALLING", top + 220);
        int i = 0, half = (body - 10) / 2;
        foreach (var cls in catalog.Classes)
        {
            var tile = new Rectangle(left + (i % 2) * (half + 10), top + 251 + (i / 2) * 63, half, 54);
            bool chosen = cls.Id == bookDraft.Class;
            RoundedPanel(tile, 8, chosen ? BookBrass : BookFaded);
            int edge = chosen ? 3 : 1;
            RoundedPanel(new(tile.X + edge, tile.Y + edge, tile.Width - edge * 2, tile.Height - edge * 2),
                7, chosen ? new(220, 188, 133) : new(232, 212, 172));
            Art("class_" + cls.Id.ToString().ToLowerInvariant(), new(tile.X + 7, tile.Y + 5, 44, 44));
            MenuText(cls.Name, new(tile.X + 56, tile.Y + 6, half - 62, 22), 17, BookInk, true);
            MenuText(cls.Role, new(tile.X + 56, tile.Y + 29, half - 62, 18), 12, BookFaded);
            buttons.Add((tile, () => bookDraft = bookDraft with { Class = cls.Id }, cls.Name));
            i++;
        }
        Section("FACE · " + faceNames.GetValueOrDefault(bookDraft.Portrait, ""), top + 384);
        i = 0;
        foreach (var (id, name) in faceNames)
        {
            var tile = new Rectangle(left + (int)((i % 5 + .5f) * body / 5) - faceSize / 2,
                top + 415 + (i / 5) * (faceSize + 8), faceSize, faceSize);
            if (id == bookDraft.Portrait)
                RoundedPanel(new(tile.X - 3, tile.Y - 3, faceSize + 6, faceSize + 6), (faceSize + 6) / 2, BookBrass);
            Face(id, tile);
            buttons.Add((tile, () => bookDraft = bookDraft with { Portrait = id }, name));
            i++;
        }
        int bottom = top + 427 + facesHeight;
        PixelAction("SAVE", new(left, bottom, body, 56), SaveHero);
        bool canDelete = !newBook && profile.Heroes.Count > 1;
        PixelAction("CLOSE THE BOOK", new(left, bottom + 66, canDelete ? half : body, 48), CloseBook);
        if (canDelete)
            PixelAction("DELETE", new(left + half + 10, bottom + 66, half, 48), () =>
            {
                profile.Heroes.RemoveAll(h => h.Id == bookDraft.Id);
                if (profile.HeroId == bookDraft.Id) profile.SelectHero(profile.Heroes[0]);
                profile.SavePreferences(); StopMenuMesh(); CloseBook();
            });
    }
}
