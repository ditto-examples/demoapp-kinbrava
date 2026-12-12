#include "rrrecords.h"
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
// The mobile event filter ignores Unicode whitespace at both ends of the label.
string trim_event(const string &s) {
    static constexpr std::string_view spaces[] = {
        " ", "\t", "\r", "\n", "\f", "\v", u8"\u001c", u8"\u001d", u8"\u001e", u8"\u001f",
        u8"\u00a0", u8"\u1680", u8"\u2000", u8"\u2001", u8"\u2002", u8"\u2003", u8"\u2004", u8"\u2005",
        u8"\u2006", u8"\u2007", u8"\u2008", u8"\u2009", u8"\u200a", u8"\u2028", u8"\u2029",
        u8"\u202f", u8"\u205f", u8"\u3000"
    };
    std::string_view v(s);
    for (;;) {
        auto it = std::find_if(std::begin(spaces), std::end(spaces), [&](auto w){ return v.substr(0,w.size()) == w; });
        if (it == std::end(spaces)) break;
        v.remove_prefix(it->size());
    }
    for (;;) {
        auto it = std::find_if(std::begin(spaces), std::end(spaces), [&](auto w){
            return v.size() >= w.size() && v.substr(v.size()-w.size()) == w;
        });
        if (it == std::end(spaces)) break;
        v.remove_suffix(it->size());
    }
    return string(v);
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
    Json event, hash;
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
        side(rival,word(rival,"heroId")),optional(j,"eventName"),hash,bots,own_bot(bots,optional(j,"selfBot"),hash)};
}
Claim read_claim(const Json &j, bool typed, int index) {
    const auto &id = typed ? j : j.at("_id");
    string kind = lower(word(j,"kind"));
    if (kind != "arena" && kind != "run") throw std::invalid_argument("kind");
    return {word(id,"codeHash"),word(id,"hostCode"),word(j,"recordId"),whole(j,"claimedAtMs"),index};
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
        const auto normalized = trim_event(fold(filter));
        return normalized.empty() || (event.is_string() && trim_event(fold(event.get<string>())) == normalized);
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
    Json hits() const {
        struct Hit { Time at; Json value; };
        vector<Hit> hits;
        const bool code = request.value("method",string{}) == "code";
        const string query = fold(request.value("query",string{})), hash = request.value("lookupHash",string{});
        const Time from = request.value("from",Time(0)), to = request.value("now",Time(INT64_MAX));
        auto add = [&](int index, int row, const Side &s, const string &id, const Json &h, Time at) {
            if (code) { if (hash.empty() || h != hash) return; }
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
Json query(const Json &q) {
    const Records records(q);
    const auto action = word(q,"action");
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
