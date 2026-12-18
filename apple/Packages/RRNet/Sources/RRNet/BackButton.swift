import SwiftUI
#if os(iOS)
import UIKit
#endif

/// The one way back from every screen the host's menu or table screen opens, and from the phone's SETTINGS, MY CODES,
/// LEADERBOARD and mesh graph (2026-12-17, "all standard back buttons"): a gold chevron and the place it returns to in
/// the pixel font ("‹ MENU", `BackPlace`), "Back to the menu" for VoiceOver, `ui.back` on release (`Tap.back`).
/// Put it top leading; the screen's top row clears the iPad's window controls (`clearsWindowControls`).
/// `escape`: Escape (and Cmd-. on a Mac) presses it too, where the old CLOSE had `.cancelAction`.
struct BackButton: View {
    let place: BackPlace
    var escape = false
    /// VoiceOver's words when they differ from `place.spoken` (the phone's "Stop watching").
    var spoken: String? = nil
    let action: () -> Void

    /// What a tap runs: `ui.back`, then the action (the body's button runs exactly this; tests call it).
    var pressed: () -> Void { Tap.back(action) }

    var body: some View {
        Button(action: pressed) {
            HStack(spacing: 4) {
                Image(systemName: "chevron.left").font(.px(.callout, .bold))
                Text(place.title).font(.px(.callout, .bold)).lineLimit(1)
            }
            .foregroundStyle(Palette.gold)
            .frame(minHeight: 40)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        // The word's text scale stops at xxxLarge (as the Cocos button's cap), so a header beside it keeps room to wrap;
        // VoiceOver and Large Content still read the whole label.
        .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
        .fixedSize()
        .accessibilityLabel(spoken ?? place.spoken)
        .accessibilityShowsLargeContentViewer()
        .modifier(CancelShortcut(on: escape))
    }
}

private struct CancelShortcut: ViewModifier {
    let on: Bool
    func body(content: Content) -> some View {
        if on { content.keyboardShortcut(.cancelAction) } else { content }
    }
}

/// How System Configuration shows (the host's cog / SETTINGS, the phone's SETTINGS).
enum ConfigPresentation {
    /// Full screen on an iPad (both apps, 2026-12-17: every option in view with little or no scrolling); a sheet on an
    /// iPhone and on the Mac (`ConfigLayout.sheetSize`).
    static var fullScreen: Bool {
        #if os(iOS)
        UIDevice.current.userInterfaceIdiom == .pad
        #else
        false
        #endif
    }
}

/// The way out of System Configuration (both sheets): the back button applies the radios and the event, then closes;
/// a sheet dismissed another way (an iPhone's drag down) applies them when it disappears. Either way, once.
@MainActor
final class ConfigExit {
    private(set) var applied = false

    /// The back button (or Escape): apply, then close.
    func back(apply: () -> Void, close: () -> Void) {
        dismissed(apply: apply)
        close()
    }

    /// The screen went away (after the back button, or dragged away): apply if not done yet.
    func dismissed(apply: () -> Void) {
        guard !applied else { return }
        applied = true
        apply()
    }
}

extension View {
    /// The phone's settings sheet chrome on an iPhone (detents, the drag indicator); nothing in an iPad's full screen.
    @ViewBuilder
    func configSheetChrome() -> some View {
        if ConfigPresentation.fullScreen {
            self
        } else {
            presentationDetents([.large]).presentationDragIndicator(.visible)
        }
    }

    /// Presents System Configuration: a full-screen cover on an iPad, otherwise a sheet (`sheet` adds the sheet's own
    /// modifiers: the Mac's size, the phone's detents).
    @ViewBuilder
    func configCover<Content: View>(isPresented: Binding<Bool>, @ViewBuilder content: @escaping () -> Content) -> some View {
        #if os(iOS)
        if ConfigPresentation.fullScreen {
            fullScreenCover(isPresented: isPresented, content: content)
        } else {
            sheet(isPresented: isPresented, content: content)
        }
        #else
        sheet(isPresented: isPresented, content: content)
        #endif
    }
}
