#include "Catalog.hpp"
#include "../ArenaCards.hpp"
#include <algorithm>
#include <cctype>
#include <memory>

namespace rrgame {
namespace {
using std::to_string;
constexpr int heroSeat = 0, pip = 1;
constexpr int64_t second = 1000;
constexpr int64_t lessonBotInterval = 5 * second;

string glow(const rr_arena_view &view) {
  if (!view.glowing)
    return "";
  auto element = arenaElementName(view.weakness);
  std::transform(element.begin(), element.end(), element.begin(),
                 [](unsigned char c) { return char(std::toupper(c)); });
  return element;
}

// Like practice Raid, a route is an immutable replay, local to the screen.
// A-D identify hand positions, '.' advances the clock, '?' requests a hint.
// No peer, tournament, matchmaking or record writer participates.
struct PracticeDuel {
  const Json &b;
  const Json &player, &opponent, &arena;
  const string restart;
  const bool guided;
  std::unique_ptr<rr_arena_room, decltype(&rr_room_destroy)> room;
  int64_t now = 0;
  int casts = 0;
  string message;
  int64_t until = 0;

  PracticeDuel(const Json &balance, const string &hero, const string &bot,
               const string &start)
      : b(balance), player(lookup(b.at("classes"), hero)),
        opponent(lookup(b.at("classes"), bot)), arena(b.at("arena")),
        restart(start), guided(start == "duel"),
        room(arenaRoom(b, {hero, bot}, 0, 1u << pip), rr_room_destroy),
        now(guided ? 0 : -duration(arena, "countdownMs")) {
    require(room != nullptr, "Could not start the Arena duel");
  }

  static string portrait(const Json &hero, bool bot) {
    const string id = word(hero, "id");
    if (id == "druid") return "portrait_25";
    if (id == "warlock") return "portrait_26";
    if (id == "ranger") return "portrait_27";
    if (id == "monk") return "portrait_28";
    if (id == "warrior")
      return bot ? "portrait_03" : "portrait_01";
    if (id == "cleric")
      return bot ? "portrait_10" : "portrait_07";
    if (id == "rogue")
      return bot ? "portrait_06" : "portrait_02";
    return bot ? "portrait_04" : "portrait_08";
  }
  const Json &card(int wire) const {
    for (const auto &c : b.at("cards"))
      if (number(c, "wireId") == wire)
        return c;
    throw std::invalid_argument("Missing Arena card");
  }
  vector<int32_t> hand() const {
    vector<int32_t> ids(rr_room_hand(room.get(), heroSeat, nullptr, 0));
    rr_room_hand(room.get(), heroSeat, ids.data(), int(ids.size()));
    return ids;
  }
  rr_arena_view view(int seat) const {
    return rr_room_view(room.get(), seat, std::max<int64_t>(0, now));
  }
  void advance(char action) {
    if (rr_room_result_of(room.get()).ended)
      return;
    if (action == '.') {
      if (!guided) {
        // The Arena room enforces the normal 1.5 s bot cadence. During
        // the countdown no one may cast and no match time is spent.
        now += second / 2;
        if (now <= 0)
          return;
        rr_room_tick(room.get(), now);
      } else {
        now += second;
        // A slower opponent gives beginners time to read. All hits, heals,
        // poison, power and cooldowns still run on the Arena clock.
        if ((now - second) % lessonBotInterval == 0)
          rr_room_tick(room.get(), now);
        else
          view(heroSeat);
      }
    } else {
      require(now >= 0, "Arena countdown is still running");
      const int id = hand().at(action - 'A');
      const int target =
          word(card(id), "target", "monster") == "monster" ? pip : heroSeat;
      // A stale action can reach a stronger regeneration effect. Leave the
      // hand and power intact, just as the live room does on a denied cast.
      if (rr_room_cast(room.get(), heroSeat, id, target, now) != RR_CAST_OK)
        return;
      ++casts;
    }
    rr_room_event event{};
    while (rr_room_event_next(room.get(), &event)) {
      if (event.kind == 1) {
        const auto name = word(card(event.card), "name");
        if (!guided) {
          const string who = event.caster == heroSeat ? "You" : "Pip";
          message = who + " used " + name + ". " +
                    (event.blocked ? "Blocked!"
                                   : to_string(event.damage) +
                                         (event.weak ? " damage! Weakness hit."
                                                     : " damage."));
        } else if (event.blocked)
          message = event.caster == heroSeat
                        ? "Pip dodged " + name + "."
                        : "Mana Shield blocked " + name + "!";
        else if (event.caster == pip)
          message = "Pip hit you for " + to_string(event.damage) + " with " +
                    name + ".";
        else
          message = name + " dealt " + to_string(event.damage) + " damage" +
                    (event.weak ? "! Weakness matched." : ".");
      } else if (event.kind == 4) {
        message = guided && event.caster == heroSeat
                      ? "Mana Shield is up. It blocks the next hit."
                  : event.caster == heroSeat
                      ? "You used " + word(card(event.card), "name") + "."
                      : "Pip used " + word(card(event.card), "name") + ".";
      } else
        continue;
      until = now + 2 * second;
    }
  }

