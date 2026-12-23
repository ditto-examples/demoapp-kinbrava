// Paired hand simulation. Use the shipped draw and setup rules, including the
// fixed-rotation fallback for balance 8. No Ditto, device data or wall clock.
#include "../../cpp/rules/src/Draw.hpp"
#include "../../cpp/rules/src/CardEffects.hpp"
#include "../../cpp/rules/third_party/nlohmann/json.hpp"
#include <fstream>
#include <iomanip>
#include <iostream>
#include <set>
#include <utility>
using namespace std;
using Json = nlohmann::json;

enum Policy { RandomPick, Cheap, Heavy, Payoff, Plan };
constexpr int casts = 12, seeds = 128;
struct Stats {
    int hands = 0, seen = 0, used = 0, wait = 0, combos = 0, withBonus = 0, quick = 0, heavy = 0;
    void print() const {
        double n = hands;
        cout << " | " << seen / n << " | " << used / n << " | " << wait / n / 1000 << " | " << combos / n
             << " | " << 100 * withBonus / n << "% | " << 100 * quick / n / casts << "% | "
             << 100 * heavy / n / casts << "% |\n";
    }
};
struct Card {
    int cost, damage;
    cards::Effect effect;
};

void sample(const Json &b, const Json &hero, string mode, Policy policy, int pace, Stats &result) {
    raid::Draw<int> draw;
    vector<int> deck;
    map<int, Card> cardsById;
    for (string id : hero.at(mode)) {
        const auto &pool = b.at("cards");
        auto it = find_if(pool.begin(), pool.end(), [&](auto &row) { return row.at("id") == id; });
        if (it == pool.end())
            throw runtime_error("Unknown card " + id);
        Json c = *it;
        if (mode == "arena2v2Deck" && b.at("twoVTwo").at("cards").contains(id))
            c.update(b.at("twoVTwo").at("cards").at(id));
        int wire = c.at("wireId"), cost = c.at("cost");
        cardsById.emplace(wire, Card{cost, c.value("damage", 0), cards::Effect::read(c, b.at("effects"))});
        draw.pool.push_back({wire, cost, c.value("target", "monster") == "monster"});
        deck.push_back(wire);
    }
    const auto &config = b.at("power");
    int start = config.at("start"), cap = config.at("max"), refill = config.at("refillPerSecond");
    for (int seed = 0; seed < seeds; ++seed) {
        auto d = draw;
        d.configure(b.at("effects"), seed, "seat0");
        auto hand = deck;
        d.deal(hand);
        raid::Random rng{uint64_t(seed + seeds)};
        int power = start * 1000, now = 0;
        set<int> seen, used;
        cards::Chains target;
        bool hadBonus = false;
        for (int turn = 0; turn < casts; ++turn) {
            set<int> visible(hand.begin(), hand.begin() + 4);
            if (visible.size() != 4)
                throw runtime_error("Duplicate card");
            seen.insert(visible.begin(), visible.end());
            int best = -1, score = -1;
            for (int id : visible) {
                const auto &card = cardsById.at(id);
                int rank = 0;
                if (policy == Cheap)
                    rank = cap - card.cost;
                if (policy == Heavy)
                    rank = card.cost;
                if (card.damage > 0 && (policy == Payoff || policy == Plan)) {
                    int landAt = now + max(0, (card.cost * 1000 - power + refill - 1) / refill);
                    auto copy = target;
                    rank = card.damage + copy.land(card.effect, landAt, true);
                    if (policy == Plan && (!card.effect.setup.empty() || card.effect.hitBonus)) {
                        for (int other : visible)
                            if (other != id) {
                                const auto &follow = cardsById.at(other);
                                if (!follow.damage)
                                    continue;
                                auto second = copy;
                                int ready =
                                    now +
                                    max(0, ((card.cost + follow.cost) * 1000 - power + refill - 1) / refill);
                                rank = max(rank, card.damage + second.land(follow.effect,
                                                                           max(landAt + pace, ready), true));
                            }
                    }
                }
                // Heavy deliberately saves for a large card. Others take an affordable option first.
                if (policy != Heavy && card.cost * 1000 <= power)
                    rank += 1000;
                rank = rank * 100 + int(rng.below(100));
                if (rank > score) {
                    score = rank;
                    best = id;
                }
            }
            const auto &card = cardsById.at(best);
            int wait = max(0, (card.cost * 1000 - power + refill - 1) / refill);
            result.wait += wait;
            now += wait;
            if (card.damage > 0 && target.land(card.effect, now, true) > 0) {
                ++result.combos;
                hadBonus = true;
            }
            power = min(cap * 1000, power + refill * (wait + pace) - card.cost * 1000);
            now += pace;
            result.quick += card.cost <= 2;
            result.heavy += card.cost >= 4;
            used.insert(best);
            d.play(hand, best);
        }
        seen.insert(hand.begin(), hand.begin() + 4);
        ++result.hands;
        result.withBonus += hadBonus;
        result.seen += int(seen.size());
        result.used += int(used.size());
    }
}
int main(int argc, char **argv) {
    if (argc != 3)
        return 2;
    Json before, after;
    ifstream(argv[1]) >> before;
    ifstream(argv[2]) >> after;
    if (before.at("version") != 8 || after.at("classes").size() != 8)
        return 2;
    cout << fixed << setprecision(2);
    cout << "| Profile | Interval | Roster | Seen | Played | Wait (s) | Bonus hits | ≥1 bonus | 1–2 power | "
            "4+ power |\n"
            "| --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |\n";
    for (auto [policy, name] : {pair{RandomPick, "Random"},
                                {Cheap, "Cheapest"},
                                {Heavy, "Save for big cards"},
                                {Payoff, "Immediate damage"},
                                {Plan, "Plan a follow-up"}}) {
        for (int pace : {1200, 1800}) {
            for (int group : {0, 1, 2}) {
                auto &b = group == 0 ? before : after;
                Stats stats;
                for (auto &hero : b.at("classes")) {
                    bool original = any_of(before.at("classes").begin(), before.at("classes").end(),
                                           [&](auto &old) { return old.at("id") == hero.at("id"); });
                    if (original == (group == 2))
                        continue;
                    for (auto mode : {"deck", "arenaDeck", "arena2v2Deck"})
                        sample(b, hero, mode, policy, pace, stats);
                }
                cout << "| " << name << " | " << pace << " ms | "
                     << (group == 0   ? "Original v8"
                         : group == 1 ? "Original now"
                                      : "New classes");
                stats.print();
            }
        }
    }
}
