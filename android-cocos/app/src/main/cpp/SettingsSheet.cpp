#include "SettingsSheet.h"
#include "PlayerPage.h"
#include "RoundedPanel.h"
#include "SceneAccessibility.h"
#include "platform/android/jni/JniHelper.h"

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
        scroll->setContentSize(Size(w - left - right, std::max(1.f, h - top - bottom)));
        position(fraction);
    }
    const float width = std::max(1.f, std::min(688.f, scroll->getContentSize().width - 40));
    contentX = (scroll->getContentSize().width - width) / 2;
    pending = player::settingsContent(snapshot, width,
                                      JniHelper::callStaticFloatMethod(bridge, "displayFontScale"), density);
    if (finger < 0) installContent();
    if (entering) {
        getEventDispatcher()->resumeEventListenersForTarget(panel, true);
        closing = waiting = false;
        animate(0, .48f);
    }
}

void SettingsSheet::installContent() {
    if (!pending || finger >= 0) return;
    const auto view = scroll->getContentSize();
    const float offset =
        scroll->getInnerContainerPosition().y + scroll->getInnerContainerSize().height - view.height;
    const float innerH = std::max(view.height, pending->getContentSize().height + contentTop + 20);
    auto inner = scroll->getInnerContainer();
    inner->removeAllChildren();
    scroll->setInnerContainerSize(Size(view.width, innerH));
    scroll->setInnerContainerPosition(Vec2(0, std::min(0.f, view.height - innerH + std::max(0.f, offset))));
    pending->setPosition(Vec2(contentX, innerH - contentTop));
    inner->addChild(pending.get());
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
    JniHelper::callStaticVoidMethod(bridge, "pick", std::string("dismissSettings"));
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
