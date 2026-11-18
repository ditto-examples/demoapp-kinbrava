import Foundation
import RRProto

/// One Envelope per message body, every field set to a non-default value, plus edge cases.
/// Adding a message to messages.proto? Add a fixture here; the Kotlin test fails until
/// every Envelope body field has at least one fixture.
enum Fixtures {
    static let playerA = Data((0..<16).map { UInt8($0 * 17 & 0xFF) })  // 16-byte player id
    static let playerB = Data((0..<16).map { UInt8(0xF0 - $0) })

    static func envelope(seq: UInt32, slot: UInt32 = 0, _ body: RREnvelope.OneOf_Body) -> RREnvelope {
        var e = RREnvelope()
        e.seq = seq
        e.slot = slot
        e.body = body
        return e
    }

    static var all: [(name: String, envelope: RREnvelope)] {
        var list: [(String, RREnvelope)] = []
        func add(_ name: String, _ e: RREnvelope) { list.append((name, e)) }

        // ---------- Raid, phone -> host ----------
        add("Hello", envelope(seq: 1, slot: 2, .hello(.with {
            $0.playerID = playerA; $0.heroClass = .mage; $0.protocolVersion = 1; $0.portraitID = 3
        })))
        add("Cast", envelope(seq: 42, slot: 1, .cast(.with {
            $0.castID = 7; $0.cardID = 104; $0.target = .with { $0.monsterIndex = 2 }
        })))
        add("Cast_HeroTarget", envelope(seq: 43, slot: 1, .cast(.with {   // other Target oneof case
            $0.castID = 8; $0.cardID = 301; $0.target = .with { $0.heroSlot = 3 }
        })))
        add("Vote", envelope(seq: 9, slot: 3, .vote(.with { $0.doorIndex = 2 })))
        add("Ping", envelope(seq: 4_294_967_295, slot: 0, .ping(.with { $0.clientTimeMs = 123_456_789 })))  // max uint32 seq
        add("Aim", envelope(seq: 1000, slot: 2, .aim(.with { $0.cardID = 104; $0.x = 0.25; $0.y = 0.875 })))
        add("DoorHover", envelope(seq: 11, slot: 1, .doorHover(.with { $0.doorIndex = 1 })))
        add("DoorHover_Zero", envelope(seq: 12, slot: 1, .doorHover(.with { $0.doorIndex = 0 })))  // optional set to 0: must stay "set"
        add("DoorHover_Unset", envelope(seq: 13, slot: 1, .doorHover(RRDoorHover())))           // optional unset: "not hovering"
        add("CatchResult", envelope(seq: 21, slot: 3, .catchResult(.with {
            $0.catchID = 5; $0.success = true; $0.accuracy = 0.75
        })))

        // ---------- Raid, host -> phone ----------
        add("Welcome", envelope(seq: 1, .welcome(.with { $0.slot = 3; $0.playerCount = 4 })))
        add("CastResult", envelope(seq: 43, .castResult(.with {
            $0.castID = 7; $0.outcome = .ok; $0.damage = 36; $0.weakness = true; $0.combo = true; $0.kill = true
            $0.combos = [.shatter, .steamBurst, .toxicFlare, .judgment]; $0.kills = 2; $0.catchID = 9
        })))
        add("Targeted", envelope(seq: 44, .targeted(.with { $0.monsterIndex = 1; $0.msUntilHit = 1500; $0.damage = 12 })))
        add("PhaseChange", envelope(seq: 45, .phase(.with {
            $0.phase = .doors; $0.roomIndex = 4; $0.wing = .frozenLibrary; $0.doors = [.elite, .treasure, .mystery]
            $0.roomKind = .treasure
        })))
        add("Pong", envelope(seq: 46, .pong(.with { $0.clientTimeMs = 123_456_789 })))
        add("State", envelope(seq: 300, slot: 2, .state(.with {
            $0.tick = 9001
            $0.monsters = [
                .with { $0.id = 1; $0.hpPct = 64; $0.glow = .fire; $0.frozen = true; $0.poisoned = false; $0.marked = true },
                .with { $0.id = 2; $0.hpPct = 100; $0.glow = .holy; $0.poisoned = true },
            ]
            $0.heroHpPct = [100, 75, 0, 33]
            $0.yourPowerTenths = 37
            $0.hand = [101, 102, 205, 310]
            $0.heroes = [
                .with { $0.slot = 0; $0.heroClass = .cleric; $0.portraitID = 2; $0.hp = 74; $0.maxHp = 100
                        $0.downMs = 0; $0.shielded = true; $0.guarded = true; $0.taunting = true; $0.name = "Freya" },
                .with { $0.slot = 3; $0.heroClass = .rogue; $0.portraitID = 4; $0.hp = 0; $0.maxHp = 90; $0.downMs = 6500 },
            ]
            $0.loot = [.with { $0.lootID = 3; $0.itemID = 601; $0.claimed = true }, .with { $0.lootID = 4; $0.itemID = 602 }]
            $0.score = 1375
        })))
        add("Hurt", envelope(seq: 48, .hurt(.with {
            $0.monsterIndex = 2; $0.damage = 14; $0.blocked = true; $0.dodged = true; $0.guardSlot = 1; $0.knockedDown = true
        })))
        add("Healed", envelope(seq: 49, .healed(.with { $0.fromSlot = 1; $0.toSlot = 2; $0.amount = 36; $0.quality = .perfect })))
        add("CatchPrompt", envelope(seq: 47, .catchPrompt(.with {
            $0.catchID = 5; $0.kind = .diveBehind; $0.fromSlot = 1; $0.windowMs = 1000
        })))

        // ---------- Arena, phone <-> phone ----------
        add("ArenaHello", envelope(seq: 1, .arenaHello(.with {
            $0.playerID = playerB; $0.heroClass = .rogue; $0.team = 2; $0.matchID = "arena-⚔️-01"
            $0.protocolVersion = 1; $0.portraitID = 2; $0.format = .arenaFormat1V1
        })))
        add("ArenaState", envelope(seq: 77, .arenaState(.with {
            $0.hp = 41; $0.maxHp = 60; $0.powerTenths = 25; $0.glow = .poison; $0.shielded = true
            $0.knockedOut = true; $0.stunned = true; $0.stunImmune = true; $0.stunCharges = 2
        })))
        add("ArenaAim", envelope(seq: 78, .arenaAim(.with { $0.cardID = 210; $0.progress = 0.5 })))
        add("ArenaCast", envelope(seq: 79, .arenaCast(.with { $0.castID = 12; $0.cardID = 210; $0.multiplier = 1.5 })))
        add("ArenaHit", envelope(seq: 80, .arenaHit(.with {
            $0.castID = 12; $0.hpChange = -18; $0.weakness = true; $0.blocked = true; $0.knockedOut = true; $0.reflected = 9  // negative sint32
        })))
        add("ArenaKo", envelope(seq: 81, .arenaKo(.with { $0.knockedOutBy = playerA })))

        // ---------- Items ----------
        add("ItemClaim", envelope(seq: 90, .itemClaim(.with { $0.itemID = 6; $0.tapTimeMs = 1_731_800_000_123 })))  // > 2^32
        add("ItemClaim_Negative", envelope(seq: 91, .itemClaim(.with { $0.itemID = 7; $0.tapTimeMs = -2_500 })))  // negative sint64
        add("ItemAwarded", envelope(seq: 92, .itemAwarded(.with { $0.itemID = 6; $0.playerID = playerB; $0.itemType = 3 })))

        // ---------- Arena stuns ----------
        add("ArenaStun", envelope(seq: 93, .arenaStun(.with { $0.stunID = 4; $0.fromClass = .warrior; $0.durationMs = 1200 })))
        add("ArenaStunResult", envelope(seq: 94, .arenaStunResult(.with {
            $0.stunID = 4; $0.landed = true; $0.blocked = true; $0.immune = true
        })))

        // ---------- Demo control ----------
        add("SetTransports", envelope(seq: 95, .setTransports(.with { $0.mode = .bluetooth })))
        return list
    }
}
