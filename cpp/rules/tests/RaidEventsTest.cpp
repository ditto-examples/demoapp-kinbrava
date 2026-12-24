#include "../third_party/nlohmann/json.hpp"
#include "rrraid.h"
#include <fstream>
#include <iostream>
#include <memory>
#include <string>

using Json = nlohmann::json;
namespace {
Json balance;
void check(bool condition, const std::string &message) {
  if (!condition)
    throw std::runtime_error(message);
}
struct Room {
  std::unique_ptr<rr_raid, decltype(&rr_raid_destroy)> raid{nullptr,
                                                           rr_raid_destroy};
  Room() {
    auto bytes = balance.dump();
    raid.reset(rr_raid_create(bytes.data(), static_cast<int32_t>(bytes.size()), 7));
    check(bool(raid), "Could not create a raid room");
  }
  Json run(Json request) {
    auto bytes = request.dump();
    std::unique_ptr<char, decltype(&rr_raid_free)> text(
        rr_raid_command(raid.get(), bytes.data(),
                        static_cast<int32_t>(bytes.size())),
        rr_raid_free);
    check(bool(text), "No reply");
    auto reply = Json::parse(text.get());
    check(!reply.contains("error"), reply.value("error", ""));
    return reply.at("value");
  }
  Json drain() { return run({{"op", "drainEvents"}}); }
  void add(const std::string &id, const std::string &cls) {
    run({{"op", "addPlayer"}, {"id", id}, {"classId", cls}, {"nowMs", 0}});
  }
  void startRoom(long long now = 0) {
    run({{"op", "startRoom"}, {"nowMs", now}});
  }
  Json view(long long now) { return run({{"op", "view"}, {"nowMs", now}}); }
  Json cast(const std::string &id, int wire, long long now, int monster = 0,
            const char *target = nullptr) {
    Json q = {{"op", "cast"}, {"id", id}, {"cardWireId", wire},
              {"nowMs", now}, {"monsterIndex", monster}};
    if (target)
      q["targetPlayerId"] = target;
    return run(q);
  }
};
Json card(int wire) {
  for (auto &c : balance.at("cards"))
    if (c.at("wireId") == wire)
      return c;
  throw std::runtime_error("Unknown card");
}
Json cardNamed(const std::string &id) {
  for (auto &c : balance.at("cards"))
    if (c.at("id") == id)
      return c;
  throw std::runtime_error("Unknown card " + id);
}
bool targetsMonster(const Json &c) {
  return !c.contains("target") || c.at("target") == "monster";
}
Json hand(Room &room, const std::string &id, long long now) {
  auto view = room.view(now);
  for (auto &p : view.at("players"))
    if (p.at("id") == id)
      return p.at("hand");
  throw std::runtime_error("No such seat " + id);
}
// The cheapest hand card that targets a monster.
int cheapestAttack(Room &room, const std::string &id, long long now) {
  int best = -1;
  for (int wire : hand(room, id, now))
    if (targetsMonster(card(wire)) &&
        (best < 0 || card(wire).at("cost") < card(best).at("cost")))
      best = wire;
  check(best >= 0, "No attack in the hand");
  return best;
}
Json castFirstAttack(Room &room, const std::string &id, long long now) {
  return room.cast(id, cheapestAttack(room, id, now), now);
}
// Rotates the deck with attack casts until `wire` is in the hand. Returns the
// time after the rotation (every step lets the power refill).
long long bring(Room &room, const std::string &id, int wire, long long now) {
  for (int step = 0; step < 12; ++step) {
    bool in = false;
    for (int w : hand(room, id, now))
      in = in || w == wire;
    if (in)
      return now;
    now += 3000;
    castFirstAttack(room, id, now);
    room.run({{"op", "setMonsterHpForTest"}, {"index", 0}, {"hp", 1000000}});
  }
  throw std::runtime_error("Could not bring the card into the hand");
}
std::vector<Json> ofType(const Json &events, const std::string &type) {
  std::vector<Json> out;
  for (auto &e : events)
    if (e.at("type") == type)
      out.push_back(e);
  return out;
}
int indexOf(const Json &events, const std::string &type) {
  for (size_t i = 0; i < events.size(); ++i)
    if (events[i].at("type") == type)
      return int(i);
  return -1;
}

void roomStartedMarksTheRunStart() {
  Room room;
  room.add("a", "mage");
  room.drain();
  room.startRoom(0);
  auto started = ofType(room.drain(), "RoomStarted");
  check(started.size() == 1, "One RoomStarted when the run starts");
  check(started[0].at("roomIndex") == 0 && started[0].at("runStart") == true &&
            !started[0].at("wing").get<std::string>().empty() &&
            started[0].at("kind").is_string(),
        "The first room is the run start with a wing");
  room.run({{"op", "clearRoomForTest"}, {"nowMs", 1000}});
  room.run({{"op", "hostContinue"}, {"nowMs", 1000}});
  room.drain();
  room.run({{"op", "tick"}, {"nowMs", 2000}});
  started = ofType(room.drain(), "RoomStarted");
  check(started.size() == 1, "One RoomStarted for the next room");
  check(started[0].at("roomIndex") == 1 && started[0].at("runStart") == false,
        "The second room is not a run start");
}
void cardKillEmitsMonsterDiedThenCastLanded() {
  Room room;
  room.add("a", "mage");
  room.startRoom(0);
  room.run({{"op", "setMonsterHpForTest"}, {"index", 0}, {"hp", 1}});
  room.drain();
  int wire = cheapestAttack(room, "a", 0);
  room.cast("a", wire, 0);
  auto events = room.drain();
  int died = indexOf(events, "MonsterDied"), landed = indexOf(events, "CastLanded");
  check(died >= 0 && landed > died, "MonsterDied comes before CastLanded");
  check(events[died].at("monsterIndex") == 0 && events[died].at("byId") == "a" &&
            events[died].at("cause") == "card",
        "A card kill is MonsterDied cause card");
  auto &l = events[landed];
  check(l.at("attack") == true && l.at("kills") >= 1 && l.at("byId") == "a" &&
            l.at("cardWireId") == wire &&
            l.at("element") == card(wire).value("element", "none") &&
            l.at("heal") == false,
        "CastLanded for a kill");
}
void castLandedCarriesWeaknessAndNoKill() {
  Room room;
  room.add("a", "mage");
  room.startRoom(0);
  room.drain();
  auto result = castFirstAttack(room, "a", 0);
  auto events = room.drain(); // one drain: the death check below reads the cast's own events
  auto landed = ofType(events, "CastLanded");
  check(landed.size() == 1, "One CastLanded per cast");
  check(landed[0].at("kills") == 0 &&
            landed[0].at("weaknessHit") == result.value("weaknessHit", false),
        "No kill and the cast result's weakness");
  check(ofType(events, "MonsterDied").empty(), "No death on a full monster");
}
void supportCastLandedIsHealOrNot() {
  Room room;
  room.add("a", "cleric");
  room.add("b", "warrior");
  room.startRoom(0);
  long long now = bring(room, "a", 404, 0);
  room.run({{"op", "setHeroHpForTest"}, {"id", "a"}, {"hp", 1}});
  room.drain();
  auto result = room.cast("a", 404, now, 0, "a");
  check(result.at("status") == "OK", "The heal cast is accepted");
  auto landed = ofType(room.drain(), "CastLanded");
  check(landed.size() == 1 && landed[0].at("attack") == false &&
            landed[0].at("heal") == true && landed[0].at("kills") == 0,
        "A heal is a support CastLanded with heal true");
  now = bring(room, "b", 104, now + 3000);
  room.drain();
  result = room.cast("b", 104, now, 0, "b");
  check(result.at("status") == "OK", "The shield wall cast is accepted");
  landed = ofType(room.drain(), "CastLanded");
  check(landed.size() == 1 && landed[0].at("attack") == false &&
            landed[0].at("heal") == false,
        "A shield is a support CastLanded without heal");
}
void attackThatHealsIsHeal() {
  Room room;
  room.add("a", "cleric");
  room.startRoom(0);
  long long now = bring(room, "a", 403, 0);
  room.drain();
  auto result = room.cast("a", 403, now, 0);
  check(result.at("status") == "OK", "The holy nova cast is accepted");
  auto landed = ofType(room.drain(), "CastLanded");
  check(landed.size() == 1 && landed[0].at("attack") == true &&
            landed[0].at("heal") == true,
        "Holy Nova is an attack that heals the party");
}
void refusedCastEmitsNothing() {
  Room room;
  room.add("a", "mage");
  room.startRoom(0);
  room.drain();
  int refused = 0;
  for (int i = 0; i < 8; ++i) {
    auto result = castFirstAttack(room, "a", 0);
    if (result.at("status") == "NO_POWER")
      ++refused;
    auto landed = ofType(room.drain(), "CastLanded");
    check(landed.size() == (result.at("status") == "OK" ? 1u : 0u),
          "CastLanded only when the cast is OK");
  }
  check(refused > 0, "The power ran out in the loop");
}
void poisonKillIsMonsterDied() {
  Room room;
  room.add("a", "rogue");
  room.startRoom(0);
  long long now = bring(room, "a", 502, 0);
  room.cast("a", 502, now);
  check(room.view(now).at("monsters")[0].at("poisoned") == true,
        "The monster is poisoned");
  room.run({{"op", "setMonsterHpForTest"}, {"index", 0}, {"hp", 1}});
  room.drain();
  auto tickMs = balance.at("effects").at("poisonTickMs").get<long long>();
  room.run({{"op", "tick"}, {"nowMs", now + tickMs + 1}});
  auto events = room.drain();
  auto ticks = ofType(events, "PoisonTick");
  auto died = ofType(events, "MonsterDied");
  check(ticks.size() == 1 && ticks[0].at("killed") == true, "The poison killed");
  check(died.size() == 1 && died[0].at("cause") == "poison" &&
            died[0].at("byId") == "a" && died[0].at("monsterIndex") == 0,
        "A poison kill is MonsterDied cause poison by the caster");
}
void splashKillIsMonsterDied() {
  Room room;
  room.add("a", "mage");
  room.add("b", "mage");
  room.startRoom(0);
  check(room.view(0).at("monsters").size() == 2, "Two monsters for two heroes");
  // A mage's frost_lance (ice) then firebolt (fire) from the other seat.
  long long now = bring(room, "a", 202, 0);
  now = bring(room, "b", 201, now);
  now = bring(room, "a", 202, now);
  room.run({{"op", "setMonsterHpForTest"}, {"index", 1}, {"hp", 1}});
  room.run({{"op", "setMonsterHpForTest"}, {"index", 0}, {"hp", 100000}});
  room.drain();
  room.cast("a", 202, now, 0);
  room.cast("b", 201, now + 100, 0);
  auto events = room.drain();
  int splash = indexOf(events, "Splash");
  check(splash >= 0, "The ice and fire cards made a Splash");
  auto died = ofType(events, "MonsterDied");
  check(died.size() == 1 && died[0].at("cause") == "splash" &&
            died[0].at("monsterIndex") == 1 && died[0].at("byId") == "b",
        "A splash kill is MonsterDied cause splash");
  check(indexOf(events, "MonsterDied") > splash, "MonsterDied follows Splash");
  check(events.back().at("type") == "CastLanded" &&
            events.back().at("byId") == "b",
        "The killing cast's CastLanded is last");
}
void interruptEmitsNoCastLanded() {
  Room room;
  room.add("a", "mage");
  room.startRoom(0);
  room.drain();
  int wire = balance.at("raid").at("interruptWireId");
  room.cast("a", wire, 0);
  check(ofType(room.drain(), "CastLanded").empty(), "No CastLanded for an interrupt");
}
} // namespace

int main(int argc, char **argv) {
  try {
    check(argc == 2, "Expected the balance file");
    std::ifstream file(argv[1]);
    balance = Json::parse(file);
    balance["effects"]["quickWeight"] = 0; // Event fixtures require scripted hand rotation.
    roomStartedMarksTheRunStart();
    cardKillEmitsMonsterDiedThenCastLanded();
    castLandedCarriesWeaknessAndNoKill();
    supportCastLandedIsHealOrNot();
    attackThatHealsIsHeal();
    refusedCastEmitsNothing();
    poisonKillIsMonsterDied();
    splashKillIsMonsterDied();
    interruptEmitsNoCastLanded();
  } catch (const std::exception &error) {
    std::cerr << error.what() << '\n';
    return 1;
  }
}
