// Drains run every tick on the players' threads: an empty drain allocates nothing, and a drain into a reused
// buffer allocates nothing once both buffers have grown. Counted by replacing the global operator new.
#include "TestMain.h"
#include "rrsfx/Director.h"

#include <atomic>
#include <cstdlib>
#include <new>
#include <vector>

namespace {
std::atomic<long> allocations{0};
// MSVC's checked iterators (Debug) allocate a proxy for every vector, even an empty one: count nothing there.
#if defined(_MSC_VER) && defined(_ITERATOR_DEBUG_LEVEL) && _ITERATOR_DEBUG_LEVEL > 0
constexpr bool kCounts = false;
#else
constexpr bool kCounts = true;
#endif
} // namespace

void* operator new(std::size_t n) {
    allocations.fetch_add(1, std::memory_order_relaxed);
    if (void* p = std::malloc(n == 0 ? 1 : n)) return p;
    throw std::bad_alloc();
}
void operator delete(void* p) noexcept { std::free(p); }
void operator delete(void* p, std::size_t) noexcept { std::free(p); }

using namespace rrsfx;

TEST(emptyDrainAllocatesNothing) {
    Director d;
    d.setMusic(MusicContext::Menu, "", 0);
    d.drain();
    d.tick(1500);
    d.drain(); // settled: nothing more to say
    const long before = allocations.load();
    for (int i = 0; i < 100; ++i) {
        std::vector<Command> cs = d.drain();
        CHECK(cs.empty());
    }
    CHECK(!kCounts || allocations.load() == before);
}

TEST(drainIntoReusedBufferAllocatesNothing) {
    Director d;
    std::vector<Command> out;
    d.setMusic(MusicContext::Menu, "", 0);
    for (int t = 0; t < 4; ++t) { // warm up both buffers
        d.tick(t * 33);
        d.drainInto(out);
    }
    const long before = allocations.load();
    for (int t = 4; t < 40; ++t) {
        d.tick(t * 33);
        d.drainInto(out);
        CHECK(out.size() == 1); // one Gain step per tick while fading in
    }
    d.drainInto(out); // nothing pending
    CHECK(out.empty());
    CHECK(!kCounts || allocations.load() == before);
}
