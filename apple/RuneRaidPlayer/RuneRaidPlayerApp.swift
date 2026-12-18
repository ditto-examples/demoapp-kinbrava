import RRNet
import SwiftUI

@main
struct RuneRaidPlayerApp: App {
    @State private var dittoBootstrap = DittoBootstrap()
    @State private var client = TableClient()
    @State private var arena = ArenaClient()
    @State private var tournament = TournamentClient()
    @State private var roster = CharacterRoster()
    /// The launch work (Ditto, the clients, the launch switches) runs once per process.
    @State private var launch = LaunchOnce()

    var body: some Scene {
        #if os(macOS)
        // One window on the Mac, as on the host: a second window would open a second Ditto on the locked store and
        // repeat the launch switches. A single `Window` has no New Window, is the only window a restore brings back, and
        // is always shown at launch (hardware run 2: the player once started with no window at all).
        Window("Kinbrava Mesh", id: "main") { content }
            .defaultLaunchBehavior(.presented)
        #else
        WindowGroup { content }
        #endif
    }

    /// The player's one view, with its launch work (run once per process: `launch`).
    private var content: some View {
        PlayerView(client: client, arena: arena, tournament: tournament, roster: roster, status: dittoBootstrap.status, bootstrap: dittoBootstrap)
            .launchSplash() // Kinbrava Mesh / Powered by Ditto, each cold launch (RR_SPLASH=0 skips)
            .pixelText() // Pixelify Sans without its "fi"/"fl" ligatures, which read as an "A" (PixelFont)
            #if os(macOS)
            // Below this the one-column battle can't fit the hand (the window is resizable).
            .frame(minWidth: 360, minHeight: 640)
            #endif
            .task {
                // Once per process, however many windows appear (LaunchOnce).
                guard launch.claim() else { return }
                // Game sound: the saved SOUND settings (and RR_SOUND / RR_MUSIC / RR_SFX) first, then the player.
                // RR_SOUND_LOG=1 logs every command (os_log category "sound").
                SoundPlayer.shared.log = ProcessInfo.processInfo.environment["RR_SOUND_LOG"] == "1"
                SoundPlayer.shared.apply(client.settings.effective.sound)
                SoundPlayer.shared.start()
                // Name rules from the shared C++ rules (PlayerNames).
                roster.cleanName = { SharedGame.cleanName($0) }
                roster.nameProblem = { SharedGame.nameProblem($0) }
                let bootstrap = dittoBootstrap, client = client, arena = arena
                roster.onSelect = { hero in
                    client.classID = hero.classID
                    client.portraitID = hero.portraitID
                    client.heroName = hero.name
                    client.heroID = hero.id // Hello: the host's run record keys the row by it (event stats)
                    arena.playerName = hero.name
                    arena.heroID = hero.id
                    bootstrap.setPlayer(name: hero.name, classID: hero.classID, portraitID: hero.portraitID)
                }
                roster.onClear = { bootstrap.clearPlayer(); arena.playerName = nil; arena.heroID = ""; client.heroID = ""; client.heroName = "" }
                // In the Arena each phone stamps its record with its own event (System Configuration).
                arena.eventNameProvider = { client.settings.effective.event.eventName }
                dittoBootstrap.status.installStatsRules(SharedStatsRules()) // MY CODES, the prize code card and the leaderboard
                roster.announce() // before start: the first presence handshake already carries the name
                AppLog.log("\(SharedGame.banner)")
                DebugSnapshots.startIfRequested()
                await dittoBootstrap.start()
                let catalog = SharedGame.catalog
                client.botFactory = { level, classID in SharedBotEngine(level: level, classID: classID) }
                client.attach(bootstrap: dittoBootstrap, catalog: catalog)
                // RR_AUTOPLAY=1 (test runs): bot mode on, Good, as hero "Bot <Class>" (Raid only).
                // With RR_TOURNEY it is the tournament match's auto-cast instead (TourneyMatchClient), never Raid bot mode.
                if ProcessInfo.processInfo.environment["RR_AUTOPLAY"] == "1", ProcessInfo.processInfo.environment["RR_ARENA"] == nil,
                   ProcessInfo.processInfo.environment["RR_TOURNEY"] == nil {
                    let classID = client.classID
                    let name = "Bot \(catalog.heroClass(classID)?.name ?? classID)"
                    if let hero = roster.characters.first(where: { $0.name == name }) { roster.select(hero.id) }
                    else { let hero = HeroCharacter(name: name, classID: classID, portraitID: Portraits.ids.randomElement() ?? 1); roster.save(hero); roster.select(hero.id) }
                    let code = ProcessInfo.processInfo.environment["RR_JOIN_CODE"]
                    client.startBot(BotSettings(level: .good, classID: classID, joinCode: code), remember: false) // this launch only
                }
                arena.attach(ditto: dittoBootstrap.ditto, catalog: catalog, provider: SharedArenaRules(), playerID: client.playerIDData)
                arena.autoStartIfRequested(classID: client.classID, portraitID: client.portraitID)
                // RR_ARENA_MOCK=2v2 (test runs, this launch only, never saved): the look-only 2v2 duel, no networking.
                if let kind = ProcessInfo.processInfo.environment["RR_ARENA_MOCK"] { arena.startMock(kind, classID: client.classID) }
                // PvP Tournament registration (TOURNAMENT on the Main screen); RR_TOURNEY=register for test runs.
                // Phase 4: this phone's match (the Arena's duel screen and rules; RR_AUTOPLAY=1 casts with the shared ArenaBot).
                tournament.matchClient.catalog = catalog
                tournament.matchClient.provider = SharedArenaRules()
                tournament.matchClient.codeHash = { client.claimCodeHash() }
                // Decision 12 (phase 5): the countdown's HP before the first State uses the tournament's numbers, as the
                // host's ArenaRoom and Android (`Balance.forTournament()`; the Arena's while its overrides are empty).
                tournament.matchClient.fullHp = { SharedGame.hp($0, doubles: false) }
                tournament.matchClient.twoVTwoCatalog = SharedGame.doublesCatalog
                tournament.matchClient.twoVTwoFullHp = { SharedGame.hp($0, doubles: true) }
                tournament.matchClient.core.targets = SharedArenaBot(doubles: true)
                tournament.matchClient.makeTeamPick = {
                    let bot = SharedArenaBot(doubles: true)
                    return { heroes, slot in bot.teamPick(heroes, slot) }
                }
                tournament.attach(bootstrap: dittoBootstrap, rules: SharedTourneyPhoneRules(), playerID: client.playerIDData)
                tournament.applyLaunchSwitch(hero: roster.selected)
            }
    }
}
