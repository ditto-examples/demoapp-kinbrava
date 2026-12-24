#include "../catalog/Catalog.hpp"
#include "RaidState.hpp"
#include <cctype>

namespace raid {
using std::to_string;

// One local Easy run. The route is a replay of casts, one-second ticks and
// room advances. No table, persistent session, registration or result writer.
// A repeated action on the same frame always returns the same next frame.
struct PracticeRaid {
  Room room;
  Time now = 1000;
  string notice;
  Time noticeUntil = 0;
  bool learning = true;
  static constexpr const char *keys[] = {"enemy", "other", "you", "ally"};

  explicit PracticeRaid(const Json &b) : room(b, 7) {
    // Practice lets a new player read the hand between real attacks.
    if (int pct = num(b.at("effects"), "practiceDamagePct"))
      room.balance["difficulties"]["easy"]["damagePct"] = pct;
    room.hostPick("easy");
    room.addPlayer("you", "cleric", now);
    room.addPlayer("ally", "warrior", now);
    room.start(now, {});
    // Teach the first catch, then use the ordinary weighted deck.
    room.seats.front().deck = {"smite", "heal", "toll", "chime"};
    // Start at an actual hit so Heal always has a wounded target.
    room.seats[1].taunt = now + 1;
    room.monsters.front().attack = now;
    room.tick(now);
  }
  const Json &card(const Seat &seat, int index) const {
    return rrgame::lookup(room.balance.at("cards"), seat.deck.at(index));
  }
  bool inHand(const string &id) const {
    const auto &deck = room.seats.front().deck;
    const auto end = deck.begin() + num(room.raid(), "handSize");
    return std::find(deck.begin(), end, id) != end;
  }
  void say(string message) {
    notice = std::move(message);
    noticeUntil = now + 2500;
  }
  void help() {
    auto &bot = room.seats[1];
    if (!bot.up() || room.between() || room.over())
      return;
    int best = 0, wire = 0, foe = 0;
    for (int i = 0; i < num(room.raid(), "handSize"); ++i) {
      auto &c = card(bot, i);
      if (num(c, "cost") * 1000 > room.power(bot, now))
        continue;
      for (int j = 0; j < int(room.monsters.size()); ++j) {
        auto &m = room.monsters[j];
        if (m.hp <= 0)
          continue;
        auto [element, glow] = room.weakness(m, now);
        int score = num(c, "damage") *
                    (glow && element == str(c, "element")
                         ? num(room.balance.at("weakness"), "multiplier")
                         : 1);
        if (score > best) {
          best = score;
          wire = num(c, "wireId");
          foe = j;
        }
      }
    }
    if (wire)
      room.cast(bot.id, wire, now, foe, {});
  }
  void advance(char event) {
    if (event == '+') {
      if (!room.between())
        return;
      ++room.roomIndex;
      room.start(now, {});
      notice.clear();
      return;
    }
    if (room.between() || room.over())
      return;
    if (event == '.') {
      if (learning)
        return;
      now += 1000;
      room.events.clear();
      int before = room.seats[0].hp, ally = room.seats[1].hp;
      room.tick(now);
      help();
      const string recover =
          inHand("heal") ? "Drag Heal onto "
                         : "Play a card to draw another. Look for Heal.";
      if (before > room.seats[0].hp)
        say("You took " + to_string(before - room.seats[0].hp) + " damage. " +
            (inHand("heal") ? recover + "YOU." : recover));
      else if (ally > room.seats[1].hp)
        say("Bram took " + to_string(ally - room.seats[1].hp) + " damage. " +
            (inHand("heal") ? recover + "Bram." : recover));
      return;
    }
    if (event == '!') {
      if (str(room.cast("you", num(room.raid(), "interruptWireId"), now, 0, {}),
              "status") == "OK")
        say("Interrupted! Save Divine Shield for the next warning.");
      return;
    }
    int code = event - 'A';
    if (code < 0 || code >= 16)
      return;
    int index = code / 4, target = code % 4;
    auto &c = card(room.seats.front(), index);
    if (!legal(c, target))
      return;
    auto result =
        room.cast("you", num(c, "wireId"), now, target < 2 ? target : -1,
                  target < 2 ? std::nullopt : optional<string>(keys[target]));
    if (str(result, "status") != "OK")
      return;
    if (!room.heals.empty()) {
      int amount = room.resolve(room.heals.front(), "CAUGHT");
      say("Bram caught Heal! +" + to_string(amount) +
          (learning ? " HP. Drag Smite onto either enemy." : " HP."));
      learning = false;
    } else if (num(result, "damage")) {
      say(str(c, "name") + " dealt " + to_string(num(result, "damage")) +
          " damage" +
          (flag(result, "weaknessHit") ? "! Weakness matched."
                                       : ". Holy Light refills over time."));
    } else
      say(str(c, "name") + (target == 3 ? " on Bram!" : " on you!"));
  }

