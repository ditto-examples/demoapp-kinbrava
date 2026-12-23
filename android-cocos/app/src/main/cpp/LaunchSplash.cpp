#include "SceneAccessibility.h"
#include "LaunchSplash.h"
#include "AppDelegate.h"
#include "platform/android/jni/JniHelper.h"
#include <algorithm>
#include <vector>
#include <cmath>

USING_NS_CC;

namespace {
constexpr auto bridge = "com/ditto/runeraid/cocos/CocosReplayBridge";

// Sample SwiftUI's three radial gradient stops along the radius. The texture is
// square in pixel space and centered independently of the window aspect ratio.
Sprite* makeGlow() {
    constexpr int side = 256;
    std::vector<unsigned char> pixels(side * side * 4);
    const Color3B center(20, 33, 61), mid(7, 11, 20);
    for (int y = 0; y < side; ++y) {
        for (int x = 0; x < side; ++x) {
            const float r = std::min(1.f, std::hypot(x + .5f - side / 2, y + .5f - side / 2) / (side / 2));
            const auto from = r < .55f ? center : mid;
            const auto to = r < .55f ? mid : Color3B::BLACK;
            const float f = r < .55f ? r / .55f : (r - .55f) / .45f;
            auto channel = [f](int a, int b) {
                return static_cast<unsigned char>(std::lround(a + (b - a) * f));
            };
            const int i = (y * side + x) * 4;
            pixels[i] = channel(from.r, to.r);
            pixels[i + 1] = channel(from.g, to.g);
            pixels[i + 2] = channel(from.b, to.b);
            pixels[i + 3] = 255;
        }
    }
    auto image = new Image();
    const bool ok = image->initWithRawData(pixels.data(), pixels.size(), side, side, 8);
    auto texture =
        ok ? Director::getInstance()->getTextureCache()->addImage(image, "launch-splash-glow") : nullptr;
    image->release();
    return texture ? Sprite::createWithTexture(texture) : nullptr;
}
} // namespace

void LaunchSplash::showOnColdLaunch(Scene* scene) {
    if (JniHelper::callStaticBooleanMethod(bridge, "consumeSplash")) {
        if (auto splash = LaunchSplash::create())
            scene->addChild(splash, 100, "launch-splash");
    }
}

bool LaunchSplash::init() {
    if (!Node::init())
        return false;
    setCascadeOpacityEnabled(true);
    auto background = LayerColor::create(Color4B::BLACK);
    background->setName("background");
    addChild(background, -2);
    glow = makeGlow();
    if (glow)
        addChild(glow, -1);
    art = Node::create();
    art->setCascadeOpacityEnabled(true);
    addChild(art);
    layout();
    art->setOpacity(0);
    art->runAction(EaseSineOut::create(FadeIn::create(.4f)));
    auto tap = EventListenerTouchOneByOne::create();
    tap->setSwallowTouches(true);
    tap->onTouchBegan = [](Touch*, Event*) { return true; };
    tap->onTouchEnded = [this](Touch*, Event*) { dismiss(); };
    _eventDispatcher->addEventListenerWithSceneGraphPriority(tap, this);
    scheduleOnce([this](float) { dismiss(); }, 2.4f, "dismiss");
    return true;
}

void LaunchSplash::layout() {
    const auto size = Director::getInstance()->getVisibleSize();
    const auto bottom = currentSafeAreaInsets().bottom;
    const auto density = JniHelper::callStaticFloatMethod(bridge, "displayDensity");
    const auto fontScale = JniHelper::callStaticFloatMethod(bridge, "displayFontScale");
    if (size.equals(lastSize) && bottom == lastBottom && density == lastDensity && fontScale == lastFontScale)
        return;
    lastSize = size;
    setContentSize(size);
    sceneaccess::control(this, "skip", "Kinbrava Mesh, skip intro", [this] { dismiss(); });
    lastDensity = density;
    lastFontScale = fontScale;
    lastBottom = bottom;
    getChildByName("background")->setContentSize(size);
    if (glow) {
        glow->setScale(std::max(size.width, size.height) * 1.5f / glow->getContentSize().width);
        glow->setPosition(size.width * .5f, size.height * .55f);
    }
    art->removeAllChildren();
    const bool large = std::min(size.width, size.height) / density >= 600;
    const float gap = (large ? 22 : 26) * density;
    auto logo = [this, density](const char* name, float dp, bool pixel) {
        auto sprite = Sprite::create(std::string("branding/") + name + ".png");
        if (sprite) {
            if (pixel)
                sprite->getTexture()->setAliasTexParameters();
            sprite->setScale(dp * density / sprite->getContentSize().width);
            art->addChild(sprite);
        }
        return sprite;
    };
    auto word = logo("wordmark-stacked", large ? 230 : 190, true);
    auto emblem = logo("emblem", large ? 250 : 230, true);
    auto credit = Label::createWithTTF("Powered by", "kinbrava_pixel_regular.ttf",
                                       (large ? 17 : 15) * density * fontScale);
    if (credit) {
        art->addChild(credit);
        credit->setTextColor(Color4B(201, 206, 214, 255));
        credit->setAdditionalKerning(.5f * density);
    }
    auto ditto = logo("ditto-white", large ? 120 : 100, false);
    const auto height = [](Node* n) { return n ? n->getBoundingBox().size.height : 0.f; };
    const float total = height(word) + height(emblem) + height(credit) + height(ditto) + gap * .15f;
    float top = (size.height + total) * .5f;
    auto place = [&](Node* n) {
        if (!n)
            return;
        const float h = height(n);
        n->setPosition(size.width * .5f, top - h * .5f);
        top -= h;
    };
    place(word);
    top += gap * .6f;
    place(emblem);
    top -= gap * .4f;
    place(credit);
    top -= gap * .35f;
    place(ditto);
    auto hint = Label::createWithSystemFont("tap to skip", "sans-serif", 11 * density * fontScale);
    hint->setTextColor(Color4B(85, 92, 104, 255));
    hint->setAnchorPoint(Vec2(.5f, 0));
    hint->setPosition(size.width * .5f, bottom + 14 * density);
    art->addChild(hint);
}

void LaunchSplash::dismiss() {
    if (leaving)
        return;
    leaving = true;
    runAction(Sequence::create(EaseSineIn::create(FadeOut::create(.4f)), RemoveSelf::create(), nullptr));
}
