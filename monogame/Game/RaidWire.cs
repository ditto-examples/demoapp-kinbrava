using Google.Protobuf;
using System.Text.Json.Nodes;
using Runeraid.V1;

namespace RuneRaid;

// Project a native Raid room into the existing mobile protobuf messages. Every seat gets its own hand and belt.
internal sealed class RaidWire(RaidRoom room, string[] ids, Action<int,Envelope,long> send)
{
    uint stateTick;
    // Every drained rules event, before it is projected (the host's room sounds, RaidSession.RoomSounds).
    internal Action<JsonObject>? RoomEvent;
    readonly HashSet<uint> slams = GameBalance.Data["abilities"]!.AsArray()
        .Where(a => (string?)a!["kind"] == "slam").Select(a => (uint)a!["wireId"]!).ToHashSet();

    internal static uint Count(JsonNode? value) => (uint)Math.Clamp((long?)value ?? 0, 0, uint.MaxValue);
    static bool Flag(JsonNode? value) => (bool?)value ?? false;
    static JsonArray List(JsonNode? value) => value?.AsArray() ?? [];
    static T Kind<T>(JsonNode? value) where T : struct, Enum =>
        Enum.TryParse<T>(((string?)value)?.Replace("_", ""), true, out var kind) ? kind : default;
    int Seat(JsonNode? id) => Array.IndexOf(ids, (string?)id);
    static uint TimeLeft(JsonNode telegraph, long now) => (uint)Math.Clamp((long)telegraph["landsAtMs"]! - now, 0, uint.MaxValue);

    public void Handle(int slot, Envelope e, long now)
    {
        if ((uint)slot >= ids.Length) return;
        string id = ids[slot];
        if (e.Cast is { } c)
        {
            var target = c.Target;
            int monster = target?.KindCase == Target.KindOneofCase.MonsterIndex ? (int)target.MonsterIndex : -1;
            string? hero = target?.KindCase == Target.KindOneofCase.HeroSlot && target.HeroSlot < ids.Length ? ids[target.HeroSlot] : null;
            var r = room.Call(new { op = "cast", playerId = id, cardWireId = (int)c.CardId, nowMs = now, monsterIndex = monster, targetPlayerId = hero })!;
            CastResult result = new() { CastId = c.CastId, Outcome = Kind<CastOutcome>(r["status"]), Damage = Count(r["damage"]),
                Weakness = Flag(r["weaknessHit"]), Combo = Flag(r["combo"]), Kill = Flag(r["killed"]), Kills = Count(r["kills"]),
                CatchId = Count(r["catchId"]) };
            result.Combos.Add(List(r["combos"]).Select(Kind<Combo>));
            send(slot, new() { CastResult = result }, now);
        }
        else if (e.CatchResult is { } caught)
            room.Call(new { op = "catchResult", playerId = id, catchId = (int)caught.CatchId, success = caught.Success, accuracy = float.IsFinite(caught.Accuracy) ? (float?)caught.Accuracy : null, nowMs = now });
        else if (e.ItemClaim is { } item)
            room.Call(new { op = "claimLoot", playerId = id, lootId = (int)item.ItemId, nowMs = now });
        else if (e.ContinueRoom is { } ready)
            room.Call(new { op = "continueRoom", id, roomIndex = (int)ready.RoomIndex, nowMs = now });
        else return;
        Events(now);
    }

    public Envelope PhasePacket(JsonNode p) => new() { Phase = new() {
        Phase = Phase.Room, RoomIndex = Count(p["roomIndex"]), RoomCount = Count(p["roomCount"]),
        Wing = Kind<Wing>(p["wing"]), RoomKind = Kind<RoomKind>(p["kind"]), Difficulty = Kind<Difficulty>(p["difficulty"]),
        SpecialRun = Flag(p["dittoOffice"]) ? "ditto_office" : "" } };

