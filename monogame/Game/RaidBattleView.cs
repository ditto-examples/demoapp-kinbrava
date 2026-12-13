using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    Rectangle raidStage;
    int raidActionPage;

    void DrawRaid()
    {
        if (SeatedLobby && session is MeshSession lobby)
        {
            DrawRaidLobby(lobby);
            return;
        }
        var host = session as RaidTable;
        string wing = System.Text.Json.JsonNamingPolicy.SnakeCaseLower.ConvertName(phase?.Wing.ToString() ?? "");
        string backdrop = "background_" + (wing is "" or "unspecified" ? "crypt" : wing);
        if (host != null && !host.Playing)
        {
            DrawTableLobby(host, backdrop);
            return;
        }
        Header(phase?.RoomCount > 0 ? $"Raid · Room {phase.RoomIndex + 1} of {phase.RoomCount}" : "Raid table");
        if (raid == null)
        {
            MessagePanel(new(ContentLeft, 72, ContentWidth, 68), WaitText());
            return;
        }
        if (results != null && outcome.Length == 0)
        {
            DrawRoomResults(results, raid);
            return;
        }
        int x = ContentLeft, w = ContentWidth;
        bool sidebar = host != null && w >= 740;
        int sideWidth = sidebar ? Math.Clamp(w / 4, 208, 306) : 0;
        int left = x + (sidebar ? sideWidth + 12 : 0);
        int stageWidth = x + w - left;
        var drops = raid.Loot.Where(d => !d.Claimed).ToArray();
        int itemCount = host == null ? drops.Length + raid.Belt.Count + (raid.InterruptReady ? 1 : 0) : 0;
        int actionCount = itemCount + (phase?.Phase == Phase.Doors ? phase.Doors.Count : 0) + (prompt != null ? 1 : 0);
        int columns = Math.Max(2, stageWidth / 136);
        int partyCols = Math.Min(Math.Max(1, raid.Heroes.Count), Math.Max(2, stageWidth / 186));
        int partyRows = (raid.Heroes.Count + partyCols - 1) / partyCols;
        int partyH = Math.Clamp(menuHeight / 11, 48, 78);
        int bottom = host == null ? menuHeight - HandHeight - 6 : menuHeight - (sidebar ? 16 : 60);
        int partyTop = bottom - partyRows * (partyH + 4);
        int maxRows = Math.Clamp((partyTop - 180) / 39, 1, 2);
        bool multiplePages = actionCount > columns * maxRows;
        int capacity = Math.Max(1, columns * maxRows - (multiplePages ? 1 : 0));
        int pages = Math.Max(1, (actionCount + capacity - 1) / capacity);
        raidActionPage = Math.Min(raidActionPage, pages - 1);
        int firstAction = raidActionPage * capacity;
        int visibleCount = Math.Min(capacity, actionCount - firstAction);
        int rows = (visibleCount + (multiplePages ? 1 : 0) + columns - 1) / columns;
        int actionsTop = partyTop - rows * 39;
        raidStage = new(left, 68, stageWidth, Math.Max(40, actionsTop - 74));
        Art(backdrop, raidStage, true);
        if (session is MeshSession mesh)
            MenuText($"{mesh.LastRtt} ms", new(raidStage.Right - 80, raidStage.Y + 4, 70, 22), 13, Jade, true, 1);
        int cell = stageWidth / Math.Max(1, raid.Monsters.Count);
        for (int i = 0; i < raid.Monsters.Count; i++)
        {
            var m = raid.Monsters[i];
            int index = i;
            var box = new Rectangle(left + i * cell + 3, raidStage.Y + 12, cell - 6, raidStage.Height - 16);
            var art = new Rectangle(box.X, box.Y, box.Width, Math.Max(8, box.Height - 42));
            if (m.Id == boss.Monster)
            {
                var frame = boss.Frame(art, Environment.TickCount64, reducedFx);
                Art(frame.Sheet, frame.Destination, source: frame.Source);
            }
            else Art("monster_" + m.Id, art);
            int labelW = Math.Min(box.Width, 220);
            var tag = new Rectangle(box.Center.X - labelW / 2, box.Bottom - 42, labelW, 42);
            RoundedPanel(tag, 6, Ink * .91f);
            string detail = m.Frozen ? "Frozen" : m.Poisoned ? "Poison" : m.Marked ? "Marked" : m.Ability > 0 ? $"{catalog.Name(m.Ability)} · {m.AbilityMs / 1000f:0.0}s" : "";
            MenuText(catalog.Name(m.Id), new(tag.X + 3, tag.Y, labelW - 6, detail == "" ? 29 : 19), 15, MenuGold, true, 0);
            if (detail.Length > 0) MenuText(detail, new(tag.X + 3, tag.Y + 18, labelW - 6, 14), 11, LobbyText, false, 0);
            HealthBar(new(tag.X + 7, tag.Bottom - 9, labelW - 14, 6), m.HpPct, 100, Gold);
            targets.Add((box, index, false));
            buttons.Add((box, () => CastAt(index, false), catalog.Name(m.Id)));
        }
        for (int i = 0; i < raid.Heroes.Count; i++)
        {
            var h = raid.Heroes[i];
            int s = (int)h.Slot;
            int pw = stageWidth / partyCols;
            var box = new Rectangle(left + i % partyCols * pw, partyTop + i / partyCols * (partyH + 4), pw - 4, partyH);
            string cls = h.HeroClass.ToString(), name = s == slot && host == null ? profile.Name : string.IsNullOrEmpty(h.Name) ? cls : h.Name;
            string image = h.PortraitId > 0 ? $"portrait_{h.PortraitId:00}" : s == slot && host == null ? $"portrait_{profile.Portrait:00}" : "class_" + cls.ToLowerInvariant();
            string status = h.Away ? "Away" : h.DownMs > 0 ? $"Revive {Math.Ceiling(h.DownMs / 1000f)}s" : h.Shielded ? "Shield" : h.Guarded ? "Guard" : h.Taunting ? "Taunt" : h.Bot ? "Bot" : "";
            FighterCard(box, image, name, status, h.Hp, h.MaxHp, true);
            targets.Add((box, s, true));
            buttons.Add((box, () => CastAt(s, true), name));
        }
        int action = 0;
        void ActionButton(string title, Action press)
        {
            int width = stageWidth / columns;
            int index = action++ - firstAction;
            if (index < 0 || index >= capacity) return;
            Button(new(left + index % columns * width, actionsTop + index / columns * 39, width - 4, 36), title, press);
        }
        if (host == null)
        {
            if (raid.InterruptReady) ActionButton("Interrupt", () => selected = catalog.Interrupt);
            foreach (var drop in drops) ActionButton(catalog.Name(drop.ItemId), () => ClaimDrop(drop.LootId));
            foreach (uint item in raid.Belt) ActionButton(catalog.Name(item), () => selected = item);
            DrawHand(raid.Hand, raid.YourPowerTenths / 10f);
        }
        else
        {
            foreach (var aim in host.Reticles.Values)
            {
                int ax = left + (int)(aim.X * raidStage.Width), ay = raidStage.Y + (int)(aim.Y * raidStage.Height);
                Fill(new(ax - 9, ay - 1, 19, 3), Gold);
                Fill(new(ax - 1, ay - 9, 3, 19), Gold);
                MenuText(aim.Name + " · " + catalog.Name(aim.Card), new(Math.Clamp(ax - 70, left, raidStage.Right - 140), ay - 22, 140, 20), 13, MenuGold, true, 0);
            }
            if (sidebar)
            {
                MessagePanel(new(x, 68, sideWidth, 92), "RAID · " + host.Code, host.Difficulty.ToUpperInvariant());
                int y = 170;
                foreach (string name in host.Players)
                {
                    RecordRow(new(x, y, sideWidth, 42), name);
                    y += 48;
                }
            }
            Button(new(x, menuHeight - 56, sidebar ? sideWidth : w, 44), "End Raid", host.EndMatch);
        }
        if (phase?.Phase == Phase.Doors)
            for (int i = 0; i < phase.Doors.Count; i++)
            {
                uint door = (uint)i;
                ActionButton(phase.Doors[i].ToString(), () => session?.Send(new() { Slot = slot, Vote = new() { DoorIndex = door } }));
            }
        if (prompt is { } catchPrompt) ActionButton("Catch", () =>
        {
            float elapsed = (Environment.TickCount64 - catchStart) / (float)Math.Max(1u, catchPrompt.WindowMs);
            session?.Send(new() { Slot = slot, CatchResult = new() { CatchId = catchPrompt.CatchId, Success = true, Accuracy = Math.Clamp(1 - Math.Abs(2 * elapsed - 1), 0, 1) } });
            prompt = null;
        });
        if (multiplePages)
        {
            int cellWidth = stageWidth / columns;
            Button(new(left + visibleCount % columns * cellWidth, actionsTop + visibleCount / columns * 39, cellWidth - 4, 36),
                $"More · {raidActionPage + 1}/{pages}", () => raidActionPage = (raidActionPage + 1) % pages);
        }
        if (outcome.Length > 0) Result(outcome);
    }

    void ClaimDrop(uint id) => session?.Send(new() { Slot = slot, ItemClaim = new() { ItemId = id, TapTimeMs = Environment.TickCount64 } });

    void DrawTableLobby(RaidTable table, string backdrop)
    {
        int x = ContentLeft, w = ContentWidth, y = ContentTop;
        bool wide = w >= 740;
        int panel = wide ? Math.Clamp(w / 3, 270, 420) : w;
        var stage = wide ? new Rectangle(x + panel + 12, 66, w - panel - 12, menuHeight - 80) : new Rectangle(x, y, w, 146);
        Art(backdrop, stage, true);
        if (!wide) y = stage.Bottom + 10;
        MessagePanel(new(x, y, panel, 84), "JOIN CODE · " + table.Code, table.Status);
        y += 92;
        Button(new(x, y, panel, 42), "Difficulty · " + table.Difficulty, () => table.Difficulty = table.Difficulty switch { "easy" => "normal", "normal" => "hard", "hard" => "vote", _ => "easy" });
        y += 50;
        Button(new(x, y, panel, 42), table.Office ? "Ditto Office" : "Standard dungeon", () => table.Office = !table.Office);
        y += 54;
        foreach (string name in table.Players)
        {
            RecordRow(new(x, y, panel, 40), name);
            y += 46;
        }
        if (table.Players.Count < 4)
        {
            int i = 0, half = (panel - 6) / 2;
            foreach (var cls in Enum.GetValues<HeroClass>().Where(c => c != HeroClass.Unspecified))
            {
                Button(new(x + i % 2 * (half + 6), y + i / 2 * 45, half, 40), "+ " + cls, () => table.AddBot(cls));
                i++;
            }
            y += ((i + 1) / 2) * 45;
        }
        if (table.HasBot)
        {
            Button(new(x, y, panel, 42), "Remove last bot", table.RemoveBot);
            y += 50;
        }
        if (table.Players.Count > 0)
        {
            Button(new(x, y, panel, 48), "Start Raid", () =>
            {
                menuScroll = 0;
                table.StartMatch();
            }, true);
            y += 56;
        }
        FinishContent(y);
        ScrollHeader("Raid · Host");
    }

    void DrawRoomResults(RoomResults result, State state)
    {
        int x = ContentLeft, w = ContentWidth, y = ContentTop;
        MessagePanel(new(x, y, w, 90), "ROOM CLEARED", $"{result.RoomPoints} points · {result.Score} total");
        y += 104;
        foreach (var hero in result.Heroes)
        {
            var stats = hero.Room;
            if (stats == null) continue;
            var player = state.Heroes.FirstOrDefault(h => h.Slot == hero.Slot);
            RecordRow(new(x, y, w, 57), player?.Name is { Length: > 0 } name ? name : player?.HeroClass.ToString() ?? "Hero",
                $"{stats.Damage} damage · {stats.Healing} healing · {stats.Saves} saves");
            y += 64;
        }
        foreach (var drop in state.Loot)
        {
            if (drop.Claimed || session is RaidTable) RecordRow(new(x, y, w, 42), catalog.Name(drop.ItemId), drop.Claimed ? "Claimed" : "");
            else Button(new(x, y, w, 42), catalog.Name(drop.ItemId), () => ClaimDrop(drop.LootId));
            y += 48;
        }
        if (session is RaidTable host) Button(new(x, y, w, 48), "End Raid", host.EndMatch);
        else Button(new(x, y, w, 48), "Continue", () => session?.Send(new() { Slot = slot, ContinueRoom = new() { RoomIndex = result.RoomIndex } }), true);
        FinishContent(y + 48);
        ScrollHeader("Raid · Results");
    }
}
