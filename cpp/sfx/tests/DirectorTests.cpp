#include "TestMain.h"
#include "rrsfx/Director.h"

#include <cmath>
#include <vector>

using namespace rrsfx;

namespace {
const int kMenu = cueIndex("music.menu");
const int kArena = cueIndex("music.arena");

float musicT(int cue, int master = 80, int music = 60) { return linearGain(master, music, cueAt(cue)->gainDb, false); }

int countOp(const std::vector<Command>& cs, Op op) {
    int n = 0;
    for (const Command& c : cs) n += c.op == op ? 1 : 0;
    return n;
}
const Command* find(const std::vector<Command>& cs, Op op, int voice) {
    for (const Command& c : cs)
        if (c.op == op && c.voice == voice) return &c;
    return nullptr;
}
const Command* startOf(const std::vector<Command>& cs, int cue) {
    for (const Command& c : cs)
        if (c.op == Op::Start && c.cue == cue) return &c;
    return nullptr;
}
// Menu music started at 0 and settled at its full gain by 1500 ms; returns its voice.
int settledMenu(Director& d) {
    d.setMusic(MusicContext::Menu, "", 0);
    const int v = d.drain().at(0).voice;
    d.tick(1500);
    d.drain();
    return v;
}
} // namespace

TEST(firstMusicStartsLoopedAndFadesIn) {
    Director d;
    d.setMusic(MusicContext::Menu, "", 0);
    std::vector<Command> cs = d.drain();
    CHECK(cs.size() == 1);
    CHECK(cs[0].op == Op::Start);
    CHECK(cs[0].cue == kMenu);
    CHECK(cs[0].gain == 0.f);
    CHECK(cs[0].loop);
    CHECK(cs[0].voice >= 1);
    CHECK(d.busy());
    const int v = cs[0].voice;
    d.tick(750);
    cs = d.drain();
    const Command* g = find(cs, Op::Gain, v);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, musicT(kMenu) / 2, 0.02);
    d.tick(1500);
    cs = d.drain();
    g = find(cs, Op::Gain, v);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, musicT(kMenu), 1e-5);
    CHECK(!d.busy());
}

TEST(sameTrackChangesNothing) {
    Director d;
    d.setMusic(MusicContext::Menu, "", 0);
    d.drain();
    d.setMusic(MusicContext::Menu, "", 10);
    CHECK(d.drain().empty());
    d.setMusic(MusicContext::RaidWing, "crypt", 20);
    CHECK(startOf(d.drain(), cueIndex("music.wing.crypt")) != nullptr);
    d.setMusic(MusicContext::RaidWing, "crypt", 30);
    CHECK(d.drain().empty());
}

TEST(newTrackCrossfades) {
    Director d;
    const int old = settledMenu(d);
    d.setMusic(MusicContext::Arena, "", 2000);
    std::vector<Command> cs = d.drain();
    const Command* s = startOf(cs, kArena);
    CHECK(s != nullptr);
    if (!s) return;
    CHECK(s->gain == 0.f);
    CHECK(s->loop);
    const int nv = s->voice;
    CHECK(nv > old);
    d.tick(2750);
    cs = d.drain();
    const Command* gn = find(cs, Op::Gain, nv);
    const Command* go = find(cs, Op::Gain, old);
    CHECK(gn && go);
    if (gn) CHECK_NEAR(gn->gain, musicT(kArena) / 2, 0.02);
    if (go) CHECK_NEAR(go->gain, musicT(kMenu) / 2, 0.02);
    d.tick(3500);
    cs = d.drain();
    gn = find(cs, Op::Gain, nv);
    CHECK(gn != nullptr);
    if (gn) CHECK_NEAR(gn->gain, musicT(kArena), 1e-5);
    CHECK(find(cs, Op::Stop, old) != nullptr);
    CHECK(!d.busy());
}

