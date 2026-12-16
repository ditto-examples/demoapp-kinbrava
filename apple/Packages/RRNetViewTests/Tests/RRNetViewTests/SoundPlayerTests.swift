import AVFoundation
import Foundation
import RRFormat
import RRFx
import RRSfx
import Testing
@testable import RRNet

/// The Apple sound player (game sound plan 3, Task 5): every catalog cue has its file in the bundle, the music loops share
/// one format and their catalog length (the loop seam), and an offline engine renders what the Director says: a hit is
/// heard, SOUND OFF is silence, a missing file is skipped.
@MainActor
struct SoundPlayerTests {
    private func fireHit() -> rrfx_event {
        var e = rrfx_event()
        e.kind = RRFX_KIND_HIT
        e.element = RRFX_ELEMENT_FIRE
        return e
    }

    private func rms(_ samples: [Float]) -> Float {
        guard !samples.isEmpty else { return 0 }
        return (samples.reduce(0) { $0 + $1 * $1 } / Float(samples.count)).squareRoot()
    }

    @Test func everyCueHasAFile() {
        for id in SoundDirector.cueIDs {
            let url = SoundPlayer.url(forCue: id)
            #expect(url != nil, "no file for \(id)")
            let wantsM4a = id.hasPrefix("music.") || id.hasPrefix("sting.")
            #expect(url?.pathExtension == (wantsM4a ? "m4a" : "caf"), "\(id)")
        }
    }

    @Test func musicFilesShareOneFormatAndLength() throws {
        let music = SoundDirector.cueIDs.filter { $0.hasPrefix("music.") }
        #expect(music.count == 18)
        var first: AVAudioFormat?
        for id in music {
            let url = try #require(SoundPlayer.url(forCue: id))
            let file = try AVAudioFile(forReading: url)
            if let f = first { #expect(file.processingFormat == f, "\(id)") } else { first = file.processingFormat }
            var cue = rrsfx_cue()
            #expect(rrsfx_cue_at(rrsfx_cue_index(id), &cue))
            let seconds = Double(file.length) / file.processingFormat.sampleRate
            #expect(abs(seconds * 1000 - Double(cue.duration_ms)) <= 50, "\(id): \(seconds) s vs \(cue.duration_ms) ms")
        }
    }

    @Test func anEffectRendersSound() {
        let p = SoundPlayer(offline: true)
        p.start()
        p.apply(SoundSettings())
        p.fx(fireHit())
        #expect(rms(p.renderOffline(milliseconds: 200)) > 0.001)
    }

    @Test func raidMomentRendersSound() {
        let p = SoundPlayer(offline: true)
        p.start()
        p.apply(SoundSettings())
        p.raid([RaidMoment(kind: RRSFX_RAID_CAST_HIT, element: RRFX_ELEMENT_FIRE, weakness: false)])
        #expect(rms(p.renderOffline(milliseconds: 200)) > 0.001)
    }

    @Test func soundOffRendersSilence() {
        let p = SoundPlayer(offline: true)
        p.start()
        p.apply(SoundSettings(on: false))
        p.fx(fireHit())
        p.cue("ui.tap")
        #expect(rms(p.renderOffline(milliseconds: 200)) == 0)
    }

    @Test func missingFileIsSkipped() {
        let p = SoundPlayer(offline: true)
        p.urlOverride = { id in id == "ui.tap" ? nil : SoundPlayer.url(forCue: id) }
        p.start()
        p.apply(SoundSettings())
        p.cue("ui.nope")
        p.cue("ui.tap")
        #expect(rms(p.renderOffline(milliseconds: 100)) == 0)
        p.fx(fireHit())
        #expect(rms(p.renderOffline(milliseconds: 200)) > 0.001)
    }

    @Test func musicStartsAndRenders() {
        let p = SoundPlayer(offline: true)
        p.start()
        p.apply(SoundSettings(master: 100, music: 100))
        p.music(.menu)
        p.tickForTest(advanceMs: 1500)
        #expect(rms(p.renderOffline(milliseconds: 300)) > 0.001)
    }
}