    void Broadcast(Envelope e, long now)
    {
        for (int i = 0; i < ids.Length; ++i) send(i, e.Clone(), now);
    }

    JsonNode View(long now) => room.Call(new { op = "view", nowMs = now })!;
    public void States(long now)
    {
        var v = View(now);
        var state = new State { Tick = ++stateTick, Score = Count(v["score"]), RoomMsLeft = Count(v["roomMsLeft"]), Enraged = Flag(v["enraged"]) };
        foreach (var m in List(v["monsters"]).OfType<JsonObject>())
        {
            long hp = (long)m["hp"]!, max = (long)m["maxHp"]!;
            var t = m["telegraph"];
            state.Monsters.Add(new MonsterState { Id = Count(m["wireId"]), HpPct = hp <= 0 ? 0u : (uint)((hp * 100 + max - 1) / max),
                Glow = Flag(m["glowing"]) ? Kind<Element>(m["weakness"]) : Element.Unspecified, Frozen = Flag(m["frozen"]),
                Poisoned = Flag(m["poisoned"]), Marked = Flag(m["marked"]), Setups = (string?)m["setups"] ?? "", Boss = Flag(m["boss"]),
                Ability = Count(t?["abilityWireId"]), AbilityMs = t == null ? 0u : TimeLeft(t,now),
                AbilityWindupMs = t == null ? 0u : (uint)((long)t["landsAtMs"]! - (long)t["startMs"]!),
                AbilityTarget = (uint)(Seat(t?["targetId"]) + 1) });
        }
        var players = List(v["players"]).OfType<JsonObject>().ToArray();
        foreach (var p in players)
        {
            int slot = Seat(p["id"]);
            if (slot < 0) continue;
            state.Heroes.Add(new HeroState { Slot = (uint)slot, HeroClass = Kind<HeroClass>(p["classId"]), Hp = Count(p["hp"]),
                MaxHp = Count(p["maxHp"]), DownMs = Count(p["downMs"]), Shielded = Flag(p["blocking"]) || Flag(p["dodging"]),
                RegenTicks = Count(p["regenTicks"]), Ward = Count(p["ward"]),
                Guarded = p["guardedBy"] != null, Taunting = Flag(p["taunting"]), Life = Kind<HeroLife>(p["life"]),
                ReviveWindowMs = Count(p["reviveWindowMs"]), Away = Flag(p["away"]) });
        }
        foreach (var drop in List(v["loot"]).OfType<JsonObject>())
            state.Loot.Add(new LootDrop { LootId = Count(drop["lootId"]), ItemId = Count(drop["itemWireId"]),
                Claimed = drop["claimedBy"] != null, ClaimedBy = (uint)(Seat(drop["claimedBy"]) + 1) });
        foreach (var p in players)
        {
            int slot = Seat(p["id"]);
            if (slot < 0) continue;
            var own = state.Clone();
            own.YourPowerTenths = Count(p["powerMilli"]) / 100;
            own.Hand.Add(List(p["hand"]).Select(Count));
            own.Belt.Add(List(p["belt"]).Select(Count));
            own.InterruptReady = Flag(p["interruptReady"]);
            send(slot,new() { State = own },now);
        }
    }

