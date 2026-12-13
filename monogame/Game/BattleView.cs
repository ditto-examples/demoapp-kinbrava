using System.Runtime.InteropServices;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    readonly List<(Rectangle Box, int Slot, bool Hero)> targets = [];
    void CastAt(int index, bool hero)
    {
        if (selected == 0 || (session == null && events == null) || outcome.Length > 0) return;
        var e = new Envelope { Slot = slot };
        if (page is Page.Duel or Page.Arena or Page.Tournament)
            e.TourneyCast = new() { CardId = selected, CastId = ++castId, TargetSlot = (uint)index };
        else
            e.Cast = new()
            {
                CardId = selected,
                CastId = ++castId,
                Target = hero
                ? new Target { HeroSlot = (uint)index } : new Target { MonsterIndex = (uint)index }
            };
        if (events != null) { if (!spectating) events.Send(e); } else session!.Send(e);
        selected = 0;
    }

    void DrawHand(IEnumerable<uint> hand, float power)
    {
        var cards = hand.ToArray();
        Fill(new(0, 442, Width, 198), Ink);
        Label(selected == 0 ? "Choose a card" : $"{catalog.Name(selected)}   ·   Choose a target", 28, 451, 22, Gold);
        Label($"Power   {power:0.0}", 810, 451, 22, Jade);
        int w = Math.Min(217, (Width - 44) / Math.Max(cards.Length, 1));
        for (int i = 0; i < cards.Length; i++)
        {
            uint card = cards[i];
            var box = new Rectangle(24 + i * w, 490, w - 9, 129);
            Fill(box, selected == card ? Gold : Panel);
            Fill(new(box.X + 2, box.Y + 2, box.Width - 4, box.Height - 4), Ink);
            Art("card_" + catalog.Art(card), new(box.X + 5, box.Y + 5, box.Width - 10, 81), true);
            Fill(new(box.X + 5, box.Y + 5, 30, 27), Ink); Label(catalog.Cost(card).ToString(), box.X + 13, box.Y + 5, 19, Jade);
            Label(catalog.Name(card), box.X + 7, box.Bottom - 31, 18);
            buttons.Add((box, () => { selected = card; draggedCard = card; }, $"{catalog.Name(card)}, {catalog.Cost(card)} power"));
        }
    }

    void Fighter(Rectangle box, string image, string name, uint hp, uint max, Action click, bool ally, bool animated = false)
    {
        Fill(box, Panel * .92f);
        var artBox = new Rectangle(box.X + 4, box.Y + 4, box.Width - 8, box.Height - 52);
        if (animated)
        {
            var frame = boss.Frame(artBox, Environment.TickCount64, reducedFx);
            Art(frame.Sheet, frame.Destination, source: frame.Source);
        }
        else Art(image, artBox);
        Fill(new(box.X + 4, box.Bottom - 48, box.Width - 8, 44), Ink);
        Label(name, box.X + 10, box.Bottom - 44, 19, ally ? Jade : Gold);
        int width = box.Width - 20;
        Fill(new(box.X + 10, box.Bottom - 12, width, 5), Panel);
        Fill(new(box.X + 10, box.Bottom - 12, (int)(width * Math.Clamp(hp / (float)Math.Max(1u, max), 0, 1)), 5), ally ? Jade : Gold);
        buttons.Add((box, click, $"{name}, {hp} of {max} health"));
    }

    void DrawArena()
    {
        if (session is not ArenaSession arena) return;
        if (arena.Opponent is { } opponent && duel != null)
        {
            classes = [profile.ClassId, opponent.Class]; names = [profile.Name, opponent.Name]; portraits = [profile.Portrait, opponent.Portrait];
            DrawDuel(); return;
        }
        Header("Peer Arena");
        Label(arena.Status, 34, 95, 22, Gold);
        if (arena.MatchId.Length > 0) return;
        Button(new(34, 148, 370, 50), "Create a match", () => arena.Choose(""), true);
        var matches = arena.Listings; PageList(matches.Length, 6);
        int y = 221;
        foreach (var match in matches.Skip(listOffset).Take(6)) { Button(new(34, y, 700, 48), $"{match.Name}   ·   {match.Id}", () => arena.Choose(match.Id)); y += 55; }
    }

    void DrawDuel()
    {
        Art("background_arena_" + (session is ArenaSession arenaSession ? stages[(uint)arenaSession.Seed % stages.Length] : stageId), new(0, 0, Width, 450), true);
        Header(classes.Length == 4 ? "2v2 duel" : "1v1 duel");
        if (duel == null) { Label(WaitText(), 32, 92); return; }
        Label(TimeSpan.FromMilliseconds(duel.MsLeft).ToString(@"m\:ss"), 470, 87, 32, Gold);
        var hasRoster = events != null || session is ArenaSession or TournamentBooth;
        int owner = session is TournamentBooth || (events != null && spectating) ? -1 : (int)slot;
        heroTiles.Clear();
        for (int i = 0; i < duel.Heroes.Count; i++)
        {
            var h = duel.Heroes[i]; int s = (int)h.Slot;
            if (s >= classes.Length) continue;
            var box = duel.Heroes.Count == 2 ? new Rectangle(105 + i * 550, 155, 245, 240) : new Rectangle(32 + i * 246, 159, 220, 230);
            heroTiles.Add(box); targets.Add((box, s, true));
            Fighter(box, hasRoster && s < portraits.Length && portraits[s] > 0 ? $"portrait_{portraits[s]:00}" : s == owner ? $"portrait_{profile.Portrait:00}" : "class_" + classes[s],
                hasRoster && s < names.Length ? names[s] : s == 0 ? profile.Name : classes[s], h.Hp, h.MaxHp, () => CastAt(s, true), s / (classes.Length / 2) == Math.Max(0, owner) / (classes.Length / 2));
            var flags = new List<string>();
            if (h.KnockedOut) flags.Add("K.O.");
            if (h.Shielded) flags.Add("Shield");
            if (h.Guarded) flags.Add("Guard");
            if (h.Reflecting) flags.Add("Reflect");
            if (h.Poisoned) flags.Add("Poison");
            if (h.Marked) flags.Add("Marked");
            if (h.Glowing) flags.Add(h.Weakness);
            if (flags.Count > 0) Label(string.Join(" · ", flags), box.X + 7, box.Y + 5, 16, Gold);
        }
        fx.Layout(heroTiles, owner);
        if (session is not TournamentBooth && (events == null || !spectating)) DrawHand(duel.Hand, duel.PowerMilli / 1000f);
        fx.Draw(Primitive);
        if (incomingCard > 0) Label("Incoming   " + catalog.Name(incomingCard), 400, 399, 20, Gold);
        foreach (var a in duel.Aims.Where(a => a.CardId > 0 && a.TargetSlot < heroTiles.Count))
        {
            var badge = heroTiles[(int)a.TargetSlot]; Label(catalog.Name(a.CardId), badge.X, badge.Top - 23, 17, Gold);
        }
        if (outcome.Length > 0 && session is not TournamentBooth) Result(outcome);
    }

    string WaitText() => string.IsNullOrEmpty(session?.Status) ? "Starting game…" : session.Status;

    void DrawRaid()
    {
        if (SeatedLobby && session is MeshSession lobbyClient) { DrawRaidLobby(lobbyClient); return; }
        string stage = phase?.Wing.ToString() ?? "";
        stage = System.Text.Json.JsonNamingPolicy.SnakeCaseLower.ConvertName(stage);
        Art("background_" + (stage is "" or "unspecified" ? "crypt" : stage), new(0, 0, Width, 445), true);
        Header(phase?.RoomCount > 0 ? $"Raid   ·   Room {phase.RoomIndex + 1} of {phase.RoomCount}" : "Raid table");
        if (session is RaidTable table && !table.Playing)
        {
            Label($"Join code   {table.Code}", 40, 120, 38, Gold);
            Label(table.Status, 40, 186);
            int row = 246;
            foreach (var player in table.Players) { Label(player, 40, row); row += 38; }
            Button(new(460, 155, 340, 48), "Difficulty   " + table.Difficulty, () => table.Difficulty = table.Difficulty switch { "easy" => "normal", "normal" => "hard", "hard" => "vote", _ => "easy" });
            Button(new(460, 218, 340, 48), table.Office ? "Ditto Office" : "Standard dungeon", () => table.Office = !table.Office);
            if (table.Players.Count < 4)
            {
                int n = 0; foreach (var cls in Enum.GetValues<HeroClass>().Where(c => c != HeroClass.Unspecified))
                    Button(new(462 + (n % 2) * 185, 290 + (n++ / 2) * 46, 175, 40), "+ " + cls, () => table.AddBot(cls));
            }
            if (table.HasBot) Button(new(462, 397, 355, 40), "Remove last bot", table.RemoveBot);
            if (table.Players.Count > 0) Button(new(40, 486, 300, 52), "Start Raid", table.StartMatch, true);
            return;
        }
        if (raid == null)
        {
            Fill(new(24, 102, 970, 116), Ink * .96f); Label(WaitText(), 40, 126, 20);
            if (session is MeshSession && phase?.Phase == Phase.Lobby && !phase.DifficultySetByHost)
            {
                int x = 40; foreach (var d in new[] { Difficulty.Easy, Difficulty.Normal, Difficulty.Hard })
                {
                    Button(new(x, 230, 190, 44), d.ToString(), () => session.Send(new() { DifficultyVote = new() { Difficulty = d } })); x += 206;
                }
            }
            return;
        }
        if (results is { } roomResults && outcome.Length == 0)
        {
            DrawRoomResults(roomResults, raid);
            return;
        }
        if (session is MeshSession mesh) Label($"{mesh.LastRtt} ms", 780, 24, 19, Jade);
        int i = 0;
        foreach (var h in raid.Heroes)
        {
            int s = (int)h.Slot;
            targets.Add((new(25 + i * 238, 88, 223, 112), s, true));
            Fighter(new(25 + i++ * 238, 88, 223, 112), h.PortraitId > 0 ? $"portrait_{h.PortraitId:00}" : s == slot && session is not RaidTable ? $"portrait_{profile.Portrait:00}" : "class_" + h.HeroClass.ToString().ToLowerInvariant(),
                s == slot && session is not RaidTable ? profile.Name : string.IsNullOrEmpty(h.Name) ? h.HeroClass.ToString() : h.Name, h.Hp, h.MaxHp, () => CastAt(s, true), true);
            string status = h.Away ? "Away" : h.DownMs > 0 ? $"Revive {Math.Ceiling(h.DownMs / 1000f)}s" : h.Shielded ? "Shield" : h.Guarded ? "Guard" : h.Taunting ? "Taunt" : h.Bot ? "Bot" : "";
            if (status.Length > 0) Label(status, 31 + (i - 1) * 238, 91, 16, Gold);
        }
        int mw = Math.Min(211, 940 / Math.Max(1, raid.Monsters.Count));
        for (int m = 0; m < raid.Monsters.Count; m++)
        {
            var mon = raid.Monsters[m]; int target = m;
            targets.Add((new(32 + m * (mw + 5), 220, mw, 183), target, false));
            Fighter(new(32 + m * (mw + 5), 220, mw, 183), "monster_" + mon.Id, catalog.Name(mon.Id), mon.HpPct, 100, () => CastAt(target, false), false, mon.Id == boss.Monster);
            if (mon.Ability > 0) Label($"{catalog.Name(mon.Ability)}  {mon.AbilityMs / 1000f:0.0}s", 32 + m * (mw + 5), 196, 16, Gold);
            if (mon.Frozen || mon.Poisoned || mon.Marked) Label(mon.Frozen ? "Frozen" : mon.Poisoned ? "Poison" : "Marked", 38 + m * (mw + 5), 225, 16, Jade);
        }
        if (session is RaidTable host)
        {
            foreach (var aim in host.Reticles.Values)
            {
                int x = 28 + (int)(aim.X * (Width - 56)), yAim = 218 + (int)(aim.Y * 177);
                Fill(new(x - 9, yAim - 1, 19, 3), Gold);
                Fill(new(x - 1, yAim - 9, 3, 19), Gold);
                string text = $"{aim.Name} · {catalog.Name(aim.Card)}";
                float labelWidth = fonts.GetFont(16).MeasureString(text).X;
                Label(text, Math.Clamp(x + 12, 0f, Math.Max(0f, Width - labelWidth)), yAim - 19, 16, Gold);
            }
        }
        else DrawHand(raid.Hand, raid.YourPowerTenths / 10f);
        if (raid.InterruptReady)
            Button(new(782, 211, 202, 37), "Interrupt", () => { selected = catalog.Interrupt; }, true);
        int y = 252;
        foreach (var drop in raid.Loot.Where(d => !d.Claimed))
        {
            uint id = drop.LootId;
            Button(new(782, y, 222, 38), catalog.Name(drop.ItemId), () => session?.Send(new() { Slot = slot, ItemClaim = new() { ItemId = id, TapTimeMs = Environment.TickCount64 } }));
            y += 40;
        }
        foreach (uint item in raid.Belt)
        {
            Button(new(782, y, 222, 38), catalog.Name(item), () => selected = item);
            y += 40;
        }
        if (phase?.Phase == Phase.Doors)
        {
            for (int d = 0; d < phase.Doors.Count; d++)
            {
                uint door = (uint)d;
                Button(new(30 + d * 230, 376, 220, 44), phase.Doors[d].ToString(), () => session?.Send(new() { Slot = slot, Vote = new() { DoorIndex = door } }));
            }
        }
        if (prompt is { } catchPrompt)
            Button(new(350, 300, 322, 55), "Catch", () =>
            {
                float elapsed = (Environment.TickCount64 - catchStart) / (float)Math.Max(1u, catchPrompt.WindowMs);
                session?.Send(new() { Slot = slot, CatchResult = new() { CatchId = catchPrompt.CatchId, Success = true, Accuracy = Math.Clamp(1 - Math.Abs(2 * elapsed - 1), 0, 1) } });
                prompt = null;
            }, true);
        if (session is RaidTable booth && outcome.Length == 0)
            Button(new(790, 542, 196, 44), "End Raid", booth.EndMatch);
        if (outcome.Length > 0) Result(outcome);
    }

    void DrawRoomResults(RoomResults result, State state)
    {
        Fill(new(40, 88, 944, 524), Ink);
        Label("Room cleared", 72, 106, 35, Gold);
        Label($"{result.RoomPoints} points   ·   {result.Score} total", 72, 165);
        var scores = result.Heroes.FirstOrDefault(h => h.Slot == slot)?.Room;
        if (scores != null) Label($"{scores.Damage} damage   ·   {scores.Healing} healing   ·   {scores.Saves} saves", 72, 204, 18, Muted);
        for (int i = 0; i < state.Loot.Count; i++)
        {
            var drop = state.Loot[i];
            var box = new Rectangle(72 + i % 3 * 296, 252 + i / 3 * 53, 283, 46);
            var name = catalog.Name(drop.ItemId);
            if (drop.Claimed || session is RaidTable)
                Label(drop.Claimed ? $"{name} · Claimed" : name, box.X + 8, box.Y + 9, 20, Muted);
            else
                Button(box, name, () => session?.Send(new() { Slot = slot, ItemClaim = new() { ItemId = drop.LootId, TapTimeMs = Environment.TickCount64 } }));
        }
        if (session is RaidTable host) Button(new(72, 501, 320, 48), "End Raid", host.EndMatch);
        else Button(new(72, 501, 320, 48), "Continue", () => session?.Send(new() { Slot = slot, ContinueRoom = new() { RoomIndex = result.RoomIndex } }), true);
    }

    void Result(string title)
    {
        buttons.Clear();
        Fill(new(220, 180, 584, 230), Ink);
        Label(title, 260, 221, 36, Gold);
        if (session is RaidTable table) Button(new(260, 318, 500, 52), "Back to lobby", table.BackToLobby, true);
        else if (page == Page.Tournament) Button(new(260, 318, 500, 52), "Tournament ladder", DismissTournamentResult, true);
        else Button(new(260, 318, 500, 52), "Return to menu", Home, true);
    }

    void Primitive(DuelEffects.Drawable d)
    {
        var color = new Color((int)(d.Rgb >> 16) & 255, (int)(d.Rgb >> 8) & 255, (int)d.Rgb & 255) * Math.Clamp(d.Alpha / 255f, 0, 1);
        if (d.Shape == 2)
        {
            string text = Marshal.PtrToStringUTF8(d.Text) ?? "";
            Label(text, d.X - fonts.GetFont(Math.Max(8, (int)(d.TextSize * d.Scale))).MeasureString(text).X / 2, -d.Y,
                Math.Max(8, (int)(d.TextSize * d.Scale)), color);
            return;
        }
        int radius = Math.Clamp((int)Math.Ceiling(d.Radius), 1, 256);
        int inner = d.Shape == 1 ? Math.Max(0, radius - (int)Math.Ceiling(d.Thickness)) : 0;
        for (int y = -radius; y <= radius; y++)
        {
            int x = (int)Math.Sqrt(radius * radius - y * y);
            int hole = Math.Abs(y) < inner ? (int)Math.Sqrt(inner * inner - y * y) : 0;
            int cy = (int)-d.Y + y, cx = (int)d.X;
            if (hole == 0) Fill(new(cx - x, cy, 2 * x + 1, 1), color);
            else { Fill(new(cx - x, cy, x - hole + 1, 1), color); Fill(new(cx + hole, cy, x - hole + 1, 1), color); }
        }
    }
}
