using System.Text.Json.Nodes;
using Google.Protobuf;
using Runeraid.V1;
using static RuneRaid.SoundNative;

namespace RuneRaid;

// Raid sound moments on the desktop: thin C# faces on the shared C++ detectors (cpp/sfx, rrsfx.h), as Swift's
// RaidSound.swift. The host reads one rules event at a time (stateless, host bots included); a player feeds its own
// feedback messages and State to one rrsfx_raid_phone. Nothing here decides what makes a sound; moments go to
// SoundPlayer.Raid.

/// The host's moments for one drained rules event (Swift TableHost.hostSoundEvent).
internal static unsafe class RaidHostSounds
{
    static int Int(JsonObject e, string key) => (int)Math.Clamp(SafeJson.Long(e, key) ?? 0, int.MinValue, int.MaxValue);
    static byte Flag(JsonObject e, string key) => B(SafeJson.Bool(e, key) == true);

    /// The event's fields as rrsfx_host_event; a type with no moment is RRSFX_HOST type -1 (no moments).
    internal static HostEvent From(JsonObject e)
    {
        var h = new HostEvent { Type = rrsfx_host_type(SafeJson.String(e, "type")) };
        switch (h.Type)
        {
            case HostRoomStarted:
                h.RunStart = Flag(e, "runStart");
                h.Boss = B(SafeJson.String(e, "kind") == "boss");
                break;
            case HostCastLanded:
                h.Element = rrsfx_element_from(SafeJson.String(e, "element"));
                h.Attack = Flag(e, "attack");
                h.Weakness = Flag(e, "weaknessHit");
                h.Kills = Int(e, "kills");
                h.Heal = Flag(e, "heal");
                break;
            case HostMonsterDied:
                h.CauseCast = B(SafeJson.String(e, "cause") is "card" or "splash"); // a card or splash kill is in the cast's kills
                break;
            case HostAbilityLanded:
                h.Hits = (SafeJson.Field(e, "hits") as JsonArray)?.Count ?? 0; // 0: a heal or a fizzled charge, no hit sound
                break;
            case HostMonsterAttack:
                h.Damage = Int(e, "damage");
                h.ProtectedHit = B(SafeJson.Bool(e, "blocked") == true || SafeJson.Bool(e, "dodged") == true || SafeJson.Field(e, "guardId") != null);
                break;
            case HostHealed:
                h.Caught = B(SafeJson.String(e, "quality") is "CAUGHT" or "PERFECT");
                break;
        }
        return h;
    }

    internal static RaidCue[] Moments(in HostEvent e)
    {
        var buffer = stackalloc RaidCue[RaidMaxCues];
        int count = Math.Min(rrsfx_raid_host(e, buffer, RaidMaxCues), RaidMaxCues);
        return count <= 0 ? [] : new ReadOnlySpan<RaidCue>(buffer, count).ToArray();
    }
}

/// A player's own hero's moments (Swift RaidSoundFeed): owns one rrsfx_raid_phone. Not thread-safe: use from one thread.
internal sealed unsafe class RaidPhoneSounds : IDisposable
{
    nint phone = rrsfx_raid_phone_new() is var p && p != 0 ? p : throw new OutOfMemoryException("rrsfx_raid_phone_new");
    readonly RaidCue[] output = new RaidCue[RaidMaxCues];
    readonly int[] hp = new int[MaxMonsters];

    public void Reset() { if (phone != 0) rrsfx_raid_phone_reset(phone); }

    public void Dispose()
    {
        if (phone == 0) return;
        rrsfx_raid_phone_free(phone);
        phone = 0;
    }

    delegate int Call(RaidCue* output, int cap);

    RaidCue[] Run(Call call)
    {
        if (phone == 0) return [];
        int count;
        fixed (RaidCue* o = output) count = Math.Min(call(o, output.Length), output.Length);
        return count <= 0 ? [] : output.AsSpan(0, count).ToArray();
    }

    /// One message for me. A Welcome (a new host or the same one again) starts the detector over: its late-joiner rule
    /// only guards after a reset. `cardElement` maps a CastResult's cast id to its card's RRFX_ELEMENT_*; null (an
    /// interrupt, a potion, a cast this player didn't send) is no moment: the screen played its own cue.
    public RaidCue[] Feed(Envelope e, uint mySlot, ByteString myPlayerId, Func<uint, int?> cardElement, long now)
    {
        if (phone == 0) return [];
        switch (e.BodyCase)
        {
            case Envelope.BodyOneofCase.Welcome:
                Reset();
                return [];
            case Envelope.BodyOneofCase.CastResult:
                var r = e.CastResult;
                if (cardElement(r.CastId) is not int element) return [];
                return Run((o, cap) => rrsfx_raid_phone_cast(phone, (int)r.Outcome, element, B(r.Weakness), Clamp(r.Damage), Clamp(r.Kills), now, o, cap));
            case Envelope.BodyOneofCase.Hurt:
                var h = e.Hurt;
                bool guardTookIt = h.GuardSlot > 0 && h.GuardSlot - 1 != mySlot;
                bool protectedHit = h.Dodged || h.Blocked || guardTookIt;
                return Run((o, cap) => rrsfx_raid_phone_hurt(phone, Clamp(h.Damage), B(protectedHit), o, cap));
            case Envelope.BodyOneofCase.Targeted:
                return Run((o, cap) => rrsfx_raid_phone_targeted(phone, o, cap));
            case Envelope.BodyOneofCase.Healed:
                var heal = e.Healed;
                bool mine = heal.FromSlot == mySlot || heal.ToSlot == mySlot;
                return Run((o, cap) => rrsfx_raid_phone_healed(phone, B(mine), Clamp(heal.Amount), o, cap));
            case Envelope.BodyOneofCase.ItemAwarded:
                bool own = e.ItemAwarded.PlayerId == myPlayerId;
                return Run((o, cap) => rrsfx_raid_phone_item(phone, B(own), o, cap));
            case Envelope.BodyOneofCase.Phase:
                var p = e.Phase; // LOBBY resets the detector (the shared rule)
                return Run((o, cap) => rrsfx_raid_phone_phase(phone, (int)p.Phase, Clamp(p.RoomIndex), (int)p.RoomKind, (int)p.Outcome, o, cap));
            case Envelope.BodyOneofCase.RoomResults:
                var results = e.RoomResults;
                return Run((o, cap) => rrsfx_raid_phone_results(phone, Clamp(results.RoomIndex), o, cap));
            case Envelope.BodyOneofCase.State:
                var s = e.State;
                // My life from the hero whose slot is mine; 0 (unspecified) when absent, which is not a knock-out.
                int life = (int)(s.Heroes.FirstOrDefault(x => x.Slot == mySlot)?.Life ?? HeroLife.Unspecified);
                int monsters = Math.Min(s.Monsters.Count, MaxMonsters);
                for (int i = 0; i < monsters; i++) hp[i] = Clamp(s.Monsters[i].HpPct);
                return Run((o, cap) =>
                {
                    fixed (int* m = hp) return rrsfx_raid_phone_state(phone, B(s.Enraged), life, m, monsters, now, o, cap);
                });
            default:
                return [];
        }
    }

    static int Clamp(uint value) => (int)Math.Min(value, int.MaxValue);
}
