#include "SettingsSheet.h"
#include "PlayerPage.h"
#include "PlayerWidgets.h"
#include "RoundedPanel.h"
#include "SceneAccessibility.h"
#include "platform/android/jni/JniHelper.h"
#include <algorithm>

USING_NS_CC;
namespace {
constexpr auto bridge = "com/ditto/runeraid/cocos/CocosReplayBridge";
constexpr int motionTag = 7101;
} // namespace

// Receive pans that start on a control through the same scroll view as pans on blank content.
class SettingsSheet::Scroll final : public ui::ScrollView {
public:
    SettingsSheet* sheet;
    bool cancelled = false;
    CREATE_FUNC(Scroll);
    void handlePressLogic(Touch* t) override {
        ScrollView::handlePressLogic(t);
        const float offset =
            getInnerContainerPosition().y + getInnerContainerSize().height - getContentSize().height;
        sheet->begin(t, offset <= 1);
    }
    void handleMoveLogic(Touch* t) override {
        if (!sheet->move(t)) ScrollView::handleMoveLogic(t);
    }
    void handleReleaseLogic(Touch* t) override {
        const bool pulled = sheet->dragging;
        ScrollView::handleReleaseLogic(t);
        if (pulled) {
            stopAutoScroll();
            jumpToTop();
        }
        sheet->finish(t, cancelled);
    }
    void onTouchCancelled(Touch* t, Event* e) override {
        cancelled = true;
        ScrollView::onTouchCancelled(t, e);
        cancelled = false;
    }
    void interceptTouchEvent(TouchEventType type, Widget* sender, Touch* t) override {
        cancelled = type == TouchEventType::CANCELED;
        if (sheet->dragging) sender->setHighlighted(false);
        ScrollView::interceptTouchEvent(type, sender, t);
        cancelled = false;
    }
};

bool SettingsSheet::init() {
    if (!Node::init()) return false;
    shade = LayerColor::create(Color4B::BLACK);
    addChild(shade);
    panel = Node::create();
    addChild(panel);
    paper = DrawNode::create();
    panel->addChild(paper);
    scroll = Scroll::create();
    scroll->sheet = this;
    scroll->setDirection(ui::ScrollView::Direction::VERTICAL);
    scroll->setScrollBarEnabled(false);
    panel->addChild(scroll);
    // The header (back button, title, SDK version) is pinned above the scrolling sections (fix round 1), so the back
    // button never scrolls away.
    header = Node::create();
    panel->addChild(header, 1);
    // Android's text shaper reads the Pixelify font's OpenType pair adjustments.
    title = Label::createWithSystemFont("SYSTEM CONFIGURATION", "pixelify_sans_bold.ttf", 22);
    version = Label::createWithSystemFont("", "pixelify_sans_regular.ttf", 11);
    title->setTextColor(Color4B(255, 214, 94, 255));
    version->setTextColor(Color4B(185, 179, 195, 255));
    header->addChild(title);
    header->addChild(version);
    grabber = DrawNode::create();
    panel->addChild(grabber);
    sceneaccess::control(grabber, "dismiss", "Dismiss System Configuration", [this] { requestDismiss(); });

    // Controls and scrolling have first refusal. Claim every other touch so the lobby cannot receive it.
    auto shield = EventListenerTouchOneByOne::create();
    shield->setSwallowTouches(true);
    shield->onTouchBegan = [this](Touch* t, Event*) {
        if (!closing && finger < 0) {
            const Vec2 p = panel->convertToNodeSpace(t->getLocation());
            outside = !Rect(Vec2::ZERO, frame.size).containsPoint(p);
            begin(t, !outside);
        }
        return true;
    };
    shield->onTouchMoved = [this](Touch* t, Event*) { move(t); };
    shield->onTouchEnded = [this](Touch* t, Event*) {
        const bool tapOutside = finger == t->getID() && regular && outside &&
                                start.distance(convertToNodeSpace(t->getLocation())) < 8;
        finish(t, false);
        if (tapOutside) requestDismiss();
    };
    shield->onTouchCancelled = [this](Touch* t, Event*) { finish(t, true); };
    getEventDispatcher()->addEventListenerWithSceneGraphPriority(shield, this);
    return true;
}

