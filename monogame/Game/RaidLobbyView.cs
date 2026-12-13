using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    void LeaveRaidLobby()
    {
        Home();
        OpenRaidJoin(profile.Code);
    }

    void DrawRaidLobby(MeshSession player)
    {
        Fill(new(0, 0, menuWidth, menuHeight), LobbyBackground);
        bool wide = menuWidth >= 600 && menuWidth >= .85f * menuHeight;
        int width = menuWidth - 32, col = wide ? (width - 16) / 2 : width;
        int extra = player.EventLabel.Length == 0 ? 0 : 24;
        bool office = phase?.SpecialRun == "ditto_office";
        int rosterY = 153 + extra + (office ? 82 : 0);
        SetScrollExtent(rosterY + (wide ? 346 : 619));
        int scroll = (int)menuScroll, y = 16 - scroll;
        Art("emblem", new(16, y + 2, 30, 36));
        Art("wordmark-stacked", new(50, y + 2, 100, 36));
        MenuText("RAID · WITH A HOST", new(158, y, menuWidth - 256, 40), 16, MenuGold, true);
        PixelAction("LEAVE", new(menuWidth - 91, y, 75, 40), LeaveRaidLobby);
        MenuText("LOBBY · TABLE " + profile.Code, new(16, y + 52, width, 30), 22, MenuGold, true);
        if (extra > 0) MenuText(player.EventLabel, new(16, y + 84, width, 24), 16, LobbyText, true);
        MenuText("Waiting for the host to start" + new string('.', (int)(clock * 2) % 4), new(16, y + 84 + extra, width, 23), 16, MenuMuted);
        if (office)
        {
            var banner = new Rectangle(16, y + 116 + extra, width, 76);
            RoundedPanel(banner, 10, LobbyPanel);
            MenuText("DITTO OFFICE", new(28, banner.Y + 8, width - 24, 30), 24, MenuGold, true);
            MenuText("The host opened the hidden level: Adam Fish, one room.", new(28, banner.Y + 40, width - 24, 22), 14, LobbyText);
        }
        int top = rosterY - scroll;
        var heroes = raid?.Heroes.OrderBy(h => h.Slot).ToArray() ?? [];
        MenuText($"ADVENTURERS · {heroes.Length}", new(16, top, col, 22), 12, MenuMuted, true);
        int gap = heroes.Length >= 4 ? 6 : 10, cols = Math.Max(3, heroes.Length);
        int card = (col - gap * (cols - 1)) / cols;
        for (int i = 0; i < heroes.Length; i++)
        {
            var hero = heroes[i];
            var box = new Rectangle(16 + i * (card + gap), top + 30, card, 145);
            DrawFrame("hero_card_frame", box, 42, 42, 51, 47, heroes.Length >= 4 ? .28f : .5f, Color.White);
            int size = Math.Min(card - 16, heroes.Length >= 4 ? 44 : 56);
            Face((int)hero.PortraitId, new(box.Center.X - size / 2, box.Y + 18, size, size));
            bool mine = hero.Slot == slot;
            if (mine) MenuText("YOU", new(box.X + 5, box.Y - 5, card - 10, 16), 11, MenuGold, true, 0);
            MenuText(hero.Name.Length == 0 ? hero.HeroClass.ToString() : hero.Name, new(box.X + 6, box.Y + 75, card - 12, 21), 14, mine ? MenuGold : LobbyText, true, 0);
            Art("class_" + hero.HeroClass.ToString().ToLowerInvariant(), new(box.Center.X - 9, box.Y + 96, 18, 18));
            MenuText(hero.Bot ? "BOT" : hero.Vote == Difficulty.Unspecified ? "NO VOTE" : hero.Vote.ToString().ToUpperInvariant(),
                new(box.X + 6, box.Y + 116, card - 12, 16), 10, MenuMuted, true, 0);
        }
        bool fixedDifficulty = phase?.DifficultySetByHost == true;
        int diffY = top + 188;
        MenuText(fixedDifficulty ? "DIFFICULTY · SET BY HOST" : "DIFFICULTY · VOTE", new(16, diffY, col, 24), 12, MenuMuted, true);
        int index = 0, cellWidth = (col - 16) / 3;
        foreach (var difficulty in new[] { Difficulty.Easy, Difficulty.Normal, Difficulty.Hard })
        {
            var box = new Rectangle(16 + index++ * (cellWidth + 8), diffY + 28, cellWidth, 70);
            bool picked = heroes.FirstOrDefault(h => h.Slot == slot)?.Vote == difficulty;
            RoundedPanel(box, 8, MenuGold * .65f);
            RoundedPanel(new(box.X + 2, box.Y + 2, box.Width - 4, box.Height - 4), 6, picked ? MenuGold : LobbyPanel);
            MenuText(difficulty.ToString().ToUpperInvariant(), new(box.X + 3, box.Y + 6, box.Width - 6, 24), 16, picked ? LobbyBackground : MenuGold, true, 0);
            MenuText($"{catalog.ReviveSeconds[difficulty]} s to revive", new(box.X + 3, box.Y + 30, box.Width - 6, 15), 10, picked ? LobbyBackground : MenuMuted, false, 0);
            int votes = heroes.Count(h => h.Vote == difficulty);
            MenuText($"{votes} {(votes == 1 ? "vote" : "votes")}", new(box.X + 3, box.Y + 47, box.Width - 6, 15), 10, picked ? LobbyBackground : LobbyText, true, 0);
            if (!fixedDifficulty) buttons.Add((box, () => player.Send(new() { DifficultyVote = new() { Difficulty = difficulty } }), difficulty.ToString()));
        }
        string choice = (phase?.Difficulty is null or Difficulty.Unspecified ? Difficulty.Normal : phase.Difficulty).ToString().ToUpperInvariant();
        MenuText(office ? "Ditto Office has its own numbers; the difficulty counts from the run after." : fixedDifficulty ?
            $"The host set this raid to {choice}; votes don't count." : $"The raid will be {choice}. Most votes wins; a tie goes to the easier.",
            new(16, diffY + 103, col, 26), 12, LobbyText);
        DrawHostConnection(wide ? 32 + col : 16, wide ? top : diffY + 143, col, player);
    }

    void DrawHostConnection(int x, int y, int width, MeshSession player)
    {
        MenuText("YOUR CONNECTION TO THE HOST", new(x, y, width, 22), 12, MenuMuted, true);
        RoundedPanel(new(x, y + 28, width, 219), 10, LobbyPanel);
        var samples = player.PingSamples;
        int last = samples.LastOrDefault();
        MenuText(samples.Length == 0 ? "—" : last.ToString(), new(x + 12, y + 32, 77, 55), 40, last < 60 ? Jade : last < 150 ? MenuGold : LobbyWarn, true);
        MenuText("ms", new(x + 90, y + 53, 28, 22), 16, MenuMuted, true);
        MenuText(player.HostRoute, new(x + 122, y + 41, width - 134, 23), 16, MenuGold, true, 1);
        MenuText(player.ControlOpen ? "connected" : "reconnecting…", new(x + 122, y + 66, width - 134, 18), 12, player.ControlOpen ? Jade : LobbyWarn, false, 1);
        var chart = new Rectangle(x + 12, y + 95, width - 24, 89);
        Fill(chart, Color.Black * .35f);
        int max = Math.Max(120, samples.Length == 0 ? 0 : samples.Max());
        int threshold = (int)(chart.Bottom - 2 - 100f * (chart.Height - 4) / max);
        for (int dx = 0; dx < chart.Width; dx += 8) Fill(new(chart.X + dx, threshold, Math.Min(4, chart.Width - dx), 1), MenuMuted);
        Vector2 At(int i) => new(chart.Left + i * chart.Width / 59f, chart.Bottom - 2 - samples[i] * (chart.Height - 4f) / max);
        for (int i = 1; i < samples.Length; i++)
        {
            var a = At(i - 1); var delta = At(i) - a;
            batch.Draw(pixel, a, null, MenuGold, MathF.Atan2(delta.Y, delta.X), Vector2.Zero,
                new Vector2(delta.Length(), 2), Microsoft.Xna.Framework.Graphics.SpriteEffects.None, 0);
        }
        MenuText("Ping to the host, last 60 seconds · dashed line = 100 ms", new(x + 12, y + 188, width - 24, 18), 12, MenuMuted);
        var recent = samples.TakeLast(20).ToArray();
        string jitter = recent.Length > 2 ? ((int)recent.Zip(recent.Skip(1), (a, b) => Math.Abs(a - b)).Average()).ToString() : "—";
        var ordered = samples.Order().ToArray();
        string median = ordered.Length > 0 ? ordered[ordered.Length / 2].ToString() : "—";
        string worst = ordered.Length > 0 ? ordered[^1].ToString() : "—";
        var stats = new[] { ("MEDIAN", median), ("WORST", worst), ("JITTER", jitter), ("MSG/S", player.MessagesPerSecond.ToString()) };
        int cell = (width - 24) / stats.Length;
        for (int i = 0; i < stats.Length; i++)
        {
            int left = x + 12 + i * cell;
            MenuText(stats[i].Item2, new(left, y + 209, cell, 17), 15, LobbyText, true, 0);
            MenuText(stats[i].Item1, new(left, y + 228, cell, 13), 9, MenuMuted, true, 0);
        }
    }
}
