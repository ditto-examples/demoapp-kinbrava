import Testing
import RRFormat

/// System Configuration on a Mac window: the sheet's size, how many columns and where each section goes.
struct ConfigLayoutTests {
    @Test func columnsFollowTheWidth() {
        #expect(ConfigLayout.columns(width: 600) == 1)
        #expect(ConfigLayout.columns(width: 839) == 1)
        #expect(ConfigLayout.columns(width: 840) == 2)
        #expect(ConfigLayout.columns(width: 1349) == 2)
        #expect(ConfigLayout.columns(width: 1350) == 3)
    }

    @Test func eachSectionGoesIntoTheShortestColumn() {
        let placed = ConfigLayout.place(heights: [300, 100, 120, 50], columns: 2, spacing: 10)
        #expect(placed.slots.map(\.column) == [0, 1, 1, 1])
        #expect(placed.slots.map(\.y) == [0, 0, 110, 240])
        #expect(placed.height == 300)
    }

    @Test func oneColumnStacks() {
        let placed = ConfigLayout.place(heights: [40, 60], columns: 1, spacing: 14)
        #expect(placed.slots.map(\.y) == [0, 54])
        #expect(placed.height == 114)
        #expect(ConfigLayout.place(heights: [], columns: 3, spacing: 14).height == 0)
    }

    @Test func theSheetUsesTheWindow() {
        let big = ConfigLayout.sheetSize(window: .init(width: 1600, height: 1000))
        #expect(big.width == 1520 && big.height == 920)
        let huge = ConfigLayout.sheetSize(window: .init(width: 3000, height: 1800))
        #expect(huge.width == 1560 && huge.height == 1100)
        let small = ConfigLayout.sheetSize(window: .init(width: 500, height: 500))
        #expect(small.width == 460 && small.height == 600)
    }
}

/// System Configuration full screen on an iPad (2026-12-17).
struct ConfigFullScreenColumnsTests {
    @Test func anElevenInchIPadGetsThreeColumnsInLandscapeAndTwoInPortrait() {
        #expect(ConfigLayout.fullScreenColumns(width: 1210 - 40) == 3)
        #expect(ConfigLayout.fullScreenColumns(width: 834 - 40) == 2)
        #expect(ConfigLayout.fullScreenColumns(width: 744 - 40) == 2) // iPad mini portrait
        #expect(ConfigLayout.fullScreenColumns(width: 600) == 1)
    }

    @Test func largeTextTakesOneColumnAway() {
        #expect(ConfigLayout.fullScreenColumns(width: 1170, largeText: true) == 2)
        #expect(ConfigLayout.fullScreenColumns(width: 794, largeText: true) == 1)
        #expect(ConfigLayout.fullScreenColumns(width: 500, largeText: true) == 1)
    }
}
