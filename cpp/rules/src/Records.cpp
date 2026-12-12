#include "rrrecords.h"
#include "../../claims/include/rrclaims.h"
#include "Text.hpp"
#include "../third_party/nlohmann/json.hpp"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>
#include <map>
#include <set>
#include <tuple>
#include <vector>

namespace {
using Json = nlohmann::json;
using std::string;
using std::vector;
using Id = std::pair<string,string>;
using Time = int64_t;

Json optional(const Json &j, const char *key) {
    auto i = j.find(key);
    return i == j.end() ? Json(nullptr) : *i;
}
string word(const Json &j, const char *key) { return j.at(key).get<string>(); }
Time whole(const Json &j, const char *key) {
    const auto &v = j.at(key);
    if (v.is_number_integer() && (!v.is_number_unsigned() || v.get<uint64_t>() <= INT64_MAX)) return v.get<Time>();
    if (v.is_number_float()) {
        double n = v.get<double>();
        if (std::isfinite(n) && std::floor(n) == n && n >= double(INT64_MIN) && n < -double(INT64_MIN))
            return static_cast<Time>(n);
    }
    throw std::invalid_argument(key);
}
int number(const Json &j, const char *key) {
    Time value = whole(j,key);
    if (value < INT32_MIN || value > INT32_MAX) throw std::invalid_argument(key);
    return static_cast<int>(value);
}
string lower(string text) {
    for (auto &c : text) if (c >= 'A' && c <= 'Z') c += 'a' - 'A';
    return text;
}
struct Side {
    string id, device, name, cls;
    int portrait;
    Id key() const { return {id,device}; }
};
Side side(const Json &j, string id) {
    return {std::move(id),word(j,"deviceCode"),word(j,"characterName"),word(j,"classId"),number(j,"portraitId")};
}
struct Row { Side hero; int seat, damage, heal; bool bot; Json hash; };
struct Run {
    string id, host, label, difficulty;
    Json event;
    Time at;
    int score;
    bool win, bots;
    vector<Row> rows;
    vector<string> team;
};
struct Arena {
    string id, outcome;
    Time at;
    Side me, rival;
    Json event, hash, self_bot;
    bool bots, own_bot;
};
struct Claim { string hash, host, record; Time at; int index; };
bool own_bot(bool bots, const Json &self, const Json &hash) {
    return self.is_boolean() ? self.get<bool>() : bots && !hash.is_string();
}
Run read_run(const Json &j, bool typed) {
    const auto &id = typed ? j : j.at("_id");
    string outcome = lower(word(j,"outcome"));
    if (outcome != "won" && outcome != "lost" && outcome != "ended") throw std::invalid_argument("outcome");
    Run r{word(id,"runId"),word(id,"hostCode"),word(j,"tableLabel"),word(j,"difficulty"),optional(j,"eventName"),
        whole(j,"endedAtMs"),number(j,"score"),outcome == "won",optional(j,"hasBots") == true,{},{}};
    whole(j,"startedAtMs");
    number(j,"roomsCleared");
    const auto &players = j.at("players");
    if (typed ? !players.is_array() : !players.is_object()) throw std::invalid_argument("players");
    for (const auto &entry : players.items()) {
        const auto &p = entry.value();
        Row row{side(p, typed ? word(p,"heroId") : entry.key()), typed ? int(r.rows.size()) : number(p,"seat"),
            number(p,"damage"),number(p,"healing"),p.at("isBot").get<bool>(),optional(p,"codeHash")};
        number(p,"saves");
        r.bots |= row.bot;
        r.team.push_back(row.hero.id);
        r.rows.push_back(std::move(row));
    }
    std::stable_sort(r.rows.begin(),r.rows.end(),[](auto &a,auto &b) { return a.seat < b.seat; });
    std::sort(r.team.begin(),r.team.end());
    r.team.erase(std::unique(r.team.begin(),r.team.end()),r.team.end());
    return r;
}
Arena read_arena(const Json &j, bool typed) {
    const auto &id = typed ? j : j.at("_id");
    const auto &me = typed ? j.at("me") : j;
    const auto &rival = j.at("opponent");
    auto hash = optional(j,"codeHash");
    bool bots = j.at("hasBots").get<bool>();
    string outcome = lower(word(j,"outcome"));
    if (outcome != "win" && outcome != "lose" && outcome != "draw") throw std::invalid_argument("outcome");
    number(j,"hpLeft");
    number(j,"damageDealt");
    return {word(id,"matchId"),outcome,whole(j,"playedAtMs"),side(me,word(typed ? me : id,"heroId")),
        side(rival,word(rival,"heroId")),optional(j,"eventName"),hash,optional(j,"selfBot"),bots,own_bot(bots,optional(j,"selfBot"),hash)};
}
Claim read_claim(const Json &j, bool typed, int index) {
    const auto &id = typed ? j : j.at("_id");
    string kind = lower(word(j,"kind"));
    if (kind != "arena" && kind != "run") throw std::invalid_argument("kind");
    return {word(id,"codeHash"),word(id,"hostCode"),word(j,"recordId"),whole(j,"claimedAtMs"),index};
}

string upper(string s) {
    for (auto &c : s) if (c >= 'a' && c <= 'z') c += 'A'-'a';
    return s;
}
Json optional_text(const Json &j, const char *key) {
    const auto value = optional(j,key);
    return value.is_string() ? value : Json(nullptr);
}
Json side_fields(const Side &s) {
    return {{"heroId",s.id},{"characterName",s.name},{"classId",s.cls},{"portraitId",s.portrait},{"deviceCode",s.device}};
}
Json read_document(const string &kind, const Json &raw) {
    try {
        if (kind == "run") {
            const auto r = read_run(raw,false);
            const auto outcome = word(raw,"outcome");
            if (outcome != lower(outcome)) return nullptr;
            Json rows = Json::array();
            for (const auto &p : r.rows) {
                auto row = side_fields(p.hero);
                row.update(Json{{"damage",p.damage},{"healing",p.heal},{"isBot",p.bot},
                    {"saves",number(raw.at("players").at(p.hero.id),"saves")},
                    {"codeHash",optional_text(raw.at("players").at(p.hero.id),"codeHash")}});
                rows.push_back(std::move(row));
            }
            return {{"runId",r.id},{"startedAtMs",whole(raw,"startedAtMs")},{"endedAtMs",r.at},{"hostCode",r.host},
                {"tableLabel",r.label},{"eventName",optional_text(raw,"eventName")},{"difficulty",r.difficulty},
                {"outcome",upper(outcome)},{"score",r.score},{"roomsCleared",number(raw,"roomsCleared")},
                {"players",rows},{"team",r.team},{"hasBots",r.bots}};
        }
        if (kind == "arena") {
            const auto a = read_arena(raw,false);
            if (a.outcome != word(raw,"outcome")) return nullptr;
            return {{"matchId",a.id},{"playedAtMs",a.at},{"eventName",optional_text(raw,"eventName")},
                {"me",side_fields(a.me)},{"opponent",side_fields(a.rival)},{"outcome",upper(a.outcome)},
                {"hpLeft",number(raw,"hpLeft")},{"damageDealt",number(raw,"damageDealt")},{"hasBots",a.bots},
                {"codeHash",optional_text(raw,"codeHash")},{"selfBot",a.self_bot.is_boolean() ? a.self_bot : Json(nullptr)}};
        }
        if (kind == "claim") {
            const auto c = read_claim(raw,false,0);
            auto k = word(raw,"kind");
            if (k != lower(k)) return nullptr;
            return {{"codeHash",c.hash},{"kind",upper(k)},{"recordId",c.record},{"hostCode",c.host},{"claimedAtMs",c.at}};
        }
    } catch (const Json::exception &) { return nullptr; }
      catch (const std::invalid_argument &) { return nullptr; }
    throw std::invalid_argument("Unknown record kind");
}
Json write_document(const string &kind, const Json &r, bool merge) {
    auto doc = r;
    doc["v"] = 1;
    auto optional_field = [merge](Json &out, const char *key) {
        if (optional(out,key).is_null()) {
            if (merge) out[key] = nullptr;
            else out.erase(key);
        }
    };
    if (kind == "claim") {
        doc["_id"] = {{"codeHash",r.at("codeHash")},{"hostCode",r.at("hostCode")}};
        doc.erase("codeHash"); doc.erase("hostCode");
        doc["kind"] = lower(word(r,"kind"));
        return doc;
    }
    optional_field(doc,"eventName");
    doc["outcome"] = lower(word(r,"outcome"));
    if (kind == "arena") {
        auto me = r.at("me");
        doc["_id"] = {{"matchId",r.at("matchId")},{"heroId",me.at("heroId")}};
        doc.erase("me"); doc.erase("matchId");
        me.erase("heroId"); doc.update(me);
        optional_field(doc,"codeHash"); optional_field(doc,"selfBot");
        return doc;
    }
    if (kind != "run") throw std::invalid_argument("Unknown record kind");
    doc["_id"] = {{"runId",r.at("runId")},{"hostCode",r.at("hostCode")}};
    doc.erase("runId"); doc.erase("hostCode");
    Json rows = Json::object();
    int seat = 0;
    for (const auto &p : r.at("players")) {
        auto row = p;
        auto id = word(row,"heroId");
        row.erase("heroId");
        row["seat"] = seat++;
        optional_field(row,"codeHash");
        rows[id] = std::move(row);
    }
    doc["players"] = std::move(rows);
    return doc;
}

class Records {
    const Json &request;
    vector<Run> runs;
    vector<Arena> arena;
    vector<Claim> claims;
    struct Name { Time at; bool own; string name; };
    std::map<string, Name> latest;
    std::set<string> botted;
    string fold(const string &s) const {
        // The caller supplies Unicode folding from its text layer. ASCII inputs need no table.
        auto words = request.find("fold");
        if (words != request.end()) {
            auto value = words->find(s);
            if (value != words->end()) return value->get<string>();
        }
        return lower(s);
    }
    string name(const Side &s) const {
        auto i = latest.find(s.id);
        return i == latest.end() ? s.name : i->second.name;
    }
    void offer(const Side &s, Time at, bool own) {
        if (s.id.empty()) return;
        auto i = latest.find(s.id);
        if (i == latest.end() || std::tie(at,own) > std::tie(i->second.at,i->second.own))
            latest.insert_or_assign(s.id, Name{at,own,s.name});
    }
    bool matches(const Json &event) const {
        auto filter = request.value("event",string{});
        const auto normalized = rr_text::trim(fold(filter));
        return normalized.empty() || (event.is_string() && rr_text::trim(fold(event.get<string>())) == normalized);
    }

public:
    explicit Records(const Json &q) : request(q) {
        bool typed = q.value("typed",false);
        // One invalid replicated document must not remove the rest of a board.
        for (const auto &j : q.value("runs",Json::array())) {
            try { runs.push_back(read_run(j,typed)); }
            catch (const Json::exception &) {} catch (const std::invalid_argument &) {}
        }
        for (const auto &r : runs) for (const auto &p : r.rows) if (!p.bot) offer(p.hero,r.at,true);
        for (const auto &j : q.value("arena",Json::array())) {
            try { arena.push_back(read_arena(j,typed)); }
            catch (const Json::exception &) {} catch (const std::invalid_argument &) {}
        }
        for (const auto &r : arena) {
            if (r.bots) botted.insert(r.id);
            if (r.own_bot) continue;
            offer(r.me,r.at,true);
            if (!r.bots) offer(r.rival,r.at,false);
        }
        int index = 0;
        for (const auto &j : q.value("claims",Json::array())) {
            try { claims.push_back(read_claim(j,typed,index)); }
            catch (const Json::exception &) {} catch (const std::invalid_argument &) {}
            ++index;
        }
    }
    bool matches_event(const Json &event) const { return matches(event); }
    Json names() const {
        Json out = Json::object();
        for (const auto &[id,n] : latest) out[id] = n.name;
        return out;
    }
    Json claim_status(const string &hash) const {
        std::map<string,const Claim*> hosts;
        for (const auto &c : claims) if (c.hash == hash) {
            auto &first = hosts[c.host];
            if (!first || std::tie(c.at,c.record) < std::tie(first->at,first->record)) first = &c;
        }
        vector<const Claim*> sorted;
        for (auto [host,c] : hosts) sorted.push_back(c);
        std::sort(sorted.begin(),sorted.end(),[](auto a,auto b){ return std::tie(a->at,a->host) < std::tie(b->at,b->host); });
        Json indices = Json::array();
        for (auto c : sorted) indices.push_back(c->index);
        return {{"state",sorted.empty() ? "UNCLAIMED" : sorted.size() == 1 ? "CLAIMED" : "CLAIMED_TWICE"},{"indices",indices}};
    }
    Json hits(const std::set<Id> *prize_ids = nullptr) const {
        struct Hit { Time at; Json value; };
        vector<Hit> hits;
        const bool code = request.value("method",string{}) == "code";
        const string query = fold(request.value("query",string{})), hash = request.value("lookupHash",string{});
        const Time from = request.value("from",Time(0)), to = request.value("now",Time(INT64_MAX));
        auto add = [&](int index, int row, const Side &s, const string &id, const Json &h, Time at) {
            if (prize_ids) {
                if (!h.is_string() || !prize_ids->count({id, h.get<string>()})) return;
            } else if (code) { if (hash.empty() || h != hash) return; }
            else if (at < from || at > to || (fold(s.name).find(query) == string::npos && fold(name(s)).find(query) == string::npos)) return;
            hits.push_back({at,{{"record",id},{"hash",h},{"name",s.name},{"kind",row < 0 ? "ARENA" : "RUN"},
                {"index",index},{"row",row},{"state",h.is_string() ? claim_status(h.get<string>()).at("state") : Json(nullptr)}}});
        };
        std::set<Id> seen_runs;
        for (int i = 0; i < int(runs.size()); ++i) {
            const auto &r = runs[i];
            if (!seen_runs.emplace(r.host,r.id).second) continue;
            for (int j = 0; j < int(r.rows.size()); ++j) if (!r.rows[j].bot) add(i,j,r.rows[j].hero,r.id,r.rows[j].hash,r.at);
        }
        std::set<std::tuple<string,string,string>> seen_arena;
        for (int i = 0; i < int(arena.size()); ++i) {
            const auto &r = arena[i];
            if (!r.own_bot && seen_arena.emplace(r.id,r.me.id,r.me.device).second) add(i,-1,r.me,r.id,r.hash,r.at);
        }
        std::stable_sort(hits.begin(),hits.end(),[](const Hit &a,const Hit &b){ return a.at > b.at; });
        Json out = Json::array();
        for (auto &h : hits) out.push_back(std::move(h.value));
        return out;
    }
    Json registered_code(const Json &hit) const {
        const int index = number(hit, "index");
        const bool ranked = number(hit, "row") >= 0 ? !runs.at(index).bots : !botted.count(arena.at(index).id);
        return {{"hit",hit},{"claim",claim_status(hit.at("hash").get<string>())},{"ranked",ranked},{"registered",true}};
    }
    Json code_status() const {
        const auto hash = request.value("lookupHash", string{}), record = request.value("record", string{});
        if (!hash.empty()) for (const auto &hit : hits()) {
            if (hit.at("hash") == hash && (record.empty() || hit.at("record") == record)) return registered_code(hit);
        }
        return {{"hit",nullptr}, {"claim",{{"indices",Json::array()},{"state","UNCLAIMED"}}},
                {"ranked",false},{"registered",false}};
    }
    Json prize_statuses() const {
        std::set<Id> requested;
        for (const auto &code : request.at("codes")) {
            auto record = word(code,"record"), hash = word(code,"hash");
            if (!record.empty() && !hash.empty()) requested.emplace(record,hash);
        }
        Json statuses = Json::object();
        if (requested.empty()) return statuses;
        for (const auto &hit : hits(&requested)) {
            auto &row = statuses[hit.at("record").get<string>()];
            auto hash = hit.at("hash").get<string>();
            if (!row.contains(hash)) row[hash] = registered_code(hit);
        }
        return statuses;
    }
    Json bot_only() const {
        std::map<Id,bool> raid;
        for (const auto &r : runs) {
            if (r.host.empty() || r.id.empty()) continue;
            bool all_bots = !r.rows.empty() && std::all_of(r.rows.begin(),r.rows.end(),
                [](const auto &p) { return p.bot && p.hash.is_null(); });
            auto [it, inserted] = raid.emplace(Id{r.host,r.id},all_bots);
            if (!inserted) it->second &= all_bots;
        }
        Json run_ids = Json::array(), arena_ids = Json::array();
        for (const auto &[id, only_bots] : raid) if (only_bots)
            run_ids.push_back({{"hostCode",id.first},{"runId",id.second}});
        std::map<string,vector<const Arena *>> groups;
        for (const auto &a : arena) if (!a.id.empty()) groups[a.id].push_back(&a);
        for (const auto &[id,members] : groups) {
            if (members.size() != 2) continue;
            const auto *a = members[0], *b = members[1];
            if (!a->hash.is_null() || !b->hash.is_null() || a->self_bot != true || b->self_bot != true ||
                a->me.id.empty() || b->me.id.empty() || a->me.id == b->me.id ||
                a->me.id != b->rival.id || b->me.id != a->rival.id) continue;
            if (a->me.id > b->me.id) std::swap(a,b);
            for (auto *r : {a,b}) arena_ids.push_back({{"matchId",id},{"heroId",r->me.id}});
        }
        return {{"runIds",run_ids},{"arenaIds",arena_ids}};
    }
    const std::set<string> &bot_match_ids() const { return botted; }
    Json rank() const;
};

Json Records::rank() const {
    Json teams = Json::array(), damage = Json::array(), healing = Json::array(), wins = Json::array();
    using Team = std::pair<string,vector<string>>;
    std::map<Team,const Run*> team_best;
    struct Player { const Run *run; const Row *row; int score; };
    std::map<Id,Player> damage_best, healing_best;
    auto run_order = [](const Run &r){ return std::make_tuple(-int64_t(r.score),r.at,r.host,r.id); };
    auto player_order = [](const Player &p) {
        return std::make_tuple(-int64_t(p.score),p.run->at,p.row->hero.id,p.row->hero.device,p.run->id);
    };
    auto offer_player = [&](auto &leaders, const Player &p) {
        if (p.score <= 0) return;
        const auto key = p.row->hero.key();
        auto it = leaders.find(key);
        if (it == leaders.end() || player_order(p) < player_order(it->second)) leaders.insert_or_assign(key,p);
    };
    std::set<Id> seen;
    for (const auto &r : runs) {
        if (r.bots || !matches(r.event) || !seen.emplace(r.host,r.id).second) continue;
        if (r.win && !r.rows.empty()) {
            auto &best = team_best[{r.difficulty,r.team}];
            if (!best || run_order(r) < run_order(*best)) best = &r;
        }
        for (const auto &p : r.rows) {
            offer_player(damage_best,{&r,&p,p.damage});
            offer_player(healing_best,{&r,&p,p.heal});
        }
    }
    auto difficulty_order = [](const string &s){ return s == "easy" ? 0 : s == "normal" ? 1 : s == "hard" ? 2 : 3; };
    std::map<std::pair<int,string>,vector<const Run*>> groups;
    for (auto &[key,r] : team_best) groups[{difficulty_order(key.first),key.first}].push_back(r);
    for (auto &[key,rs] : groups) {
        std::stable_sort(rs.begin(),rs.end(),[&](auto a,auto b){ return run_order(*a) < run_order(*b); });
        Json rows = Json::array();
        for (auto r : rs) {
            vector<string> names;
            for (const auto &id : r->team) {
                auto current = latest.find(id);
                if (current != latest.end()) names.push_back(current->second.name);
                else {
                    auto player = std::find_if(r->rows.begin(),r->rows.end(),[&](const Row &p){ return p.hero.id == id; });
                    names.push_back(player != r->rows.end() ? player->hero.name : id);
                }
            }
            rows.push_back({{"rank",rows.size()+1},{"heroIds",r->team},{"names",names},{"score",r->score},
                {"runId",r->id},{"playedAtMs",r->at},{"tableLabel",r->label},{"hostCode",r->host},
                {"difficulty",r->difficulty},{"eventName",r->event}});
        }
        teams.push_back({{"difficulty",key.second},{"teams",rows}});
    }
    auto board = [&](const auto &best, Json &rows) {
        vector<Player> players;
        for (const auto &[key,p] : best) players.push_back(p);
        std::stable_sort(players.begin(),players.end(),[&](auto &a,auto &b){ return player_order(a) < player_order(b); });
        for (const auto &p : players) {
            const auto &s = p.row->hero;
            rows.push_back({{"rank",rows.size()+1},{"heroId",s.id},{"deviceCode",s.device},{"name",name(s)},
                {"classId",s.cls},{"portraitId",s.portrait},{"value",p.score},{"runId",p.run->id},
                {"playedAtMs",p.run->at},{"tableLabel",p.run->label},{"difficulty",p.run->difficulty}});
        }
    };
    board(damage_best,damage);
    board(healing_best,healing);
    struct Entry { const Side *hero; Time at; bool own, won, draw; };
    std::map<std::pair<string,Id>,size_t> index;
    vector<Entry> entries;
    auto offer_side = [&](const string &id, Entry e) {
        if (e.hero->id.empty()) return;
        auto [i, inserted] = index.emplace(std::make_pair(id,e.hero->key()),entries.size());
        if (inserted) entries.push_back(e);
        else if (e.own && !entries[i->second].own) entries[i->second] = e;
    };
    for (const auto &r : arena) if (!botted.count(r.id) && matches(r.event)) {
        offer_side(r.id,{&r.me,r.at,true,r.outcome=="win",r.outcome=="draw"});
        offer_side(r.id,{&r.rival,r.at,false,r.outcome=="lose",r.outcome=="draw"});
    }
    struct Tally { const Entry *latest = nullptr; int wins = 0, draws = 0, matches = 0; Time reached = INT64_MIN; };
    std::map<Id,Tally> tallies;
    for (const auto &e : entries) {
        auto &t = tallies[e.hero->key()];
        ++t.matches;
        if (e.won) { ++t.wins; t.reached = std::max(t.reached,e.at); }
        if (e.draw) ++t.draws;
        if (!t.latest || std::tie(e.at,e.own) > std::tie(t.latest->at,t.latest->own)) t.latest = &e;
    }
    vector<Tally> winners;
    for (const auto &[key,t] : tallies) if (t.wins) winners.push_back(t);
    auto order = [](const Tally &t){ return std::make_tuple(-t.wins,t.matches,t.reached,t.latest->hero->key()); };
    std::sort(winners.begin(),winners.end(),[&](const auto &a,const auto &b){ return order(a) < order(b); });
    for (const auto &t : winners) {
        const auto &s = *t.latest->hero;
        wins.push_back({{"rank",wins.size()+1},{"heroId",s.id},{"deviceCode",s.device},{"name",name(s)},
            {"classId",s.cls},{"portraitId",s.portrait},{"wins",t.wins},{"matches",t.matches},{"draws",t.draws},
            {"winPercent",(int64_t(t.wins)*200+t.matches)/(2LL*t.matches)},{"reachedAtMs",t.reached},{"lastPlayedAtMs",t.latest->at}});
    }
    return {{"teams",teams},{"damage",damage},{"healing",healing},{"arena",wins}};
}
// Phone history is private to the device. Preserve every caller-specific field on copies and updates.
Json local_claims(const Json &q, const string &action) {
    auto list = q.at("list").get<vector<Json>>();
    if (action == "localForHero") {
        const auto hero = optional(q,"heroId");
        Json result = Json::array();
        if (hero.is_string() && !rr_text::trim(hero.get<string>()).empty())
            for (const auto &item : list) if (optional(item,"heroId") == hero) result.push_back(item);
        return result;
    }
    if (action == "localUpsert") {
        const auto &entry = q.at("entry");
        const auto &code = entry.at("code");
        auto existing = std::find_if(list.begin(),list.end(),[&](const Json &x){return x.at("code") == code;});
        if (existing == list.end()) list.push_back(entry);
        else *existing = entry;
    }
    constexpr size_t max_history = 100;
    if (list.size() > max_history) list.erase(list.begin(),list.end()-max_history);
    return list;
}
Json query(const Json &q) {
    const auto action = word(q,"action");
    if (action == "claimTyping") {
        auto text=word(q,"text");
        if (text.size()>=INT32_MAX) throw std::invalid_argument("Invalid claim text");
        vector<char> rejected(text.size()+1);
        rr_claim_typed result{};
        if (!rr_claim_typing(text.data(),text.size(),&result,rejected.data(),rejected.size()))
            throw std::invalid_argument("Invalid claim text");
        const char *states[]{"EMPTY","PARTIAL","COMPLETE","TYPO"};
        return {{"state",states[result.state]},{"body",result.body},{"display",result.display},{"rejected",rejected.data()}};
    }
    if (action == "readDocument") {
        auto result = read_document(word(q,"kind"),q.at("raw"));
        if (!result.is_null() && q.value("lowerEnums",false)) {
            const char *key = result.contains("outcome") ? "outcome" : "kind";
            result[key] = lower(word(result,key));
        }
        return result;
    }
    if (action == "teamKey") return q.at("ids").get<std::set<string>>();
    if (action == "rowsHaveBots") {
        const auto &rows = q.at("players");
        return std::any_of(rows.begin(),rows.end(),[](const auto &r){return optional(r,"isBot") == true;});
    }
    if (action == "runLabel") {
        auto id=word(q,"id"), style=word(q,"style");
        if (style=="header" && id.empty()) return optional(q,"fallback");
        if (style=="word") {
            string out;
            bool start=true;
            for (char c : id) {
                if (c=='_') { start=true; continue; }
                if (start && !out.empty()) out+=' ';
                out+=start && c>='a' && c<='z' ? char(c+'A'-'a') : c;
                start=false;
            }
            return out;
        }
        std::replace(id.begin(),id.end(),'_',' ');
        return id;
    }
    if (action == "writeDocument") return write_document(word(q,"kind"),q.at("record"),q.value("merge",false));
    if (action == "localForHero" || action == "localUpsert" || action == "localSave") return local_claims(q, action);
    const Records records(q);
    if (action == "botOnly") return records.bot_only();
    if (action == "codeStatus") return records.code_status();
    if (action == "prizeStatuses") return records.prize_statuses();
    if (action == "botMatchIds") return records.bot_match_ids();
    if (action == "matchesEvent") return records.matches_event(optional(q,"value"));
    if (action == "names") return records.names();
    if (action == "rank") return records.rank();
    if (action == "status") return records.claim_status(word(q,"hash"));
    if (action == "lookup") return records.hits();
    if (action == "claim") {
        for (const auto &hit : records.hits()) {
            if (!hit.at("hash").is_string() || hit.at("hash") != word(q,"hash") || hit.at("record") != word(q,"record")) continue;
            if (hit.at("state") != "UNCLAIMED") throw std::invalid_argument("Already claimed");
            return {{"_id",{{"codeHash",hit.at("hash")},{"hostCode",word(q,"hostCode")}}},{"v",1},
                {"kind",lower(word(hit,"kind"))},{"recordId",hit.at("record")},{"claimedAtMs",whole(q,"now")}};
        }
        throw std::invalid_argument("No matching claim");
    }
    throw std::invalid_argument("Unknown event operation");
}
}
char *rr_records_query(const char *request, int32_t size) {
    try {
        Json response;
        try {
            if (!request || size < 0) throw std::invalid_argument("Missing event request");
            response["value"] = query(Json::parse(request,request+size));
        } catch (const std::exception &e) { response = {{"error",e.what()}}; }
        const auto encoded = response.dump();
        char *data = new char[encoded.size()+1];
        return static_cast<char*>(std::memcpy(data,encoded.c_str(),encoded.size()+1));
    } catch (...) { return nullptr; }
}
void rr_records_free(char *data) { delete[] data; }