bool SettingsSheet::needsLayout() const {
    const auto now = currentSafeAreaInsets();
    return !screen.equals(Director::getInstance()->getVisibleSize()) || safe.left != now.left ||
           safe.right != now.right || safe.top != now.top || safe.bottom != now.bottom || safe.gestureTop != now.gestureTop ||
           density != JniHelper::callStaticFloatMethod(bridge, "displayDensity");
}

void SettingsSheet::present(const rapidjson::Document& snapshot) {
    const bool entering = density == 0 || closing;
    if (needsLayout()) {
        density = JniHelper::callStaticFloatMethod(bridge, "displayDensity");
        screen = Director::getInstance()->getVisibleSize();
        safe = currentSafeAreaInsets();
        setScale(density);
        const Size view(screen.width / density, screen.height / density);
        const float l = safe.left / density, r = safe.right / density;
        const float t = safe.top / density, b = safe.bottom / density;
        const float usableW = view.width - l - r, usableH = view.height - t - b;
        regular = std::min(view.width, view.height) >= 600;
        const bool compactLandscape = !regular && view.width > view.height;
        // Some fold covers reserve a taller drag-from-the-top zone than their visible status bar.
        const float sheetTopInset = std::max(safe.top, safe.gestureTop) / density;
        frame = Rect(0, 0, view.width, view.height - (compactLandscape ? 0 : sheetTopInset));
        if (regular) {
            frame.size = Size(std::min(580.f, usableW - 24), std::min(660.f, usableH - 24));
            frame.origin = Vec2(l + (usableW - frame.size.width) / 2, b + (usableH - frame.size.height) / 2);
        }
        shade->setContentSize(view);
        const float w = frame.size.width, h = frame.size.height;
        const Color4F color(21.f / 255, 15.f / 255, 28.f / 255, 1);
        paper->clear();
        roundedPanel(paper, Rect(0, 0, w, h), compactLandscape ? 0 : regular ? 32 : 38, color, color, 0);
        if (!regular) paper->drawSolidRect(Vec2::ZERO, Vec2(w, h / 2), color);
        grabber->clear();
        grabber->setVisible(!compactLandscape);
        grabber->setContentSize(Size(76, 16));
        grabber->setPosition(Vec2((w - 76) / 2, h - 16));
        const Color4F ink(91.f / 255, 85.f / 255, 101.f / 255, 1);
        roundedPanel(grabber, Rect(8, 6, 60, 4), 2, ink, ink, 0);
        const float left = regular ? 0 : l, right = regular ? 0 : r;
        const float bottom = regular ? 0 : b;
        const float top = compactLandscape ? t : 16;
        contentTop =
            compactLandscape ? 20 : 4; // The grabber strip occupies the first 16 dp of the 20-dp inset.
        scroll->setPosition(Vec2(left, bottom));
        scrollArea = Rect(left, bottom, w - left - right, std::max(1.f, h - top - bottom));
        scroll->setContentSize(scrollArea.size);
        position(fraction);
    }
    const float width = std::max(1.f, std::min(688.f, scrollArea.size.width - 40));
    contentX = (scrollArea.size.width - width) / 2;
    const float font = JniHelper::callStaticFloatMethod(bridge, "displayFontScale");
    layoutHeader(snapshot["sdk"].GetString(), snapshot.HasMember("back") ? &snapshot["back"] : nullptr, width, font);
    // The header sits at the top of the scroll area; the sections scroll below it.
    const float headerH = header->getContentSize().height;
    header->setPosition(Vec2(scrollArea.getMinX() + contentX, scrollArea.getMaxY() - contentTop));
    const float scrollH = std::max(1.f, scrollArea.size.height - contentTop - headerH - 6);
    if (std::abs(scroll->getContentSize().height - scrollH) > .5f) {
        const float offset = scroll->getInnerContainerPosition().y + scroll->getInnerContainerSize().height -
                             scroll->getContentSize().height;
        scroll->setContentSize(Size(scrollArea.size.width, scrollH));
        const float innerH = std::max(scrollH, scroll->getInnerContainerSize().height);
        scroll->setInnerContainerSize(Size(scrollArea.size.width, innerH));
        scroll->setInnerContainerPosition(Vec2(0, std::min(0.f, scrollH - innerH + std::max(0.f, offset))));
    }
    pending = player::settingsContent(snapshot, width, font, density);
    if (finger < 0) installContent();
    if (entering) {
        getEventDispatcher()->resumeEventListenersForTarget(panel, true);
        closing = waiting = false;
        animate(0, .48f);
    }
}

