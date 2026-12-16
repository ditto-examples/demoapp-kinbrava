#include "TestMain.h"
#include "rrsfx/Rules.h"
#include "rrsfx/Sfx.h"

#include <string>

using namespace rrsfx;

// Ported from Swift SoundRulesTests / DeviceSettingsTests (and their Kotlin twins).

TEST(playerRaidFightPlaysTheWing) {
    CHECK(musicForPlayer(Screen::Raid, true, false) == MusicContext::RaidWing);
    CHECK(musicForPlayer(Screen::Raid, false, false) == MusicContext::Menu);
}

TEST(playerRows) {
    CHECK(musicForPlayer(Screen::Menu, false, false) == MusicContext::Menu);
    CHECK(musicForPlayer(Screen::Menu, true, true) == MusicContext::Menu);
    CHECK(musicForPlayer(Screen::Arena, false, false) == MusicContext::Arena);
    CHECK(musicForPlayer(Screen::Tournament, false, false) == MusicContext::TourneyLobby);
    CHECK(musicForPlayer(Screen::Tournament, false, true) == MusicContext::TourneyMatch);
    CHECK(musicForPlayer(static_cast<Screen>(9), true, true) == MusicContext::Menu);
}

TEST(hostRows) {
    CHECK(musicForHost(false, Booth::Lobby, false) == MusicContext::Menu);
    CHECK(musicForHost(false, Booth::Lobby, true) == MusicContext::RaidWing);
    CHECK(musicForHost(true, Booth::Lobby, false) == MusicContext::TourneyLobby);
    CHECK(musicForHost(true, Booth::Match, false) == MusicContext::TourneyMatch);
    CHECK(musicForHost(true, Booth::Champion, false) == MusicContext::Champion);
    CHECK(musicForHost(true, Booth::Champion, true) == MusicContext::Champion);
    CHECK(musicForHost(true, static_cast<Booth>(9), false) == MusicContext::Menu);
}

TEST(arenaStings) {
    CHECK(arenaSting(ArenaOutcome::Win) == cueIndex("sting.victory"));
    CHECK(arenaSting(ArenaOutcome::Lose) == cueIndex("sting.defeat"));
    CHECK(arenaSting(ArenaOutcome::Draw) == -1);
    CHECK(arenaSting(static_cast<ArenaOutcome>(9)) == -1);
    CHECK(cueIndex("sting.victory") >= 0);
}

TEST(tourneyStingOncePerMatch) {
    ResultStings s;
    CHECK(s.next("t1", "r1m0", true) == cueIndex("sting.victory"));
    CHECK(s.next("t1", "r1m0", false) == -1);
    CHECK(s.next("t1", "r1m1", false) == cueIndex("sting.defeat"));
}

TEST(tourneyStingInTheNextTournament) {
    ResultStings s;
    CHECK(s.next("t1", "r1m0", true) == cueIndex("sting.victory"));
    CHECK(s.next("t2", "r1m0", false) == cueIndex("sting.defeat"));
    // "a/b" + "c" and "a" + "b/c" are the same key text: the key is tournament + "/" + match.
    CHECK(s.next("a/b", "c", true) == cueIndex("sting.victory"));
    CHECK(s.next("a", "b/c", true) == -1);
}

TEST(soundDefaultsAreOn80_60_80) {
    CHECK(kDefaultMaster == 80 && kDefaultMusic == 60 && kDefaultEffects == 80 && kSliderStep == 10);
}

TEST(stepsAreTensClamped) {
    int v = 80;
    v = sliderStep(v, 10);
    CHECK(v == 90);
    v = sliderStep(v, 10);
    CHECK(v == 100);
    v = sliderStep(v, 10);
    CHECK(v == 100);
    CHECK(sliderStep(0, -10) == 0);
    CHECK(sliderStep(80, -10) == 70);
    CHECK(sliderStep(50, 1000) == 100);
    CHECK(sliderStep(50, -1000) == 0);
    CHECK(sliderStep(2000000000, 2000000000) == 100);
}

TEST(pctValidIs0To100) {
    CHECK(pctValid(0) && pctValid(100) && pctValid(60));
    CHECK(!pctValid(-1) && !pctValid(101));
}

TEST(switchValues) {
    CHECK(parseOn("on") == 1 && parseOn("ON") == 1 && parseOn(" on ") == 1);
    CHECK(parseOn("off") == 0 && parseOn("OFF") == 0 && parseOn("Off") == 0);
    CHECK(parseOn("loud") == -1 && parseOn("") == -1 && parseOn("onn") == -1 && parseOn("1") == -1);
    CHECK(parsePct("0") == 0 && parsePct("100") == 100 && parsePct("30") == 30 && parsePct(" 30 ") == 30);
    CHECK(parsePct("150") == -1 && parsePct("-1") == -1 && parsePct("abc") == -1 && parsePct("") == -1);
    CHECK(parsePct("5x") == -1 && parsePct("99999999999999999999") == -1 && parsePct("3 0") == -1);
}

TEST(switchEdgeCases) {
    CHECK(parsePct("+5") == 5 && parsePct("+") == -1 && parsePct("-") == -1 && parsePct("+-5") == -1);
    CHECK(parsePct("-0") == 0 && parsePct("-5") == -1 && parsePct("-00") == 0);
    CHECK(parseOn("on\n") == 1 && parseOn("\r\n off \v\f") == 0 && parseOn("\tOn\t") == 1);
    CHECK(parsePct("30\n") == 30 && parsePct("\r\n7\r\n") == 7);
}

TEST(stingAudibleNeedsOnMasterAndMusic) {
    CHECK(stingAudible(true, 80, 60));
    CHECK(!stingAudible(false, 80, 60));
    CHECK(!stingAudible(true, 0, 60));
    CHECK(!stingAudible(true, 80, 0));
    CHECK(stingAudible(true, 80, 60)); // effects don't matter: not an argument
}

TEST(soundTextWords) {
    CHECK(std::string(word(Word::Section)) == "SOUND");
    CHECK(std::string(word(Word::On)) == "ON");
    CHECK(std::string(word(Word::Off)) == "OFF");
    CHECK(std::string(word(Word::Master)) == "MASTER");
    CHECK(std::string(word(Word::Music)) == "MUSIC");
    CHECK(std::string(word(Word::Effects)) == "EFFECTS");
    CHECK(std::string(word(Word::Footer)) == "Plays along with your own music and follows the device volume.");
    CHECK(std::string(word(static_cast<Word>(42))).empty());
    CHECK(row("MUSIC", 60) == "MUSIC \xC2\xB7 60%");
    CHECK(row("MASTER", 80) == "MASTER \xC2\xB7 80%");
}
