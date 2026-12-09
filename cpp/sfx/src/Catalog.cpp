#include "rrsfx/Sfx.h"

namespace rrsfx {
namespace {
const Cue kCues[] = {
#include "CatalogData.inc"
};
constexpr int kCount = static_cast<int>(sizeof kCues / sizeof kCues[0]);
} // namespace

const Cue* catalog(int* count) {
    if (count != nullptr) *count = kCount;
    return kCues;
}

int cueIndex(std::string_view id) {
    if (id.empty()) return -1;
    for (int i = 0; i < kCount; ++i)
        if (id == kCues[i].id) return i;
    return -1;
}

const Cue* cueAt(int index) { return index >= 0 && index < kCount ? &kCues[index] : nullptr; }

} // namespace rrsfx
