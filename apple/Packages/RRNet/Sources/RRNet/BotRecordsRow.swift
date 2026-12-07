import RRFormat
import SwiftUI

/// What the host's rule found at one moment, as the System Configuration row shows it. The host app makes one
/// (`BotRecordsCleanup.botOnlyRecordCounts()`); `token` is that host value, handed back unchanged to `remove`, so what is
/// removed is exactly what the row or dialog showed.
public struct BotRecordsFound: Sendable {
    public let raids: Int
    public let arenaMatches: Int
    public let token: any Sendable
    public var isEmpty: Bool { raids == 0 && arenaMatches == 0 }
    public init(raids: Int, arenaMatches: Int, token: any Sendable) {
        self.raids = raids; self.arenaMatches = arenaMatches; self.token = token
    }
}

/// What the last removal said and whether one is running. Owned by the host app (not the row), so it survives the sheet
/// closing mid-removal: reopening shows "Removed …" (or the failure), and the row stays disabled while one still runs.
@MainActor @Observable
public final class BotRecordsStatus {
    public var running = false
    public var result: String?
    public init() {}
}

/// How System Configuration reaches the host app's `BotRecordsCleanup` (RRNet cannot see that class). Only the host's
/// sheet is given one, so phones never get the row. Like the LEADERBOARD and CLAIM rows, the host app wires it in.
public struct BotRecordsRemoval {
    /// Runs the rule now; nil until Ditto and the stats rules are running.
    public let count: @MainActor () async -> BotRecordsFound?
    /// Removes exactly what `found` carries and says what was removed.
    /// Sets `status` itself (running, then the result text).
    public let remove: @MainActor (BotRecordsFound) async -> Void
    public let status: BotRecordsStatus
    public init(status: BotRecordsStatus, count: @escaping @MainActor () async -> BotRecordsFound?,
                remove: @escaping @MainActor (BotRecordsFound) async -> Void) {
        self.status = status; self.count = count; self.remove = remove
    }
}

/// PRIZES: REMOVE BOT-ONLY RECORDS. Shows the count, asks first, then says what was removed. The value in the dialog is
/// the value removed; a dismissed dialog drops it, and every removal and every appearance computes a fresh one.
struct BotRecordsRow: View {
    let removal: BotRecordsRemoval
    @State private var found: BotRecordsFound?
    @State private var pending: BotRecordsFound?
    /// True while the count for the dialog is being computed, so a second tap cannot swap the dialog's value.
    @State private var asking = false
    private var busy: Bool { asking || removal.status.running }

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            PixelButton(BotRecordsText.title, icon: "trash", compact: true, tint: Palette.warn) { ask() }
                .disabled(busy || found == nil || found?.isEmpty == true)
            Text(detail).font(.px(.caption, .bold)).foregroundStyle(Palette.muted)
            if let result = removal.status.result {
                Text(result).font(.px(.caption, .bold)).foregroundStyle(Palette.gold)
            }
        }
        .task { await refreshUntilReady() }
        .confirmationDialog(BotRecordsText.dialogTitle, isPresented: Binding(get: { pending != nil }, set: { if !$0 { pending = nil } }),
                            titleVisibility: .visible, presenting: pending) { p in
            Button("REMOVE", role: .destructive) { run(p) }
            Button("CANCEL", role: .cancel) {}
        } message: { p in
            Text(BotRecordsText.confirmMessage(raids: p.raids, arenaMatches: p.arenaMatches))
        }
    }

    private var detail: String { BotRecordsText.rowDetail(raids: found?.raids, arenaMatches: found?.arenaMatches) }

    /// A fresh count. A non-empty one makes an older "Removed …" stale, so it goes (never while a removal runs); an empty
    /// one keeps it (the normal view right after a removal).
    private func apply(_ fresh: BotRecordsFound?) {
        found = fresh
        if let fresh, !fresh.isEmpty, !removal.status.running { removal.status.result = nil }
    }

    private func refreshUntilReady() async {
        while !Task.isCancelled {
            apply(await removal.count())
            if found != nil { return }
            try? await Task.sleep(nanoseconds: 2_000_000_000)
        }
    }

    /// A tap: compute a fresh value, show it in the dialog (an empty one only updates the row).
    private func ask() {
        guard !busy else { return }
        asking = true
        removal.status.result = nil // asking again: an older result is no longer about what the row shows
        Task {
            let fresh = await removal.count()
            apply(fresh)
            if let fresh, !fresh.isEmpty { pending = fresh }
            asking = false
        }
    }

    private func run(_ p: BotRecordsFound) {
        Task {
            await removal.remove(p)
            apply(await removal.count())
        }
    }
}
