#include "TestMain.h"

#include <vector>

namespace {
struct Entry { const char* name; void (*fn)(); };
std::vector<Entry>& registry() { static std::vector<Entry> r; return r; }
int failures = 0;
} // namespace

namespace rrsfx_test {
void add(const char* name, void (*fn)()) { registry().push_back({name, fn}); }
void fail(const char* file, int line, const char* expr) {
    ++failures;
    std::printf("  FAIL %s:%d: %s\n", file, line, expr);
}
} // namespace rrsfx_test

int main() {
    int bad = 0;
    for (const Entry& e : registry()) {
        const int before = failures;
        e.fn();
        const bool ok = failures == before;
        std::printf("%s %s\n", ok ? "PASS" : "FAIL", e.name);
        if (!ok) ++bad;
    }
    std::printf("%d tests, %d failed\n", (int)registry().size(), bad);
    return bad == 0 ? 0 : 1;
}
