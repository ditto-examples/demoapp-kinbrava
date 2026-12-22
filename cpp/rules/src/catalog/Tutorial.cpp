#include "Catalog.hpp"
#include <algorithm>

namespace rrgame {
Json simulation(const Json &, const string &);
namespace {
// Every action is a local destination. Only practice matches advance a clock.
// No table, player roster or event record is involved.
Json tile(string label, string action, bool focus, string detail, string art,
          int meter = -1, string frame = "button_frame") {
  if (focus)
    frame = "button_frame_on";
  else if (meter >= 0)
    frame = "you_card_frame";
  return {{"frame", frame}, {"label", label},   {"action", action},
          {"focus", focus}, {"detail", detail}, {"art", art},
          {"meter", meter}};
}

string cardFrame(const Json &card) {
  const auto element = word(card, "element");
  if (element == "holy")
    return "card_frame_gold";
  if (element == "physical")
    return "card_frame_steel";
  return "card_frame_" + (element.empty() ? "support" : element);
}

Json screen(string title, string prompt, Json rows) {
  return {{"title", title}, {"prompt", prompt}, {"rows", rows}};
}

// One line per effect so, for example, Holy Nova teaches both damage and
// healing. Use base damage: the opponent, difficulty and timing are unknown in
// the guide.
Json cardEffects(const Json &b, const Json &c, const string &mode) {
  using std::to_string;
  const bool raid = mode == "deck", duel = mode == "arenaDeck";
  Json effects = Json::array();
  auto add = [&](string icon, string text) {
    effects.push_back({{"icon", "effect_" + icon}, {"text", text}});
  };
  auto n = [&](const char *key) { return number(c, key); };
  auto seconds = [](int ms) {
    if (ms % 1000 == 0)
      return to_string(ms / 1000) + "s";
    return to_string(ms) + " ms";
  };
  const auto &fx = b.at("effects");
  if (int damage = n("damage")) {
    const auto element = word(c, "element");
    if (flag(c, "alwaysWeakness"))
      damage *= number(b.at("weakness"), "multiplier");
    string line =
        to_string(damage) + (element.empty() ? "" : " " + element) + " damage";
    if (!duel && flag(c, "targetsAll"))
      line += " to each enemy";
    if (flag(c, "alwaysWeakness"))
      line += " (always hits weakness)";
    if (!flag(c, "alwaysWeakness"))
      line += " (base)";
    add("damage", line);
  }
  if (n("poisonPerTick"))
    add("damage", "+" + to_string(n("poisonPerTick")) +
                      " poison damage every " +
                      seconds(number(fx, "poisonTickMs")) + " for " +
                      seconds(n("poisonMs")));
  if (raid && n("freezeMs"))
    add("special", "Freezes for " + seconds(n("freezeMs")));
  if (raid && flag(c, "shatters"))
    add("special", to_string(number(b.at("combo"), "shatterMultiplier")) +
                       "x damage to frozen enemies");
  if (raid && flag(c, "backstab"))
    add("special", "Double damage if it attacked an ally in the last " +
                       seconds(number(fx, "backstabWindowMs")));
  if (n("markPct"))
    add("special", "Next hit deals +" + to_string(n("markPct")) + "% damage");
  if (flag(c, "siphon"))
    add("heal", "Heals you for the damage dealt");
  if (n("partyHealPct"))
    add("heal", string(duel ? "Heals you" : "Heals your team") + " for " +
                    to_string(n("partyHealPct")) + "% HP");
  if (n("selfHealPct") || n("soloHealPct"))
    add("heal", string(!duel && !raid ? "Heals you or an ally for "
                                      : "Heals you for ") +
                    to_string(n("selfHealPct") + n("soloHealPct")) + "% HP");
  if (raid && flag(c, "healCatch")) {
    const auto &heal = b.at("heal");
    add("heal", "Heals an ally for " + to_string(number(heal, "missPct")) +
                    "-" + to_string(number(heal, "perfectPct")) +
                    "% HP by catch timing");
  }
  if (flag(c, "revive"))
    add("heal",
        "Revives an ally at " +
            to_string(raid ? number(b.at("raid"), "reviveHpPct")
                           : number(b.at("twoVTwo"), "arenaReviveHpPct")) +
            "% HP");
  if (n("blockMs"))
    add("shield", string(!duel && word(c, "target") == "allyOrSelf"
                             ? "You or an ally block"
                             : "You block") +
                      " 1 hit within " + seconds(n("blockMs")));
  if (n("dodgeMs"))
    add("shield", "Dodge 1 hit within " + seconds(n("dodgeMs")));
  if (n("guardMs"))
    add("shield", "Take an ally's next hit at " +
                      to_string(number(fx, "guardDamagePct")) + "% damage (" +
                      seconds(n("guardMs")) + ")");
  if (n("tauntMs"))
    add("shield",
        "Draw the next attack to you (" + seconds(n("tauntMs")) + ")");
  if (n("powerGift"))
    add("power", "Give an ally " + to_string(n("powerGift")) + " power");
  return effects;
}

Json guide(const Json &b, const string &route) {
  static const Json tips = {
      {"warrior", "Take hits for allies with Guard Ally in Raid. In a duel, "
                  "block with Shield Wall and heal with Second Wind."},
      {"mage", "Freeze with Frost Lance so a teammate can shatter the ice with "
               "a physical hit in Raid. In Arena, Siphon restores health."},
      {"cleric", "Mark a target to boost the next hit. Heal wounded allies in "
                 "Raid or yourself in a duel. Save Revive for a fallen ally."},
      {"rogue", "Mix poison damage with quick strikes. Time Shadowstep to "
                "dodge a hit. In a duel, use Bandage to recover."}};
  const auto split = route.find('/');
  const auto &hero = lookup(b.at("classes"), route.substr(0, split));
  const auto id = word(hero, "id");
  const string mode = route.substr(split + 1);
  Json rows = Json::array(), classes = Json::array();
  for (const auto &c : b.at("classes")) {
    classes.push_back(tile(word(c, "name"), word(c, "id") + "/" + mode,
                           c == hero, "", "class_" + word(c, "id")));
    if (classes.size() == 2) {
      rows.push_back(classes);
      classes.clear();
    }
  }
  if (!classes.empty())
    rows.push_back(classes);
  struct Mode {
    string key, label, icon;
  };
  const Mode tabs[] = {{"deck", "Raid", "mode_raid"},
                       {"arenaDeck", "Arena 1v1", "mode_arena"},
                       {"arena2v2Deck", "Tourney 2v2", "tourney_2v2"}};
  auto deckFor = [&](const string &key) -> const Json & {
    return key == "arena2v2Deck" && list(hero, "arena2v2Deck").empty()
               ? hero.at("arenaDeck")
               : hero.at(key);
  };
  Json buttons = Json::array();
  for (const auto &tab : tabs)
    buttons.push_back(
        tile(tab.label, id + "/" + tab.key, mode == tab.key, "", tab.icon));
  rows.push_back(buttons);
  const auto doubles = mode == "arena2v2Deck" ? balanceFor(b, true) : Json();
  const auto &stats = doubles.is_null() ? b : doubles;
  for (const string card : deckFor(mode)) {
    const auto &c = lookup(stats.at("cards"), card);
    const string cost = "Cost: " + std::to_string(number(c, "cost")) + " " +
                        word(hero, "powerName");
    auto entry = tile(word(c, "name"), "", false, cost, "card_" + card, -1,
                      cardFrame(c));
    entry["effects"] = cardEffects(stats, c, mode);
    auto &modes = entry["modes"] = Json::array();
    for (const auto &tab : tabs) {
      const auto &cards = deckFor(tab.key);
      if (std::find(cards.begin(), cards.end(), card) != cards.end())
        modes.push_back({{"icon", tab.icon}, {"text", tab.label}});
    }
    rows.push_back(Json::array({entry}));
  }
  rows.push_back(Json::array(
      {tile("Play tutorial", "start", false, "", "tutorial_practice")}));
  auto page = screen(word(hero, "name") + " / " + word(hero, "role"),
                     tips.at(id), rows);
  page["backToTutorial"] = true;
  return page;
}

Json practice(const Json &b, string route) {
  const auto &hero = lookup(b.at("classes"), "warrior");
  const auto &enemy = lookup(b.at("monsters"), "skeleton_archer");
  const auto &power = b.at("power");
  auto card = [&](const string &id) -> const Json & {
    return lookup(b.at("cards"), id);
  };
  const int hit = number(card("cleave"), "damage");
  const int fire = number(card("flame_brand"), "damage") *
                   number(b.at("weakness"), "multiplier");
  const int hp = number(hero, "raidHp"), wound = number(enemy, "damage");
  const int start = number(power, "start"), cap = number(power, "max");
  const int left = start - number(card("cleave"), "cost");
  const int afterBlock = left - number(card("shield_wall"), "cost");
  const int refill = number(power, "refillPerSecond");
  const int cost = number(card("flame_brand"), "cost");
  require(refill > 0, "Practice requires power refill");
  const int seconds = (cost - afterBlock + refill - 1) / refill;
  const int ready = std::min(cap, afterBlock + seconds * refill);
  const string name = word(enemy, "name");
  struct Beat {
    string target, prompt;
    int action;
  };
  using std::to_string;
  const vector<Beat> beats = {
      {"cleave",
       "Drag Cleave onto the archer. Release to deal " + to_string(hit) +
           " damage. The gem shows the cost in Action.",
       start},
      {"enemy",
       "Cleave selected. Tap the archer or drag Cleave onto it to deal " +
           to_string(hit) + " damage.",
       start},
      {"shield_wall",
       "You dealt " + to_string(hit) + " damage and took " + to_string(wound) +
           ". Drag Shield Wall onto YOU to block the next hit.",
       left},
      {"you",
       "Shield Wall selected. Tap YOU or drag the card onto your hero to "
       "block.",
       left},
      {"interrupt",
       "Blocked! Tap INTERRUPT to stop the archer’s special attack. You get "
       "one per run.",
       afterBlock},
      {"wait",
       "Attack stopped! You regain " + to_string(refill) +
           " Action each second. Skip ahead to refill for Flame Brand.",
       afterBlock},
      {"flame_brand",
       "Drag Flame Brand onto the archer. Match its FIRE weakness for " +
           to_string(number(b.at("weakness"), "multiplier")) + "x damage!",
       ready},
      {"enemy",
       "Flame Brand selected. Tap the archer or drag the card onto it for " +
           to_string(fire) + " damage.",
       ready}};
  const bool retry = route.front() == '?';
  if (retry)
    route.erase(0, 1);
  int step = route == "start" ? 0 : std::stoi(route);
  const auto &beat = beats.at(step);
  auto choice = [&](string key, string label, string detail, string art,
                    int meter = -1, string frame = "button_frame") {
    bool focus = key == beat.target;
    string next = step + 1 == int(beats.size()) ? "pair" : to_string(step + 1);
    return tile(label, focus ? next : "?" + route, focus, detail, art, meter,
                frame);
  };
  const int remaining = step < 2 ? hit + fire : fire;
  const int health = step < 2 ? hp : hp - wound;
  Json rows = {{choice("enemy", name,
                       to_string(remaining) + " HP" +
                           (step >= 6   ? " / FIRE"
                            : step == 4 ? " / CHARGING"
                                        : ""),
                       "monster_" + to_string(number(enemy, "wireId")),
                       100 * remaining / (hit + fire))}};
  if (step == 4)
    rows.push_back(Json::array(
        {choice("interrupt", "INTERRUPT", "", "tutorial_interrupt")}));
  if (step == 5)
    rows.push_back(
        Json::array({choice("wait", "Skip " + to_string(seconds) + " seconds",
                            "", "tutorial_refill")}));
  // A drag combines selection and targeting. Tap and assistive controls can
  // still take those two steps separately, in either case using the same
  // routes.
  const int objective[] = {1, 1, 2, 2, 3, 4, 5, 5};
  const string target = step < 2 || step >= 6 ? "enemy" : step < 4 ? "you" : "";
  Json hand = Json::array();
  for (string id : {step < 2 ? "cleave" : "shatter_strike", "flame_brand",
                    step < 4 ? "shield_wall" : "guard_ally", "taunt"}) {
    const auto &c = card(id);
    auto face = choice(id, word(c, "name"), to_string(number(c, "cost")),
                       "card_" + id, -1, cardFrame(c));
    face["wireId"] = number(c, "wireId");
    if (!target.empty() && id == beats[step - step % 2].target)
      face["drop"] = step < 2 ? "2" : step < 4 ? "4" : "pair";
    hand.push_back(face);
  }
  rows.push_back(hand);
  rows.push_back(
      Json::array({choice("you", "YOU / Warrior",
                          to_string(health) + " HP / Action " +
                              to_string(beat.action) + "/" + to_string(cap),
                          "class_warrior", 100 * beat.action / cap)}));
  rows.push_back(Json::array(
      {tile("Restart", "start", false, "", "tutorial_replay"),
       tile("Class guide", "warrior/deck", false, "", "menu_demo")}));
  auto result = screen("Practice Raid  " + to_string(objective[step]) + "/7",
                       (retry ? "Try again. " : "") + beat.prompt, rows);
  result["fight"] = {{"target", target}, {"miss", "?" + route},  {"hp", health},
                     {"maxHp", hp},      {"power", beat.action}, {"cap", cap},
                     {"fire", step >= 6}};
  return result;
}

// The last room keeps the same controls. Each enemy is a separate target.
// A warning repeats if the player needs longer, so the lesson cannot be lost.
Json bossLesson(const Json &b, string route) {
  using std::to_string;
  bool retry = route.front() == '?';
  if (retry)
    route.erase(0, 1);
  const bool won = route.rfind("win", 0) == 0, pair = route.find("pair") == 0;
  const bool picked = route.back() == 's';
  const int elapsed =
      pair || route == "win" ? 0 : std::stoi(route.substr(won ? 3 : 4));
  const auto &boss = lookup(b.at("monsters"), "castle_count");
  const auto &add = lookup(b.at("monsters"), "ghoul");
  const auto &power = b.at("power");
  const auto &cards = b.at("cards");
  const auto &hero = lookup(b.at("classes"), "warrior");
  const int maxHp = number(hero, "raidHp"), cap = number(power, "max");
  const int windup =
      std::max(1, number(b.at("difficulties").at("easy"), "windupMs") / 1000);
  const int hp = std::max(
      1, maxHp - number(lookup(b.at("monsters"), "skeleton_archer"), "damage") -
             elapsed / windup * number(boss, "damage"));
  const int cost = number(lookup(cards, "shatter_strike"), "cost");
  const int available = std::min(
      cap, number(b.at("raid"), "betweenRoomPower") - (pair ? 0 : cost) +
               elapsed * number(power, "refillPerSecond"));
  const int action =
      won ? available - number(lookup(cards, "cleave"), "cost") : available;
  const string target = pair ? "other" : "enemy";
  const string next = pair ? "boss0" : "win" + to_string(elapsed);
  const string miss = "?" + route;
  const auto foe = [&](const Json &def, string key, const string &card,
                       bool down) {
    string detail =
        down ? "0 HP"
             : to_string(number(lookup(cards, card), "damage")) + " HP";
    if (key == "enemy" && !down)
      detail +=
          pair ? " / BOSS" : " / " + to_string(windup - elapsed % windup) + "s";
    return tile(word(def, "name"), picked && key == target ? next : miss,
                picked && key == target, detail,
                "monster_" + to_string(number(def, "wireId")), down ? 0 : 100);
  };
  auto enemy = foe(boss, "enemy", "cleave", won);
  auto ghoul = foe(add, "other", "shatter_strike", !pair);
  Json hand = Json::array();
  for (string id : {pair ? "shatter_strike" : "guard_ally", "shield_wall",
                    "cleave", "taunt"}) {
    const auto &c = lookup(cards, id);
    bool playable = !won && id == (pair ? "shatter_strike" : "cleave");
    auto item =
        tile(word(c, "name"), playable ? route + (picked ? "" : "s") : miss,
             playable && !picked, to_string(number(c, "cost")), "card_" + id,
             -1, cardFrame(c));
    item["wireId"] = number(c, "wireId");
    if (playable)
      item["drop"] = next;
    hand.push_back(item);
  }
  auto you = tile("YOU / Warrior", miss, false,
                  to_string(hp) + " HP / Action " + to_string(action) + "/" +
                      to_string(cap),
                  "class_warrior", 100 * action / cap);
  string prompt = pair ? "Each monster attacks separately. Drag Shatter Strike "
                         "onto the Ghoul first, then fight the boss."
                       : "The boss hits when the timer reaches zero. Drag "
                         "Cleave onto Count Vharos to finish the room.";
  if (picked)
    prompt = pair ? "Tap the Ghoul on the right to take it out."
                  : "Tap Count Vharos before the next hit.";
  if (!pair && elapsed >= windup && !picked)
    prompt = "The boss hit you! Watch the seconds above him. Drag Cleave onto "
             "Count Vharos.";
  if (won)
    prompt = "You defeated the boss! Try a full Raid as a Cleric with Bram, "
             "your Warrior teammate.";
  auto result =
      screen(won    ? "VICTORY"
             : pair ? "Practice Raid  6/7"
                    : "Practice Raid  7/7",
             (retry ? "Try again. " : "") + prompt,
             {{enemy},
              hand,
              {you},
              {tile(won ? "Play again" : "Restart", "start", false, "",
                    "tutorial_replay"),
               tile("Class guide", "warrior/deck", false, "", "menu_demo")}});
  result["fight"] = {{"target", won ? "" : target},
                     {"miss", miss},
                     {"hp", hp},
                     {"maxHp", maxHp},
                     {"power", action},
                     {"cap", cap},
                     {"fire", false},
                     {"other", ghoul}};
  if (!pair && !won)
    result["tick"] = "boss" + to_string(std::min(elapsed + 1, maxHp * windup)) +
                     (picked ? "s" : "");
  if (won)
    result["award"] = tile("Play full Raid", "run", true, "Tutorial complete!",
                           "tourney_champion");
  return result;
}
} // namespace

Json tutorial(const Json &request) {
  const auto &b = request.at("balance");
  auto route = word(request, "route");
  if (route.empty())
    return screen(
        "TUTORIAL",
        "Learn Raid and PvP step by step, or practice against bots. "
        "Play solo on this device without affecting your score.",
        {{tile("Learn Raid", "start", true,
               "Learn to attack, block, and interrupt", "tutorial_practice")},
         {tile("Full practice Raid", "run", false,
               "Play three rooms as a Cleric with a Warrior bot", "mode_raid")},
         {tile("Learn 1v1 PvP", "duel", false,
               "Learn Arena as a Mage against a Rogue bot", "mode_arena")},
         {tile("Practice 1v1 PvP", "spar", false,
               "Play a full Arena match against a bot", "tourney_1v1")},
         {tile("Class guide", "warrior/deck", false,
               "Compare Raid and Arena decks", "menu_demo")}});
  if (route == "spar" ||
      (route.rfind("spar/", 0) == 0 && route.find('/', 5) == string::npos)) {
    const bool pickHero = route == "spar";
    Json rows = Json::array();
    for (const auto &c : b.at("classes")) {
      const auto id = word(c, "id");
      rows.push_back(Json::array({tile(
          word(c, "name"), route + "/" + id + (pickHero ? "" : "/"), false,
          word(c, "role") + " / " + std::to_string(number(c, "arenaHp")) +
              " HP",
          "class_" + id)}));
    }
    if (!pickHero)
      rows.push_back(Json::array(
          {tile("Change hero", "spar", false, "", "tutorial_replay")}));
    return screen(
        "Practice 1v1 PvP",
        pickHero ? "Choose your class"
                 : "You play as " +
                       word(lookup(b.at("classes"), route.substr(5)), "name") +
                       ". Choose the bot's class.",
        rows);
  }
  if (route.rfind("spar/", 0) == 0 || route.rfind("duel", 0) == 0)
    return practiceArena(b, route);
  if (route.rfind("run", 0) == 0)
    return simulation(b, route);
  if (route.find('/') != string::npos)
    return guide(b, route);
  const auto step = route.front() == '?' ? route.substr(1) : route;
  if (step.rfind("win", 0) == 0 || step.rfind("pair", 0) == 0 ||
      step.rfind("boss", 0) == 0)
    return bossLesson(b, route);
  return practice(b, route);
}
} // namespace rrgame
