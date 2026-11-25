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
            $0.heroID = "5D3C9A1E-7B2F-4C8A-9E61-0F4B2D7A8C35"
            $0.codeHash = "043bbb05c1d2e3f4a5b6c7d8e9f00112233445566778899aabbccddeeff409c"; $0.botMode = true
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
        add("ContinueRoom", envelope(seq: 23, slot: 2, .continueRoom(.with { $0.roomIndex = 2 })))

        // ---------- Raid, host -> phone ----------
        add("Welcome", envelope(seq: 1, .welcome(.with { $0.slot = 3; $0.playerCount = 4 })))
        add("CastResult", envelope(seq: 43, .castResult(.with {
            $0.castID = 7; $0.outcome = .ok; $0.damage = 36; $0.weakness = true; $0.combo = true; $0.kill = true
            $0.combos = [.shatter, .steamBurst, .toxicFlare, .judgment]; $0.kills = 2; $0.catchID = 9
        })))
        add("Targeted", envelope(seq: 44, .targeted(.with { $0.monsterIndex = 1; $0.msUntilHit = 1500; $0.damage = 12 })))
        add("PhaseChange", envelope(seq: 45, .phase(.with {
            $0.phase = .doors; $0.roomIndex = 4; $0.wing = .frozenLibrary; $0.doors = [.elite, .treasure, .mystery]
            $0.roomKind = .boss
            $0.difficulty = .hard; $0.outcome = .victory; $0.roomsCleared = 3; $0.score = 2150; $0.roomCount = 5; $0.difficultySetByHost = true
            $0.runID = "run-7f3a-0001"; $0.specialRun = "ditto_office"
        })))
        add("PhaseChange_Castle", envelope(seq: 51, .phase(.with {
            $0.phase = .room; $0.roomIndex = 2; $0.wing = .castleThroneRoom; $0.roomKind = .boss
            $0.difficulty = .easy; $0.roomCount = 3
        })))
        add("PhaseChange_LavaThrone", envelope(seq: 52, .phase(.with {
            $0.phase = .room; $0.roomIndex = 4; $0.wing = .lavaThrone; $0.roomKind = .boss
            $0.difficulty = .hard; $0.roomCount = 5
        })))
        add("PhaseChange_Jungle", envelope(seq: 53, .phase(.with {
            $0.phase = .room; $0.roomIndex = 3; $0.wing = .jungleBossCrater; $0.roomKind = .boss
            $0.difficulty = .normal; $0.roomCount = 4
        })))
        // Ditto Office (hidden run): its one boss room, in the Office Cubes, with the run's id in special_run.
        add("PhaseChange_DittoOffice", envelope(seq: 54, .phase(.with {
            $0.phase = .room; $0.roomIndex = 0; $0.wing = .officeCubes; $0.roomKind = .boss
            $0.difficulty = .hard; $0.roomCount = 1; $0.runID = "run-0ff1-ce01"; $0.specialRun = "ditto_office"
        })))
        add("JoinRefused", envelope(seq: 50, .joinRefused(.with { $0.reason = .raidInProgress })))
        add("DifficultyVote", envelope(seq: 22, slot: 1, .difficultyVote(.with { $0.difficulty = .easy })))
        add("Pong", envelope(seq: 46, .pong(.with { $0.clientTimeMs = 123_456_789; $0.responderTimeMs = 5_000_000_123 })))
        add("State", envelope(seq: 300, slot: 2, .state(.with {
            $0.tick = 9001
            $0.monsters = [
                .with { $0.id = 1; $0.hpPct = 64; $0.glow = .fire; $0.frozen = true; $0.poisoned = false; $0.marked = true
                        $0.ability = 3; $0.abilityMs = 1200; $0.abilityWindupMs = 2000; $0.abilityTarget = 2; $0.boss = true },
                .with { $0.id = 2; $0.hpPct = 100; $0.glow = .holy; $0.poisoned = true },
            ]
            $0.heroHpPct = [100, 75, 0, 33]
            $0.yourPowerTenths = 37
            $0.hand = [101, 102, 205, 310]
            $0.heroes = [
                .with { $0.slot = 0; $0.heroClass = .cleric; $0.portraitID = 2; $0.hp = 74; $0.maxHp = 100
                        $0.downMs = 0; $0.shielded = true; $0.guarded = true; $0.taunting = true; $0.name = "Freya"
                        $0.life = .up; $0.away = true; $0.shieldMs = 42_000; $0.hitBy = 2; $0.vote = .hard; $0.bot = true },
                .with { $0.slot = 3; $0.heroClass = .rogue; $0.portraitID = 4; $0.hp = 0; $0.maxHp = 90; $0.downMs = 6500
                        $0.life = .unconscious; $0.reviveWindowMs = 20_000 },
                .with { $0.slot = 1; $0.heroClass = .mage; $0.portraitID = 7; $0.maxHp = 80; $0.life = .dead },
            ]
            $0.belt = [601, 602]
            $0.loot = [.with { $0.lootID = 3; $0.itemID = 601; $0.claimed = true; $0.claimedBy = 2 }, .with { $0.lootID = 4; $0.itemID = 602 }]
            $0.score = 1375
            $0.roomMsLeft = 45_000; $0.enraged = true; $0.interruptReady = true
        })))
        add("Hurt", envelope(seq: 48, .hurt(.with {
            $0.monsterIndex = 2; $0.damage = 14; $0.blocked = true; $0.dodged = true; $0.guardSlot = 1; $0.knockedDown = true; $0.ability = 3
        })))
        add("Healed", envelope(seq: 49, .healed(.with { $0.fromSlot = 1; $0.toSlot = 2; $0.amount = 36; $0.quality = .perfect })))
        add("RoomResults", envelope(seq: 53, .roomResults(.with {
            $0.roomIndex = 4; $0.wing = .lavaThrone; $0.roomKind = .boss; $0.roomCount = 5
            $0.roomPoints = 1_820; $0.score = 8_202; $0.roomMs = 95_250; $0.runMs = 431_000; $0.combos = 3; $0.runCombos = 11
            $0.heroes = [
                .with { $0.slot = 0; $0.room = .with { $0.damage = 1_204; $0.healing = 15; $0.saves = 1 }
                        $0.run = .with { $0.damage = 4_410; $0.healing = 60; $0.saves = 2 }; $0.continued = true; $0.away = true },
                .with { $0.slot = 2; $0.room = .with { $0.damage = 88; $0.healing = 640; $0.saves = 3 }
                        $0.run = .with { $0.damage = 301; $0.healing = 2_950; $0.saves = 7 } },
            ]
            $0.ready = 1; $0.needed = 3; $0.msLeft = 6_500; $0.lastRoom = true
        })))
        add("CatchPrompt", envelope(seq: 47, .catchPrompt(.with {
            $0.catchID = 5; $0.kind = .diveBehind; $0.fromSlot = 1; $0.windowMs = 1000
        })))

        // ---------- Arena, phone <-> phone ----------
        add("ArenaHello", envelope(seq: 1, .arenaHello(.with {
            $0.playerID = playerB; $0.heroClass = .rogue; $0.team = 2; $0.matchID = "arena-⚔️-01"
            $0.protocolVersion = 1; $0.portraitID = 2; $0.format = .arenaFormat1V1
            $0.heroID = "hero-ß-42"; $0.botMode = true
        })))
        add("ArenaState", envelope(seq: 77, .arenaState(.with {
            $0.hp = 41; $0.maxHp = 60; $0.powerTenths = 25; $0.glow = .poison; $0.shielded = true
            $0.knockedOut = true; $0.stunned = true; $0.stunImmune = true; $0.stunCharges = 2
        })))
        add("ArenaAim", envelope(seq: 78, .arenaAim(.with { $0.cardID = 210; $0.progress = 0.5 })))
        add("ArenaCast", envelope(seq: 79, .arenaCast(.with {
            $0.castID = 12; $0.cardID = 210; $0.multiplier = 1.5; $0.hlc = .with { $0.ms = 5_000_000_456; $0.counter = 3 }
            $0.atMs = 61_234; $0.logSeq = 17
        })))
        add("ArenaHit", envelope(seq: 80, .arenaHit(.with {
            $0.castID = 12; $0.hpChange = -18; $0.weakness = true; $0.blocked = true; $0.knockedOut = true; $0.reflected = 9  // negative sint32
            $0.atMs = 61_300; $0.logSeq = 18
        })))
        add("ArenaKo", envelope(seq: 81, .arenaKo(.with {
            $0.knockedOutBy = playerA; $0.hlc = .with { $0.ms = 5_000_000_456; $0.counter = 3 }; $0.castID = 12; $0.standing = true; $0.hpPerMille = 875
            $0.atMs = 89_999; $0.logSeq = 41
        })))
        add("ArenaNote", envelope(seq: 82, .arenaNote(.with { $0.logSeq = 19; $0.atMs = 61_350; $0.cardID = 208; $0.castID = 12 })))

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