    public void Events(long now)
    {
        var events = List(room.Call(new { op = "drainEvents" }));
        foreach (var e in events.OfType<JsonObject>())
        {
            RoomEvent?.Invoke(e);
            switch ((string?)e["type"])
            {
                case "MonsterAttack": Hurt(e, now, 0); break;
                case "AbilityLanded":
                    foreach (var hit in List(e["hits"]).OfType<JsonObject>()) Hurt(hit, now, Count(e["abilityWireId"]));
                    break;
                case "Healed":
                    int from = Seat(e["fromId"]), to = Seat(e["toId"]);
                    if (from < 0 || to < 0) break;
                    var healed = new Envelope { Healed = new Healed { FromSlot = (uint)from, ToSlot = (uint)to, Amount = Count(e["amount"]), Quality = Kind<CatchQuality>(e["quality"]) } };
                    send(from, healed, now);
                    if (from != to) send(to, healed.Clone(), now);
                    break;
                case "LootClaimed":
                    string player = (string)e["playerId"]!;
                    ByteString bytes;
                    try { bytes = ByteString.CopyFrom(Convert.FromHexString(player)); }
                    catch (FormatException) { bytes = ByteString.CopyFromUtf8(player); }
                    Broadcast(new() { ItemAwarded = new() { ItemId = Count(e["lootId"]), ItemType = Count(e["itemWireId"]), PlayerId = bytes } },now);
                    break;
                case "ResultsUpdated":
                    if (room.Call(new { op = "results", nowMs = now }) is { } r)
                        Broadcast(new() { RoomResults = Results(r) },now);
                    break;
                case "AbilityTelegraph": Targeted(e["telegraph"]!, now); break;
                case "CatchPrompt":
                    int recipient = Seat(e["toId"]);
                    if (recipient >= 0) send(recipient,new() { CatchPrompt = new() { CatchId = Count(e["catchId"]),
                        Kind = CatchKind.Heal, FromSlot = (uint)Seat(e["fromId"]), WindowMs = Count(e["windowMs"]) } },now);
                    break;
            }
        }
    }

    void Hurt(JsonNode ev, long now, uint ability)
    {
        int s = Seat(ev["targetId"]);
        if (s < 0) return;
        send(s, new() { Hurt = new Hurt { MonsterIndex = Count(ev["monsterIndex"]), Damage = Count(ev["damage"]),
            Blocked = Flag(ev["blocked"]), Dodged = Flag(ev["dodged"]), GuardSlot = (uint)(Seat(ev["guardId"]) + 1),
            KnockedDown = Flag(ev["knockedDown"]), Ability = ability } },now);
    }
    void Targeted(JsonNode t, long now)
    {
        uint ability = Count(t["abilityWireId"]);
        foreach (var p in List(View(now)["players"]).OfType<JsonObject>())
        {
            int s = Seat(p["id"]);
            if (s < 0 || (!slams.Contains(ability) && t["targetId"] != null && Seat(t["targetId"]) != s)) continue;
            var damage = room.Call(new { op = "abilityDamage", abilityWireId = (int)ability, targetMaxHp = (int)p["maxHp"]! });
            send(s, new() { Targeted = new() { MonsterIndex = Count(t["monsterIndex"]), MsUntilHit = TimeLeft(t,now), Damage = Count(damage) } },now);
        }
    }
    static HeroStats Stats(JsonNode? s) => new() { Damage = Count(s?["damage"]), Healing = Count(s?["healing"]), Saves = Count(s?["saves"]) };
    RoomResults Results(JsonNode r)
    {
        var result = new RoomResults { RoomIndex = Count(r["roomIndex"]), Wing = Kind<Wing>(r["wing"]), RoomKind = Kind<RoomKind>(r["kind"]),
            RoomCount = Count(r["roomCount"]), RoomPoints = Count(r["roomPoints"]), Score = Count(r["score"]), RoomMs = Count(r["roomMs"]),
            RunMs = Count(r["runMs"]), Combos = Count(r["combos"]), RunCombos = Count(r["runCombos"]), Ready = Count(r["ready"]),
            Needed = Count(r["needed"]), MsLeft = Count(r["msLeft"]), LastRoom = Flag(r["lastRoom"]) };
        foreach (var h in List(r["heroes"]).OfType<JsonObject>().OrderBy(h => Seat(h["id"])))
        {
            int s = Seat(h["id"]);
            if (s >= 0) result.Heroes.Add(new HeroResult { Slot = (uint)s, Room = Stats(h["room"]), Run = Stats(h["run"]),
                Continued = Flag(h["continued"]), Away = Flag(h["away"]) });
        }
        return result;
    }
}
