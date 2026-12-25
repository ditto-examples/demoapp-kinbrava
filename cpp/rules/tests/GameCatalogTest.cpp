#include "../third_party/nlohmann/json.hpp"
#include "rrgame.h"
#include "../src/Draw.hpp"
#include <set>
#include <vector>
#include <fstream>
#include <iostream>
#include <memory>

using Json = nlohmann::json;
static Json query(Json request) {
  auto bytes = request.dump();
  std::unique_ptr<char, decltype(&rr_game_free)> text(
      rr_game_query(bytes.data(), static_cast<int32_t>(bytes.size())),
      rr_game_free);
  if (!text)
    throw std::runtime_error("Native query returned no reply");
  return Json::parse(text.get());
}
static void check(bool condition, const char *message) {
  if (!condition)
    throw std::runtime_error(message);
}
static void drawTest(const Json &balance) {
  std::map<std::string, Json> cards;
  for (const auto &card : balance.at("cards")) cards[card.at("id")] = card;
  auto face = [&](const char *id, bool solo) {
    return query({{"op", "cardSummary"}, {"card", cards.at(id)},
                  {"heal", balance.at("heal")}, {"duel", true}, {"solo", solo}})
        .at("value").get<std::string>();
  };
  check(query({{"op", "cardSummary"}, {"card", cards.at("cleanse")},
               {"heal", balance.at("heal")}}).at("value") == "ward 7" &&
            face("cleanse", false) == "ward 7 · cleanse", "Poison removal only in PvP");
  check(face("soul_tether", true) == "ward 7 · cleanse" &&
            face("soul_tether", false) == "+2 power · ward 5",
        "Solo protection and teammate power gift must have different text");
  check(face("grove_song", true) == "2%/s ×5" &&
            face("grove_song", false) == "team 2%/s ×3",
        "Solo and team regeneration durations");
  for (const auto &hero : balance.at("classes")) {
    for (auto mode : {"deck", "arenaDeck", "arena2v2Deck"}) {
      raid::Draw<int> deck;
      for (const std::string id : hero.at(mode)) {
        auto &c = cards.at(id);
        auto cost = c.at("cost").get<int>();
        auto &overrides = balance.at("twoVTwo").at("cards");
        if (std::string(mode) == "arena2v2Deck" && overrides.contains(id))
          cost = overrides.at(id).value("cost", cost);
        deck.pool.push_back({c.at("wireId"), cost, c.value("target", "monster") == "monster"});
      }
      constexpr int samples = 512, refills = 12;
      int quick = 0, heavy = 0;
      std::vector<size_t> variety;
      for (int seed = 0; seed < samples; ++seed) {
        auto draw = deck;
        draw.configure(balance.at("effects"), seed, "seat0");
        raid::Random player{uint64_t(seed + samples)};
        std::vector<int> hand;
        draw.deal(hand);
        std::set<int> seen(hand.begin(), hand.end());
        for (int i = 0; i < refills; ++i) {
          int played = hand[player.below(hand.size())];
          draw.play(hand, played);
          check(std::set<int>(hand.begin(), hand.end()).size() == 4 &&
                    std::find(hand.begin(), hand.end(), played) == hand.end(),
                "A refill repeated a held card or the last cast");
          seen.insert(hand.back());
          bool attack = false;
          int big = 0;
          for (auto c : draw.pool) {
            if (c.id == hand.back()) {
              quick += c.cost <= 2;
              heavy += c.cost >= 4;
            }
            if (std::find(hand.begin(), hand.end(), c.id) == hand.end()) continue;
            attack |= c.attack && c.cost <= 2;
            big += c.cost >= 4;
          }
          check(attack && big <= 1, "Refill left an unplayable hand");
        }
        variety.push_back(seen.size());
      }
      std::sort(variety.begin(), variety.end());
      std::cout << hero.at("id") << " " << mode << " median " << variety[samples / 2]
                << " quick " << quick << " heavy " << heavy << " of " << samples * refills << "\n";
      check(variety[samples / 2] >= 9, "Too few different cards by refill 12");
      check(quick * 2 >= samples * refills && heavy * 100 <= 15 * samples * refills,
            "Refill distribution outside the cost targets");
    }
  }
}
static void tutorialTest(const Json &balance) {
  auto page = [&](std::string route) {
    auto screen =
        query({{"op", "tutorial"}, {"route", route}, {"balance", balance}})
            .at("value");
    for (const auto &row : screen.at("rows")) {
      check(row.is_array() && !row.empty(), "Every tutorial row must be a nonempty array");
      for (const auto &item : row) {
        check(item.at("art") != "" && item.at("frame") != "",
              "Missing tutorial art");
        check(item.at("focus") == (item.at("frame") == "button_frame_on"),
              "Missing selection frame");
      }
    }
    return screen;
  };
  auto home = page("");
  const auto server = page("server");
  const auto &topics = server.at("rows");
  const std::vector<std::string> lessons = {"server/setup", "server/raid", "server/register",
                                            "server/matches", "server/prizes"};
  check(!server.contains("backRoute") && topics.size() == lessons.size() + 1,
        "Server tutorial opens its own topic list");
  for (size_t i = 0; i < lessons.size(); ++i) {
    check(topics[i][0]["action"] == lessons[i], "Missing host topic");
    const auto lesson = page(lessons[i]);
    const auto &rows = lesson.at("rows");
    check(lesson.at("backRoute") == "server" && !lesson.contains("fight") &&
              !lesson.contains("tick") && rows.size() > 1,
          "Hosting lessons are local reading pages with a way back");
    for (size_t j = 0; j + 1 < rows.size(); ++j)
      check(rows[j].size() == 1 && rows[j][0]["action"] == "" && rows[j][0]["detail"] != "",
            "Hosting instructions are read-only");
    check(rows.back()[0]["action"] == lessons[(i + 1) % lessons.size()],
          "Next links follow the topic list");
  }
  const auto practiceMenu = page(topics.back()[0]["action"]);
  check(practiceMenu.at("rows") == home.at("rows") && practiceMenu.at("backRoute") == "server" &&
            !home.contains("backRoute"), "Only the host's player lessons lead back to the server tutorial");
  const std::string intro = home.at("prompt");
  check(intro.find("Raid") != std::string::npos &&
            intro.find("PvP") != std::string::npos,
        "Tutorial intro covers both game modes");
  const auto &menu = home.at("rows");
  check(menu.size() == 6 && menu[0][0]["label"] == "Learn Raid" &&
            menu[1][0]["label"] == "Full practice Raid" &&
            menu[2][0]["label"] == "Learn 1v1 PvP" &&
            menu[3][0]["label"] == "Practice 1v1 PvP" &&
            menu[4][0]["label"] == "Class guide",
        "Tutorial menu order");
  auto starters = page(menu[5][0]["action"])["rows"];
  check(starters.size() == balance.at("classes").size(), "Combo lesson for each class");
  for (const auto &starter : starters) {
    auto lesson = page(starter[0]["action"]);
    check(!lesson["rows"].empty(), "A starter must have a follow-up");
    for (const auto &option : lesson["rows"])
      check(page(option[0]["action"])["backToTutorial"], "Every follow-up opens a valid page");
  }
  auto hex = page(starters[0][0]["action"]);
  for (auto &option : hex["rows"]) {
    auto team = page(option[0]["action"]);
    auto trap = page(team["rows"][0][0]["action"]);
    for (auto &attack : trap["rows"]) {
      auto rain = page(attack[0]["action"]);
      check(rain["rows"][0][0]["label"] == "Spring Rain", "HoT lesson after trap");
      check(page(rain["rows"][0][0]["action"])["backToTutorial"], "Combo lesson exit");
    }
  }
  const auto opening = page(menu[2][0]["action"]);
  auto cast = [&](const Json &state, const std::string &label,
                  const std::string &target) {
    for (auto &card : state.at("rows")[1]) {
      if (card["label"] != label)
        continue;
      const auto &drops = card.at("drops");
      check(drops.size() == 1 && drops.at(target) == card.at("action"),
            "Arena tap and drag must cast on the same target");
      return page(drops.at(target));
    }
    throw std::runtime_error("Missing duel card " + label);
  };
  check(!opening.contains("tick") && opening["fight"]["fire"] &&
            opening["rows"][1][1]["summary"] == "12 dmg · Ember +4",
        "Paused opening and Arena card text");
  auto stat = [&](const char *group, const char *id, const char *key) {
    for (const auto &row : balance.at(group))
      if (row.at("id") == id) return row.at(key).get<int>();
    throw std::runtime_error(std::string("Missing tutorial data for ") + id);
  };
  const int multiplier = balance.at("weakness").at("multiplier");
  const int afterFire = stat("classes", "rogue", "arenaHp") - multiplier * stat("cards", "firebolt", "damage");
  const int afterIce = afterFire - multiplier * stat("cards", "frost_lance", "damage");
  const auto blocked = cast(opening, "Firebolt", "enemy");
  check(blocked["fight"]["power"] == 3 &&
            blocked["rows"][0][0]["detail"] == std::to_string(afterFire) + " HP / Weak to FIRE",
        "Opening weakness hit and Mana cost");
  check(page(blocked["fight"]["miss"])["rows"] == blocked.at("rows"),
        "A missed cast spends nothing");
  auto warmup = cast(blocked, "Mana Shield", "you");
  for (int i = 0; i < 4; ++i)
    warmup = page(warmup.at("tick"));
  check(!warmup.contains("tick") && warmup["fight"]["ice"] &&
            warmup["fight"]["hp"] == warmup["fight"]["maxHp"] &&
            warmup["fight"]["power"] == 4,
        "Shield stops Pip and Mana refills before ICE");
  const auto freePlay = cast(warmup, "Frost Lance", "enemy");
  check(freePlay["rows"][0][0]["detail"] == std::to_string(afterIce) + " HP / Weak to ICE" &&
            freePlay.contains("tick"),
        "ICE damage starts free play");
  for (bool idle : {true, false}) {
    auto duel = freePlay;
    for (int i = 0; i < 220 && !duel.contains("award"); ++i) {
      std::string next = duel.at("tick");
      if (!idle) {
        bool picked = false;
        for (auto &face : duel.at("rows")[1]) {
          auto &drops = face.at("drops");
          if (drops.contains("enemy") && (!picked || face.at("focus"))) {
            next = drops.at("enemy");
            picked = true;
          }
        }
      }
      duel = page(next);
    }
    check(duel.at("award").at("lost") == idle && !duel.contains("tick"),
          "Bot should win against an idle player and lose to well-timed casts");
    check(page(duel["award"]["action"]) == opening, "Clean Arena replay");
  }
  const auto setup = page(menu[3][0]["action"]);
  check(setup["rows"].size() == balance.at("classes").size(), "Choose any Arena class");
  for (const auto &pick : setup.at("rows")) {
    const auto bots = page(pick[0]["action"]);
    check(bots.at("rows").size() == setup["rows"].size() + 1 &&
              page(bots["rows"].back()[0]["action"]) == setup,
          "Choose any opponent or change class");
    for (size_t i = 0; i < setup["rows"].size(); ++i) {
      const auto &choice = bots["rows"][i][0];
      const std::string start = choice["action"];
      const auto ready = page(start);
      check(ready["prompt"] == "Match starts in 3" && ready["tickMs"] == 500 &&
                ready["rows"][1][0]["drops"].empty(),
            "Countdown locks both hands");
      const auto live = page(start + "......");
      check(live["prompt"] == "Fight!" && live["title"] == "Arena 1v1  3:00" &&
                live["fight"]["target"] == "" && live.contains("tick") &&
                live["rows"][0][0]["label"] ==
                    "Pip / " + choice["label"].get<std::string>() + " bot",
            "Uncoached duel starts with selected opponent");
      for (const auto &face : live.at("rows")[1])
        check(!face.at("focus") && !face.at("drops").empty(),
              "Any affordable opening card without hints");
      check(page(live.at("fight").at("miss")) == live,
            "No hint on missed drop");
      auto attacked = page(live["rows"][1][0]["action"]);
      check(attacked["fight"]["power"] < live["fight"]["power"] &&
                attacked["rows"][0][0]["meter"] < 100,
            "Choose a different opening attack");
      check(page(attacked["rows"][3][0]["action"]) == ready &&
                page(attacked["rows"][3][1]["action"]) == setup,
            "Restart the same matchup or choose another");
    }
  }
  // The trailing C played Spring Rain. Slot C now contains the weaker Grove Song.
  const std::string rain = "spar/druid/mage/......B....C....A....D....D....B....A....A....A....D....C....A....B....C....C";
  const auto protectedPage = page(rain);
  check(protectedPage.at("rows")[2][0].at("label").dump().find("Regen ") != std::string::npos &&
            page("spar/druid/warlock/......A")["rows"][0][0]["detail"].dump().find("Seed ") != std::string::npos,
        "Show active regeneration and setup timers during sparring");
  check(page("runHE")["rows"][0][0]["detail"].dump().find("Echo ") != std::string::npos &&
            page("runHEK")["rows"].dump().find("Ward ") != std::string::npos,
        "Show setups and active wards during practice raids");
  const auto &song = protectedPage.at("rows")[1][2];
  check(song.at("label") == "Grove Song" && song.at("drops").empty() &&
            song.at("action") == rain, "Weaker regen must not be offered in practice");
  const auto rejected = page(rain + "C");
  check(rejected.at("fight").at("power") == protectedPage.at("fight").at("power") &&
            rejected.at("rows")[1][2].at("label") == "Grove Song",
        "Replaying a rejected practice cast must not pay or replace the card");
  const auto afterRain = page(rain + "........");
  check(afterRain.at("rows")[1][2].at("drops").contains("you"),
        "Grove Song becomes playable once Spring Rain expires");
  // Force a first-turn reflected double knockout. The attack lands first.
  auto mirror = balance;
  mirror["effects"]["quickWeight"] = 0;
  for (auto &cls : mirror["classes"]) {
    cls["arenaHp"] = 2;
    if (cls["id"] == "warlock")
      cls["arenaDeck"] = {"dark_mirror", "hex", "soul_needle", "veil"};
  }
  const auto doubleKO = query({{"op", "tutorial"}, {"route", "spar/warlock/warrior/......A.."},
                               {"balance", mirror}}).at("value");
  check(doubleKO.at("award").at("detail") == "Pip wins" &&
            doubleKO.at("prompt") == "Pip knocked you out.",
        "Practice must respect the room winner on a reflected double knockout");

  const std::string spar = "spar/mage/rogue/";
  auto fast = page(spar + std::string(16, '.'));
  check(fast.at("fight").at("hp") <
            page(spar + std::string(7, '.'))["fight"]["hp"],
        "Normal Arena bot attacks again within five seconds");
  const auto finished = page(spar + std::string(366, '.'));
  check(finished["award"]["lost"] == true && !finished.contains("tick") &&
            finished["prompt"] == "Pip knocked you out." &&
            page(finished["award"]["action"]) == page(spar),
        "Unattended match ends without coaching and can be replayed");
  auto current = page(home.at("rows")[0][0].at("action"));
  for (auto expected :
       {"Cleave", "Skeleton Archer", "Shield Wall", "YOU / Warrior",
        "INTERRUPT", "Skip 4 seconds", "Flame Brand", "Skeleton Archer"}) {
    std::string next, retry;
    for (const auto &row : current.at("rows"))
      for (const auto &item : row) {
        if (item.at("focus")) {
          check(next.empty() && item.at("label") == expected,
                "Unexpected practice target");
          next = item.at("action");
        } else if (item.at("action").get<std::string>().find('?') == 0)
          retry = item.at("action");
      }
    check(!next.empty() && !retry.empty(), "Missing practice controls");
    auto hint = page(retry);
    check(hint.at("rows") == current.at("rows") &&
              hint.at("prompt") != current.at("prompt"),
          "Wrong taps must give a hint without advancing");
    current = page(next);
  }
  check(current == page("pair"), "Second practice room");
  auto ghoul = page(current.at("rows")[1][0]["action"]);
  auto boss = page(ghoul.at("fight").at("other").at("action"));
  check(boss == page("boss0") && boss.contains("tick"),
        "Select the other monster");
  check(page("boss3").at("fight").at("hp") < boss.at("fight").at("hp"),
        "Boss hits on countdown");
  current = page(boss.at("rows")[1][2]["drop"]);
  check(current.at("title") == "VICTORY" &&
            current.at("rows")[0][0]["meter"] == 0,
        "Practice win");
  check(page(current.at("rows").back()[0]["action"]) == page("start"),
        "Replay resets practice");
  // A drop must resolve the full cast, including when a tap already selected
  // the card.
  for (auto route : {"start", "1", "2", "3", "4", "5", "6", "7"}) {
    auto scene = page(route);
    const auto &fight = scene.at("fight");
    const auto &rows = scene.at("rows");
    check(page(fight.at("miss")).at("rows") == rows,
          "Missed drop spent a card");
    int valid = 0;
    for (const auto &face : rows[rows.size() - 3]) {
      if (!face.contains("drop"))
        continue;
      ++valid;
      auto name = face.at("label");
      auto target = fight.at("target");
      auto next = page(face.at("drop"));
      check(
          (name == "Cleave" && target == "enemy" && next == page("2")) ||
              (name == "Shield Wall" && target == "you" && next == page("4")) ||
              (name == "Flame Brand" && target == "enemy" &&
               next == page("pair")),
          "Wrong drag outcome");
    }
    check(valid == (fight.at("target") == "" ? 0 : 1),
          "Unexpected playable cards");
  }
  auto run = page(current.at("award").at("action"));
  check(run.at("fight").at("other").at("meter") > 0 &&
            run.at("fight").at("ally").at("meter") < 100 &&
            !run.contains("tick"),
        "Pause at the first monster hit");
  run = page(run.at("rows")[1][1].at("drops").at("ally"));
  check(run.at("fight").at("ally").at("meter") == 100 && run.contains("tick"),
        "Bram caught Heal");
  int clears = 0;
  bool retaliation = false, warning = false, victory = false;
  for (int i = 0; i < 450; ++i) {
    if (run.contains("award")) {
      ++clears;
      if (run.at("award").at("detail") == "Raid victory!") {
        victory = true;
        break;
      }
      if (run.at("award").at("lost") == true)
        break;
      run = page(run.at("award").at("action"));
      continue;
    }
    auto &rows = run.at("rows");
    if (rows.size() == 5) {
      warning = true;
      run = page(rows[1][0]["action"]);
      continue;
    }
    auto &fight = run.at("fight");
    retaliation |= fight.at("hp") < fight.at("maxHp") ||
                   fight.at("ally").at("meter") < 100;
    std::string move;
    for (const auto &face : rows[1]) {
      auto &drops = face.at("drops");
      if (fight.at("hp") < 150 && face.at("label") == "Heal" &&
          drops.contains("you")) {
        move = drops.at("you");
        break;
      }
      if (fight.at("ally").at("meter") < 60 && face.at("label") == "Heal" &&
          drops.contains("ally")) {
        move = drops.at("ally");
        break;
      }
      if (move.empty() && drops.contains("enemy"))
        move = drops.at("enemy");
      if (move.empty() && drops.contains("other"))
        move = drops.at("other");
    }
    run = page(move.empty() ? run.at("tick").get<std::string>() : move);
  }
  check(clears == 3 && warning && retaliation && victory,
        "Simulated Raid must be winnable through the boss");
  auto findCard = [&](std::string route, std::string name) {
    const auto guide = page(route);
    for (const auto &row : guide.at("rows"))
      if (row[0].at("label") == name)
        return row[0];
    throw std::runtime_error("Missing " + name);
  };
  for (const auto &card : {findCard("ranger/arena2v2Deck", "Field Wrap"),
                           findCard("monk/arena2v2Deck", "Still Breath")})
    check(card.at("effects")[0].at("text").get<std::string>().find("Heals you for ") == 0,
          "Self-only heals in doubles");
  check(findCard("rogue/deck", "Smoke Veil").at("effects").dump().find("Clear poison") == std::string::npos &&
            findCard("cleric/arenaDeck", "Cleanse").at("effects").dump().find("Clear poison") != std::string::npos,
        "Class guide distinguishes Raid and duel cleansing");
  check(findCard("druid/arenaDeck", "Grove Song").at("effects")[0].at("text") ==
            "2% HP every second for 5s",
        "Grove Song duration in the singles guide");
  for (const auto &route : {"druid/deck", "druid/arena2v2Deck"})
    check(findCard(route, "Grove Song").at("effects")[0].at("text") ==
              "Team 2% HP every second for 3s",
          "Grove Song duration in the Raid and doubles guides");
  const auto smite = findCard("cleric/deck", "Smite");
  check(smite.at("detail") == "Cost: 2 Holy Light" &&
            smite.at("modes").size() == 3 &&
            smite.at("effects")[0].at("text") == "12 holy damage (base)",
        "Smite guide");
  const auto nova = findCard("cleric/deck", "Holy Nova").at("effects");
  check(nova[0].at("icon") == "effect_damage" &&
            nova[1].at("icon") == "effect_heal",
        "Mixed effects");
  const auto shield = findCard("cleric/arena2v2Deck", "Divine Shield");
  check(shield.at("detail") == "Cost: 4 Holy Light" &&
            shield.at("effects")[0].at("icon") == "effect_shield",
        "2v2 shield override");
  check(findCard("cleric/arena2v2Deck", "Heal").at("effects")[0].at("text") ==
            "Heals you or an ally for 15% HP",
        "2v2 heal override");
  for (const auto &hero : balance.at("classes"))
    for (auto mode : {"deck", "arenaDeck", "arena2v2Deck"}) {
      auto guide = page(hero.at("id").get<std::string>() + "/" + mode);
      check(guide.at("backToTutorial") == true && !home.contains("backToTutorial"),
            "All class guide tabs return to the tutorial menu");
      Json ids = Json::array();
      for (const auto &row : guide.at("rows"))
        for (const auto &item : row)
          if (auto art = item.at("art").get<std::string>();
              art.find("card_") == 0) {
            ids.push_back(art.substr(5));
            check(item.at("detail").get<std::string>().find("Cost: ") == 0,
                  "Guide cost");
            check(!item.at("effects").empty() && !item.at("modes").empty(),
                  "Missing effects or modes");
            for (const auto &effect : item.at("effects"))
              check(effect.at("icon") != "" && effect.at("text") != "",
                    "Unlabelled card effect");
          }
      check(ids == hero.at(mode), "Guide must show the exact mode deck");
    }
}
int main(int argc, char **argv) {
  try {
    check(argc == 2, "Expected the balance file");
    std::ifstream file(argv[1]);
    auto balance = Json::parse(file);
    drawTest(balance);
    tutorialTest(balance);
    check(
        query({{"op", "validateBalance"}, {"balance", balance}}).at("value") ==
            true,
        "Shipped balance failed native validation");
    auto bad = balance;
    bad["cards"][1]["wireId"] = bad.at("cards").at(0).at("wireId");
    check(
        query({{"op", "validateBalance"}, {"balance", bad}}).contains("error"),
        "Duplicate wire id passed validation");
    check(query({{"op", "grouped"}, {"value", INT64_MIN}}).at("value") ==
              "-9,223,372,036,854,775,808",
          "Signed score formatting");
    check(query({{"op", "clock"}, {"ms", 65000}}).at("value") == "1:05" &&
              query({{"op", "clock"}, {"ms", 1}}).at("value") == "0:01" &&
              query({{"op", "clock"}, {"ms", -5}}).at("value") == "0:00",
          "Room clock text rounds up like Swift TelegraphText.clock");
    auto words = query({{"op", "raidResultText"}}).at("value");
    check(words.at("points") == "+{0} POINTS · SCORE {1}" &&
              words.at("roomSummary") == "ROOM TIME {0} · COMBOS {1}" &&
              words.at("runSummary") == "RUN TIME {0} · COMBOS {1}",
          "Raid results take pre-grouped numbers in the Swift wording");
    check(
        query({{"op", "cleanName"}, {"raw", "  Zoë🔥  O'Neil"}}).at("value") ==
            "Zoë O'Neil",
        "Cross-platform name cleaning");
    check(query({{"op", "nameProblem"}, {"raw", "sh١it"}}).at("value") ==
              "Pick a different name",
          "The moderation key must drop Unicode decimal digits");
    auto bytes = balance.dump();
    auto size = static_cast<int32_t>(bytes.size());
    std::unique_ptr<rr_arena_hero, decltype(&rr_arena_destroy)> hero(
        rr_game_hero(bytes.data(), size, "mage", 0, nullptr), rr_arena_destroy);
    check(bool(hero), "Could not create a hero from the shared catalog");
    for (const auto *classes :
         {"[\"mage\",\"rogue\"]",
          "[\"mage\",\"warrior\",\"rogue\",\"cleric\"]"}) {
      std::unique_ptr<rr_arena_room, decltype(&rr_room_destroy)> room(
          rr_game_arena_room(bytes.data(), size, classes, 0, 0),
          rr_room_destroy);
      check(bool(room),
            "Could not create a tournament room from the shared catalog");
      rr_room_tick(room.get(), 1);
    }
    std::unique_ptr<rr_arena_bot, decltype(&rr_bot_destroy)> bot(
        rr_game_arena_bot(bytes.data(), size, 8), rr_bot_destroy);
    check(bool(bot), "Could not create a bot from the shared catalog");
    check(!rr_game_hero(bytes.data(), size, "unknown-class", 0, nullptr),
          "Unknown class created a hero");
  } catch (const std::exception &error) {
    std::cerr << error.what() << '\n';
    return 1;
  }
}