void SettingsSheet::layoutHeader(const std::string& sdk, const rapidjson::Value* back, float width, float fontScale) {
    version->setString("Ditto " + sdk);
    // The standard back button, top left (2026-12-17: it replaced CLOSE at the end of the sheet). Its tap goes through
    // requestDismiss, as a pull or a tap outside does, so a double tap dismisses once.
    // Rebuilt only when its word or size changes: live statistics re-present the sheet while a finger may be on it.
    const bool given = back != nullptr && back->IsObject() && back->HasMember("word");
    const std::string key = (given ? std::string((*back)["word"].GetString()) + "|" + (*back)["spoken"].GetString() : "")
                          + "|" + std::to_string(fontScale);
    if (!backRow || key != backKey) {
        if (backRow) backRow->removeFromParent();
        backRow = Node::create();
        header->addChild(backRow);
        backWidth = player::kit::backButton(backRow, 0, 0, fontScale, back, [this] { requestDismiss(); });
        backKey = key;
    }
    const float backH = 40; // the standard back row (PlayerWidgets.h)
    const float lead = backWidth + 10;
    width = std::max(1.f, width - lead);
    // Keep subpixel glyph spacing across display densities. Reuse the two shaped textures
    // when live connection statistics replace the settings body.
    const float rasterScale = std::max(4.f, std::ceil(density * fontScale));
    title->setSystemFontSize(22 * rasterScale);
    version->setSystemFontSize(11 * rasterScale);
    const float scale = fontScale / rasterScale;
    const auto titleSize = title->getContentSize();
    const auto versionSize = version->getContentSize();
    const float versionScale = std::min(scale, width / versionSize.width);
    const float space = width - versionSize.width * versionScale - 8;
    // SwiftUI permits the title to shrink to 60% on a single line. Give the version
    // its own row if the two labels no longer fit at that size.
    const bool stacked = space < titleSize.width * scale * .6f;
    const float titleScale = std::min(scale, (stacked ? width : space) / titleSize.width);
    title->setScale(titleScale);
    version->setScale(versionScale);
    const float titleH = titleSize.height * titleScale, versionH = versionSize.height * versionScale;
    // The title sits in the back button's row, centred on it.
    const float titleTop = std::max(0.f, (backH - titleH) / 2);
    title->setAnchorPoint(Vec2(0, 1));
    title->setPosition(Vec2(lead, -titleTop));
    version->setAnchorPoint(Vec2(1, 1));
    // Both Pixelify faces have a 920-unit ascent and a 280-unit descent.
    const float versionTop = titleTop + (stacked ? titleH + 4 : (titleH - versionH) * (920.f / 1200.f));
    version->setPosition(Vec2(lead + width, -versionTop));
    header->setContentSize(Size(lead + width, std::max({backH, titleTop + titleH, versionTop + versionH})));
}

