#include "../raid/RaidState.hpp"
#include "Catalog.hpp"
namespace raid {
// Evaluate an individual cast with the room engine, using the supplied snapshot
// as its starting state.
Json Room::sampleHit(const Json &q, bool tick) {
  const auto &v = q.at("monster");
  const auto &def = rrgame::lookup(balance.at("monsters"), str(v, "defId"));
  monsters.clear();
  auto &m =
      monsters.emplace_back(def, num(v, "maxHp"), ms(v, "weaknessCycleStartMs"),
                            ms(v, "nextAttackAtMs"));
  m.hp = num(v, "hp");
  m.freezeUntil = ms(v, "frozenUntilMs");
  m.markPct = num(v, "markPct");
  if (auto by = optstr(v, "frozenBy"))
    m.frozenBy = Setup{*by, ms(v, "frozenAtMs")};
  auto setup = [&](const char *key) -> optional<Setup> {
    auto it = v.find(key);
    if (it == v.end() || it->is_null())
      return {};
    return Setup{str(*it, "by"), ms(*it, "atMs")};
  };
  m.ice = setup("lastIce");
  m.mark = setup("mark");
  m.lastAttack = setup("lastAttack");
  auto p = v.find("poison");
  if (p != v.end() && !p->is_null())
    m.poison = Poison{str(*p, "by"), ms(*p, "atMs"), ms(*p, "nextTickMs"),
                      ms(*p, "untilMs"), num(*p, "perTick")};
  Json result = {{"combos", Json::array()}, {"damage", 0},
                 {"weaknessHit", false},    {"shattered", false},
                 {"froze", false},          {"poisoned", false},
                 {"marked", false},         {"backstab", false}};
  int before = m.hp;
  if (!tick && before <= 0) {
    result["killed"] = false;
    result["monster"] = v;
    return result;
  }
  if (tick) {
    tickPoison(0, ms(q, "nowMs"));
    result["damage"] = before - m.hp;
  } else {
    auto &h = q.at("hit");
    auto card = find_def(balance.at("cards"), str(h, "cardId"));
    if (!card)
      throw std::invalid_argument("Unknown card");
    Seat seat;
    seat.id = str(h, "playerId");
    balance["difficulties"]["normal"]["playerDamagePct"] =
        num(q, "damagePct", 100);
    bool backstab = false;
    hitMonster(0, seat, *card, ms(h, "atMs"), result, &backstab);
    result["poisoned"] = m.hp > 0 && num(*card, "poisonPerTick") > 0;
    result["marked"] = m.hp > 0 && num(*card, "markPct") > 0;
    result["backstab"] = backstab;
  }
  result["killed"] = before > 0 && m.hp == 0;
  auto put = [](const optional<Setup> &s) -> Json {
    return s ? Json{{"by", s->by}, {"atMs", s->at}} : Json(nullptr);
  };
  Json after = v;
  after["hp"] = m.hp;
  after["markPct"] = m.markPct;
  after["mark"] = put(m.mark);
  after["lastIce"] = put(m.ice);
  after["frozenUntilMs"] = m.freezeUntil;
  after["frozenBy"] = m.frozenBy ? Json(m.frozenBy->by) : Json(nullptr);
  after["frozenAtMs"] = m.frozenBy ? m.frozenBy->at : 0;
  after["poison"] = m.poison ? Json{{"by", m.poison->by},
                                    {"atMs", m.poison->at},
                                    {"nextTickMs", m.poison->next},
                                    {"untilMs", m.poison->until},
                                    {"perTick", m.poison->perTick}}
                             : Json(nullptr);
  result["monster"] = std::move(after);
  return result;
}
} // namespace raid
namespace rrgame {
int scaledHp(int hp, int count, const Json &sc) {
  require(count > 0, "players must be at least 1");
  auto factor = std::llround(sc.at("hpBase").get<double>() * 100) +
                count * std::llround(sc.at("hpPerPlayer").get<double>() * 100);
  return static_cast<int>((hp * factor + 50) / 100);
}
Json diagnostic(const string &op, const Json &q) {
  if (op == "playCard") {
    auto order = q.at("order").get<vector<string>>();
    int held = std::clamp(number(q, "size"), 0, int(order.size()));
    auto end = order.begin() + held;
    auto it = std::find(order.begin(), end, word(q, "cardId"));
    require(it != end, "Card is not in hand");
    std::rotate(it, it + 1, order.end());
    return order;
  }
  if (op == "pctOf")
    return std::max<int64_t>(1, duration(q, "max") * number(q, "pct") / 100);
  if (op == "monsterHp")
    return scaledHp(number(q, "baseHp"), number(q, "players"), q.at("scaling"));
  if (op == "weakness") {
    auto &w = q.at("weakness"), &ws = q.at("elements");
    auto now = duration(q, "nowMs"), glow = duration(w, "glowMs"),
         slot = glow + duration(w, "darkMs");
    require(!ws.empty() && slot > 0, "monster has no weaknesses");
    int64_t period = slot * static_cast<int64_t>(ws.size()),
            t = (now - duration(q, "cycleStartMs")) % period;
    if (t < 0)
      t += period;
    auto inside = t % slot;
    bool on = inside < glow;
    return Json{{"element", ws.at(t / slot)},
                {"glowing", on},
                {"nextChangeAtMs", now - inside + (on ? glow : slot)}};
  }
  if (op == "runPool") {
    auto &b = q.at("balance"), &p = q.at("profile");
    auto &boss = lookup(b.at("monsters"), word(p, "boss"));
    auto art = word(boss, "art", word(boss, "id"));
    Json r = {{"grunts", Json::array()}, {"elites", Json::array()}};
    for (auto &m : b.at("monsters"))
      if (word(m, "group") == word(p, "group") &&
          word(m, "art", word(m, "id")) != art) {
        auto tier = word(m, "tier", "grunt");
        if (tier == "grunt" || tier == "elite")
          r[tier == "grunt" ? "grunts" : "elites"].push_back(m);
      }
    return r;
  }
  if (op == "windup") {
    auto t = duration(q.at("ability"), "windupMs");
    return std::max(duration(q, "minWindupMs"),
                    (t > 0 ? t : duration(q.at("profile"), "windupMs")) *
                        number(q, "pct", 100) / 100);
  }
  if (op == "abilityDamage" || op == "attackDamage") {
    auto &p = q.at("profile"), &v = q.at("actor");
    if (word(v, "kind") == "heal")
      return 0;
    auto hit = duration(v, "damage") * number(p, "damagePct", 100) *
               (flag(q, "enraged") ? number(p, "enrageDamagePct", 100) : 100) /
               10000;
    return op == "abilityDamage" && flag(v, "signature") &&
                   flag(p, "lethalSignature")
               ? std::max(hit, duration(q, "targetMaxHp"))
               : hit;
  }
  if (op == "sampleHit" || op == "tickPoison")
    return raid::Room(q.at("balance"), 0).sampleHit(q, op == "tickPoison");
  if (op == "banner") {
    auto &b = q.at("balance");
    auto &toad = lookup(b.at("monsters"), "spore_toad");
    int hp = scaledHp(number(toad, "hp"), 2, b.at("scaling"));
    Json m = {{"defId", "spore_toad"},
              {"hp", hp},
              {"maxHp", hp},
              {"weaknessCycleStartMs", 0}};
    raid::Room room(b, 0);
    auto hit = [&](const char *player, const char *card, int now) {
      auto r = room.sampleHit(
          {{"monster", m},
           {"hit", {{"cardId", card}, {"playerId", player}, {"atMs", now}}}},
          false);
      m = r.at("monster");
      return r;
    };
    auto lance = hit("mage", "frost_lance", 4000),
         cleave = hit("warrior", "cleave", 4500);
    string combo;
    if (!cleave.at("combos").empty()) {
      combo = cleave.at("combos").front().get<string>();
      std::transform(combo.begin(), combo.end(), combo.begin(),
                     [](unsigned char c) { return std::tolower(c); });
      combo = " (" + combo + ")";
    }
    return "Rune Raid rules 0.2.0-full-combat, balance v" +
           b.at("version").dump() + ": " + word(toad, "name") + " " +
           std::to_string(hp) + " HP; Frost Lance " +
           lance.at("damage").dump() +
           (flag(lance, "weaknessHit") ? " (weakness)" : "") + ", Cleave " +
           cleave.at("damage").dump() + combo + ", " + m.at("hp").dump() +
           " HP left";
  }
  throw std::invalid_argument("Unknown game rule: " + op);
}
} // namespace rrgame
