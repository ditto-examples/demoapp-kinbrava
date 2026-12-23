using System.Globalization;
using Microsoft.Xna.Framework;
using Runeraid.V1;

namespace RuneRaid;

internal sealed partial class DesktopGame
{
    Rectangle raidStage;
    int raidActionPage;
    long resultsReceivedAt;
    string? raidQrCode;
    ZXing.Common.BitMatrix? raidQr;
    static readonly Lazy<System.Text.Json.Nodes.JsonNode> RaidText = new(() => GameRules.Call(new { op = "raidResultText" }));
    static readonly Lazy<double> CatchSweet = new(() => (double)GameRules.Call(new { op = "catchSweet" }));
    static string RaidLabel(string key) => (string)RaidText.Value[key]!;
    // Numbers arrive grouped by the shared rule ("8,202" on every locale, Swift NumberText.grouped).
    static string RaidLabel(string key, params object[] args) => string.Format(CultureInfo.InvariantCulture, RaidLabel(key), args);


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
            DrawRaidConfirm();
            return;
        }
        if (results != null || phase?.Phase == Phase.Results)
        {
            Header(phase?.RoomCount > 0 ? $"Raid · Room {phase.RoomIndex + 1} of {phase.RoomCount}" : "Raid table");
            DrawRoomResults(results, raid);
            DrawRaidConfirm();
            return;
        }
        if (raid == null)
        {
            Header("Raid table");
            MessagePanel(new(ContentLeft, 72, ContentWidth, 68), WaitText());
            return;
        }
        if (host == null)
        {
            DrawRaidFight(backdrop);
            return;
        }
        Header(phase?.RoomCount > 0 ? $"Raid · Room {phase.RoomIndex + 1} of {phase.RoomCount}" : "Raid table");
        int x = ContentLeft, w = ContentWidth;
        bool sidebar = host != null && w >= 740;
        int sideWidth = sidebar ? Math.Clamp(w / 4, 208, 306) : 0;
        int left = x + (sidebar ? sideWidth + 12 : 0);
        int stageWidth = x + w - left;
        var drops = raid.Loot.Where(d => !d.Claimed).ToArray();
        int itemCount = host == null ? drops.Length + raid.Belt.Count + (raid.InterruptReady ? 1 : 0) : 0;
        int actionCount = itemCount + (phase?.Phase == Phase.Doors ? phase.Doors.Count : 0);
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
        int catchHeight = prompt != null ? 48 : 0;
        raidStage = new(left, 68, stageWidth, Math.Max(40, actionsTop - 74 - catchHeight));
        Art(backdrop, raidStage, true);
        if (session is MeshSession mesh)
            MenuText($"{mesh.LastRtt} ms", new(raidStage.Right - 80, raidStage.Y + 4, 70, 22), 13, Jade, true, 1);
        int cell = stageWidth / Math.Max(1, raid.Monsters.Count);
        for (int i = 0; i < raid.Monsters.Count; i++)
        {
            var m = raid.Monsters[i];
            int index = i;
            var box = new Rectangle(left + i * cell + 3, raidStage.Y + 12, cell - 6, raidStage.Height - 16);
            var (detail, setups) = MonsterDetails(m, showAbility: true);
            int tagHeight = setups.Length > 0 ? 55 : 42;
            var art = new Rectangle(box.X, box.Y, box.Width, Math.Max(8, box.Height - tagHeight));
            if (m.Id == boss.Monster)
            {
                var frame = boss.Frame(art, Environment.TickCount64, reducedFx);
                Art(frame.Sheet, frame.Destination, source: frame.Source);
            }
            else Art("monster_" + m.Id, art);
            int labelW = Math.Min(box.Width, 220);
            var tag = new Rectangle(box.Center.X - labelW / 2, box.Bottom - tagHeight, labelW, tagHeight);
            RoundedPanel(tag, 6, Ink * .91f);
            MenuText(catalog.Name(m.Id), new(tag.X + 3, tag.Y, labelW - 6, detail == "" ? 29 : 19), 15, MenuGold, true, 0);
            if (detail.Length > 0) MenuText(detail, new(tag.X + 3, tag.Y + 18, labelW - 6, 14), 11, LobbyText, false, 0);
            if (setups.Length > 0) MenuText(setups, new(tag.X + 3, tag.Y + 31, labelW - 6, 14), 11, Jade, false, 0);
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
            FighterCard(box, image, name, WithProtection(status, h), h.Hp, h.MaxHp, true);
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
            Button(new(x, menuHeight - 56, sidebar ? sideWidth : w, 44), "End Raid", () => AskRaid("end"));
            DrawHostRoomLine(raidStage);
        }
        if (phase?.Phase == Phase.Doors)
            for (int i = 0; i < phase.Doors.Count; i++)
            {
                uint door = (uint)i;
                ActionButton(phase.Doors[i].ToString(), () => session?.Send(new() { Slot = slot, Vote = new() { DoorIndex = door } }));
            }
        if (prompt != null) DrawCatch(new(left, actionsTop - catchHeight, stageWidth, catchHeight - 4));
        if (multiplePages)
        {
            int cellWidth = stageWidth / columns;
            Button(new(left + visibleCount % columns * cellWidth, actionsTop + visibleCount / columns * 39, cellWidth - 4, 36),
                $"More · {raidActionPage + 1}/{pages}", () => raidActionPage = (raidActionPage + 1) % pages);
        }
        if (outcome.Length > 0) Result(outcome);
        DrawRaidConfirm();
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
        Button(new(x, y, panel, 42), "New code", () => AskRaid("code"));
        y += 50;
        Button(new(x, y, panel, 42), "Difficulty · " + table.Difficulty, () => table.Difficulty = table.Difficulty switch { "easy" => "normal", "normal" => "hard", "hard" => "vote", _ => "easy" });
        y += 50;
        Button(new(x, y, panel, 42), table.Office ? "Ditto Office" : "Standard dungeon", () => table.Office = !table.Office);
        y += 54;
        var skills = table.BotSkills;
        for (int seat = 0; seat < table.Players.Count; seat++)
        {
            RecordRow(new(x, y, panel, 40), table.Players[seat], seat < skills.Count && skills[seat].Length > 0 ? skills[seat].ToUpperInvariant() : "");
            y += 46;
        }
        if (table.Players.Count < 4)
        {
            Button(new(x, y, panel, 42), "Bot skill · " + raidBotSkill, () => raidBotSkill = raidBotSkill switch { "casual" => "good", "good" => "expert", _ => "casual" });
            y += 50;
            int i = 0, half = (panel - 6) / 2;
            foreach (var cls in Enum.GetValues<HeroClass>().Where(c => c != HeroClass.Unspecified))
            {
                Button(new(x + i % 2 * (half + 6), y + i / 2 * 45, half, 40), "+ " + cls, () => table.AddBot(cls, raidBotSkill));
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

    void AnswerCatch(uint id, long now)
    {
        if (prompt is not { } catchPrompt || catchPrompt.CatchId != id) return;
        prompt = null;
        double progress = (now - catchStart) / (double)Math.Max(1u, catchPrompt.WindowMs);
        var grade = GameRules.Call(new { op = "catchGrade", progress });
        session?.Send(new() { Slot = slot, CatchResult = new() {
            CatchId = id, Success = (bool)grade["success"]!, Accuracy = (float)grade["accuracy"]!
        } });
    }

    void DrawCatch(Rectangle box)
    {
        if (prompt is not { } pending) return;
        var healer = raid?.Heroes.FirstOrDefault(h => h.Slot == pending.FromSlot);
        string name = string.IsNullOrWhiteSpace(healer?.Name) ? healer?.HeroClass.ToString() ?? "Hero" : healer.Name;
        string label = RaidLabel("heal", name);
        Fill(box, LobbyBackground);
        DrawFrame("message_frame", box, 35, 35, 29, 29, .31f, Color.White);
        int split = box.Width / 2;
        MenuText(label, new(box.X + 12, box.Y, split - 16, box.Height), 16, Jade, true);
        var bar = new Rectangle(box.X + split, box.Center.Y - 5, box.Width - split - 16, 10);
        Fill(bar, LobbyPanel);
        int sweet = bar.X + (int)(CatchSweet.Value * bar.Width);
        Fill(new(sweet - bar.Width / 10, bar.Y, Math.Max(3, bar.Width / 5), bar.Height), Gold);
        double progress = Math.Clamp((Environment.TickCount64 - catchStart) / (double)Math.Max(1u, pending.WindowMs), 0, 1);
        int cursor = bar.X + (int)(progress * (bar.Width - 3));
        Fill(new(cursor, bar.Y - 3, 3, bar.Height + 6), Color.White);
        buttons.Add((box, () => AnswerCatch(pending.CatchId, Environment.TickCount64), label));
    }

    void DrawRoomResults(RoomResults? board, State? state)
    {
        int x = ContentLeft, w = ContentWidth, y = ContentTop;
        bool split = w >= 760;
        int tableWidth = split ? w * 3 / 5 : w;
        int right = split ? x + tableWidth + 16 : x;
        int actionsWidth = split ? w - tableWidth - 16 : w;
        int actionY = y;
        if (board != null)
        {
            MessagePanel(new(x, y, tableWidth, 76), board.LastRoom ? RaidLabel("victory") : RaidLabel("cleared", board.RoomIndex + 1, board.RoomCount),
                RaidLabel(board.LastRoom ? "finalScore" : "points", Grouped(board.RoomPoints), Grouped(board.Score)));
            y += 82;
            int readyWidth = board.LastRoom ? 0 : Math.Min(90, tableWidth / 6);
            int statWidth = (tableWidth - readyWidth) / 6, nameWidth = tableWidth - 3 * statWidth - readyWidth;
            void Row(string name, string damage, string healing, string saves, string status, bool heading)
            {
                int height = heading ? 28 : 40;
                var tint = heading ? MenuMuted : LobbyText;
                if (!heading) RoundedPanel(new(x, y, tableWidth, height), 6, LobbyPanel);
                MenuText(name, new(x + 8, y, nameWidth - 10, height), heading ? 12 : 15, tint, true);
                int c = x + nameWidth;
                foreach (var value in new[] { damage, healing, saves })
                {
                    MenuText(value, new(c + 1, y, statWidth - 5, height), heading ? 11 : 15, tint, false, 1);
                    c += statWidth;
                }
                if (status.Length > 0) MenuText(status, new(c + 2, y, readyWidth - 6, height), 11, MenuGold, true, 1);
                y += height + 4;
            }
            Row(RaidLabel("hero"), RaidLabel("damage"), RaidLabel("healing"), RaidLabel("saves"), "", true);
            foreach (var hero in board.Heroes)
            {
                var stats = (board.LastRoom ? hero.Run : hero.Room) ?? new HeroStats();
                var player = state?.Heroes.FirstOrDefault(h => h.Slot == hero.Slot);
                string name = string.IsNullOrWhiteSpace(player?.Name) ? player?.HeroClass.ToString() ?? "Hero" : player.Name;
                Row(name, Grouped(stats.Damage), Grouped(stats.Healing), Grouped(stats.Saves),
                    board.LastRoom ? "" : RaidLabel(hero.Away ? "away" : hero.Continued ? "ready" : "waiting"), false);
            }
            if (!split) actionY = y + 6;
            RecordRow(new(right, actionY, actionsWidth, 44), RaidLabel(board.LastRoom ? "runSummary" : "roomSummary",
                Clock(board.LastRoom ? board.RunMs : board.RoomMs), Grouped(board.LastRoom ? board.RunCombos : board.Combos)));
            actionY += 52;
            if (board.RoomKind == RoomKind.Treasure && !board.LastRoom && state != null)
                foreach (var drop in state.Loot)
                {
                    if (drop.Claimed || session is RaidTable)
                        RecordRow(new(right, actionY, actionsWidth, 42), catalog.Name(drop.ItemId), drop.Claimed ? RaidLabel("claimed") : "");
                    else Button(new(right, actionY, actionsWidth, 42), catalog.Name(drop.ItemId), () => ClaimDrop(drop.LootId));
                    actionY += 48;
                }
            if (!board.LastRoom && phase?.Phase != Phase.Results)
            {
                long remaining = Math.Max(0, board.MsLeft - (Environment.TickCount64 - resultsReceivedAt));
                RecordRow(new(right, actionY, actionsWidth, 40), RaidLabel("clock", board.Ready, board.Needed, (remaining + 999) / 1000));
                actionY += 46;
                if (session is RaidTable host)
                    Button(new(right, actionY, actionsWidth, 46), RaidLabel("next"), () => host.ContinueRoom(board.RoomIndex), true);
                else if (board.Heroes.Any(h => h.Slot == slot && (h.Continued || h.Away)))
                    RecordRow(new(right, actionY, actionsWidth, 46), RaidLabel("waitForOthers"));
                else Button(new(right, actionY, actionsWidth, 46), RaidLabel("next"),
                    () => session?.Send(new() { Slot = slot, ContinueRoom = new() { RoomIndex = board.RoomIndex } }), true);
                actionY += 54;
                if (session is RaidTable) { MenuText(RaidLabel("moveAll"), new(right, actionY, actionsWidth, 25), 12, MenuMuted, false, 0); actionY += 30; }
            }
        }
        else
        {
            MessagePanel(new(x, y, tableWidth, 80), outcome);
            y += 90;
            if (!split) actionY = y;
        }
        if (phase?.Phase == Phase.Results)
        {
            if (session is RaidTable table)
                Button(new(right, actionY, actionsWidth, 48), "Back to lobby", table.BackToLobby, true);
            else
            {
                if (session is MeshSession mesh && !profile.AutoPlay)
                {
                    if (mesh.ResultPrize is { } prize && prize.Prize.RunId == phase.RunId && prize.Prize.HeroId == profile.HeroId)
                    {
                        if (prize.Registered) actionY = DrawRaidPrize(prize, right, actionY, actionsWidth);
                        else
                        {
                            MessagePanel(new(right, actionY, actionsWidth, 52), RaidLabel("saving"));
                            actionY += 60;
                        }
                    }
                    MenuText(RaidLabel("waitForHost"), new(right, actionY, actionsWidth, 32), 14, MenuMuted, false, 0);
                    actionY += 40;
                }
                Button(new(right, actionY, actionsWidth, 48), RaidLabel("leave"), LeaveRaid);
            }
            actionY += 56;
        }
        FinishContent(Math.Max(y, actionY) + (prompt != null ? 58 : 0));
        ScrollHeader("Raid · Results");
        if (prompt != null) DrawCatch(new(x, menuHeight - 56, w, 48));
    }

    int DrawRaidPrize(RaidPrizeView prize, int x, int y, int width)
    {
        if (raidQrCode != prize.Prize.Code || raidQr == null)
        {
            raidQr = PrizeQr.Encode(prize.Prize.Code);
            raidQrCode = prize.Prize.Code;
        }
        int scale = Math.Max(1, Math.Min(170, width - 40) / raidQr.Width);
        int qrSize = raidQr.Width * scale;
        string claim = prize.Claim switch { "CLAIMED" => RaidLabel("claimed"), "CLAIMED_TWICE" => RaidLabel("claimedTwice"), _ => "" };
        int h = qrSize + 116 + (prize.Ranked ? 0 : 25) + (claim == "" ? 0 : 25);
        RoundedPanel(new(x, y, width, h), 9, LobbyPanel);
        MenuText(RaidLabel("save"), new(x + 8, y + 5, width - 16, 32), 17, MenuGold, true, 0);
        CodeImage(raidQr, x + (width - qrSize) / 2, y + 40, qrSize);
        int top = y + qrSize + 45;
        MenuText(prize.Prize.Code, new(x + 8, top, width - 16, 34), 22, LobbyText, true, 0);
        MenuText(RaidLabel("screenshot"), new(x + 8, top + 35, width - 16, 26), 13, MenuMuted, false, 0);
        if (!prize.Ranked) MenuText(RaidLabel("unranked"), new(x + 8, top + 61, width - 16, 24), 13, MenuGold, false, 0);
        if (claim != "") MenuText(claim, new(x + 8, y + h - 28, width - 16, 24), 13, Jade, true, 0);
        return y + h + 8;
    }
}
