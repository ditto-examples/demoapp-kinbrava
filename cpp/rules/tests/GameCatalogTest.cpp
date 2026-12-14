#include "../third_party/nlohmann/json.hpp"
#include "rrgame.h"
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
int main(int argc, char **argv) {
  try {
    check(argc == 2, "Expected the balance file");
    std::ifstream file(argv[1]);
    auto balance = Json::parse(file);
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
