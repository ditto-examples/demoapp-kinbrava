import Foundation

/// System Configuration on a Mac window: the sheet takes the window (less a margin) and the sections flow into
/// columns, each into the shortest one, so nothing hides below the fold. A phone keeps one scrolling column.
/// MonoGame twin: `DrawSettings` (same widths).
public enum ConfigLayout {
    /// The sheet's margin inside the window, and its smallest and largest size.
    public static let margin = 80.0
    public static let minSize = CGSize(width: 460, height: 600)
    public static let maxSize = CGSize(width: 1560, height: 1100)

    /// One column below 840 points of content width, two below 1350, three from there.
    public static func columns(width: Double) -> Int { width >= 1350 ? 3 : width >= 840 ? 2 : 1 }

    /// Full screen (System Configuration on an iPad, 2026-12-17): narrower columns than the Mac sheet's, so an 11" iPad
    /// gets three in landscape (1170 pt of content) and two in portrait (794 pt). At the accessibility text sizes one
    /// column fewer, so the words keep room; it may scroll there.
    public static func fullScreenColumns(width: Double, largeText: Bool = false) -> Int {
        let columns = width >= 1080 ? 3 : width >= 680 ? 2 : 1
        return max(1, columns - (largeText ? 1 : 0))
    }

    /// Each section, in order, goes into the shortest column (the leftmost on a tie).
    public static func place(heights: [Double], columns: Int, spacing: Double) -> (slots: [(column: Int, y: Double)], height: Double) {
        var tops = Array(repeating: 0.0, count: max(1, columns))
        var slots: [(column: Int, y: Double)] = []
        for h in heights {
            let column = tops.indices.min { tops[$0] < tops[$1] } ?? 0
            slots.append((column, tops[column]))
            tops[column] += h + spacing
        }
        return (slots, heights.isEmpty ? 0 : (tops.max() ?? spacing) - spacing)
    }

    /// The sheet's size for a window of this size.
    public static func sheetSize(window: CGSize) -> CGSize {
        CGSize(width: min(maxSize.width, max(minSize.width, window.width - margin)),
               height: min(maxSize.height, max(minSize.height, window.height - margin)))
    }
}
