import Foundation
import Testing
@testable import RRNet

@MainActor
struct NativeGameplayTests {
    private func json(_ document: [String: Any?]) throws -> String {
        String(decoding: try JSONSerialization.data(withJSONObject: document), as: UTF8.self)
    }

    @Test func areaSetupCardsKeepTheAimedMonster() throws {
        let cards = SharedGame.catalog.cards
        for name in ["Spore Puff", "Fell Sparks", "Frost Net", "Wide Swing", "Coal Spray"] {
            let card = try #require(cards.first { $0.name == name })
            #expect(card.targetsAll && card.usesMonsterAim)
        }
        let fireball = try #require(cards.first { $0.name == "Fireball" })
        #expect(fireball.targetsAll && !fireball.usesMonsterAim)
    }

    @Test func raidAndPeerArenaUsePackagedBalance() throws {
        let raid = SharedRaidRules(seed: 123)
        #expect(!raid.started)
        #expect(raid.addPlayer(id: "a", classID: "warrior", nowMs: 0))
        raid.setHostDifficulty(.easy)
        #expect(raid.lockedDifficulty == .easy)
        raid.startRoom(nowMs: 100)
        let state = raid.snapshot(nowMs: 100)
        #expect(!state.monsters.isEmpty)
        #expect(state.players.count == 1)
        let card = try #require(state.players[0].hand.first { raid.catalog.card($0)?.isAttack == true })
        #expect(raid.cast(playerID: "a", cardWireID: card, monsterIndex: 0, targetPlayerID: nil, nowMs: 200).status == .ok)
        for i in 1...100 { _ = raid.tick(nowMs: Int64(i * 500)); _ = raid.drainEvents() }
        let hero = SharedArenaRules().makeHero(classID: "mage", startMs: 0)
        #expect(hero.snapshot(nowMs: 0).maxHp == SharedGame.hp("mage", doubles: false))
        let room = SharedTourneyMatchRules()
        room.begin(classIds: ["mage", "warrior", "cleric", "rogue"], botSlots: [0, 1, 2, 3], startMs: 0)
        #expect(room.view(slot: 0, nowMs: 0).heroes.map { !$0.hand.isEmpty } == [true, false, false, false])
        #expect(room.view(slot: -1, nowMs: 0).heroes.allSatisfy { $0.hand.isEmpty && $0.powerMilli == 0 })
        for i in 1...500 where room.result == nil { room.tick(nowMs: Int64(i * 500)) }
        #expect(room.result != nil)
        #expect(room.drainEvents().contains { if case .finished = $0 { true } else { false } })
    }

    @Test func raidSoundEventsDecode() throws {
        let raid = SharedRaidRules(seed: 123)
        #expect(raid.addPlayer(id: "a", classID: "mage", nowMs: 0))
        _ = raid.drainEvents()
        raid.startRoom(nowMs: 0)
        let started = raid.drainEvents().compactMap { event -> (Int, String, String, Bool)? in
            if case let .roomStarted(index, kind, wing, runStart) = event { return (index, kind, wing, runStart) }
            return nil
        }
        #expect(started.count == 1 && started[0].0 == 0 && started[0].3 && !started[0].2.isEmpty)
        let firebolt = try #require(raid.catalog.cards.first { $0.cardID == "firebolt" })
        let cast = raid.cast(playerID: "a", cardWireID: firebolt.wireID, monsterIndex: 0, targetPlayerID: nil, nowMs: 0)
        #expect(cast.status == .ok)
        let landed = raid.drainEvents().compactMap { event -> (UInt32, String, Bool, Int, Bool)? in
            if case let .castLanded(byID, wire, element, attack, _, kills, heal) = event, byID == "a" { return (wire, element, attack, kills, heal) }
            return nil
        }
        #expect(landed.count == 1 && landed[0].0 == firebolt.wireID && landed[0].1 == "fire" && landed[0].2 && landed[0].3 == 0 && !landed[0].4)
    }

