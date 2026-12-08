import SwiftUI
#if os(iOS)
import UIKit
#endif

extension View {
    /// On iPad, room above a screen's top row for the window controls (close, minimise, full screen) that iPadOS draws
    /// over the top-left corner of a screen with no navigation bar. Nothing on iPhone or the Mac.
    func clearsWindowControls() -> some View {
        #if os(iOS)
        padding(.top, UIDevice.current.userInterfaceIdiom == .pad ? 30 : 0)
        #else
        self
        #endif
    }
}
