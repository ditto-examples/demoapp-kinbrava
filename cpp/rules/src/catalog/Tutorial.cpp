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
  if (element == "nature") return "card_frame_poison";
  if (element == "shadow") return "card_frame_support";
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
    add("heal", string(!duel && !raid && word(c, "target") == "allyOrSelf"
                    ? "Heals you or an ally for "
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
  if (n("guardMs") && !duel)
    add("shield", "Take an ally's next hit at " +
                      to_string(number(fx, "guardDamagePct")) + "% damage (" +
                      seconds(n("guardMs")) + ")");
  if (n("tauntMs"))
    add("shield",
        "Draw the next attack to you (" + seconds(n("tauntMs")) + ")");
  if (n("hitBonus"))
    add("damage", "Team hits deal +" + to_string(n("hitBonus")) + " for " +
        seconds(number(fx, "setupMs")) + ". Refreshes on recast.");
  if (!word(c, "setup").empty())
    add("special", "Set " + word(c,"setup") + " for " + seconds(number(fx,"setupMs")) +
        (flag(c, "primaryOnly") ? " on your main target" : ""));
  for (const string suffix : {"", "Alt"})
    if (int bonus = n(("bonus"+suffix).c_str()))
      add("damage", "Spend " + word(c, ("spend"+suffix).c_str()) + " for +" + to_string(bonus));
  if (int ward = duel && n("soloWard") ? n("soloWard") : n("ward"))
    add("shield", string(flag(c,"party") && !duel ? "Team ward " : "Ward ") + to_string(ward) +
        " for " + seconds(number(fx,"wardMs")) + (n("lowWard") ? " (double below half HP)" : ""));
  if (n("regenPct"))
    add("heal", string(flag(c,"party") && !duel ? "Team " : "") + to_string(n("regenPct")) +
        "% HP every second for " + to_string(duel && n("soloTicks") ? n("soloTicks") : n("regenTicks")) + "s");
  if (!raid && (flag(c,"cleanse") || (duel && flag(c,"soloCleanse")))) add("heal", "Clear poison");
  if (n("hpCostPct")) add("special", "Pay " + to_string(n("hpCostPct")) + "% HP");
  if (int ms = duel && n("soloReflectMs") ? n("soloReflectMs") : n("reflectMs"))
    add("shield", "Return " + (n("returnCap") ? "up to " + to_string(n("returnCap")) : to_string(number(fx,"reflectPct")) + "%") +
        " of the next hit within " + seconds(ms));
  if (n("powerGift") && !(duel && n("soloWard")))
    add("power", string(n("hpCostPct") ? "Gain " : "Give an ally ") + to_string(n("powerGift")) + " power");
  return effects;
}

Json guide(const Json &b, const string &route) {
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
                     word(hero, "tip"), rows);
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

// The server lessons are local, even when the host has a live table. Only
// navigation tiles have actions. A step can never invoke a real host control.
Json serverGuide(const string &route) {
  auto step = [](string label, string detail, string art) {
    return Json::array({tile(label, "", false, detail, art, -1, "message_frame")});
  };
  auto link = [](string label, string topic, string art, string detail = "") {
    return Json::array({tile(label, "server/" + topic, false, detail, art)});
  };

  Json page;
  if (route == "server/setup")
    page = screen("Set up the table",
        "Use an iPad or Mac as the server. Keep it open and use matching game versions on all devices.",
        {step("1. Connect the devices",
              "In SETTINGS → NETWORK, leave at least one connection on. For a mixed group, put everyone on the same Wi-Fi network and enable Wi-Fi in each app.",
              "net_wifi"),
         step("2. Check the connection type",
              "P2P Wi-Fi alone cannot link Apple and Android. Bluetooth works across both, but use Wi-Fi for tournaments. On Bluetooth alone, waiting players have no ping readings and watching is off by default.",
              "net_bluetooth"),
         step("3. Label the event",
              "For event rankings, turn on EVENT in SETTINGS. Use the same EVENT NAME across tables and a different TABLE LABEL for each. Labels don’t restrict access. Set them before the run.",
              "cog"),
         step("4. Find a missing phone",
              "Close SETTINGS to apply changes. In PRESENCE VIEWER, find the phone by device code and tap it to see its links. If it’s missing, check network permissions and Wi-Fi on both devices.",
              "presence"),
         link("Next · Host a Raid", "raid", "mode_raid")});
  else if (route == "server/raid")
    page = screen("Host a Raid",
        "One to four heroes fight together through a series of rooms. Defeat the boss to win.",
        {step("1. Set the difficulty",
              "In SETTINGS → GAME, pick EASY, NORMAL or HARD, or let PLAYERS VOTE. Ties favor the easier option. With no votes, the game picks Normal. Changes during play apply to the next run.",
              "cog"),
         step("2. Share the JOIN CODE",
              "Open RAID. On each phone, choose RAID W/HOST, select a hero, enter the four letters and tap JOIN. NEW CODE replaces the code and keeps seated players.",
              "mode_raid"),
         step("3. Check PLAYERS",
              "Wait for everyone to appear. To try it alone, choose a class and skill and use + ADD BOT. Bots take a seat and make the whole run unranked.",
              "class_warrior"),
         step("4. Press START ROOM",
              "Start with at least one seat filled. Seated players can reconnect, but nobody new can join. Between rooms, wait for players or the timer, or press CONTINUE to move everyone on.",
              "tourney_start"),
         step("5. Return to the lobby",
              "END RAID stops a run early and keeps the score. After any result, press BACK TO LOBBY to admit players or change bots. MENU keeps the table active.",
              "tutorial_replay"),
         link("Next · Register a tournament", "register", "menu_tournament")});
  else if (route == "server/register")
    page = screen("Registration",
        "PVP TOURNAMENT is single elimination. For a casual 1v1, both phones open ARENA PVP. One creates a match and the other joins. 2v2 needs a tournament.",
        {step("1. Open PVP TOURNAMENT",
              "If the Raid table is in use, confirming Close raid ends the run and removes everyone, including bots. Raid joins and host bots stay off in tournament mode.",
              "menu_tournament"),
         step("2. Choose 1V1 or 2V2",
              "Press OPEN REGISTRATION once sync is ready. On each phone, open TOURNAMENT, choose a hero and select this tournament. No Raid code is needed.",
              "tourney_register"),
         step("1V1 · 2, 4, 8, 16 or 32 players",
              "Each player taps REGISTER. Check the entrants on the server. With six players, invite two more to reach eight or ask two to withdraw to play with four.",
              "tourney_1v1"),
         step("2V2 · 4, 8, 16 or 32 players",
              "One partner taps CREATE A TEAM. The other enters the four-letter TEAM CODE and taps JOIN A TEAM. PLAY SOLO lets the server pair players at the draw.",
              "tourney_2v2"),
         step("3. Check the bracket size",
              "Only the first 32 entrants count. REMOVE bars that entry for this tournament. Once the count fits, confirm START TOURNAMENT to lock the roster, heroes and teams.",
              "tourney_ladder"),
         link("Next · Run the matches", "matches", "tourney_start")});
  else if (route == "server/matches")
    page = screen("Run the matches",
        "Play one match at a time. Winners advance until one player or team is champion. Replay a tie.",
        {step("1. Call the fighters",
              "Press NEXT MATCH. Ask fighters to keep TOURNAMENT open near the server. When all fighters are ready, press START MATCH.",
              "tourney_start"),
         step("2. Invite spectators",
              "Other entrants, even eliminated players, can tap WATCH. Up to four can watch by default on Wi-Fi. Spectators cannot play cards.",
              "tourney_watch"),
         step("3. Handle a missing player",
              "The timer only reminds you to check in. You decide whether to wait or use FORFEIT. In 2V2 the whole team forfeits. Use RESTART MATCH during countdown or play to start that match over.",
              "tourney_2v2"),
         step("4. Check each result",
              "Use CHANGE RESULT to correct a win or replay a match before the winner’s next match starts. After a server relaunch, press RESUME to continue the saved tournament.",
              "tutorial_replay"),
         step("5. Finish or switch modes",
              "After the final, pick NEW TOURNAMENT or return to RAID from MENU. To switch sooner, use CANCEL TOURNAMENT. Leaving the screen keeps registration or play active.",
              "tourney_champion"),
         link("Next · Scores and prizes", "prizes", "menu_leaderboards")});
  else if (route == "server/prizes")
    page = screen("Scores and prizes",
        "Raid and phone Arena results sync over the mesh. Tournament matches crown a champion but don’t add leaderboard scores or issue prize codes.",
        {step("1. Open LEADERBOARD",
              "Choose the event name or ALL TIME. TOP TEAMS lists winning Raid teams of two to four by difficulty. Damage, healing and Arena wins rank individuals.",
              "menu_leaderboards"),
         step("2. Check eligibility",
              "Bots and autoplay exclude the entire game from rankings. Human players can still claim a prize from that game. Bots never get codes.",
              "mode_arena"),
         step("3. Ask for the code",
              "Have the player open SETTINGS → MY CODES with the right hero selected. In CLAIM, use SCAN on an iPad with camera access or ENTER CODE on either server. SEARCH by name is lookup only.",
              "tourney_register"),
         step("4. Issue one prize",
              "Wait for the record to sync. Check the hero and result, then press MARK CLAIMED only for an unclaimed code. Use one claim desk if hosts are offline to avoid duplicate prizes.",
              "tourney_champion"),
         link("Review table setup", "setup", "cog")});
  else
    return screen("Server tutorial",
        "Choose a topic or start with setup. These lessons won’t change your live table.",
        {link("Set up the table", "setup", "cog", "Network, event labels and Presence Viewer"),
         link("Host a Raid", "raid", "mode_raid", "Join codes, difficulty and bots"),
         link("Register a tournament", "register", "menu_tournament", "1v1 and 2v2 bracket sizes, team codes and solos"),
         link("Run the matches", "matches", "tourney_ladder", "Call fighters, watch and correct results"),
         link("Scores and prizes", "prizes", "menu_leaderboards", "Rankings and prize claims"),
         link("Player tutorial", "player", "menu_demo", "Practice games, class guide and card combos")});
  page["backRoute"] = "server";
  return page;
}

Json playerTutorial(const Json &b, const string &route) {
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
               "Compare 12 cards per class and mode", "menu_demo")},
         {tile("Card combos", "combo", false,
               "Try a combo for each class", "class_warlock")}});
  if (route.rfind("combo", 0) == 0) {
    auto card = [&](const string &id) -> const Json & { return lookup(b.at("cards"), id); };
    auto choice = [&](string id, string action, string detail) {
      return Json::array({tile(word(card(id), "name"), action, false, detail, "card_" + id)});
    };
    auto bonus = [&](string id) { return "+" + std::to_string(number(card(id), "bonus")) + " damage"; };
    // A single Json inside braces can call the copy constructor on some
    // compilers. Keep rows nested even when the lesson has only one choice.
    Json page;
    const auto seconds = std::to_string(number(b.at("effects"), "setupMs") / 1000);
    const auto perHit = number(card("hunters_mark"), "hitBonus");
    if (route == "combo") {
      Json rows = Json::array({choice("hex", "comboHex", "Warlock • Set Curse"),
                               choice("hunters_mark", "comboHunt", "Ranger • Boost every hit")});
      for (const auto &hero : b.at("classes")) {
        auto id = word(hero, "id");
        if (id == "warlock" || id == "ranger") continue;
        for (const string opener : hero.at("deck")) {
          const auto setup = word(card(opener), "setup");
          if (setup.empty()) continue;
          rows.push_back(choice(opener, "comboSet:" + opener, word(hero, "name") + " • Set " + setup));
          break;
        }
      }
      page = screen("Card combos", "Choose a starter. Your hand holds four of 12 cards. Cheap cards appear more often, so try chaining them.", rows);
    } else if (route == "comboHunt") {
      page = screen("Hunter’s Mark", "For " + seconds + " seconds, every direct hit on this enemy deals +" +
                    std::to_string(perHit) + " damage, including hits from allies. Now set a trap on the marked enemy.",
                    Json::array({choice("snare_arrow", "comboHuntTrap", "Set Snare and gain +" + std::to_string(perHit))}));
    } else if (route == "comboHuntTrap") {
      page = screen("Mark and trap", "The mark stays active. Spend Snare with your own arrow or let a Warrior spring the trap.",
                    Json::array({choice("quick_shot", "comboHuntDone", "Ranger • +" + std::to_string(perHit + number(card("quick_shot"), "bonus")) + " damage"),
                                 choice("cleave", "comboHuntDone", "Warrior • +" + std::to_string(perHit + number(card("cleave"), "bonus")) + " damage")}));
    } else if (route == "comboHuntDone") {
      page = screen("Still marked", "Snare is gone. Keep hitting until Hunt expires. Casting Hunter’s Mark again refreshes the timer without stacking.",
                    Json::array({choice("hunters_mark", "ranger/deck", "See Ranger cards"),
                                 choice("hex", "combo", "Try another class")}));
    } else if (route.rfind("comboSet:", 0) == 0) {
      const auto &opener = card(route.substr(9));
      const auto tag = word(opener, "setup");
      Json rows = Json::array();
      for (const auto &hero : b.at("classes")) {
        for (const string id : hero.at("deck")) {
          const auto &hit = card(id);
          const int extra = word(hit, "spend") == tag ? number(hit, "bonus") :
                            word(hit, "spendAlt") == tag ? number(hit, "bonusAlt") : 0;
          if (!extra) continue;
          const auto next = word(hit, "setup");
          auto detail = word(hero, "name") + " • +" + std::to_string(extra);
          if (!next.empty()) detail += " • Set " + next;
          rows.push_back(choice(id, next.empty() ? "comboFinish:" + id : "comboSet:" + id, detail));
        }
      }
      page = screen("Spend " + tag, word(opener, "name") + " sets " + tag + ". Hit that enemy within " +
                    seconds + " seconds. You or an ally can spend it once. Pick a follow-up.", rows);
    } else if (route.rfind("comboFinish:", 0) == 0) {
      const auto id = route.substr(12);
      page = screen("Combo landed", word(card(id), "name") + " used the setup. The next attack needs a fresh setup to earn the bonus again.",
                    Json::array({choice(id, "combo", "Try another combo"), choice("spring_rain", "comboHeal", "Learn healing over time")}));
    } else if (route == "comboHex")
      page = screen("Spend Curse", "Hit the same enemy within " +
                    std::to_string(number(b.at("effects"), "setupMs") / 1000) +
                    " seconds. Only the first matching hit gets the bonus. Choose your follow-up.",
                    Json::array({choice("soul_needle", "comboFast", "Spend 2 now for " + bonus("soul_needle")),
                     choice("eldritch_blast", "comboBig", "Save 4 for " + bonus("eldritch_blast"))}));
    else if (route == "comboFast" || route == "comboBig")
      page = screen("Team combos", bonus(route == "comboFast" ? "soul_needle" : "eldritch_blast") +
                    "! Allies can spend setups too. Set Snare as a Ranger and a Warrior can spring it with Cleave.",
                    Json::array({choice("snare_arrow", "comboTrap", "Set Snare")}));
    else if (route == "comboTrap")
      page = screen("Spring the trap", "Spend Snare before it fades. Without it, the attack still deals its base damage.",
                    Json::array({choice("quick_shot", "comboHeal", "Ranger • " + bonus("quick_shot")),
                     choice("cleave", "comboHeal", "Warrior • " + bonus("cleave"))}));
    else if (route == "comboHeal")
      page = screen("Healing over time", "A hit is coming. Cast Spring Rain early. The first heal arrives one second later, so you can keep attacking.",
                    Json::array({choice("spring_rain", "comboEnd", std::to_string(number(card("spring_rain"), "regenPct")) +
                      "% HP each second for " + std::to_string(number(card("spring_rain"), "regenTicks")) + " seconds")}));
    else
      page = screen("Keep it going", "Rain refreshes without stacking. Try Briar Seed then Thorn Lash, or alternate a Monk’s palms and kicks.",
                    Json::array({choice("briar_seed", "druid/deck", "Explore Druid cards"),
                     choice("jab", "monk/arenaDeck", "Explore Monk cards"),
                     choice("hex", "combo", "Try the other combo")}));
    page["backToTutorial"] = true;
    return page;
  }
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
} // namespace

Json tutorial(const Json &request) {
  const auto route = word(request, "route");
  if (route == "server/player") {
    auto page = playerTutorial(request.at("balance"), "");
    page["backRoute"] = "server";
    return page;
  }
  if (route == "server" || route.rfind("server/", 0) == 0)
    return serverGuide(route);
  return playerTutorial(request.at("balance"), route);
}
} // namespace rrgame
