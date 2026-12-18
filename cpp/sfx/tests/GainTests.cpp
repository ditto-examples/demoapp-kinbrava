#include "TestMain.h"
#include "rrsfx/Sfx.h"

using namespace rrsfx;

TEST(gainCurveIsSquared) {
    CHECK_NEAR(linearGain(100, 100, 0, false), 1.0, 1e-6);
    CHECK_NEAR(linearGain(50, 100, 0, false), 0.25, 1e-6);
    CHECK_NEAR(linearGain(100, 50, 0, false), 0.25, 1e-6);
    CHECK_NEAR(linearGain(50, 50, 0, false), 0.0625, 1e-6);
    CHECK_NEAR(linearGain(100, 100, -6, false), 0.501, 1e-3);
    CHECK_NEAR(linearGain(100, 100, -10, false), 0.3162, 1e-3);
}

TEST(gainSilentWhenMutedOrZero) {
    CHECK(linearGain(100, 100, 0, true) == 0.0f);
    CHECK(linearGain(0, 100, 0, false) == 0.0f);
    CHECK(linearGain(100, 0, 0, false) == 0.0f);
    CHECK(linearGain(-20, 100, 0, false) == 0.0f);
}

TEST(gainClampsPercent) {
    CHECK_NEAR(linearGain(150, 100, 0, false), 1.0, 1e-6);
    CHECK_NEAR(linearGain(100, 1000, 0, false), 1.0, 1e-6);
}

TEST(categorySliders) {
    CHECK(categoryPctFor(Category::Music, 30, 70) == 30);
    CHECK(categoryPctFor(Category::Sting, 30, 70) == 30);
    CHECK(categoryPctFor(Category::Effect, 30, 70) == 70);
    CHECK(categoryPctFor(Category::Ui, 30, 70) == 70);
}