  bool legal(const Json &c, int target) const {
    auto &me = room.seats[0];
    if (room.over() || room.between() || !me.up() ||
        room.power(me, now) < num(c, "cost") * 1000)
      return false;
    if (learning)
      return flag(c, "healCatch") && target == 3;
    auto type = str(c, "target", "monster");
    if (type == "monster")
      return target < 2 && target < int(room.monsters.size()) &&
             room.monsters[target].hp > 0;
    if (target < 2 || (type == "ally" && target == 2) || (type == "self" && target != 2))
      return false;
    const auto &seat = room.seats[target - 2];
    return !seat.dead &&
           (flag(c, "healCatch") || flag(c, "revive") == seat.unconscious());
  }

  Json page(string log, int selected, bool retry) const {
    const auto &me = room.seats[0];
    const auto &bot = room.seats[1];
    const int power = room.power(me, now) / 1000,
              cap = num(room.balance.at("power"), "max");
    const auto tell = room.currentTell(now);
    const bool ended = room.over() || !me.up(), cleared = room.between();
    const bool interrupt =
        tell && !ended && me.interrupts < num(room.raid(), "interruptsPerRun");
    string route = log + (selected < 0 ? "" : to_string(selected));
    string miss = route + "?";
    string title = (room.kind == "boss"    ? "BOSS"
                    : room.kind == "elite" ? "ELITE"
                                           : "RAID") +
                   string("  ") + to_string(room.roomIndex + 1) + "/" +
                   to_string(room.roomCount());
    auto seconds = [&](Time at) {
      return to_string(max<Time>(0, at - now + 999) / 1000) + "s";
    };
    if (!learning && !ended && !cleared)
      title += room.enraged
                   ? "  FURY"
                   : "  " + seconds(room.startTime + room.clockLength());
    string prompt = room.kind == "boss"
                        ? "Defeat the boss and its ally. Stop the special "
                          "attack or shield its target."
                        : "Drag attacks onto either enemy. Match HOLY for "
                          "extra damage. At zero time, enemies attack faster.";
    if (room.enraged)
      prompt = "Time ran out! Enemies hit harder and faster. Finish the room.";
    if (!bot.up())
      prompt = bot.dead ? "Bram has fallen. Finish the room and watch your HP."
                        : "Bram is down! Drag Revive or Heal onto him within " +
                              seconds(bot.unconsciousUntil) + ".";
    if (!notice.empty() && now < noticeUntil && bot.up())
      prompt = notice;
    if (tell) {
      auto a = wire_def(room.balance.at("abilities"), tell->ability);
      string victim = !tell->target             ? "both heroes"
                      : *tell->target == "ally" ? "Bram"
                                                : "you";
      prompt = (a ? str(*a, "name") : "Special") + " in " + seconds(tell->end) +
               "! " + (interrupt ? "Tap INTERRUPT to cancel it. " : "") +
               (a && str(*a, "kind") == "heal" ? "The boss is healing."
                : inHand("divine_shield") &&
                        power >= num(rrgame::lookup(room.balance.at("cards"),
                                                    "divine_shield"),
                                     "cost")
                    ? "Shield " +
                          string(!tell->target     ? "one hero"
                                 : victim == "you" ? "yourself"
                                                   : "Bram") +
                          " before it lands."
                    : "It targets " + victim + ".");
    }
    if (learning)
      prompt = "You're the Cleric. Bram, your Warrior bot, took a hit! Drag "
               "Heal onto Bram. He catches it for you.";
    if (selected >= 0 && !tell)
      prompt = str(card(me, selected), "name") +
               " selected. Tap a highlighted target or drag the card there.";
    if (retry && !tell)
      prompt = learning
                   ? "Try again. Drag Heal onto Bram, your wounded teammate."
                   : "Check the gem cost and target. Attack enemies, heal or "
                     "shield heroes. Revive a fallen ally.";
    if (cleared)
      prompt = "Room clear! Regain " +
               to_string(num(room.raid(), "betweenRoomPower")) +
               " Holy Light in the next room. " +
               (room.roomIndex + 2 == room.roomCount()
                    ? "The boss is next!"
                    : "Watch for the elite's special attack.");
    if (ended)
      prompt = room.won
                   ? "You cleared every room with Bram! You dealt " +
                         to_string(me.run.damage) + " damage and restored " +
                         to_string(me.run.healing) + " HP."
                   : "You fell in battle. Try shielding just before a hit and "
                     "healing yourself between attacks.";
    auto tile = [](string label, string action, string art, string detail = "",
                   int meter = -1, bool focus = false) {
      return Json{{"label", label},
                  {"action", action},
                  {"art", art},
                  {"detail", detail},
                  {"meter", meter},
                  {"focus", focus},
                  {"frame", focus ? "button_frame_on" : "button_frame"}};
    };
    Json hand = Json::array();
    string actions[4] = {miss, miss, miss, miss};
    for (int i = 0; i < 4; i++) {
      const auto &c = card(me, i);
      Json drops = Json::object();
      for (int j = 0; j < 4; j++)
        if (legal(c, j)) {
          string go = log + char('A' + 4 * i + j);
          drops[keys[j]] = go;
          if (selected == i)
            actions[j] = go;
        }
      bool ready = !drops.empty();
      auto face = tile(str(c, "name"), ready ? log + to_string(i) : miss,
                       "card_" + str(c, "id"), to_string(num(c, "cost")), -1,
                       i == selected || (learning && ready));
      face["wireId"] = num(c, "wireId");
      face["drops"] = drops;
      hand.push_back(face);
    }
    auto foe = [&](int i) {
      auto &m = room.monsters.at(i);
      const auto &def = *m.def;
      auto art = find_def(room.balance.at("monsters"),
                          str(def, "art", str(def, "id")));
      auto [weak, glow] = room.weakness(m, now);
      std::transform(weak.begin(), weak.end(), weak.begin(),
                     [](char c) { return char(std::toupper(c)); });
      string detail = to_string(m.hp) + " HP";
      if (m.hp)
        detail += " / " + (tell && tell->monster == i ? seconds(tell->end)
                           : glow                     ? weak
                                                      : seconds(m.attack));
      if (const auto effects = m.chains.label(now); m.hp && !effects.empty())
        detail += " / " + effects;
      return tile(str(def, "name"), actions[i],
                  "monster_" + to_string(num(*art, "wireId")), detail,
                  100 * m.hp / m.maxHp, actions[i] != miss);
    };
    auto enemy = foe(0);
    auto ward = [&](const auto &seat) -> string {
      const auto &p = seat.protection;
      return p.ward && now < p.wardEnd ? " / Ward " + to_string(p.ward) : "";
    };
    auto you = tile("YOU / Cleric" + ward(me), actions[2], "class_cleric",
                    to_string(me.hp) + " HP / Holy Light " + to_string(power) +
                        "/" + to_string(cap),
                    100 * power / cap, actions[2] != miss);
    auto ally = tile("Bram / Bot", actions[3], "class_warrior",
                     to_string(bot.hp) + " / " + to_string(bot.maxHp) + " HP" + ward(bot),
                     100 * bot.hp / bot.maxHp, actions[3] != miss);
    Json rows = {{enemy}};
    if (interrupt)
      rows.push_back(Json::array(
          {tile("INTERRUPT", log + "!", "tutorial_interrupt", "", -1, true)}));
    rows.push_back(hand);
    rows.push_back(Json::array({you}));
    rows.push_back(
        Json::array({tile(ended ? "Tutorial" : "Restart",
                          ended ? "start" : "run", "tutorial_replay"),
                     tile("Class guide", "cleric/deck", "menu_demo")}));
    Json fight = {{"hp", me.hp},        {"maxHp", me.maxHp},
                  {"cap", cap},         {"power", power},
                  {"ally", ally},       {"target", learning ? "ally" : ""},
                  {"miss", miss},       {"fire", false},
                  {"wing", room.wing()}};
    if (room.monsters.size() > 1)
      fight["other"] = foe(1);
    Json result = {
        {"title", title}, {"prompt", prompt}, {"rows", rows}, {"fight", fight}};
    if (ended || cleared) {
      bool victory = room.won || (cleared && !ended);
      result["award"] =
          tile(ended ? "Play again" : "Next room", ended ? "run" : log + "+",
               victory ? "tourney_champion" : "effect_shield",
               room.won ? "Raid victory!"
               : ended  ? "Try again"
                        : "Room cleared!",
               -1, true);
      result["award"]["lost"] = !victory;
    } else if (!learning)
      result["tick"] = log + "." + (selected < 0 ? "" : to_string(selected));
    return result;
  }
};
} // namespace raid

namespace rrgame {
Json simulation(const Json &b, const string &input) {
  string route = input;
  bool retry = route.back() == '?';
  if (retry)
    route.pop_back();
  int selected = -1;
  if (route.back() >= '0' && route.back() <= '3') {
    selected = route.back() - '0';
    route.pop_back();
  }
  raid::PracticeRaid run(b);
  for (size_t i = 3; i < route.size(); ++i)
    run.advance(route[i]);
  return run.page(route, selected, retry);
}
} // namespace rrgame