    @Test(arguments: [Float.nan, .infinity, -.infinity], [true, false])
    func catchWithNonfiniteAccuracy(accuracy: Float, success: Bool) throws {
        let candidate = (1...100).lazy.compactMap { seed -> SharedRaidRules? in
            let room = SharedRaidRules(seed: Int64(seed))
            guard room.addPlayer(id: "healer", classID: "cleric", nowMs: 0),
                  room.addPlayer(id: "target", classID: "mage", nowMs: 0) else { return nil }
            room.startRoom(nowMs: 0)
            return room.snapshot(nowMs: 0).players[0].hand.contains { room.catalog.card($0)?.healCatch == true } ? room : nil
        }.first
        let raid = try #require(candidate)
        let heal = try #require(raid.catalog.cards.first { $0.cardID == "heal" })
        let cast = raid.cast(playerID: "healer", cardWireID: heal.wireID, monsterIndex: -1, targetPlayerID: "target", nowMs: 0)
        #expect(cast.status == .ok)
        #expect(raid.catchResult(playerID: "target", catchID: cast.catchID, success: success, accuracy: accuracy, nowMs: 100) != nil)
        let qualities = raid.drainEvents().compactMap { event -> RaidCatchQuality? in
            if case let .healed(_, _, _, quality) = event { return quality }
            return nil
        }
        #expect(qualities == [success ? .caught : .missed])
    }

    @Test func tournamentRegistrationThroughResult() throws {
        let host = SharedTourneyHostRules(), phone = SharedTourneyPhoneRules()
        let id = "native-test"
        let registration = Tourney.TournamentDoc(tournamentId: id, hostPeerKey: "host", hostName: "Booth", format: .twoVTwo, status: .registration,
            rules: host.rulesVersion, protocol: Int(StreamHub.protocolVersion), eventName: "Native", tableLabel: "Test", seed: 42, createdAtMs: 1, updatedAtMs: 1)
        var t = registration.writeDocument
        var data = TourneyData(tournaments: [try json(t)])
        #expect(phone.lobby(data, myPlayerID: "p0", inPresence: ["host"], nowMs: 1).count == 1)
        let code = phone.newTeamCode(data, tournamentID: id, seed: 1)
        for i in 0..<4 {
            let player = "p\(i)"
            let hero = TourneyHero(heroID: player, name: "Tester \(i)", classID: ["warrior", "cleric", "mage", "rogue"][i],
                portraitID: i + 1, peerKey: player, deviceCode: player)
            #expect(phone.status(data, tournamentID: id, myPlayerID: player, hasHero: true)?.canCreateTeam == true)
            if i == 1 { #expect(phone.joinCheck(data, tournamentID: id, typed: code, myPlayerID: player).0 == .ok) }
            let entry = phone.nextEntry(data, previous: nil, tournamentID: id, myPlayerID: player, hero: hero, teamCode: i < 2 ? code : "",
                withdrawn: false, createsTeam: i == 0, nowMs: Int64(i + 2))
            data.entries.append(try json(entry.writeDocument))
            data.version += 1
            #expect(phone.myEntry(data, tournamentID: id, myPlayerID: player) == entry)
        }
        #expect(host.board(data, tournamentID: id)?.canStart == true)
        let start = try #require(host.freeze(data, tournamentID: id))
        t.merge(Tourney.startDocument(tournamentID: id, start: start, atMs: 8)) { _, value in value }
        data.tournaments = [try json(t)]
        data.version += 1
        #expect(host.hostRows(data, tournamentID: id).count == 4)
        #expect(host.ladder(data, tournamentID: id)?.rounds.count == 1)
        #expect(phone.ladder(data, tournamentID: id, myPlayerID: "p0")?.path.count == 1)
        let call = try #require(host.call(data, tournamentID: id))
        t.merge(Tourney.resultDocument(tournamentID: id, result: call, atMs: 9)) { _, value in value }
        data.tournaments = [try json(t)]
        data.version += 1
        let active = try #require(host.activeMatch(data, tournamentID: id))
        #expect(phone.match(data, tournamentID: id, matchID: active.matchId)?.seats.count == 4)
        #expect(host.matchPanel(data, tournamentID: id, seats: [], live: nil, lastMatchID: nil, restarted: false, saving: nil) != nil)
        let result = try #require(host.forfeit(data, tournamentID: id, matchID: active.matchId, loserTeam: 1))
        #expect(result.champion != nil)
    }
}
