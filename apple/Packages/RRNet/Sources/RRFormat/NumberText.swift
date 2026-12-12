/// Nonlocalized, comma-separated scores and counts, produced by the shared game rules.
public enum NumberText {
    public static func grouped<T: BinaryInteger>(_ n: T) -> String {
        gameRule("grouped", ["value": String(n)]).text
    }
}
