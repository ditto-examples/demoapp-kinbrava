#pragma once
#include "../../third_party/nlohmann/json.hpp"
#include "rrgame.h"
#include <string>
#include <vector>
namespace rrgame {
using Json = nlohmann::json;
using std::string;
using std::vector;
inline void require(bool allowed, const string &message) {
  if (!allowed)
    throw std::invalid_argument(message);
}
inline const Json &list(const Json &j, const char *k) {
  static const Json empty = Json::array();
  auto it = j.find(k);
  return it == j.end() || it->is_null() ? empty : *it;
}
inline const Json &lookup(const Json &rows, const string &id) {
  for (const auto &r : rows)
    if (r.at("id") == id)
      return r;
  throw std::invalid_argument("Unknown id: " + id);
}
inline int number(const Json &obj, const char *key, int fallback = 0) {
  return obj.value(key, fallback);
}
inline int64_t duration(const Json &obj, const char *key,
                        int64_t fallback = 0) {
  return obj.value(key, fallback);
}
inline string word(const Json &obj, const char *key,
                   const string &fallback = {}) {
  auto v = obj.find(key);
  return v == obj.end() || v->is_null() ? fallback : v->get<string>();
}
inline bool flag(const Json &obj, const char *key) {
  return obj.value(key, false);
}
string arenaElementName(int index);
rr_arena_room *arenaRoom(const Json &b, const Json &ids, int64_t start,
                         uint32_t bots, const string& drawSeed = "");
Json practiceArena(const Json &balance, string route);
Json balanceFor(const Json &balance, bool doubles);
void validate(const Json &balance);
Json utility(const string &op, const Json &request);
} // namespace rrgame
