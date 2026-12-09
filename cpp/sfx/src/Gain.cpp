#include "rrsfx/Sfx.h"

#include <cmath>

namespace rrsfx {
namespace {
float slider(int pct) {
    const float p = static_cast<float>(pct < 0 ? 0 : pct > 100 ? 100 : pct) / 100.0f;
    return p * p;
}
} // namespace

float linearGain(int masterPct, int categoryPct, float cueDb, bool muted) {
    if (muted) return 0.0f;
    return slider(masterPct) * slider(categoryPct) * std::pow(10.0f, cueDb / 20.0f);
}

int categoryPctFor(Category category, int musicPct, int effectsPct) {
    return category == Category::Music || category == Category::Sting ? musicPct : effectsPct;
}

} // namespace rrsfx
