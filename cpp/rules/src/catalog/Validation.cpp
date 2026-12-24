#include "Catalog.hpp"
#include <set>
namespace rrgame {
namespace {
using Strings = std::set<string>;
bool between(int64_t n, int64_t a, int64_t b) { return a <= n && n <= b; }
bool has(const Json &rows, const Json &v) {
  return std::find(rows.begin(), rows.end(), v) != rows.end();
}
void base(const Json &b) {
  std::set<int> wires;
  auto wire = [&](int n) {
    require(n > 0, "Wire ids must be positive");
    require(wires.insert(n).second, "Duplicate wire ids: " + std::to_string(n));
  };
  for (const char *group :
       {"cards", "monsters", "classes", "wings", "abilities", "loot"}) {
    Strings seen;
    for (const auto &row : list(b, group)) {
      auto id = word(row, "id");
      require(seen.insert(id).second,
              "Duplicate " + string(group) + " id: " + id);
      if (row.contains("wireId"))
        wire(number(row, "wireId"));
    }
  }
  auto &raid = b.at("raid"), &weak = b.at("weakness"), &power = b.at("power"),
       &arena = b.at("arena"), &heal = b.at("heal"), &sc = b.at("scaling");
  wire(number(raid, "interruptWireId"));
  require(number(raid, "handSize") > 0 &&
              duration(raid, "resultsTimeoutMs") > 0 &&
              number(raid, "betweenRoomPower") >= 0 &&
              number(raid, "beltSlots") >= 0 &&
              duration(raid, "awayShieldMs") >= 0 &&
              number(raid, "interruptsPerRun") >= 0 &&
              between(number(raid, "reviveHpPct"), 1, 100),
          "Bad raid settings");
  for (auto d : {"easy", "normal", "hard"})
    require(duration(raid.at("reviveWindowMs"), d) > 0,
            "Every difficulty needs a revive window");
  require(duration(arena, "matchMs") > 0 &&
              duration(arena, "countdownMs") >= 0 &&
              duration(arena, "glowMs") > 0 && duration(arena, "darkMs") >= 0,
          "Bad arena settings");
  auto &tr = b.at("treasure");
  require(between(number(tr, "lootMin"), 0, number(tr, "lootMax")) &&
              between(number(tr, "hpPct"), 1, 100),
          "Bad treasure settings");
  require(duration(b.at("effects"), "poisonTickMs") > 0, "Bad effects");
  require(duration(heal, "windowMs") > 0 && heal.at("perfectAccuracy") >= 0 &&
              heal.at("perfectAccuracy") <= 1,
          "Bad heal settings");
  require(number(power, "max") > 0 &&
              between(number(power, "start"), 0, number(power, "max")) &&
              number(power, "refillPerSecond") >= 0,
          "Bad power settings");
  require(duration(weak, "glowMs") > 0 && duration(weak, "darkMs") >= 0 &&
              number(weak, "multiplier") >= 1 &&
              between(number(weak, "resistPct", 100), 0, 100),
          "Bad weakness settings");
  require(duration(b.at("combo"), "windowMs") >= 0 &&
              number(b.at("combo"), "shatterMultiplier") >= 1,
          "Bad combo settings");
  auto &fx = b.at("effects");
  if (number(fx, "quickWeight")) {
    for (auto key : {"quickWeight","mediumWeight","heavyWeight","firstHeavyDraw","regenTickMs","setupMs","wardMs"})
      require(between(number(fx,key),1,60000), "Bad draw or effect timing");
    for (auto &cls : b.at("classes")) {
      Strings attacks;
      for (auto group : {"deck","arenaDeck","arena2v2Deck"}) {
        Strings ids, hits;
        int quick = 0, nonHeavy = 0;
        for (auto &id : list(cls,group)) {
          auto &c = lookup(b.at("cards"),id);
          ids.insert(id);
          nonHeavy += number(c, "cost") < 4;
          if (word(c,"target","monster") == "monster") {
            hits.insert(id);
            quick += number(c,"cost") <= 2;
          }
        }
        require(ids.size() == 12 && list(cls,group).size() == 12 && quick >= 2,
                string(group) + " needs 12 unique cards and two quick attacks");
        // With a heavy card held, the other two held cards and the
        // just-played card are all ineligible. A fourth must be available.
        require(nonHeavy >= 4, string(group) + " needs four cards below 4 power");
        if (string(group) == "arenaDeck") attacks = hits;
        if (string(group) == "arena2v2Deck")
          require(attacks.size() == 8 && attacks == hits, "arenaDeck and arena2v2Deck need eight matching attacks");
      }
    }
  }
  int maxMonsters = 0;
  require(!list(sc, "brackets").empty(), "No scaling brackets");
  for (auto &r : sc.at("brackets")) {
    require(between(number(r, "monstersMin"), 1, number(r, "monstersMax")) &&
                between(duration(r, "attackEveryMinMs"), 1,
                        duration(r, "attackEveryMaxMs")) &&
                number(r, "abilityEveryPct") > 0,
            "Bad bracket");
    maxMonsters = std::max(maxMonsters, number(r, "monstersMax"));
  }
  int common = -1;
  bool revive = false;
  for (auto &c : b.at("classes")) {
    require(!list(c, "arenaWeaknesses").empty(),
            "Class has no arena weaknesses");
    auto &deck = c.at("deck");
    for (auto &id : deck)
      require(!flag(lookup(b.at("cards"), id), "arenaOnly"),
              "Raid deck holds Arena-only card");
    for (auto group : {"arenaDeck", "arena2v2Deck"}) {
      const auto &rows = list(c, group);
      bool two = string(group) == "arena2v2Deck";
      if (two && rows.empty())
        continue;
      require(int(rows.size()) > number(raid, "handSize"),
              string(group) + " needs more than the hand size");
      int attacks = 0;
      for (auto &id : rows) {
        auto &card = lookup(b.at("cards"), id);
        auto target = word(card, "target", "monster");
        require(has(deck, id) || flag(card, "arenaOnly"),
                string(group) +
                    " card is neither in its Raid deck nor arenaOnly");
        require(two || target != "ally" || number(card, "soloHealPct") > 0 ||
                    number(card, "soloWard") > 0 || number(card, "soloReflectMs") > 0,
                "arenaDeck targets an ally with no soloHealPct");
        attacks += target == "monster";
        revive |= two && flag(card, "revive");
      }
      require(
          common < 0 || common == attacks,
          string(group) +
              " needs the same number of attacks as each class's arenaDeck");
      common = attacks;
    }
  }
  require(
      between(number(b.value("twoVTwo", Json::object()), "arenaReviveHpPct"),
              revive ? 1 : 0, 100),
      "Bad twoVTwo.arenaReviveHpPct");
  if (b.contains("bots") && !b.at("bots").is_null()) {
    auto &bt = b.at("bots");
    require(between(duration(bt, "dragMinMs"), 1, duration(bt, "dragMaxMs")) &&
                duration(bt, "aimEveryMs") > 0 &&
                duration(bt, "inFlightTimeoutMs") > 0 &&
                !list(bt, "names").empty(),
            "Bad bots");
    for (auto &s : bt.at("skills")) {
      require(
          between(duration(s, "reactionMinMs"), 0,
                  duration(s, "reactionMaxMs")) &&
              between(duration(s, "readMinMs"), 0, duration(s, "readMaxMs")) &&
              between(number(s, "mistakePct"), 0, 100) &&
              between(number(s, "catchSuccessPct"), 0, 100) &&
              s.at("catchAccuracyMin") >= 0 && s.at("catchAccuracyMax") <= 1 &&
              s.at("catchAccuracyMin") <= s.at("catchAccuracyMax") &&
              number(s, "reservePower") >= 0,
          "Bad bot skill");
    }
  }
  for (auto &c : b.at("cards")) {
    require(between(number(c, "cost"), 0, number(power, "max")) &&
                number(c, "damage") >= 0 && duration(c, "freezeMs") >= 0 &&
                number(c, "poisonPerTick") >= 0,
            "Bad card: " + word(c, "id"));
    require(!number(c, "poisonPerTick") || duration(c, "poisonMs") > 0,
            "Card poisons with no duration");
    require(!flag(c, "healCatch") || word(c, "target") != "allyOrSelf" ||
                number(c, "soloHealPct") > 0,
            "Card heals you with no soloHealPct");
  }
  for (auto &a : list(b, "abilities")) {
    auto wind = duration(a, "windupMs");
    int n = number(a, "counts");
    require(number(a, "damage") >= 0 && n >= 0, "Bad ability");
    require(!wind || wind >= duration(raid, "minWindupMs"),
            "Ability winds up under raid.minWindupMs");
    require(!n || (wind > 0 && wind % n == 0),
            "Ability wind-up must split into its counts");
    int below = number(a, "belowPct"), to = number(a, "healToPct");
    auto quiet = duration(a, "quietBeforeMs");
    require(word(a, "kind") == "heal"
                ? (between(below, 1, 99) && between(to, below + 1, 100) &&
                   !flag(a, "signature") && quiet >= 0)
                : (!below && !to && !quiet),
            "Bad ability recovery settings");
  }
  for (auto &m : b.at("monsters")) {
    require(number(m, "hp") > 0 && !word(m, "group").empty(), "Bad monster");
    string wing = word(m, "wing");
    if (!wing.empty())
      lookup(b.at("wings"), wing);
    require(!list(m, "weaknesses").empty() ||
                (!wing.empty() &&
                 !list(lookup(b.at("wings"), wing), "weaknesses").empty()),
            "Monster has no weaknesses");
    for (auto &id : list(m, "abilities"))
      require(word(lookup(b.at("abilities"), id), "kind") != "heal",
              "Heal is a recovery, not a pool ability");
    auto sig = word(m, "signature"), rec = word(m, "recovery"),
         art = word(m, "art");
    if (!sig.empty())
      require(flag(lookup(b.at("abilities"), sig), "signature"),
              "Invalid signature ability");
    if (!rec.empty())
      require(word(lookup(b.at("abilities"), rec), "kind") == "heal",
              "Invalid recovery");
    if (!art.empty())
      lookup(b.at("monsters"), art);
    require(between(number(m, "phaseTwoGapPct", 100), 1, 100) &&
                between(number(m, "phaseTwoWindupPct", 100), 1, 100),
            "Invalid phase two pace");
    require(!flag(m, "cycleAbilities") || !list(m, "abilities").empty(),
            "Monster cycles no abilities");
  }
  Strings groups;
  for (auto section : {"difficulties", "specialRuns"})
    for (auto &p : list(b, section)) {
      bool hidden = string(section) == "specialRuns";
      auto group = word(p, "group");
      auto bossWing = word(p, "bossWing");
      require(!hidden || groups.count(group) == 0,
              "Special run group " + group + " is also a difficulty's");
      if (!hidden)
        groups.insert(group);
      require(!list(p, "rooms").empty() || (hidden && !bossWing.empty()),
              "Run has no rooms");
      if (!bossWing.empty())
        lookup(b.at("wings"), bossWing);
      int elites = 0, grunts = flag(p, "bossAlone") ? 0 : maxMonsters - 1;
      for (auto &r : p.at("rooms")) {
        lookup(b.at("wings"), word(r, "wing"));
        require(word(r, "kind") != "boss", "Boss room is implicit");
        bool elite = word(r, "kind") == "elite";
        elites += elite;
        grunts += maxMonsters - elite;
      }
      auto &boss = lookup(b.at("monsters"), word(p, "boss"));
      require(word(boss, "tier") == "boss" && word(boss, "group") == group,
              "Boss must be a boss of its group");
      auto art = word(boss, "art", word(boss, "id"));
      for (auto &m : b.at("monsters"))
        if (word(m, "group") == group && word(m, "art", word(m, "id")) != art) {
          auto tier = word(m, "tier", "grunt");
          elites -= tier == "elite";
          grunts -= tier == "grunt";
        }
      require(elites <= 0 && grunts <= 0,
              "Run monster pool is too small for the largest party");
      for (auto k : {"hpPct", "damagePct", "playerDamagePct", "enrageDamagePct",
                     "enrageAttackPct", "abilityEveryMs", "windupMs",
                     "roomClockMs", "bossClockMs"})
        require(duration(p, k, 100) > 0, string("Bad run ") + k);
      for (auto k : {"reviveWindowMs", "firstAbilityMs", "minQuietMs"})
        require(duration(p, k) >= 0, string("Bad run ") + k);
      require(duration(p, "windupMs") >= duration(raid, "minWindupMs"),
              "Run winds up under raid.minWindupMs");
      for (auto k : {"partyHpPct", "partyAttackPct", "partyAbilityPct"})
        for (auto it = list(p, k).begin(); it != list(p, k).end(); ++it)
          require(std::stoi(it.key()) >= 1 && it.value() > 0,
                  string("Bad run ") + k);
    }
}
} // namespace
void validate(const Json &b) {
  base(b);
  for (auto section : {"tournament", "twoVTwo"}) {
    if (!b.contains(section))
      continue;
    const auto &s = b.at(section);
    bool changed = false;
    bool two = string(section) == "twoVTwo";
    try {
      for (auto group : {"classes", "cards"}) {
        auto &rows = list(s, group);
        for (auto it = rows.begin(); it != rows.end(); ++it) {
          auto &defs = b.at(group);
          auto match =
              std::find_if(defs.begin(), defs.end(), [&](const auto &row) {
                return word(row, "id") == it.key();
              });
          require(match != defs.end(),
                  string(section) + "." + group + " names unknown " +
                      (string(group) == "classes" ? "class " : "card ") +
                      it.key());
          changed = true;
          if (string(group) == "cards") {
            bool found = false;
            for (auto &c : b.at("classes"))
              found |= has(two && !list(c, "arena2v2Deck").empty()
                               ? c.at("arena2v2Deck")
                               : c.at("arenaDeck"),
                           it.key());
            require(found, string(section) + ".cards card " + it.key() +
                               " is in no class's " +
                               (two ? "arena2v2Deck" : "arenaDeck"));
          }
          for (auto field = it.value().begin(); field != it.value().end();
               ++field)
            if (!field.value().is_null())
              require(field.value() >= (field.key() == "arenaHp" ? 1 : 0),
                      "Invalid " + field.key());
        }
      }
      for (auto &v : list(s, "arena"))
        changed |= !v.is_null();
      if (changed)
        base(balanceFor(b, two));
    } catch (const std::exception &e) {
      throw std::invalid_argument(string(section) + " overrides: " + e.what());
    }
  }
}
} // namespace rrgame
