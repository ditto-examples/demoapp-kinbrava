import Testing
import RRFormat

/// Fight message card rows (warning → heal catch → other, max 2) and the player label fallback.
/// Kotlin twin: `FightMessageTest` in android/net (same vectors).
struct FightMessageTests {
    @Test func allEightCombinations() {
        typealias R = FightMessage.Row
        #expect(FightMessage.rows(warning: false, healCatch: false, other: false) == [])
        #expect(FightMessage.rows(warning: false, healCatch: false, other: true) == [R.other])
        #expect(FightMessage.rows(warning: false, healCatch: true, other: false) == [R.healCatch])
        #expect(FightMessage.rows(warning: false, healCatch: true, other: true) == [R.healCatch, R.other])
        #expect(FightMessage.rows(warning: true, healCatch: false, other: false) == [R.warning])
        #expect(FightMessage.rows(warning: true, healCatch: false, other: true) == [R.warning, R.other])
        #expect(FightMessage.rows(warning: true, healCatch: true, other: false) == [R.warning, R.healCatch])
        #expect(FightMessage.rows(warning: true, healCatch: true, other: true) == [R.warning, R.healCatch])
    }

    @Test func playerLabelFallsBack() {
        #expect(PlayerLabel.name(name: "Mira", classTitle: "Cleric") == "Mira")
        #expect(PlayerLabel.name(name: "  Mira ", classTitle: "Cleric") == "Mira")
        #expect(PlayerLabel.name(name: "", classTitle: "Cleric") == "Cleric")
        #expect(PlayerLabel.name(name: nil, classTitle: "Warrior") == "Warrior")
        #expect(PlayerLabel.name(name: "  ", classTitle: nil) == "Hero")
        #expect(PlayerLabel.name(name: nil, classTitle: nil) == "Hero")
        #expect(PlayerLabel.name(name: nil, classTitle: "  ") == "Hero")
    }

    /// "Healed +0" (user screenshot, Ditto Office): Holy Nova's party heal reaches heroes already at full HP, and the
    /// rules report what was restored (0). A heal that restored nothing has no line.
    @Test func healLineNeverShowsZero() {
        #expect(HealLine.text(amount: 0, onYou: true, targetName: "Mira", quality: .none) == nil)
        #expect(HealLine.text(amount: 0, onYou: false, targetName: "Mira", quality: .perfect) == nil)
        #expect(HealLine.text(amount: 36, onYou: true, targetName: "Mira", quality: .none) == "Healed +36")
        #expect(HealLine.text(amount: 1_200, onYou: true, targetName: "Mira", quality: .perfect) == "Healed +1,200 · PERFECT")
        #expect(HealLine.text(amount: 21, onYou: false, targetName: "Mira", quality: .missed) == "Your heal on Mira: +21 · missed")
        #expect(HealLine.text(amount: 21, onYou: false, targetName: "Gran", quality: .caught) == "Your heal on Gran: +21")
    }

    /// The heal catch's timing (unchanged from the old CatchOverlay): accuracy 1 − |p − 0.6| / 0.5, floored at 0;
    /// a tap at or after the window's end is a miss.
    @Test func healCatchGradeLocksTheFormula() {
        func close(_ a: Double, _ b: Double) -> Bool { abs(a - b) < 1e-9 }
        let perfect = HealCatchGrade.answer(progress: 0.6)
        #expect(perfect.success && close(perfect.accuracy, 1.0))
        let half = HealCatchGrade.answer(progress: 0.35)
        #expect(half.success && close(half.accuracy, 0.5))
        let early = HealCatchGrade.answer(progress: 0.1)
        #expect(early.success && close(early.accuracy, 0.0))
        let late = HealCatchGrade.answer(progress: 1.0)
        #expect(!late.success && late.accuracy == 0)
        let after = HealCatchGrade.answer(progress: 1.2)
        #expect(!after.success && after.accuracy == 0)
        #expect(HealCatchGrade.sweet == 0.6)
    }
    /// The results screen confirms your claim: a taken potion stays in the TREASURE row, labelled with its taker.
    @Test func treasureTakerLabel() {
        #expect(TreasureLabel.taker(claimed: false, takerSlot: nil, mySlot: 1, takerName: nil, takerClass: nil) == nil)
        #expect(TreasureLabel.taker(claimed: false, takerSlot: 2, mySlot: 1, takerName: "Mira", takerClass: "Cleric") == nil)
        #expect(TreasureLabel.taker(claimed: true, takerSlot: 1, mySlot: 1, takerName: "Gran", takerClass: "Warrior") == "YOU")
        #expect(TreasureLabel.taker(claimed: true, takerSlot: 2, mySlot: 1, takerName: "Mira", takerClass: "Cleric") == "Mira")
        #expect(TreasureLabel.taker(claimed: true, takerSlot: 2, mySlot: 1, takerName: " ", takerClass: "Cleric") == "Cleric")
        #expect(TreasureLabel.taker(claimed: true, takerSlot: 0, mySlot: nil, takerName: "Mira", takerClass: nil) == "Mira")
        #expect(TreasureLabel.taker(claimed: true, takerSlot: nil, mySlot: 1, takerName: nil, takerClass: nil) == "TAKEN")
    }

    /// The TREASURE row's header shows your belt count.
    @Test func treasureHeaderShowsTheBelt() {
        #expect(TreasureLabel.header(beltCount: 0, beltSlots: 2) == "BELT 0/2 · TAP ONE · +50")
        #expect(TreasureLabel.header(beltCount: 2, beltSlots: 4) == "BELT 2/4 · TAP ONE · +50")
        #expect(TreasureLabel.header(beltCount: 4, beltSlots: 4) == "BELT 4/4 · FULL")
        #expect(TreasureLabel.header(beltCount: 5, beltSlots: 4) == "BELT 4/4 · FULL")
        #expect(TreasureLabel.full(beltCount: 3, beltSlots: 4) == false)
        #expect(TreasureLabel.full(beltCount: 4, beltSlots: 4) == true)
    }
}