  Json page(const string &log, bool retry) const {
    const auto me = view(heroSeat), foe = view(pip);
    const auto result = rr_room_result_of(room.get());
    const auto left = (rr_room_remaining(room.get()) + 999) / second;
    const string clock = to_string(left / 60) + ":" +
                         (left % 60 < 10 ? "0" : "") + to_string(left % 60);
    const int power = me.power_milli / 1000, cap = number(b.at("power"), "max");
    const auto enemyGlow = glow(foe);
    const auto ids = hand();
    const auto holding = [&](const string &name) {
      return std::any_of(ids.begin(), ids.end(),
                         [&](int id) { return word(card(id), "id") == name; });
    };
    const auto myGlow = glow(me);
    const auto multiplier =
        to_string(number(b.at("weakness"), "multiplier")) + "x";
    const auto iceStart = duration(arena, "glowMs") + duration(arena, "darkMs");
    const bool waiting = guided ? casts == 2 && now < iceStart : now < 0;
    const string required = !guided      ? ""
                            : casts == 0 ? "firebolt"
                            : casts == 1 ? "mana_shield"
                            : casts == 2 ? "frost_lance"
                                         : "";
    const string miss = guided ? log + "?" : log;
    string prompt, target;
    if (!guided) {
      if (waiting)
        prompt = "Match starts in " + to_string((-now + second - 1) / second);
      else if (now < until)
        prompt = message;
      else
        prompt = now == 0
                     ? "Fight!"
                     : word(player, "name") + " vs " + word(opponent, "name");
    } else if (casts == 0) {
      target = "enemy";
      prompt = "You're the Mage. Knock Pip out to win. Drag Firebolt onto Pip "
               "during FIRE for " +
               multiplier + " damage.";
    } else if (casts == 1) {
      target = "you";
      prompt = message + " Drag Mana Shield onto YOU to block Pip's next hit.";
    } else if (waiting) {
      prompt = (now == 0 ? "Shield ready! " : "Blocked! ") +
               string("Mana refills over time. Watch for Pip's weakness to "
                      "change to ICE.");
    } else if (casts == 2) {
      target = "enemy";
      prompt = "Pip glows ICE! Drag Frost Lance onto Pip. It deals extra "
               "damage in Arena without freezing.";
    } else if (casts == 3 && now < iceStart + 2 * second) {
      prompt = "Choose your cards! Tap or drag to cast. If time runs out, "
               "the higher HP percentage wins.";
    } else if (now < until) {
      prompt = message + " Drag a card or tap it to cast.";
    } else if (foe.shielded) {
      prompt = "Pip can dodge the next attack. Wait for the dodge to expire or "
               "use a cheap attack.";
    } else if (me.poisoned) {
      prompt = "Poison damages you over time. Siphon heals you for the damage "
               "it deals.";
    } else if (!enemyGlow.empty()) {
      prompt = "Match " + enemyGlow + " for " + multiplier +
               " damage. When the glow fades, attacks deal normal damage.";
    } else if (me.hp < me.max_hp && holding("siphon")) {
      prompt = "Siphon heals you for the damage it deals. Cast it on Pip to "
               "recover HP.";
    } else {
      prompt = "Knock Pip out, or finish with a higher percentage of HP when "
               "time runs out.";
    }
    if (guided && retry && !waiting && casts < 3)
      prompt = "Try again. " + prompt;
    if (guided && retry && casts >= 3)
      prompt = "Check the Mana cost. Drag attacks onto Pip and Mana Shield "
               "onto YOU.";
    const auto tile = [](string label, string action, string art,
                         string detail = "", int meter = -1,
                         bool focus = false) {
      return Json{{"label", label},
                  {"action", action},
                  {"art", art},
                  {"detail", detail},
                  {"meter", meter},
                  {"focus", focus},
                  {"frame", focus ? "button_frame_on" : "button_frame"}};
    };
    Json cards = Json::array();
    for (int id : ids) {
      const auto &c = card(id);
      const string name = word(c, "id");
      const bool attack = word(c, "target", "monster") == "monster";
      bool eligible =
          !result.ended && !waiting && (required.empty() || name == required);
      const int payment = number(c, "hpCostPct");
      const bool playable = eligible && number(c, "cost") <= power &&
          canProtect(room.get(), heroSeat, id) &&
          (!payment || (power < cap && me.hp > std::max(1, me.max_hp * payment / 100)));
      const string next = log + char('A' + cards.size());
      auto element = word(c, "element");
      std::transform(element.begin(), element.end(), element.begin(),
                     [](unsigned char ch) { return char(std::toupper(ch)); });
      const bool match = foe.glowing && element == enemyGlow;
      auto face = tile(word(c, "name"), playable ? next : miss, "card_" + name,
                       to_string(number(c, "cost")), -1,
                       guided && eligible &&
                           (!required.empty() || (match && playable)));
      face["wireId"] = id;
      face["drops"] = Json::object();
      if (playable)
        face["drops"][attack ? "enemy" : "you"] = next;
      face["summary"] = utility("cardSummary", {{"card", c}, {"heal", b.at("heal")},
                                                {"duel", true}, {"solo", true}});
      cards.push_back(face);
    }
    auto status = [&](int seat, const rr_arena_view &v, const Json &hero,
                      const string &weak) {
      string line;
      if (v.shielded)
        line += word(hero, "id") == "rogue" ? " / DODGE" : " / SHIELD";
      if (v.poisoned)
        line += " / POISONED";
      if (v.marked)
        line += " / MARKED";
      const string effects = rr_room_effects(room.get(), seat, std::max<int64_t>(0, now));
      if (!effects.empty())
        line += " / " + effects;
      if (!weak.empty())
        line += " / Weak to " + weak;
      return line;
    };
    const string resource = word(player, "powerName");
    auto enemy =
        tile("Pip / " + word(opponent, "name") + " bot", miss,
             portrait(opponent, true),
             to_string(foe.hp) + " HP" + status(pip, foe, opponent, enemyGlow),
             100 * foe.hp / foe.max_hp);
    auto you =
        tile("YOU / " + word(player, "name") + status(heroSeat, me, player, myGlow), miss,
             portrait(player, false),
             to_string(me.hp) + " HP / " + resource + " " + to_string(power) +
                 "/" + to_string(cap),
             100 * power / cap);
    Json fight = {{"arena", true},
                  {"wing", "arena_colosseum"},
                  {"target", target},
                  {"miss", miss},
                  {"powerName", resource},
                  {"hp", me.hp},
                  {"maxHp", me.max_hp},
                  {"power", power},
                  {"cap", cap},
                  {"fire", enemyGlow == "FIRE"},
                  {"ice", enemyGlow == "ICE"}};
    Json page = {{"title", "Arena 1v1  " + clock},
                 {"prompt", prompt},
                 {"fight", fight},
                 {"rows",
                  {{enemy},
                   cards,
                   {you},
                   {tile(result.ended ? "Tutorial" : "Restart",
                         result.ended ? "" : restart, "tutorial_replay"),
                    guided ? tile("Class guide", "mage/arenaDeck", "menu_demo")
                           : tile("New matchup", "spar", "tourney_1v1")}}}};
    if (!guided)
      page["tickMs"] = second / 2;
    if (result.ended) {
      // Peer Arena draws equal HP shares on timeout (no tournament damage
      // tiebreak).
      const int mine = me.hp * 1000 / me.max_hp,
                theirs = foe.hp * 1000 / foe.max_hp;
      // A reflected hit can knock out both heroes. The room knows
      // which knockout happened first, even when both HP shares are zero.
      const bool knockout = result.reason == 1;
      const bool won = knockout ? result.winner == heroSeat : mine > theirs;
      const bool draw = !knockout && mine == theirs;
      page["prompt"] =
          knockout
              ? (won       ? "You knocked Pip out!"
                 : !guided ? "Pip knocked you out."
                           : "Pip knocked you out. Try timing Mana "
                             "Shield before a hit.")
              : "Time! You finished with " + to_string(mine / 10) +
                    "% HP and Pip with " + to_string(theirs / 10) + "% HP.";
      page["award"] =
          tile("Play again", restart, won ? "tourney_champion" : "mode_arena",
               draw  ? "Draw"
               : won ? "Arena victory!"
                     : "Pip wins",
               -1, true);
      page["award"]["lost"] = !won;
    } else if (!guided || waiting || casts >= 3)
      page["tick"] = log + ".";
    return page;
  }
};
} // namespace
Json practiceArena(const Json &balance, string route) {
  const bool retry = route.back() == '?';
  if (retry)
    route.pop_back();
  string hero = "mage", bot = "rogue";
  size_t start = 4;
  if (route.rfind("spar/", 0) == 0) {
    const auto split = route.find('/', 5);
    const auto last = route.find('/', split + 1);
    require(last != string::npos, "Missing Arena matchup");
    hero = route.substr(5, split - 5);
    bot = route.substr(split + 1, last - split - 1);
    start = last + 1;
  }
  auto rules = balance;
  if (route.rfind("duel", 0) == 0) {
    rules["effects"]["quickWeight"] = 0;
    for (auto& cls : rules["classes"]) {
      if (cls["id"] == "mage") cls["arenaDeck"] = {"firebolt","frost_lance","scorch","siphon","mana_shield"};
      if (cls["id"] == "rogue") cls["arenaDeck"] = {"backstab","poison_dagger","exploit","venom_cloud","shadowstep","bandage"};
    }
  }
  PracticeDuel duel(rules, hero, bot, route.substr(0, start));
  for (size_t i = start; i < route.size(); ++i)
    duel.advance(route[i]);
  return duel.page(route, retry);
}
} // namespace rrgame