TEST(effectsPassTheLimiter) {
    Director d;
    FxEvent fire;
    fire.kind = static_cast<int>(FxKind::Hit);
    fire.element = static_cast<int>(Element::Fire);
    d.playFx(fire, 0);
    std::vector<Command> cs = d.drain();
    const Plays p = mapFx(fire);
    CHECK(p.count >= 1);
    CHECK(static_cast<int>(cs.size()) == p.count);
    const Command* s = startOf(cs, cueIndex("sfx.hit.fire"));
    CHECK(s != nullptr);
    if (s) {
        CHECK(!s->loop);
        CHECK_NEAR(s->gain, linearGain(80, 80, cueAt(s->cue)->gainDb + p.items[0].gainDb, false), 1e-6);
    }
    for (int i = 0; i < 4; ++i) d.playFx(fire, 0);
    CHECK(d.drain().empty());

    Director d2;
    int n = 0;
    const Cue* cues = catalog(&n);
    int sent = 0;
    for (int i = 0; i < n && sent < 7; ++i)
        if (cues[i].category == Category::Effect) {
            d2.playCue(i, sent == 6 ? 1 : 0);
            ++sent;
        }
    CHECK(sent == 7);
    CHECK(countOp(d2.drain(), Op::Start) == 6);
}

TEST(stingDucksMusicThenRestores) {
    Director d;
    const int mv = settledMenu(d);
    const int sting = cueIndex("sting.victory");
    const int dur = cueAt(sting)->durationMs;
    const int64_t t = 5000;
    const float T = musicT(kMenu);
    const float k = std::pow(10.f, kStingDuckDb / 20.f);
    d.playCue(sting, t);
    std::vector<Command> cs = d.drain();
    const Command* s = startOf(cs, sting);
    CHECK(s != nullptr);
    if (s) CHECK_NEAR(s->gain, linearGain(80, 60, cueAt(sting)->gainDb, false), 1e-6);
    CHECK(d.busy());
    d.tick(t + kDuckRampMs);
    cs = d.drain();
    const Command* g = find(cs, Op::Gain, mv);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, T * k, 1e-5);
    d.tick(t + dur);
    cs = d.drain();
    g = find(cs, Op::Gain, mv);
    CHECK(g == nullptr); // the duck holds at T * k until the sting ends: no gain change
    d.tick(t + dur + 100);
    cs = d.drain();
    g = find(cs, Op::Gain, mv);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, T * (k + 1) / 2, 1e-4);
    d.tick(t + dur + 200);
    cs = d.drain();
    g = find(cs, Op::Gain, mv);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, T, 1e-5);
    CHECK(!d.busy());
}

TEST(soundOffStopsAllAndDropsCues) {
    Director d;
    settledMenu(d);
    Settings off;
    off.soundOn = false;
    d.setSettings(off, 2000);
    std::vector<Command> cs = d.drain();
    CHECK(cs.size() == 1);
    CHECK(cs.size() == 1 && cs[0].op == Op::StopAll);
    FxEvent fire;
    fire.kind = static_cast<int>(FxKind::Hit);
    fire.element = static_cast<int>(Element::Fire);
    d.playFx(fire, 2100);
    d.playCue(cueIndex("sting.victory"), 2200);
    d.setMusic(MusicContext::Arena, "", 2300);
    d.tick(2400);
    CHECK(d.drain().empty());
    d.setSettings(Settings{}, 3000);
    cs = d.drain();
    const Command* s = startOf(cs, kArena);
    CHECK(s != nullptr);
    if (s) CHECK(s->gain == 0.f && s->loop);
    CHECK(d.busy());
}

TEST(offDuringCrossfadeStopsBoth) {
    Director d;
    settledMenu(d);
    d.setMusic(MusicContext::Arena, "", 2000);
    d.drain();
    d.tick(2500);
    d.drain();
    Settings off;
    off.soundOn = false;
    d.setSettings(off, 2600);
    std::vector<Command> cs = d.drain();
    CHECK(cs.size() == 1 && cs[0].op == Op::StopAll);
    CHECK(!d.busy());
    d.tick(3000);
    d.tick(4000);
    CHECK(d.drain().empty());
}

