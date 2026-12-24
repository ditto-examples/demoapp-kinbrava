#include "Catalog.hpp"
#include <algorithm>
#include <cmath>
#include <iomanip>
#include <limits>
#include <sstream>
namespace rrgame {
namespace {
string cardSummary(const Json &c, const Json &heal, bool duel) {
  vector<string> parts;
  auto n = [&](const char *key) { return number(c, key); };
  auto addNumber = [&](const char *key, const string &prefix,
                       const string &suffix) {
    if (n(key) > 0)
      parts.push_back(prefix + std::to_string(n(key)) + suffix);
  };
  auto addFlag = [&](const char *key, const string &text) {
    if (flag(c, key))
      parts.push_back(text);
  };
  addNumber("damage", "", flag(c, "targetsAll") ? " to all" : " dmg");
  if (auto ms = duration(c, "freezeMs"); ms > 0) {
    std::ostringstream s;
    s << std::fixed << std::setprecision(3) << ms / 1000.0;
    auto seconds = s.str();
    seconds.erase(seconds.find_last_not_of('0') + 1);
    if (seconds.back() == '.')
      seconds.pop_back();
    parts.push_back("freezes " + seconds + "s");
  }
  addFlag("shatters", "shatters");
  addNumber("poisonPerTick", "+", "/s poison");
  addNumber("markPct", "next hit +", "%");
  addNumber("hitBonus", "Hunt +", "/hit");
  addFlag("backstab", "×2 from behind");
  addFlag("alwaysWeakness", "always weak");
  addNumber("partyHealPct", "heals party ", "%");
  if (n("blockMs") > 0)
    parts.push_back(word(c, "target") == "self" ? "block next hit"
                                                : "shield: blocks next hit");
  if (n("dodgeMs") > 0)
    parts.push_back("dodge next hit");
  if (n("guardMs") > 0)
    parts.push_back("take their hit at half");
  if (n("tauntMs") > 0)
    parts.push_back("draw the next attack");
  if (flag(c, "healCatch"))
    parts.push_back("heal " + heal.at("missPct").dump() + "–" +
                    heal.at("perfectPct").dump() + "%");
  addNumber("selfHealPct", "heal ", "%");
  addFlag("siphon", "heal that much");
  addNumber("powerGift", "+", " power");
  addFlag("revive", "revive");
  if (!word(c, "spend").empty()) addNumber("bonus", word(c, "spend") + " +", "");
  if (!word(c, "spendAlt").empty()) addNumber("bonusAlt", word(c, "spendAlt") + " +", "");
  if (!word(c, "setup").empty()) {
    const bool primary = flag(c, "targetsAll") && flag(c, "primaryOnly");
    parts.push_back("Set " + word(c, "setup") + (primary ? " on main target" : ""));
  }
  addNumber("ward", flag(c, "party") ? "team ward " : "ward ", "");
  addNumber("hpCostPct", "pay ", "% HP");
  if (duel) addFlag("cleanse", "cleanse");
  if (n("regenPct"))
    parts.push_back(string(flag(c, "party") ? "team " : "") + std::to_string(n("regenPct")) + "%/s ×" + std::to_string(n("regenTicks")));
  if (n("reflectMs"))
    parts.push_back(n("returnCap") ? "return " + std::to_string(n("returnCap")) : "reflect half");
  string result;
  for (const auto &p : parts) {
    if (!result.empty())
      result += " · ";
    result += p;
  }
  return result;
}
int64_t elapsed(int64_t a, int64_t b) {
  if (b > 0 && a < std::numeric_limits<int64_t>::min() + b)
    return std::numeric_limits<int64_t>::min();
  if (b < 0 && a > std::numeric_limits<int64_t>::max() + b)
    return std::numeric_limits<int64_t>::max();
  return a - b;
}
int interval(const Json &q, int64_t age) {
  const auto role = word(q, "role"), topic = word(q, "topic");
  return (role == "ARENA" || role == "arena") &&
                 (topic == "CTRL" || topic == "ctrl") && age < 5000
             ? 250
             : 1000;
}
} // namespace
Json names(const string &, const Json &);
Json diagnostic(const string &, const Json &);
Json tutorial(const Json &);
Json utility(const string &op, const Json &q) {
  if (op == "tutorial") return tutorial(q);
  if (op == "cardSummary") {
    const auto &card = q.at("card");
    if (!flag(q, "duel")) return cardSummary(card, q.at("heal"), false);
    // Show only effects that the duel engine applies, including partner cards
    // that become personal defenses in a duel without a teammate.
    auto c = card;
    for (auto key : {"freezeMs", "shatters", "backstab", "healCatch"}) c.erase(key);
    if (number(c, "soloHealPct")) c["selfHealPct"] = number(c, "soloHealPct");
    if (flag(q, "solo")) {
      c.erase("party");
      c.erase("targetsAll");
      if (number(c, "partyHealPct")) {
        c["selfHealPct"] = number(c, "partyHealPct");
        c.erase("partyHealPct");
      }
      if (number(c, "soloWard")) {
        c["ward"] = number(c, "soloWard");
        c.erase("powerGift");
      }
      if (flag(c, "soloCleanse")) c["cleanse"] = true;
      if (number(c, "soloTicks")) c["regenTicks"] = number(c, "soloTicks");
      if (number(c, "soloReflectMs")) {
        c.erase("guardMs");
        c["reflectMs"] = number(c, "soloReflectMs");
      }
    }
    return cardSummary(c, q.at("heal"), true);
  }
  if (op == "targetHint" || op == "cardFacts") {
    const auto &c = q.at("card");
    auto t = word(c, "target", "monster");
    if (op == "cardFacts")
      return Json{{"isAttack", t == "monster"}};
    if (t == "monster" && flag(c, "targetsAll") && flag(c, "primaryOnly"))
      return "the main target";
    return t == "monster"
               ? (flag(c, "targetsAll") ? "all monsters" : "a monster")
           : t == "self" ? "yourself"
           : t == "ally" ? "a teammate"
                         : "a teammate or yourself";
  }
  constexpr double catchSweet = 0.6;
  if (op == "catchSweet")
    return catchSweet;
  if (op == "catchGrade") {
    double progress = q.at("progress").get<double>();
    bool caught = progress < 1;
    return Json{{"success", caught},
                {"accuracy", caught ? std::max(0.0, 1.0 - std::abs(progress - catchSweet) / 0.5) : 0.0}};
  }
  if (op == "raidResultText")
    return Json{{"heal", "Heal from {0}"}, {"victory", "VICTORY · WHOLE RUN"},
                {"cleared", "ROOM {0}/{1} CLEARED"}, {"points", "+{0} POINTS · SCORE {1}"},
                {"finalScore", "+{0} BOSS ROOM · FINAL SCORE {1}"}, {"hero", "HERO"},
                {"damage", "DAMAGE"}, {"healing", "HEALING"}, {"saves", "SAVES"},
                {"roomSummary", "ROOM TIME {0} · COMBOS {1}"},
                {"runSummary", "RUN TIME {0} · COMBOS {1}"}, {"ready", "READY"},
                {"away", "AWAY"}, {"waiting", "WAITING"}, {"clock", "{0}/{1} READY · {2} s"},
                {"waitForOthers", "WAITING FOR OTHERS…"}, {"next", "Continue"},
                {"moveAll", "Moves everyone on"}, {"save", "SAVE THIS CODE TO CLAIM A PRIZE"},
                {"saving", "Saving your prize code…"}, {"screenshot", "Take a screenshot. Whoever shows this code at a host claims the prize."},
                {"unranked", "Bots played, so this one isn't on the leaderboard."},
                {"claimed", "Claimed"}, {"claimedTwice", "Claimed more than once"},
                {"waitForHost", "Waiting for the host to start the next raid…"}, {"leave", "Leave"}};
  // The duel's words (Swift DuelText, ArenaMessage, ArenaChip and the Arena's feedback lines), as {0} templates.
  if (op == "duelText")
    return Json{{"lobbyTitle", "OPEN MATCHES NEARBY"},
                {"lobbyNone", "None yet. Create one, or wait for someone nearby to."},
                {"waitingMatch", "Match {0}"}, {"waiting", "Waiting for an opponent to join…"},
                {"connecting", "Opponent: {0}"}, {"connectingLine", "Connecting peer to peer… (no host)"},
                {"countdown", "{0} — {1}"}, {"dragOnto", "Drag a card onto {0}"},
                {"yourOpponent", "your opponent"}, {"tapOpponent", "Now tap your opponent"},
                {"won", "VICTORY"}, {"lost", "DEFEAT"}, {"draw", "DRAW"},
                {"resultDetail", "You {0:N0}/{1:N0} HP · {2} {3:N0}/{4:N0} HP"},
                {"noResult", "No result: lost the connection to {0}"},
                {"hp", "{0:N0} / {1:N0} HP"}, {"hpSpoken", "{0:N0} of {1:N0} HP"},
                {"weak", "WEAK: {0} ×3"}, {"noWeak", "no weakness showing"}, {"knockedOut", "KNOCKED OUT"},
                {"shielded", "SHIELDED"}, {"separator", " · "},
                {"incoming", "INCOMING! {0}"}, {"incomingElement", "INCOMING! {0} ({1})"},
                {"you", "{0} (you)"}, {"opponentFallback", "Opponent"},
                {"power", "{0} / {1}"}, {"powerFallback", "Power"},
                {"chipWeak", "WEAK: {0}"}, {"chipShield", "SHIELD UP"}, {"chipTaunt", "REFLECTING"},
                {"chipPoisoned", "POISONED"}, {"chipMarked", "MARKED"},
                {"poisonTaken", "Poison: {0:N0}"}, {"blockedTheirs", "Blocked {0}'s {1}!"},
                {"hitYou", "{0} hit you with {1}: {2:N0}"}, {"weaknessTaken", " · WEAKNESS"},
                {"reflected", " · reflected"}, {"myBlocked", "{0}: blocked!"}, {"myHit", "{0} {1:N0}"},
                {"weaknessDealt", " · WEAKNESS ×3"}, {"reflectedBack", " · reflected back"}, {"ko", " · KO!"},
                {"selfCast", "{0}!"}, {"noPower", "{0}: not enough power"}, {"notNow", "{0}: not now"},
                {"aCard", "a card"}, {"theirFallback", "Your opponent"},
                {"prizeSaving", "SAVING YOUR PRIZE CODE…"},
                {"prizeSavingArena", "It shows here once this match's record is saved."},
                {"backToLobby", "Back to the lobby"}};
  if (op == "healCatch") {
    const auto &h = q.at("heal");
    return "TAP OR SWIPE UP · MISS " + h.at("missPct").dump() + "% · CATCH " +
           h.at("catchPct").dump() + "% · PERFECT " +
           h.at("perfectPct").dump() + "%";
  }
  if (op == "abilityCounters") {
    auto kind = word(q.at("ability"), "kind");
    return kind == "charge"
               ? "SHIELD · DODGE · GUARD · TAUNT · FREEZE · INTERRUPT"
           : kind == "slam" ? "SHIELD · DODGE · FREEZE · INTERRUPT"
                            : "INTERRUPT · FREEZE";
  }
  if (op == "beatAt" || op == "beatStarts") {
    auto count = number(q.at("ability"), "counts");
    auto wind = duration(q, "windupMs");
    vector<int64_t> beats;
    if (wind > 0)
      for (int i = 0; i < count; i++)
        beats.push_back(wind / count * i + (wind % count) * i / count);
    if (op == "beatStarts")
      return beats;
    return std::upper_bound(
               beats.begin(), beats.end(),
               std::clamp<int64_t>(elapsed(wind, duration(q, "msLeft")), 0,
                                   std::max<int64_t>(0, wind))) -
           beats.begin();
  }
  if (op == "pingInterval")
    return interval(q, duration(q, "streamAgeMs"));
  if (op == "pingDue") {
    auto now = duration(q, "nowMs");
    return elapsed(now, duration(q, "lastPingMs")) >=
           interval(q, elapsed(now, duration(q, "streamOpenedAtMs"))) - 50;
  }
  if (op == "cleanName" || op == "nameProblem")
    return names(op, q);
  if (op == "grouped") {
    const auto &value = q.at("value");
    require(value.is_number_integer() || value.is_string(),
            "Expected a decimal integer");
    auto digits = value.is_string() ? value.get<string>() : value.dump();
    size_t first = !digits.empty() && digits.front() == '-' ? 1 : 0;
    require(digits.size() > first &&
                digits.find_first_not_of("0123456789", first) == string::npos,
            "Expected a decimal integer");
    string result = digits.substr(0, first);
    for (size_t i = first; i < digits.size(); ++i) {
      if (i > first && (digits.size() - i) % 3 == 0)
        result.push_back(',');
      result.push_back(digits[i]);
    }
    return result;
  }
  if (op == "clock") {
    // "1:05", rounded up so it reads 0:01 until the clock runs out (Swift TelegraphText.clock).
    auto seconds = (std::max<int64_t>(0, duration(q, "ms")) + 999) / 1000;
    auto rest = std::to_string(seconds % 60);
    return std::to_string(seconds / 60) + ":" + (rest.size() < 2 ? "0" : "") + rest;
  }
  if (op == "hpPercent") {
    auto hp = duration(q, "hp"), max = duration(q, "maxHp");
    return max > 0 ? std::clamp<int64_t>((100 * hp + max - 1) / max, 0, 100)
                   : 0;
  }
  if (op == "arenaOutcome") {
    bool me = flag(q, "myKo"), them = flag(q, "theirKo");
    auto a = number(q, "myHpPerMille"), b = number(q, "theirHpPerMille");
    if (me || them)
      return me == them ? "draw" : me ? "lose" : "win";
    return a > b ? "win" : a < b ? "lose" : "draw";
  }
  if (op == "iConnect")
    return word(q, "myPeerKey") < word(q, "theirPeerKey");
  if (op == "sameVersion")
    return !q.at("theirs").is_null() && q.at("theirs") == q.at("mine");
  if (op == "tally") {
    string result = "normal";
    int best = 0;
    for (auto d : {"easy", "normal", "hard"}) {
      int n = std::count(q.at("votes").begin(), q.at("votes").end(), d);
      if (n > best) {
        result = d;
        best = n;
      }
    }
    return result;
  }
  if (op == "bracket") {
    const auto &bs = q.at("scaling").at("brackets");
    int count = q.at("players");
    auto b = bs.at(0);
    for (auto &row : bs)
      if (number(row, "players") <= count)
        b = row;
    if (q.contains("profile")) {
      const auto &p = q.at("profile");
      auto key = std::to_string(count);
      auto pct = [&](const char *k) {
        return p.value(k, Json::object()).value(key, 100);
      };
      for (auto k : {"attackEveryMinMs", "attackEveryMaxMs"})
        b[k] = duration(b, k) * pct("partyAttackPct") / 100;
      b["abilityEveryPct"] =
          number(b, "abilityEveryPct") * pct("partyAbilityPct") / 100;
    }
    return b;
  }
  if (op == "validateBalance") {
    validate(q.at("balance"));
    return true;
  }
  if (op == "tournamentBalance" || op == "twoVTwoBalance")
    return balanceFor(q.at("balance"), op == "twoVTwoBalance");
  return diagnostic(op, q);
}
} // namespace rrgame
extern "C" char *rr_game_query(const char *data, int32_t size) {
  using namespace rrgame;
  Json reply;
  try {
    require(data && size > 0, "Missing game request");
    auto q = Json::parse(data, data + size);
    reply["value"] = utility(q.at("op").get<string>(), q);
  } catch (const std::exception &e) {
    reply = {{"error", e.what()}};
  }
  try {
    auto s = reply.dump();
    auto p = new char[s.size() + 1];
    std::copy(s.begin(), s.end(), p);
    p[s.size()] = 0;
    return p;
  } catch (...) {
    return nullptr;
  }
}
extern "C" void rr_game_free(char *p) { delete[] p; }
