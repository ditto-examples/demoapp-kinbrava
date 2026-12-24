#include "RaidMessagePanel.h"
#include "RaidButton.h"
#include "SceneAccessibility.h"
#include <algorithm>
#include <cmath>
#include <time.h>

USING_NS_CC;
namespace {
constexpr float firstLine = 24, secondLine = 20, gap = 2, inset = 8;
const Color4B gold(255, 215, 94, 255), paper(242, 235, 217, 255), muted(186, 173, 209, 255);
float textScale(float font) {
    return clampf(font, 1, 1.15f);
}

long long nowMs() {
    timespec t{};
    clock_gettime(CLOCK_BOOTTIME, &t);
    return t.tv_sec * 1000LL + t.tv_nsec / 1000000;
}

Color4B tint(const rapidjson::Value& row) {
    const int rgb = row["tint"].GetInt();
    return Color4B((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, 255);
}

void fit(Label* label, const std::string& value, Rect rect, Color4B color, bool centered = false) {
    if (label->getString() != value)
        label->setString(value);
    label->setVisible(true);
    label->setTextColor(color);
    label->setAlignment(centered ? TextHAlignment::CENTER : TextHAlignment::LEFT, TextVAlignment::CENTER);
    label->setDimensions(std::max(1.f, rect.size.width) / label->getScale(),
                         std::max(1.f, rect.size.height) / label->getScale());
    label->setPosition(Vec2(rect.getMidX(), rect.getMidY()));
}

// Measure the unwrapped pixel font so optional counters disappear before the move name shrinks.
float measured(Label* label, const std::string& text) {
    label->setDimensions(0, 0);
    label->setString(text);
    return label->getContentSize().width * label->getScale();
}
void stretch(ui::Scale9Sprite* frame, Size size, float scale) {
    if (frame) {
        frame->setScale(scale);
        frame->setContentSize(size / scale);
        frame->setPosition(Vec2(size.width / 2, size.height / 2));
    }
}
} // namespace

float RaidMessagePanel::heightFor(float fontScale) {
    return 2 * inset + (firstLine + secondLine) * textScale(fontScale) + gap;
}

bool RaidMessagePanel::init() {
    if (!Node::init())
        return false;
    frame = ui::Scale9Sprite::create(Rect(35, 29, 291, 105), "ui/message_frame.png");
    if (frame)
        addChild(frame);
    decoration = DrawNode::create();
    motion = DrawNode::create();
    addChild(motion, 1);
    addChild(decoration, 2);
    catchHit = RaidButton::create();
    interrupt = ui::Button::create();
    for (auto button : {catchHit, interrupt}) {
        button->ignoreContentAdaptWithSize(false);
        button->setAnchorPoint(Vec2::ZERO);
        button->setPropagateTouchEvents(false);
        addChild(button, button == interrupt ? 5 : 3);
        button->addTouchEventListener([this, button](Ref*, ui::Widget::TouchEventType event) {
            using E = ui::Widget::TouchEventType;
            const bool catching = button == catchHit;
            const auto& action = catching ? catchAction : interruptAction;
            if (event == E::BEGAN) {
                pressed = action;
            } else if (event == E::CANCELED) {
                cancelPress();
            } else if (event == E::ENDED && !action.empty() && pressed == action) {
                cancelPress();
                Vec2 delta = (button->getTouchEndPosition() - button->getTouchBeganPosition()) / density;
                if (!catching || delta.length() < 10 || delta.y > 30)
                    send(action);
            }
        });
    }
    buttonFrame = ui::Scale9Sprite::create(Rect(28, 24, 249, 77), "ui/button_frame.png");
    if (buttonFrame)
        interrupt->addChild(buttonFrame);
    scheduleUpdate();
    return true;
}

void RaidMessagePanel::cancelPress() {
    pressed.clear();
}

void RaidMessagePanel::apply(const rapidjson::Value& cells, Size size, float d, float font,
                             long long timestamp, const std::string& scope, bool reduceMotion,
                             std::function<void(const std::string&)> dispatch) {
    density = d;
    send = std::move(dispatch);
    reduced = reduceMotion;
    observed = timestamp;
    setContentSize(size);
    stretch(frame, size, .3f);
    const float scale = textScale(font);
    auto prepare = [&](Label*& label, Node* parent, float sp) {
        if (!label) {
            label = Label::createWithTTF("", "kinbrava_pixel_bold.ttf", sp * density);
            label->setOverflow(Label::Overflow::SHRINK);
            label->enableWrap(false);
            parent->addChild(label, 4);
        }
        label->setScale(scale / density);
        label->setVisible(false);
    };
    prepare(warning, this, 14);
    prepare(counter, this, 10);
    prepare(clock, this, 14);
    prepare(used, this, 10);
    prepare(heal, this, 14);
    prepare(other, this, 14);
    prepare(interruptText, interrupt, 12);
    decoration->clear();
    const float scaleY = size.height / heightFor(font);
    const float x = std::min(13.f, size.width * .08f);
    const float width = std::max(1.f, size.width - 2 * x);
    const float firstY = size.height - (inset + firstLine * scale) * scaleY;
    const std::string oldInterrupt = interruptAction, oldCatch = catchAction;
    interruptAction.clear();
    catchAction.clear();
    duration = 0;
    windup = 0;
    for (rapidjson::SizeType i = 0; i < cells.Size(); ++i) {
        const auto& row = cells[i];
        const std::string kind = row["kind"].GetString(), title = row["text"].GetString();
        const float y = i == 0 ? firstY : inset * scaleY;
        const float height = (i == 0 ? firstLine : secondLine) * scale * scaleY;
        const float mid = y + height / 2;
        if (kind == "warning") {
            accent = tint(row);
            frozen = row["frozen"].GetBool();
            left = row["left"].GetInt();
            windup = row["windup"].GetInt();
            interruptAction = row["action"].GetString();
            warningRect = Rect(x - 4, y, width + 8, height);
            float right = warningRect.getMaxX();
            if (!interruptAction.empty()) {
                const Size buttonSize(std::min(86.f * scale, width * .30f), 32 * scale * scaleY);
                right -= buttonSize.width;
                interrupt->setContentSize(buttonSize);
                interrupt->setPosition(Vec2(right, mid - buttonSize.height / 2));
                stretch(buttonFrame, buttonSize, .25f);
                fit(interruptText, "INTERRUPT", Rect(Vec2::ZERO, buttonSize), Color4B(255, 147, 84, 255),
                    true);
                sceneaccess::control(interrupt, scope + interruptAction, "Interrupt", [this] {
                    if (!interruptAction.empty())
                        send(interruptAction);
                });
                right -= 5;
            } else if (row["used"].GetBool()) {
                const float w = std::min(36.f * scale, width * .14f);
                right -= w;
                fit(used, "USED", Rect(right, y, w, height), muted, true);
                right -= 4;
            }
            const float timerWidth = std::min((frozen ? 55.f : 39.f) * scale, width * .2f);
            right -= timerWidth;
            fit(clock, frozen ? "FROZEN" : "", Rect(right, y, timerWidth, height), paper, true);
            lastTenth = -1;
            const float icon = std::min(11.f, height * .53f);
            const float iconX = warningRect.getMinX();
            decoration->drawTriangle(Vec2(iconX, mid - icon / 2), Vec2(iconX + icon, mid - icon / 2),
                                     Vec2(iconX + icon / 2, mid + icon / 2), Color4F(accent));
            decoration->drawSegment(Vec2(iconX + icon * .5f, mid + icon * .12f),
                                    Vec2(iconX + icon * .5f, mid - icon * .12f), .7f, Color4F::BLACK);
            const float titleX = iconX + icon + 4;
            const float titleSpace = std::max(1.f, right - 4 - titleX);
            const std::string detail = row["detail"].GetString();
            const float titleW = measured(warning, title);
            const float detailW = measured(counter, detail);
            const bool fits = !detail.empty() && titleW + 8 + detailW <= titleSpace;
            fit(warning, title, Rect(titleX, y, fits ? titleW + 2 : titleSpace, height), accent);
            if (fits)
                fit(counter, detail, Rect(titleX + titleW + 6, y, detailW + 2, height), gold);
            sceneaccess::control(warning, scope + "warning",
                                 "Warning: " + title + ". " + row["counters"].GetString(), {});
        } else if (kind == "catch") {
            catchAction = row["action"].GetString();
            catchAt = row["at"].GetInt64();
            duration = row["duration"].GetInt();
            const float meterW = std::min(width * .55f, std::max(70.f, width - measured(heal, title) - 23));
            meter = Rect(x + width - meterW, mid - 5 * scaleY, meterW, 10 * scaleY);
            fit(heal, title, Rect(x + 13, y, meter.getMinX() - x - 17, height), tint(row));
            decoration->drawSegment(Vec2(x + 5, mid - 4), Vec2(x + 5, mid + 4), 1, Color4F(gold));
            decoration->drawSegment(Vec2(x + 1, mid), Vec2(x + 9, mid), 1, Color4F(gold));
            catchHit->setContentSize(size);
            sceneaccess::control(
                catchHit, scope + catchAction, title + ". " + row["hint"].GetString(),
                [this] {
                    if (!catchAction.empty())
                        send(catchAction + "/accessible");
                },
                true, false, {}, Rect(x, y, width, height));
            sceneaccess::control(heal, scope + "heal-label", "", {});
        } else {
            const bool idle = kind == "idle";
            other->enableWrap(idle);
            fit(other, title,
                idle ? Rect(x, inset * scaleY, width, size.height - 2 * inset * scaleY)
                     : Rect(x, y, width, height),
                tint(row));
        }
    }
    if (context != scope ||
        (!pressed.empty() && ((pressed == oldCatch && oldCatch != catchAction) ||
                              (pressed == oldInterrupt && oldInterrupt != interruptAction))))
        cancelPress();
    Color4F border = warning->isVisible() ? Color4F(accent)
                                          : (!catchAction.empty() ? Color4F(.50f, .85f, .55f, 1)
                                                                  : Color4F(.88f, .63f, .23f, 1));
    border.a = .8f;
    decoration->drawRect(Vec2(5, 5), Vec2(size.width - 5, size.height - 5), border);
    context = scope;
    catchHit->setVisible(!catchAction.empty());
    catchHit->setTouchEnabled(!catchAction.empty());
    interrupt->setVisible(!interruptAction.empty());
    interrupt->setTouchEnabled(!interruptAction.empty());
    motion->clear();
    update(0);
}

void RaidMessagePanel::update(float) {
    if (!isVisible() || (!warning->isVisible() && duration == 0))
        return;
    motion->clear();
    const auto now = nowMs();
    if (warning->isVisible()) {
        const int ms = frozen ? left : static_cast<int>(std::max(0LL, left - std::max(0LL, now - observed)));
        const int tenth = (ms + 50) / 100;
        if (!frozen && tenth != lastTenth) {
            clock->setString(std::to_string(tenth / 10) + "." + std::to_string(tenth % 10) + "s");
            lastTenth = tenth;
        }
        const Vec2 origin = warningRect.origin;
        if (ms < 1000 && (reduced || (now * 6 / 1000) % 2 == 0)) {
            Color4F flash(accent);
            flash.a = .28f;
            motion->drawSolidRect(origin, origin + Vec2(warningRect.size), flash);
        }
        const float fraction = windup > 0 ? clampf(static_cast<float>(ms) / windup, 0, 1) : 0;
        motion->drawSolidRect(origin, origin + Vec2(warningRect.size.width * fraction, 2), Color4F(accent));
    }
    if (duration > 0) {
        const float pos = clampf(static_cast<float>(now - catchAt) / duration, 0, 1);
        const Vec2 start = meter.origin;
        const float w = meter.size.width, h = meter.size.height;
        auto capsule = [&](float from, float to, Color4F color) {
            const float radius = std::min(h / 2, (to - from) / 2);
            motion->drawSegment(start + Vec2(from + radius, h / 2), start + Vec2(to - radius, h / 2), radius,
                                color);
        };
        capsule(0, w, Color4F(0, 0, 0, .6f));
        capsule(.5f * w, .7f * w, Color4F(1, .84f, .37f, .7f));
        const float marker = std::min(pos * w, std::max(0.f, w - 4));
        motion->drawSolidRect(start + Vec2(marker, 0), start + Vec2(marker + 4, h), Color4F::WHITE);
    }
}

Node* RaidMessagePanel::botControl(const std::string& action) const {
    if (!isVisible() || action.empty())
        return nullptr;
    if (action == interruptAction)
        return interrupt;
    if (action == catchAction)
        return catchHit;
    return nullptr;
}