TEST(musicRestartsWhenAudibleAgain) {
    Director d;
    const int v = settledMenu(d);
    Settings s;
    s.musicPct = 0;
    d.setSettings(s, 2000);
    d.tick(2000 + kCrossfadeMs);
    std::vector<Command> cs = d.drain();
    CHECK(find(cs, Op::Stop, v) != nullptr);
    CHECK(countOp(cs, Op::Start) == 0);
    CHECK(!d.busy());
    s.musicPct = 50;
    d.setSettings(s, 5000);
    cs = d.drain();
    const Command* st = startOf(cs, kMenu);
    CHECK(st != nullptr);
    const int nv = st ? st->voice : -1;
    if (st) CHECK(nv > v && st->gain == 0.f);
    d.tick(5000 + kCrossfadeMs);
    cs = d.drain();
    const Command* g = find(cs, Op::Gain, nv);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, musicT(kMenu, 80, 50), 1e-5);
}

TEST(musicSliderToZeroFadesOut) {
    Director d;
    const int v = settledMenu(d);
    Settings s;
    s.musicPct = 0;
    d.setSettings(s, 2000);
    d.drain();
    d.tick(2000 + kCrossfadeMs / 2);
    const Command* g = nullptr;
    std::vector<Command> cs = d.drain();
    g = find(cs, Op::Gain, v);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, musicT(kMenu) / 2, 0.02);
}

TEST(otherAudioSilencesMusicOnly) {
    Director d;
    const int v = settledMenu(d);
    d.setOtherAudio(true, 2000);
    d.drain();
    d.tick(2000 + kCrossfadeMs);
    std::vector<Command> cs = d.drain();
    CHECK(find(cs, Op::Stop, v) != nullptr);
    FxEvent fire;
    fire.kind = static_cast<int>(FxKind::Hit);
    fire.element = static_cast<int>(Element::Fire);
    d.playFx(fire, 4000);
    CHECK(startOf(d.drain(), cueIndex("sfx.hit.fire")) != nullptr);
    d.setMusic(MusicContext::Arena, "", 4100);
    CHECK(d.drain().empty());
    d.setOtherAudio(false, 5000);
    CHECK(startOf(d.drain(), kArena) != nullptr);
}

TEST(sliderChangeRegainsLiveMusicAtOnce) {
    Director d;
    const int v = settledMenu(d);
    Settings s;
    s.musicPct = 30;
    d.setSettings(s, 2000);
    std::vector<Command> cs = d.drain();
    CHECK(cs.size() == 1);
    const Command* g = find(cs, Op::Gain, v);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, musicT(kMenu, 80, 30), 1e-6);
    CHECK(!d.busy());
}

TEST(resumeRestartsTheCurrentTrackOnce) {
    Director none;
    none.resume(100);
    CHECK(none.drain().empty());

    Director d;
    const int v = settledMenu(d);
    d.resume(3000);
    d.resume(3000);
    std::vector<Command> cs = d.drain();
    CHECK(countOp(cs, Op::Start) == 1);
    const Command* s = startOf(cs, kMenu);
    CHECK(s != nullptr);
    if (s) CHECK(s->voice > v && s->gain == 0.f && s->loop);
    CHECK(find(cs, Op::Stop, v) == nullptr);
    d.tick(3000 + kCrossfadeMs);
    cs = d.drain();
    CHECK(countOp(cs, Op::Gain) == 1);
}

TEST(badCuesPlayNothing) {
    Director d;
    int n = 0;
    catalog(&n);
    d.playCue(-1, 0);
    d.playCue(n, 0);
    d.playCue(kMenu, 0);
    CHECK(d.drain().empty());
    CHECK(!d.busy());
}

TEST(voiceIdsOnlyGrow) {
    Director d;
    d.setMusic(MusicContext::Menu, "", 0);
    d.playCue(cueIndex("ui.tap"), 0);
    d.setMusic(MusicContext::Arena, "", 10);
    std::vector<Command> cs = d.drain();
    CHECK(cs.size() == 3);
    for (size_t i = 1; i < cs.size(); ++i) CHECK(cs[i].voice > cs[i - 1].voice);
    CHECK(cs[0].voice == 1);
}

