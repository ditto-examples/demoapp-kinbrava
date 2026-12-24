#pragma once
#include <algorithm>
#include <cstdint>
#include <stdexcept>
#include <string>
#include <vector>

namespace raid {
using std::vector;
struct Random {
    uint64_t state;
    uint64_t next() {
        auto z = state += UINT64_C(0x9E3779B97F4A7C15);
        z = (z ^ (z >> 30)) * UINT64_C(0xBF58476D1CE4E5B9);
        z = (z ^ (z >> 27)) * UINT64_C(0x94D049BB133111EB);
        return z ^ (z >> 31);
    }
    uint64_t below(uint64_t n) {
        if (!n)
            throw std::invalid_argument("Empty random range");
        uint64_t r, limit = UINT64_MAX - UINT64_MAX % n;
        do {
            r = next();
        } while (r >= limit);
        return r % n;
    }
    int64_t between(int64_t a, int64_t b) {
        if (b < a) throw std::invalid_argument("Empty random range");
        auto span = uint64_t(b) - uint64_t(a) + 1;
        return span == 0 ? int64_t(next()) : int64_t(uint64_t(a) + below(span));
    }
    template <class T> vector<T> shuffle(vector<T> v) {
        for (size_t i = v.size(); i > 1; --i)
            std::swap(v[i - 1], v[below(i)]);
        return v;
    }
};

// The pool is kept in catalog order. Only successful plays advance this stream.
template<class Id> struct Draw {
    struct Entry { Id id; int cost; bool attack; };
    vector<Entry> pool;
    Random rng{};
    int quick = 0, medium = 0, heavy = 0, priority = 0, count = 0;
    bool sawHeavy = false;

    template<class Json> void configure(const Json& fx, uint64_t seed, const std::string& seat) {
        rng.state = seed;
        for (unsigned char c : seat) rng.state = (rng.state ^ c) * 1099511628211ULL;
        quick = fx.value("quickWeight", 0);
        medium = fx.value("mediumWeight", 0);
        heavy = fx.value("heavyWeight", 0);
        priority = fx.value("firstHeavyDraw", 0);
    }
    bool enabled() const {
        return quick && medium && heavy && pool.size() > 4 &&
            std::count_if(pool.begin(), pool.end(), [](auto& c){return c.attack && c.cost <= 2;}) >= 2;
    }
    void deal(vector<Id>& hand) {
        if (!enabled()) return;
        hand.clear();
        while (hand.size() < 4) hand.push_back(pick(hand, Id{}, true));
    }
    void play(vector<Id>& hand, const Id& id) {
        auto it = std::find(hand.begin(), hand.end(), id);
        if (it == hand.end()) return;
        hand.erase(it);
        hand.push_back(enabled() ? pick(hand, id, false) : id);
    }
    Id pick(const vector<Id>& hand, const Id& last, bool opening) {
        bool needQuick = true, hasHeavy = false;
        for (auto& c : pool) if (std::find(hand.begin(), hand.end(), c.id) != hand.end()) {
            if (c.attack && c.cost <= 2) needQuick = false;
            if (c.cost >= 4) hasHeavy = true;
        }
        const bool preferHeavy = !opening && ++count >= priority && !sawHeavy && !needQuick;
        auto weight = [&](const Entry& c, bool force) {
            if (c.id == last || std::find(hand.begin(), hand.end(), c.id) != hand.end() ||
                (needQuick && (!c.attack || c.cost > 2)) || (opening && hand.size() == 1 && c.cost > 2) ||
                (hasHeavy && c.cost >= 4) || (force && c.cost < 4)) return 0;
            return c.cost <= 2 ? quick : c.cost == 3 ? medium : heavy;
        };
        for (bool force : {preferHeavy, false}) {
            int total = 0;
            for (auto& c : pool) total += weight(c, force);
            if (!total) continue;
            int roll = int(rng.below(total));
            for (auto& c : pool) if ((roll -= weight(c, force)) < 0) {
                sawHeavy |= c.cost >= 4;
                return c.id;
            }
        }
        throw std::invalid_argument("No eligible refill");
    }
};
}
