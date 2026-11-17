import RRNet
import RRShared
import SwiftUI

@main
struct RuneRaidPlayerApp: App {
    @State private var dittoBootstrap = DittoBootstrap()

    var body: some Scene {
        WindowGroup {
            DiagnosticsView(
                title: "RUNE RAID · PHASE 0",
                rulesBanner: RuneRaidRules.shared.banner(),
                status: dittoBootstrap.status
            )
            .task {
                print("[RuneRaid] \(RuneRaidRules.shared.banner())")
                await dittoBootstrap.start()
            }
        }
    }
}
