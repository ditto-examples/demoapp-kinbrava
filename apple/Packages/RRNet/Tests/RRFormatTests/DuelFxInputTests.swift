import RRFormat
import Testing

// Task 8: the raw effect inputs the duel renderers hand to the shared module (cpp/fx `rrfx::Input`). Kotlin twin: android/core
// `DuelFxInputTest`, the same vectors (the cards' numbers are the real balance's: Fireball 203 fire, Shield Wall 104 blocks,
// Revive 406, Shadowstep dodges, Second Wind heals 20 %, Bandage 15 %, Mana Gift neither).
@Suite struct DuelFxInputTests {
    private let names: [UInt32: String] = [203: "Fireball", 104: "Shield Wall", 406: "Revive"]
    private let elements: [UInt32: String] = [203: "fire"]
    private func name(_ id: UInt32) -> String? { names[id] }
    private func element(_ id: UInt32) -> String? { elements[id] }

    @Test func duelFxInputFromWatchHitCopiesEveryField() {
        let hit = TourneyWatchHit(seq: 7, caster: 2, target: 1, card: 203, damage: 34, weakness: true, blocked: false, reflected: true,
                                  knockedOut: true, poison: false, selfCast: false, aimed: 0)
        #expect(DuelFxInput.from(hit, name: name, element: element) == DuelFxInput(
            seq: 7, source: .tourneyHit, caster: 2, target: 1, aimed: 0, cardID: 203, label: "Fireball", element: "fire", amount: 34,
            weakness: true, knockedOut: true, reflected: 1))

        // No aimed slot on the wire: -1. Blocked and poison carry over; an unknown card has no name and no element.
        let plain = DuelFxInput.from(TourneyWatchHit(seq: 8, caster: 0, target: 1, card: 9_999, damage: 5, weakness: false, blocked: true,
                                                     reflected: false, knockedOut: false, poison: true, selfCast: false),
                                     name: name, element: element)
        #expect(plain.aimed == -1)
        #expect(plain.blocked)
        #expect(plain.poison)
        #expect(plain.label == "")
        #expect(plain.element == "")
        #expect(plain.reflected == 0)

        // The module's contract: never aimed == target (an unguarded hit).
        let same = DuelFxInput.from(TourneyWatchHit(seq: 10, caster: 0, target: 1, card: 203, damage: 5, weakness: false, blocked: false,
                                                    reflected: false, knockedOut: false, poison: false, selfCast: false, aimed: 1),
                                    name: name, element: element)
        #expect(same.aimed == -1)

        // A card the caster cast on itself: the self cast (the module draws its name).
        let selfCast = DuelFxInput.from(TourneyWatchHit(seq: 9, caster: 3, target: 3, card: 104, damage: 0, weakness: false, blocked: false,
                                                        reflected: false, knockedOut: false, poison: false, selfCast: true),
                                        name: name, element: element)
        #expect(selfCast.source == .selfCast)
        #expect(selfCast.selfEffect == .cast)
        #expect(selfCast.caster == 3)
        #expect(selfCast.target == 3)
        #expect(selfCast.label == "Shield Wall")
    }

    @Test func duelFxInputFromAssistCopiesItsFields() {
        let a = DuelFxInput.from(TourneyWatchHit(seq: 11, assist: TourneyWatchAssist(caster: 1, target: 0, card: 406, healed: 60, power: 2,
                                                                                     revived: true, shielded: false, guarded: true)),
                                 name: name, element: element)
        #expect(a == DuelFxInput(seq: 11, source: .tourneyAssist, caster: 1, target: 0, cardID: 406, label: "Revive", healed: 60, power: 2,
                                 revived: true, guarded: true))
    }

    @Test func selfCastPicksShieldHealOrCastFromTheCardsStats() {
        let shadowstep = DuelFxCard(id: 506, name: "Shadowstep", element: "", shields: true, selfHealPct: 0, siphon: false)
        let secondWind = DuelFxCard(id: 107, name: "Second Wind", element: "", shields: false, selfHealPct: 20, siphon: false)
        let bandage = DuelFxCard(id: 507, name: "Bandage", element: "", shields: false, selfHealPct: 15, siphon: false)
        let manaGift = DuelFxCard(id: 206, name: "Mana Gift", element: "", shields: false, selfHealPct: 0, siphon: false)
        let shield = DuelFxInput.selfCast(seq: 1, caster: 0, card: shadowstep, maxHp: 250)
        #expect(shield.selfEffect == .shield)
        #expect(shield.amount == 0)
        let heal = DuelFxInput.selfCast(seq: 2, caster: 0, card: secondWind, maxHp: 250)
        #expect(heal.selfEffect == .heal)
        #expect(heal.amount == 50) // 20 % of 250
        #expect(DuelFxInput.selfCast(seq: 3, caster: 0, card: bandage, maxHp: 1).amount == 1, "at least 1")
        let cast = DuelFxInput.selfCast(seq: 4, caster: 0, card: manaGift, maxHp: 250)
        #expect(cast.selfEffect == .cast)
        #expect(cast.source == .selfCast)
        #expect(cast.label == "Mana Gift")
        #expect(cast.cardID == 206)
        #expect(cast.caster == 0 && cast.target == 0)
    }

    @Test func appendKeepsTheNewest32() {
        var list: [DuelFxInput] = []
        for i in 1...40 { list = DuelFxInput.append(list, [DuelFxInput(seq: Int64(i), source: .noPower, caster: 0, target: 0)]) }
        #expect(list.count == 32)
        #expect(list.first?.seq == 9)
        #expect(list.last?.seq == 40)
    }

    /// The Arena's inputs (Kotlin `ArenaFx`): me 0, the opponent 1, numbered in order across every kind.
    @Test func arenaFxNumbersCastHitSelfAndNoPower() {
        let bolt = DuelFxCard(id: 2, name: "Firebolt", element: "fire", shields: false, selfHealPct: 0, siphon: false)
        let drain = DuelFxCard(id: 9, name: "Drain", element: "poison", shields: false, selfHealPct: 0, siphon: true)
        var fx = ArenaFx()
        var list = fx.myCast([], card: bolt)
        list = fx.myHit(list, card: drain, damage: 12, weakness: true, blocked: false, knockedOut: false, reflected: 0)
        list = fx.theirCast(list, card: bolt, damage: 7, weakness: false, blocked: false, knockedOut: true, reflected: 3)
        list = fx.selfCast(list, card: bolt, maxHp: 300)
        list = fx.noPower(list, card: bolt)
        #expect(list.map(\.seq) == [1, 2, 3, 4, 5, 6])
        #expect(list.map(\.source) == [.arenaCast, .arenaHit, .arenaCast, .arenaHit, .selfCast, .noPower])
        #expect(list[0] == DuelFxInput(seq: 1, source: .arenaCast, caster: 0, target: 1, cardID: 2, label: "Firebolt", element: "fire"))
        #expect(list[1] == DuelFxInput(seq: 2, source: .arenaHit, caster: 0, target: 1, cardID: 9, label: "Drain", element: "poison",
                                       amount: 12, weakness: true, siphon: true))
        #expect(list[2].caster == 1 && list[2].target == 0)
        #expect(list[3] == DuelFxInput(seq: 4, source: .arenaHit, caster: 1, target: 0, cardID: 2, label: "Firebolt", element: "fire",
                                       amount: 7, knockedOut: true, reflected: 3))
        #expect(list[5] == DuelFxInput(seq: 6, source: .noPower, caster: 0, target: 0, cardID: 2, label: "Firebolt", element: "fire"))
        // A siphon that did no damage siphons nothing; an unknown card has no name.
        let none = fx.myHit([], card: drain, damage: 0, weakness: false, blocked: true, knockedOut: false, reflected: 0)
        #expect(none.last?.siphon == false)
        #expect(fx.myHit([], card: nil, damage: 1, weakness: false, blocked: false, knockedOut: false, reflected: 0).last?.label == "")
    }

    /// The tournament duel's inputs (Kotlin `CocosDuelAdapter.fxInputs`): the core's hits, plus my cast the host refused for
    /// want of power as NO_POWER at its own seq, fighting only, sorted by seq.
    @Test func tourneyInputsMergeNoPowerBySeq() {
        let hits = [
            TourneyWatchHit(seq: 3, caster: 1, target: 0, card: 203, damage: 9, weakness: false, blocked: false, reflected: false,
                            knockedOut: false, poison: false, selfCast: false),
            TourneyWatchHit(seq: 6, caster: 0, target: 1, card: 203, damage: 4, weakness: false, blocked: false, reflected: false,
                            knockedOut: false, poison: false, selfCast: false),
        ]
        let refusal = TourneyClientFeedback(seq: 5, kind: .refused(.noPower), card: 104)
        let merged = DuelFxInput.tourney(hits: hits, castFeedback: refusal, watching: false, mySlot: 2, name: name, element: element)
        #expect(merged.map(\.seq) == [3, 5, 6])
        #expect(merged[1] == DuelFxInput(seq: 5, source: .noPower, caster: 2, target: 2, cardID: 104, label: "Shield Wall"))
        // Watching, another refusal, or no slot: the hits only.
        #expect(DuelFxInput.tourney(hits: hits, castFeedback: refusal, watching: true, mySlot: 2, name: name, element: element).map(\.seq) == [3, 6])
        let notNow = TourneyClientFeedback(seq: 5, kind: .refused(.invalid), card: 104)
        #expect(DuelFxInput.tourney(hits: hits, castFeedback: notNow, watching: false, mySlot: 2, name: name, element: element).count == 2)
        #expect(DuelFxInput.tourney(hits: hits, castFeedback: refusal, watching: false, mySlot: nil, name: name, element: element).count == 2)
    }

    /// Final review I1 (Kotlin twin `ArenaClientFxTest.theirSelfCardAndKnockOutAppendFxInputs`): the opponent's self card
    /// (their ArenaNote) is a self cast by slot 1 with the stats of the card on their max HP; a knockout no hit reported is a
    /// `.knockOut` from the other hero.
    @Test func theirSelfCardAndKnockOutAppendFxInputs() {
        let wall = DuelFxCard(id: 104, name: "Shield Wall", element: "", shields: true, selfHealPct: 0, siphon: false)
        let wind = DuelFxCard(id: 107, name: "Second Wind", element: "", shields: false, selfHealPct: 20, siphon: false)
        var fx = ArenaFx()
        var list = fx.theirSelfCast([], card: wall, maxHp: 300)
        list = fx.theirSelfCast(list, card: wind, maxHp: 250)
        list = fx.knockOut(list, slot: ArenaFx.me)
        list = fx.knockOut(list, slot: ArenaFx.opponent)
        #expect(list.map(\.seq) == [1, 2, 3, 4])
        #expect(list[0] == DuelFxInput(seq: 1, source: .selfCast, caster: 1, target: 1, cardID: 104, label: "Shield Wall", selfEffect: .shield))
        #expect(list[1] == DuelFxInput(seq: 2, source: .selfCast, caster: 1, target: 1, cardID: 107, label: "Second Wind", amount: 50, selfEffect: .heal))
        #expect(list[2] == DuelFxInput(seq: 3, source: .knockOut, caster: 1, target: 0))
        #expect(list[3] == DuelFxInput(seq: 4, source: .knockOut, caster: 0, target: 1))
    }

    /// Task 7 fix 1 (Kotlin twin `ArenaKoLatchTest.anInputKoThenTheEdgeInALaterUpdateGivesOneKo`): a knockout the Arena's
    /// inputs reported is never drawn again from the state's later KO edge.
    @Test func anInputKoThenTheEdgeInALaterUpdateGivesOneKo() {
        let firebolt = DuelFxCard(id: 2, name: "Firebolt", element: "fire", shields: false, selfHealPct: 0, siphon: false)
        var fx = ArenaFx()
        var latch = ArenaKoLatch()
        // Update 1: their hit knocks me out (the input's K.O.); my hero's state isn't knocked out yet.
        let inputs = fx.theirCast([], card: firebolt, damage: 40, weakness: false, blocked: false, knockedOut: true, reflected: 0)
        latch.note(inputs)
        // Update 2: no new input; my state's knockout edge arrives. It draws nothing: the input already drew the K.O.
        latch.note([])
        #expect(!latch.edgeDraws(ArenaFx.me))
        // The opponent's knockout with no input (a reflected blow, a timeout) still draws from the edge.
        #expect(latch.edgeDraws(ArenaFx.opponent))
        // My K.O. of them, reported by their phone: the same.
        latch.note(fx.myHit(inputs, card: firebolt, damage: 30, weakness: false, blocked: false, knockedOut: true, reflected: 0))
        #expect(!latch.edgeDraws(ArenaFx.opponent))
        // A new match forgets it.
        latch.reset()
        #expect(latch.edgeDraws(ArenaFx.me))
        #expect(latch.edgeDraws(ArenaFx.opponent))
    }

    /// Final review I1 (Kotlin twin `ArenaKoLatchTest.aKoEdgeNoInputReportedAddsOneKnockOut`): the state's knockout edge
    /// (was not, now is) adds one `.knockOut` input unless an input already reported it; no edge, no input.
    @Test func aKoEdgeNoInputReportedAddsOneKnockOut() {
        let firebolt = DuelFxCard(id: 2, name: "Firebolt", element: "fire", shields: false, selfHealPct: 0, siphon: false)
        var fx = ArenaFx()
        var latch = ArenaKoLatch()
        // My own reflected blow knocked me out: no input says so.
        let list = fx.myHit([], card: firebolt, damage: 10, weakness: false, blocked: false, knockedOut: false, reflected: 99)
        latch.note(list)
        let ko = latch.edge(list, fx: &fx, slot: ArenaFx.me, was: false, now: true)
        #expect(ko?.last == DuelFxInput(seq: 2, source: .knockOut, caster: 1, target: 0))
        #expect(latch.edge(list, fx: &fx, slot: ArenaFx.me, was: true, now: true) == nil)   // no edge
        #expect(latch.edge(list, fx: &fx, slot: ArenaFx.me, was: false, now: false) == nil) // not knocked out
        // Their knockout, reported by my hit: the edge adds nothing.
        let reported = fx.myHit(list, card: firebolt, damage: 30, weakness: false, blocked: false, knockedOut: true, reflected: 0)
        latch.note(reported)
        #expect(latch.edge(reported, fx: &fx, slot: ArenaFx.opponent, was: false, now: true) == nil)
    }
}