namespace {
RaidCue raidCue(RaidKind k, Element e = Element::None, bool weakness = false) {
    RaidCue c;
    c.kind = static_cast<int>(k);
    c.element = static_cast<int>(e);
    c.weakness = weakness;
    return c;
}
} // namespace

TEST(raidCastHitPlaysTheHit) {
    Director d;
    d.playRaid(raidCue(RaidKind::CastHit, Element::Fire, true), 100);
    const std::vector<Command> cs = d.drain();
    CHECK(cs.size() == 2);
    CHECK(startOf(cs, cueIndex("sfx.hit.fire")) != nullptr);
    CHECK(startOf(cs, cueIndex("sfx.hit.weakness")) != nullptr);
}

TEST(raidStingDucksMusic) {
    Director d;
    const int mv = settledMenu(d);
    const int sting = cueIndex("sting.victory");
    const int dur = cueAt(sting)->durationMs;
    const int64_t t = 5000;
    const float T = musicT(kMenu);
    const float k = std::pow(10.f, kStingDuckDb / 20.f);
    d.playRaid(raidCue(RaidKind::RunWon), t);
    std::vector<Command> cs = d.drain();
    const Command* s = startOf(cs, sting);
    CHECK(s != nullptr);
    if (s) CHECK_NEAR(s->gain, linearGain(80, 60, cueAt(sting)->gainDb, false), 1e-6);
    CHECK(d.busy());
    d.tick(t + kDuckRampMs);
    cs = d.drain();
    const Command* g = find(cs, Op::Gain, mv);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, T * k, 1e-5);
    d.tick(t + dur);
    cs = d.drain();
    g = find(cs, Op::Gain, mv);
    CHECK(g == nullptr); // the duck holds at T * k until the sting ends: no gain change
    d.tick(t + dur + 100);
    cs = d.drain();
    g = find(cs, Op::Gain, mv);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, T * (k + 1) / 2, 1e-4);
    d.tick(t + dur + 200);
    cs = d.drain();
    g = find(cs, Op::Gain, mv);
    CHECK(g != nullptr);
    if (g) CHECK_NEAR(g->gain, T, 1e-5);
    CHECK(!d.busy());
}

TEST(raidSoundOffPlaysNothing) {
    Director d;
    Settings s;
    s.soundOn = false;
    d.setSettings(s, 0);
    d.drain();
    d.playRaid(raidCue(RaidKind::CastHit, Element::Fire), 10);
    CHECK(d.drain().empty());
}

TEST(raidUnknownKindPlaysNothing) {
    Director d;
    RaidCue c;
    c.kind = 99;
    d.playRaid(c, 10);
    CHECK(d.drain().empty());
}

// A third change inside a crossfade: the older track, already fading out and quieter, stops at once; the track that
// was current until now fades out from where it was.
TEST(thirdQuickChangeStopsTheOlderFadingTrack) {
    Director d;
    settledMenu(d); // slot 0
    d.setMusic(MusicContext::Arena, "", 2000); // slot 1; menu fades out
    d.drain();
    d.tick(3500); // menu stopped, slot 0 free
    d.drain();
    d.setMusic(MusicContext::TourneyLobby, "", 5000); // slot 0; arena fades out from slot 1
    std::vector<Command> cs = d.drain();
    const Command* lobby = startOf(cs, musicFor(MusicContext::TourneyLobby));
    CHECK(lobby != nullptr);
    if (!lobby) return;
    const int lobbyVoice = lobby->voice;
    const int arenaVoice = lobbyVoice - 1;
    d.tick(6000);
    d.drain();
    d.tick(6400); // lobby ≈ 0.6, arena ≈ 0.4: arena is older and quieter
    d.drain();
    d.setMusic(MusicContext::Champion, "", 6400);
    cs = d.drain();
    CHECK(find(cs, Op::Stop, arenaVoice) != nullptr);
    CHECK(find(cs, Op::Stop, lobbyVoice) == nullptr);
    CHECK(startOf(cs, musicFor(MusicContext::Champion)) != nullptr);
    d.tick(6800);
    cs = d.drain();
    const Command* g = find(cs, Op::Gain, lobbyVoice);
    CHECK(g != nullptr); // still fading out, not cut
}
