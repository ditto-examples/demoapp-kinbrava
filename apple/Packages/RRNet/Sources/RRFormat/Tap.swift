import Foundation

/// Button clicks on release (game sound plan 4): a button's action is wrapped so `ui.tap` plays when the action runs,
/// which is a release over the button; a press dragged off never clicks. RRNet sets `play` once, in
/// `SoundPlayer.start()`, to `SoundPlayer.shared.cue`; until then (and in tests that don't set it) nothing plays.
public enum Tap {
    /// Plays a cue by id. `nonisolated(unsafe)`: set once on the main actor at launch, read from button actions
    /// (main actor), tests swap it serially.
    nonisolated(unsafe) public static var play: (String) -> Void = { _ in }

    /// `action`, preceded by one `ui.tap`. Making the wrapper plays nothing.
    public static func sound(_ action: @escaping () -> Void) -> () -> Void {
        { play("ui.tap"); action() }
    }

    /// `action`, preceded by one `ui.back`: a back button (`BackButton`, the phone's back arrow).
    public static func back(_ action: @escaping () -> Void) -> () -> Void {
        { play("ui.back"); action() }
    }
}
