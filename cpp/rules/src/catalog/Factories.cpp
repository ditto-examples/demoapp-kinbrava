#include "Catalog.hpp"
#include "../ArenaCards.hpp"
#include <algorithm>
#include <memory>
namespace rrgame {
namespace {
void overlay(Json &row, const Json &fields) {
  for (auto it = fields.begin(); it != fields.end(); ++it)
    if (!it.value().is_null())
      row[it.key()] = it.value();
}
void apply(Json &balance, const char *key) {
  auto section = balance.find(key);
  if (section == balance.end() || section->is_null())
    return;
  auto &s = *section;
  if (s.contains("arena"))
    overlay(balance.at("arena"), s.at("arena"));
  for (const char *group : {"classes", "cards"}) {
    if (!s.contains(group))
      continue;
    const auto &changes = s.at(group);
    for (auto &r : balance.at(group)) {
      auto it = changes.find(r.at("id").get<string>());
      if (it != changes.end())
        overlay(r, *it);
    }
  }
  Json remaining = Json::object();
  if (s.contains("arenaReviveHpPct"))
    remaining["arenaReviveHpPct"] = s.at("arenaReviveHpPct");
  s = std::move(remaining);
}
const vector<string> elements = {"physical", "fire", "ice", "holy", "poison", "nature", "shadow"};
int element(const string &text) {
  auto it = std::find(elements.begin(), elements.end(), text);
  return it == elements.end() ? -1 : static_cast<int>(it - elements.begin());
}
bool soloSelf(const Json &c) {
  return number(c, "soloWard") || number(c, "soloReflectMs");
}
rr_room_card roomCard(const Json &c) {
  const auto target = word(c, "target", "monster");
  rr_room_card row{};
  row.hero = {number(c, "wireId"),       number(c, "cost"),
              number(c, "damage"),       element(word(c, "element")),
              target == "monster",       flag(c, "alwaysWeakness"),
              number(c, "markPct"),      number(c, "poisonPerTick"),
              number(c, "selfHealPct"),  number(c, "soloHealPct"),
              number(c, "partyHealPct"), flag(c, "siphon"),
              duration(c, "blockMs"),    duration(c, "dodgeMs"),
              duration(c, "tauntMs"),    duration(c, "poisonMs")};
  row.party = flag(c, "party");
  row.ally = target == "ally";
  row.ally_or_self = target == "allyOrSelf";
  row.self = target == "self";
  row.revive = flag(c, "revive");
  row.heal_catch = flag(c, "healCatch");
  row.power_gift = number(c, "powerGift");
  row.targets_all = flag(c, "targetsAll");
  row.guard_ms = duration(c, "guardMs");
  return row;
}
rr_arena_hero *hero(const Json &b, const Json &cls, const Json &deck,
                    int64_t start, const string& key, bool doubles = false) {
  const auto &power = b.at("power"), &effects = b.at("effects"),
             &arena = b.at("arena");
  rr_arena_config config = {number(cls, "arenaHp"),
                            number(b.at("raid"), "handSize"),
                            number(power, "max"),
                            number(power, "start"),
                            number(power, "refillPerSecond"),
                            number(b.at("weakness"), "multiplier"),
                            number(effects, "reflectPct"),
                            duration(arena, "glowMs"),
                            duration(arena, "darkMs"),
                            duration(effects, "poisonTickMs")};
  vector<int32_t> ids, weak;
  vector<rr_arena_card> cards;
  for (const auto &row : b.at("cards"))
    cards.push_back(roomCard(row).hero);
  for (const auto &id : deck)
    ids.push_back(number(lookup(b.at("cards"), id), "wireId"));
  for (const auto &e : cls.at("arenaWeaknesses"))
    weak.push_back(element(e));
  ArenaCards play;
  if (config.hand_size == 4 && !key.empty()) {
    play.draw.configure(effects, 0, key);
    for (const auto& id : deck) {
      const auto& c = lookup(b.at("cards"), id);
      play.draw.pool.push_back({number(c,"wireId"), number(c,"cost"), word(c,"target","monster") == "monster"});
    }
  }
  for (const auto& row : b.at("cards"))
    play.effects.emplace(number(row, "wireId"), cards::Effect::read(row, effects, !doubles));
  auto result = std::unique_ptr<rr_arena_hero, decltype(&rr_arena_destroy)>(
      rr_arena_create(&config, cards.data(), cards.size(), ids.data(),
                       ids.size(), weak.data(), weak.size(), start), rr_arena_destroy);
  if (result) configureCards(result.get(), std::move(play), duration(arena, "matchMs"));
  return result.release();
}
const Json &read(const char *data, int32_t size, int seats = 0) {
  require(data && size > 0, "Missing balance");
  // A simulation worker constructs thousands of rooms from the same catalog.
  // Match the entire input so temporary overrides and test balances stay isolated.
  struct Cache { string bytes; Json balance; };
  static thread_local Cache base, duel, team;
  auto &entry = seats == 4 ? team : seats == 2 ? duel : base;
  if (entry.bytes.compare(0, string::npos, data, size) != 0) {
    Json parsed = Json::parse(data, data + size);
    if (seats) parsed = balanceFor(parsed, seats == 4);
    entry = {string(data, size), std::move(parsed)};
  }
  return entry.balance;
}
} // namespace
string arenaElementName(int index) { return elements.at(index); }
Json balanceFor(const Json &balance, bool doubles) {
  auto result = balance;
  apply(result, "tournament");
  if (doubles)
    apply(result, "twoVTwo");
  return result;
}
// Local practice uses the player's base Arena balance. Hosted matches pass
// the tournament overrides through the same constructor.
rr_arena_room *arenaRoom(const Json &b, const Json &ids, int64_t start,
                         uint32_t bots, const string& drawSeed) {
  vector<std::unique_ptr<rr_arena_hero, decltype(&rr_arena_destroy)>> owned;
  vector<rr_arena_hero *> heroes;
  for (const auto &id : ids) {
    const auto &c = lookup(b.at("classes"), id);
    const auto &deck = list(c, "arena2v2Deck");
    owned.emplace_back(
        hero(b, c, ids.size() == 4 && !deck.empty() ? deck : c.at("arenaDeck"),
             start, (drawSeed.empty() ? std::to_string(start) : drawSeed) + "/" + std::to_string(heroes.size()), ids.size() == 4),
        rr_arena_destroy);
    if (!owned.back())
      return nullptr;
    heroes.push_back(owned.back().get());
  }
  vector<rr_room_card> cards;
  for (const auto &c : b.at("cards"))
    {
      auto card = roomCard(c);
      if (ids.size() == 2 && soloSelf(c)) {
        card.ally = 0;
        card.self = 1;
      }
      cards.push_back(card);
    }
  rr_room_config config = {
      number(b.at("power"), "max"), number(b.at("effects"), "guardDamagePct"),
      number(b.value("twoVTwo", Json::object()), "arenaReviveHpPct"),
      duration(b.at("arena"), "matchMs")};
  return rr_room_create(&config, heroes.data(), heroes.size(), cards.data(),
                        cards.size(), bots, start);
}
} // namespace rrgame
using namespace rrgame;
rr_arena_hero *rr_game_hero(const char *data, int32_t size, const char *classId,
                            int64_t start, const char *deck) {
  try {
    const auto &b = read(data, size);
    if (!classId)
      return nullptr;
    const auto &c = lookup(b.at("classes"), classId);
    auto options = deck ? Json::parse(deck) : Json::object();
    // An explicit array is a scripted replay. Network peers derive identical hands
    // from the match id and clock-owner slot, independent of their local clocks.
    if (options.is_array()) return hero(b, c, options, start, "");
    return hero(b, c, c.at("arenaDeck"), start, word(options, "drawKey", classId));
  } catch (...) {
    return nullptr;
  }
}
rr_arena_room *rr_game_arena_room(const char *data, int32_t size,
                                  const char *classes, int64_t start,
                                  uint32_t bots) {
  try {
    if (!classes)
      return nullptr;
    auto options = Json::parse(classes);
    auto ids = options.is_object() ? options.at("classes") : options;
    string drawSeed = options.is_object() ? word(options, "drawKey") : "";
    if (!ids.is_array() || (ids.size() != 2 && ids.size() != 4))
      return nullptr;
    const auto &b = read(data, size, int(ids.size()));
    return arenaRoom(b, ids, start, bots, drawSeed);
  } catch (...) {
    return nullptr;
  }
}
rr_arena_bot *rr_game_arena_bot(const char *data, int32_t size, int32_t stale) {
  try {
    const auto &b = read(data, size);
    vector<int32_t> fields;
    for (const auto &c : b.at("cards")) {
      auto r = roomCard(c);
      int aim = r.hero.attack    ? 0
                : r.self         ? 1
                : r.ally         ? 2
                : r.ally_or_self ? 3
                                 : 4;
      int support = number(c, "hpCostPct") ? 5 : r.hero.solo_heal_pct > 0 || r.heal_catch ? 1
                    : r.guard_ms > 0                         ? 2
                    : r.hero.block_ms > 0                    ? 3
                    : r.power_gift > 0                       ? 4
                                                             : 0;
      fields.insert(fields.end(), {r.hero.id, r.hero.cost, r.hero.damage,
                                   r.hero.element, aim, r.revive, support});
    }
    std::unique_ptr<rr_arena_bot, decltype(&rr_bot_destroy)> bot(
        rr_bot_create(fields.data(), fields.size(), number(b.at("power"), "max"), stale), rr_bot_destroy);
    if (bot)
      for (const auto &c : b.at("cards"))
        configureBotCard(bot.get(), number(c, "wireId"), cards::Effect::read(c, b.at("effects")), soloSelf(c));
    return bot.release();
  } catch (...) {
    return nullptr;
  }
}
