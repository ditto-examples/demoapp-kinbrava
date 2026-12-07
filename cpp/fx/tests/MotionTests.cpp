#include "TestMain.h"
#include "rrfx/Motion.h"
#include "rrfx/Palette.h"

using namespace rrfx;

// 0.684794784 is combatmotion::easeOut(0.5f) from android-cocos/.../CombatMotion.h.
TEST(easeOutMatchesSwiftUI) {
    CHECK(easeOut(0) == 0);
    CHECK(easeOut(1) == 1);
    CHECK_NEAR(easeOut(0.5f), 0.684794784, 0.001);
}

TEST(tweenTargetSameValueDoesNotRestart) {
    Tween t;
    t.target(1.f, .2f);
    t.advance(.1f);
    const float mid = t.value();
    t.target(1.f, .2f);
    CHECK(t.elapsed == .1f);
    CHECK(t.value() == mid);
    CHECK(t.running());
}

TEST(tweenZeroSecondsSnaps) {
    Tween t;
    t.target(5.f, 0.f);
    CHECK(!t.running());
    CHECK(t.value() == 5.f);
}

TEST(easeOutBackOvershoots) {
    CHECK(easeOutBack(0.6f) > 1.f);
    CHECK(easeOutBack(1.f) == 1.f);
    CHECK(clamp01(2.f) == 1.f && clamp01(-1.f) == 0.f);
    CHECK_NEAR(easeOutCubic(.5f), .875, 1e-6);
}

TEST(springSettles) {
    CHECK_NEAR(spring(0, .2f, 0), 0, 1e-6);
    CHECK_NEAR(spring(.3f, .2f, 0), 1, 0.02);
}

TEST(elementColorsMatchToday) {
    CHECK(elementColor(Element::Fire) == 0xFF613D);
    CHECK(elementColor(Element::Ice) == 0x73C7FF);
    CHECK(elementColor(Element::Poison) == 0x73E066);
    CHECK(elementColor(Element::Physical) == 0xCCC7BD);
    CHECK(elementColor(Element::Holy) == 0xFFD75E);
    CHECK(elementColor(Element::None) == 0xCCB8FF);
    CHECK(elementFrom("ice") == Element::Ice);
    CHECK(elementFrom("fire") == Element::Fire);
    CHECK(elementFrom("poison") == Element::Poison);
    CHECK(elementFrom("physical") == Element::Physical);
    CHECK(elementFrom("holy") == Element::Holy);
    CHECK(elementFrom("") == Element::None);
    CHECK(elementFrom("Fire") == Element::None);
    CHECK(palette::gold == 0xFFD75E && palette::hurt == 0xFF613D && palette::heal == 0x73D98C);
    CHECK(palette::block == 0x73C7FF && palette::warn == 0xFF9E45 && palette::dropWarn == 0xFF7A45);
    CHECK(palette::hpRed == 0xD94040);
}