void SettingsSheet::installContent() {
    if (!pending || finger >= 0) return;
    const auto view = scroll->getContentSize();
    const float offset =
        scroll->getInnerContainerPosition().y + scroll->getInnerContainerSize().height - view.height;
    const float innerH = std::max(view.height, pending->getContentSize().height + 20);
    auto inner = scroll->getInnerContainer();
    if (body) body->removeFromParent();
    scroll->setInnerContainerSize(Size(view.width, innerH));
    scroll->setInnerContainerPosition(Vec2(0, std::min(0.f, view.height - innerH + std::max(0.f, offset))));
    body = pending.get();
    body->setPosition(Vec2(contentX, innerH));
    inner->addChild(body);
    pending = nullptr;
}

void SettingsSheet::position(float value) {
    fraction = clampf(value, 0, 1);
    panel->setPosition(frame.origin - Vec2(0, frame.getMaxY() * fraction));
    shade->setOpacity(static_cast<GLubyte>((regular ? 51 : 128) * (1 - fraction)));
}

void SettingsSheet::animate(float target, float duration) {
    stopActionByTag(motionTag);
    const float scale = JniHelper::callStaticFloatMethod(bridge, "animationDurationScale");
    if (scale == 0) {
        position(target);
        if (closing) removeFromParent();
        return;
    }
    auto slide = ActionFloat::create(duration * scale, fraction, target, [this](float v) { position(v); });
    auto motion = Sequence::create(EaseCubicActionOut::create(slide), CallFunc::create([this] {
                                       if (closing) removeFromParent();
                                   }),
                                   nullptr);
    motion->setTag(motionTag);
    runAction(motion);
}

void SettingsSheet::dismiss() {
    if (closing) return;
    closing = true;
    finger = -1;
    // The screen shield continues swallowing touches during the exit.
    panel->getEventDispatcher()->pauseEventListenersForTarget(panel, true);
    animate(1, .25f);
}

void SettingsSheet::requestDismiss() {
    if (waiting || closing) return;
    waiting = true;
    player::kit::pick("dismissSettings");
}

void SettingsSheet::begin(Touch* t, bool canPull) {
    if (closing || waiting || finger >= 0) return;
    finger = t->getID();
    eligible = canPull;
    dragging = false;
    start = convertToNodeSpace(t->getLocation());
    startFraction = fraction;
    speed = lastPull = 0;
    lastMove = std::chrono::steady_clock::now();
}

bool SettingsSheet::move(Touch* t) {
    if (finger != t->getID() || !eligible) return false;
    auto delta = convertToNodeSpace(t->getLocation()) - start;
    const float pull = -delta.y;
    if (!dragging) {
        if (delta.y > 6 || std::abs(delta.x) > std::max(8.f, pull)) eligible = false;
        if (!eligible || pull < 7) return false;
        stopActionByTag(motionTag);
        startFraction = fraction;
        dragging = true;
    }
    const auto now = std::chrono::steady_clock::now();
    const float dt = std::chrono::duration<float>(now - lastMove).count();
    if (dt > 0) speed = (pull - lastPull) / std::max(.008f, dt);
    lastMove = now;
    lastPull = pull;
    position(startFraction + std::max(0.f, pull) / frame.getMaxY());
    return true;
}

void SettingsSheet::finish(Touch* t, bool cancelled) {
    if (finger != t->getID()) return;
    const float age = std::chrono::duration<float>(std::chrono::steady_clock::now() - lastMove).count();
    finger = -1;
    outside = false;
    if (dragging) {
        if (!cancelled && (lastPull > frame.size.height * .35f || (lastPull > 45 && age < .12f && speed > 850)))
            requestDismiss();
        else
            animate(0, .24f);
    }
    dragging = false;
    // A child button may still be finishing this event. Replace its view after dispatch returns.
    if (pending) scheduleOnce([this](float) { installContent(); }, 0, "settings-content");
}
