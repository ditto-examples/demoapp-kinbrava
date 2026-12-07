/// The duel effects' match key (Final review M2): the effects start over when the key changes. `base` is the model, watching
/// or fighting, and its `DuelModel.fxMatchKey` (the match); a round moves on when the match counts down again after it was
/// live (a tournament RESTART, or a tie's replay), as Cocos's scene resets on LIVE or FINISHED → COUNTDOWN
/// (`ArenaShellScene`'s `newMatch`). `DuelScene` asks it once per full refresh.
public struct DuelFxMatchKey: Sendable {
    private var base: String?
    private var round = 0
    private var sawLive = false

    public init() {}

    public mutating func key(base: String, live: Bool, countingDown: Bool) -> String {
        if base != self.base {
            self.base = base
            round = 0
            sawLive = false
        }
        if live {
            sawLive = true
        } else if countingDown, sawLive {
            round += 1
            sawLive = false
        }
        return "\(base)#\(round)"
    }
}
