import Testing
import RRFormat

/// Scores and other big numbers read the same on every platform: commas every three digits, whatever the locale
/// (the Kotlin twin is `NumberText` in android/core/…/rules, tested by `NumberTextTest`).
struct NumberTextTests {
    @Test func smallNumbersAreUnchanged() {
        #expect(NumberText.grouped(0) == "0")
        #expect(NumberText.grouped(7) == "7")
        #expect(NumberText.grouped(999) == "999")
    }

    @Test func thousandsAreSeparatedWithCommas() {
        #expect(NumberText.grouped(1_000) == "1,000")
        #expect(NumberText.grouped(8_202) == "8,202")
        #expect(NumberText.grouped(12_345) == "12,345")
        #expect(NumberText.grouped(100_000) == "100,000")
        #expect(NumberText.grouped(1_234_567) == "1,234,567")
        #expect(NumberText.grouped(Int32.max) == "2,147,483,647")
    }

    @Test func negativeNumbersKeepTheirSign() {
        #expect(NumberText.grouped(-5) == "-5")
        #expect(NumberText.grouped(-1_500) == "-1,500")
        #expect(NumberText.grouped(Int32.min) == "-2,147,483,648")
        #expect(NumberText.grouped(Int64.min) == "-9,223,372,036,854,775,808")
    }

    @Test func otherIntegerTypes() {
        #expect(NumberText.grouped(UInt32(8_202)) == "8,202")
        #expect(NumberText.grouped(UInt64.max) == "18,446,744,073,709,551,615")
        #expect(NumberText.grouped(Int64.max) == "9,223,372,036,854,775,807")
    }
}
