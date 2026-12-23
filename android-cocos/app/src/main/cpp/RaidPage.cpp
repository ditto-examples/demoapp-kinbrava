#include "SceneAccessibility.h"
#include "RaidPage.h"
#include "SoundPlayer.h"
#include "PlayerPage.h"
#include "PlayingCard.h"
#include "RaidFightHeader.h"
#include "RaidBadges.h"
#include "RaidButton.h"
#include "RaidMessagePanel.h"
#include "RoundedPanel.h"
#include "PrizeQr.h"
#include "RttGraph.h"
#include "RaidMonsterSprite.h"
#include "AppDelegate.h"
#include "platform/android/jni/JniHelper.h"
#include <algorithm>
#include <cmath>
#include <set>
#include <limits>
#include <time.h>

USING_NS_CC;
namespace {
using Button = ui::Button;
using Scroll = ui::ScrollView;
constexpr auto bridge = "com/ditto/runeraid/cocos/CocosReplayBridge";
const Color4B gold(255, 214, 94, 255), muted(186, 173, 209, 255), paper(242, 235, 217, 255);
const Color4F panel(.13f, .10f, .18f, 1), green(.45f, .85f, .55f, 1), red(.85f, .25f, .25f, 1);

long long uptimeMs() {
    timespec ts{};
    clock_gettime(CLOCK_BOOTTIME, &ts);
    return ts.tv_sec * 1000LL + ts.tv_nsec / 1000000;
}

void textAt(Label* label, const std::string& value, float x, float y, float width, float height,
            const Color4B& color, bool left = false) {
    if (label->getString() != value)
        label->setString(value);
    label->setTextColor(color);
    label->setAlignment(left ? TextHAlignment::LEFT : TextHAlignment::CENTER, TextVAlignment::CENTER);
    label->setDimensions(std::max(1.f, width) / label->getScale(), std::max(1.f, height) / label->getScale());
    label->setOverflow(Label::Overflow::SHRINK);
    label->setPosition(Vec2(x + width / 2, y + height / 2));
}

void drawStar(DrawNode* ink, Vec2 center, float radius) {
    for (int point = 0; point < 10; ++point) {
        auto vertex = [&](int i) {
            const float a = (.5f + i * .2f) * 3.14159265f;
            const float r = (i % 2 == 0 ? radius : radius * .43f);
            return center + Vec2(std::cos(a) * r, std::sin(a) * r);
        };
        ink->drawTriangle(center, vertex(point), vertex(point + 1), Color4F(gold));
    }
}

// SwiftUI lays the star and number out as a single trailing-aligned group. Reserve
// the icon and gap before fitting the number, including its thousands separators.
void scoreStat(Label* label, DrawNode* ink, const std::string& value, Size cell, bool starred,
               bool compact, float density, float font) {
    const float inset = 2;
    const float icon = starred ? std::min((compact ? 9.f : 11.f) * font, cell.width * .3f) : 0;
    const float gap = starred ? 2.f : 0.f;
    label->setDimensions(0, 0);
    label->setOverflow(Label::Overflow::NONE);
    label->enableWrap(false);
    label->setString(value);
    label->setTextColor(starred ? gold : paper);
    const Size natural = label->getContentSize();
    const float available = std::max(1.f, cell.width - 2 * inset - icon - gap);
    const float scale = std::min({(compact ? 12.f : 14.f) / (13 * density),
                                  available / std::max(1.f, natural.width),
                                  cell.height / std::max(1.f, natural.height)});
    const float numberWidth = natural.width * scale;
    const float right = cell.width - inset;
    label->setScale(scale);
    label->setPosition(Vec2(right - numberWidth / 2, cell.height / 2));
    if (starred) drawStar(ink, Vec2(right - numberWidth - gap - icon / 2, cell.height / 2), icon / 2);
}

// SpriteKit's Office stage is 480 x 360 with Adam's canvas centered at (240, 190).
// Project the room and actor together; choose number lanes only after projecting every pose.
Rect placeOffice(Rect field, Sprite* room, const RaidMonsterSprite* actor, float font, Rect& first, Rect& second) {
    const float w = field.size.width, h = field.size.height;
    const float scale = std::min({std::max(w / 480, h / 360), h / 300, w / 150});
    const Vec2 center(field.getMidX(), field.getMidY());
    if (room) {
        room->setScale(480 * scale / room->getContentSize().width);
        room->setPosition(center);
    }
    const float side = (actor ? actor->displayUnits : 220) * scale;
    const Rect canvas(center.x - side / 2, center.y + 10 * scale - side / 2, side, side);
    const Rect envelope = actor ? actor->poseBounds : Rect(0, 0, 1, 1);
    const Rect body(canvas.origin + envelope.origin * side, envelope.size * side);
    const float gap = std::min(6.f, h * .04f);
    const float labelW = std::min(88 * font, w * .44f);
    const float laneH = std::min(78 * font, h * .36f);
    const float sideRoom = std::min(field.getMaxX() - body.getMaxX(), body.getMinX() - field.getMinX()) - gap;
    const float headroom = field.getMaxY() - body.getMaxY() - gap;
    if (sideRoom >= labelW || sideRoom / labelW > headroom / laneH) {
        const float span = std::max(1.f, std::min(labelW, sideRoom));
        const float y = field.getMidY() - laneH / 2;
        first = Rect(body.getMaxX() + gap, y, span, laneH);
        second = Rect(body.getMinX() - span - gap, y, span, laneH);
    } else {
        const float laneHeight = std::max(1.f, std::min(laneH, headroom));
        const float y = body.getMaxY() + gap;
        const float separation = (labelW + gap) / 2;
        first = Rect(center.x + separation - labelW / 2, y, labelW, laneHeight);
        second = Rect(center.x - separation - labelW / 2, y, labelW, laneHeight);
    }
    return canvas;
}

float rowHeight(const std::string& style, bool shortWindow, float font) {
    if (style == "connection")
        return 150 + 36 * font;
    if (style == "monsters")
        return 220;
    if (style == "prize")
        return shortWindow ? 132 + 42 * font : 194 + 68 * font;
    if (style == "cards")
        return (shortWindow ? 68 : 87) + 32 * font;
    if (style == "heroes")
        return 78 + 46 * font;
    if (style == "death")
        return 46 + 34 * font;
    if (style == "belt")
        return shortWindow ? 32 : 36;
    if (style == "party")
        return (shortWindow ? 34 : 46) + 30 * font;
    if (style == "metrics")
        return 37 * font;
    if (style == "line")
        return 28 * font;
    return style == "choices" ? 58 * font : 46 * font;
}

void placeScroll(Scroll* scroll, Size viewport, float contentHeight, bool reset) {
    const Size inner(viewport.width, std::max(viewport.height, contentHeight));
    if (!reset && scroll->getContentSize().equals(viewport) && scroll->getInnerContainerSize().equals(inner))
        return;
    float offset = reset ? 0
                         : scroll->getInnerContainerSize().height + scroll->getInnerContainerPosition().y -
                               scroll->getContentSize().height;
    scroll->setContentSize(viewport);
    scroll->setInnerContainerSize(inner);
    scroll->setInnerContainerPosition(
        Vec2(0, std::min(0.f, viewport.height - inner.height + std::max(0.f, offset))));
}

void attachTo(Node* child, Node* parent) {
    if (child->getParent() == parent)
        return;
    child->retain();
    child->removeFromParentAndCleanup(false);
    parent->addChild(child);
    child->release();
}

void drawDefeatSkull(DrawNode* ink, Vec2 origin, float side) {
    // Same occupied pixels and eye sockets as the SwiftUI PixelSkull.
    static constexpr char rows[][13] = {"..########..", ".##########.", "############", "############",
                                        "##XXX##XXX##", "##XXX##XXX##", "##XXX##XXX##", ".####XX####.",
                                        ".##########.", "...#X##X#...", "...######..."};
    const float unit = side / 16;
    for (int y = 0; y < 11; ++y) {
        for (int x = 0; x < 12; ++x) {
            const char pixel = rows[y][x];
            if (pixel == '.')
                continue;
            const Vec2 at = origin + Vec2((x + 2) * unit, (13 - y) * unit);
            ink->drawSolidRect(at, at + Vec2(unit, unit), pixel == '#' ? Color4F(paper) : Color4F::BLACK);
        }
    }
}

const Color4B seatColors[] = {Color4B(255, 107, 92, 255), Color4B(92, 173, 255, 255),
                              Color4B(115, 224, 122, 255), Color4B(255, 204, 77, 255)};

bool starts(const std::string& s, const char* prefix) { return s.find(prefix) == 0; }
struct Row {
    const rapidjson::Value* data;
    float x, width, top, height, heading;
    int pane;
};
} // namespace

Label* RaidPage::label(Node* parent, float sp) {
    auto item = Label::createWithTTF("", "kinbrava_pixel_bold.ttf", sp * font * density);
    item->setScale(1 / density);
    parent->addChild(item, 3);
    return item;
}

bool RaidPage::init() {
    if (!Node::init())
        return false;
    density = JniHelper::callStaticFloatMethod(bridge, "displayDensity");
    font = JniHelper::callStaticFloatMethod(bridge, "displayFontScale");
    setName("RAID_TABLE");
    setScale(density);
    background = LayerColor::create(Color4B(20, 15, 28, 255));
    addChild(background, -1);
    area = Scroll::create();
    area->setDirection(Scroll::Direction::VERTICAL);
    area->setScrollBarEnabled(false);
    addChild(area);
    resultsSide = Scroll::create();
    resultsSide->setDirection(Scroll::Direction::VERTICAL);
    resultsSide->setScrollBarEnabled(false);
    resultsSide->setVisible(false);
    addChild(resultsSide);
    for (int i = 0; i < 2; ++i) {
        resultsPanels[i] = DrawNode::create();
        (i == 0 ? area : resultsSide)->getInnerContainer()->addChild(resultsPanels[i], -2);
    }
    title = label(this, 20);
    subtitle = label(this, 13);
    leave = Button::create();
    leave->ignoreContentAdaptWithSize(false);
    leave->setContentSize(Size(78, 38));
    addChild(leave, 3);
    auto border = ui::Scale9Sprite::create(Rect(28, 24, 249, 77), "ui/button_frame.png");
    if (border) {
        border->setContentSize(Size(78 / .35f, 38 / .35f));
        border->setScale(.35f);
        border->setPosition(Vec2(39, 19));
        leave->addChild(border);
    }
    textAt(label(leave, 14), "LEAVE", 0, 0, 78, 38, Color4B(255, 124, 105, 255));
    sceneaccess::control(leave, "leave", "Leave table", [this] { send("leave"); });
    leave->addClickEventListener([this](Ref*) { send("leave"); });
    auto headerButton = [this](const char* art, const char* command) {
        auto button = Button::create();
        button->ignoreContentAdaptWithSize(false);
        button->setContentSize(Size(36, 36));
        if (auto icon = Sprite::create(art)) {
            icon->getTexture()->setAliasTexParameters();
            icon->setScale(22 / std::max(icon->getContentSize().width, icon->getContentSize().height));
            icon->setPosition(Vec2(18, 18));
            button->addChild(icon);
        }
        sceneaccess::control(button, command,
                             std::string(command) == "settings" ? "Settings" : "Presence viewer",
                             [this, command] { send(command); });
        button->addClickEventListener([this, command](Ref*) { send(command); });
        addChild(button, 3);
        return button;
    };
    settings = headerButton("icons/cog.png", "settings");
    presence = headerButton("icons/presence.png", "presence");
    auto brand = [this](const char* art) {
        auto sprite = Sprite::create(art);
        if (sprite) {
            sprite->getTexture()->setAliasTexParameters();
            sprite->setAnchorPoint(Vec2(0, .5f));
            addChild(sprite);
        }
        return sprite;
    };
    brandHit = player::brandTarget([this] { send("titleTap"); });
    addChild(brandHit, 2);
    emblem = brand("branding/emblem.png");
    wordmark = brand("branding/wordmark-stacked.png");
    mode = label(this, 13);
    fightHeader = RaidFightHeader::create();
    area->getInnerContainer()->addChild(fightHeader, 3);
    fightHeader->configure(density, font, [this] { send("titleTap"); }, [this] { send("settings"); });
    finger = DrawNode::create();
    finger->setVisible(false);
    addChild(finger, 10);
    scheduleUpdate();
    return true;
}

void RaidPage::send(const std::string& action) {
    if (action.empty()) return;
    // Game sound: a button on the Raid page clicks. Cards, potions and targets have their own card cues (pickup here, a
    // tap-cast in Kotlin's CocosRaidActions), and the gesture traffic is silent.
    static const char* const silent[] = {"aim/", "endAim", "drop/", "card/", "potion/", "hero/", "monster/"};
    bool tap = true;
    for (const char* prefix : silent) tap = tap && !starts(action, prefix);
    if (tap) SoundPlayer::shared().cue("ui.tap");
    JniHelper::callStaticVoidMethod(bridge, "pick", context + action);
}

void RaidPage::cancelGesture() {
    if (dragging)
        send("endAim");
    auto it = tiles.find(pressed);
    if (it != tiles.end() && dragging) {
        auto& t = it->second;
        t.returnFrom = t.dragOffset;
        t.returnAge = reduced ? rrfx::returnSettled : 0;
        t.dragOffset = Vec2::ZERO;
        t.lift.target(t.card && t.picked ? 1 : 0, reduced ? 0 : rrfx::liftSeconds);
        placeCard(t);
    }
    dragging = false;
    pressed.clear();
    heldAction.clear();
}

void RaidPage::touch(const std::string& key, ui::Widget::TouchEventType event) {
    using E = ui::Widget::TouchEventType;
    auto found = tiles.find(key);
    if (found == tiles.end())
        return;
    auto& tile = found->second;
    if (event == E::BEGAN) {
        if (!tile.enabled)
            return;
        cancelGesture();
        pressed = key;
        heldAction = tile.action;
        start = tile.hit->getTouchBeganPosition();
        if (starts(heldAction, "card/") || starts(heldAction, "potion/")) SoundPlayer::shared().cue("ui.card.pickup");
        return;
    }
    if (pressed != key)
        return;
    if (event == E::CANCELED || heldAction != tile.action || !tile.enabled) {
        if (dragging) SoundPlayer::shared().cue("ui.card.return");
        cancelGesture();
        return;
    }
    const bool moved = event == E::MOVED;
    const Vec2 point = moved ? tile.hit->getTouchMovePosition() : tile.hit->getTouchEndPosition();
    const bool source = starts(heldAction, "card/") || starts(heldAction, "potion/");
    const float distance = point.distance(start) / density;
    if (source && distance > 8 && !dragging) {
        dragging = true;
        SoundPlayer::shared().cue("ui.card.drag");
        tile.returnAge = rrfx::returnSettled;
        tile.lift.target(tile.card ? 1 : 0, reduced ? 0 : rrfx::liftSeconds);
        lastAim = -1;
    }
    if (dragging) {
        tile.dragOffset = (point - start) / density;
        placeCard(tile);
    }
    if (moved) {
        if (dragging && starts(heldAction, "card/") && elapsed - lastAim > .06f) {
            lastAim = elapsed;
            const auto p = convertToNodeSpace(point);
            float left = 0, right = background->getContentSize().width;
            bool first = true;
            for (const auto& target : tiles)
                if (starts(target.second.action, "monster/")) {
                    const auto box = target.second.hit->getBoundingBox();
                    const auto origin =
                        convertToNodeSpace(area->getInnerContainer()->convertToWorldSpace(box.origin));
                    left = first ? origin.x : std::min(left, origin.x);
                    right = first ? origin.x + box.size.width : std::max(right, origin.x + box.size.width);
                    first = false;
                }
            send("aim/" + heldAction.substr(5) + "/" +
                 std::to_string((p.x - left) / std::max(1.f, right - left)) + "/" +
                 std::to_string(1 - p.y / background->getContentSize().height));
        }
        return;
    }
    if (dragging) {
        std::string target;
        for (const auto& entry : tiles) {
            const auto& t = entry.second;
            if (!(starts(t.action, "hero/") || starts(t.action, "monster/")) || !t.enabled)
                continue;
            if (Rect(Vec2::ZERO, t.hit->getContentSize()).containsPoint(t.hit->convertToNodeSpace(point))) {
                target = t.action;
                break;
            }
        }
        if (target.empty() && point.y - start.y > 90 * density) {
            target = "release/0";
            // A flick across the monster row picks the living monster under that horizontal fraction.
            if (starts(heldAction, "card/")) {
                float nearest = std::numeric_limits<float>::max();
                for (const auto& item : tiles) {
                    const auto& t = item.second;
                    if (!starts(t.action, "monster/") || !t.enabled)
                        continue;
                    const float dx =
                        std::abs(t.hit->convertToNodeSpace(point).x - t.hit->getContentSize().width / 2);
                    if (dx < nearest) {
                        nearest = dx;
                        target = "release/" + t.action.substr(8);
                    }
                }
            }
        }
        if (!target.empty()) {
            if (starts(heldAction, "card/")) SoundPlayer::shared().cue("ui.card.cast");
            send("drop/" + heldAction + "/" + target);
        } else {
            SoundPlayer::shared().cue("ui.card.return");
        }
    } else if (distance < 10 || (starts(heldAction, "catch/") && point.y > start.y + 16 * density)) {
        send(heldAction);
    }
    cancelGesture();
}

void RaidPage::apply(const rapidjson::Document& data) {
    const float d = density;
    const auto px = Director::getInstance()->getVisibleSize();
    const auto safe = currentSafeAreaInsets();
    const bool fighting = std::string(data["phase"].GetString()) == "fight";
    const float safeW = (px.width - safe.left - safe.right) / d, safeH = (px.height - safe.top - safe.bottom) / d;
    const bool wide = safeW >= 600 && safeW >= safeH * .85f;
    const bool shortWindow = wide && safeH < 520;
    const float padX = fighting ? 16 : 12, padY = fighting && !shortWindow ? 16 : 8;
    const float left = safe.left / d + padX, bottom = safe.bottom / d + padY;
    const float w = std::max(1.f, safeW - 2 * padX), h = std::max(1.f, safeH - 2 * padY);
    std::string next = data["context"].GetString();
    const bool changed = next != context;
    const bool resized = !background->getContentSize().equals(Size(px.width / d, px.height / d));
    if (changed || resized) {
        cancelGesture();
        resetBotTile();
        fingerStart = -1;
        for (auto pane : {area, resultsSide}) {
            auto body = pane->getInnerContainer();
            while (auto old = body->getChildByName("outgoing-card"))
                old->removeFromParent();
        }
        for (auto& entry : tiles) {
            entry.second.returnAge = rrfx::returnSettled;
            entry.second.hit->removeChildByName("hit-feedback");
            entry.second.hit->removeChildByName("hit-numbers");
            if (changed) {
                entry.second.monsterPercent = -1;
                entry.second.lastDamageAt = -10000;
            }
        }
    }
    context = next;
    stage = data["phase"].GetString();
    powerObserved = data["observed"].GetInt64();
    powerTenths = data["powerTenths"].GetInt();
    powerMaximum = data["powerMax"].GetInt();
    powerRefill = data["powerRefill"].GetInt();
    reduced = data["reduced"].GetBool();
    // Only the explicit Reduced preference holds numbers still. Standard Game Mode keeps their rise.
    stillFeedback = data.HasMember("stillMonsterArt") && data["stillMonsterArt"].GetBool();
    botMoves.clear();
    if (data.HasMember("gestures")) {
        for (const auto& g : data["gestures"].GetArray()) {
            botMoves.push_back({g["source"].GetString(), g["target"].GetString(), g["start"].GetInt64(),
                                g["press"].GetInt64(), g["release"].GetInt64(), g["seed"].GetInt(),
                                g["drag"].GetBool(), g["hit"].GetBool()});
        }
    }
    background->setContentSize(Size(px.width / d, px.height / d));
    const bool canLeave = stage == "lobby";
    leave->setVisible(canLeave);
    leave->setPosition(Vec2(left + w - 39, bottom + h - 20));
    const std::string sub = data["subtitle"].GetString();
    settings->setVisible(!fighting);
    presence->setVisible(!fighting);
    const float strip = fighting ? 0.f : (shortWindow ? 32.f : 42.f);
    const float headerY = bottom + h - (fighting ? 17 : strip / 2);
    float right = left + w - (canLeave ? 82 : 0);
    settings->setPosition(Vec2(right - 18, headerY));
    presence->setPosition(Vec2(right - 53, headerY));
    right -= 74;
    const float brandScale = std::min(1.f, (right - left) / 240.f);
    float brandX = left;
    auto placeBrand = [&](Sprite* sprite, float width) {
        if (!sprite)
            return;
        sprite->setVisible(!fighting);
        const auto size = sprite->getContentSize();
        sprite->setScale(std::min(width * brandScale / size.width, strip * .8f / size.height));
        sprite->setPosition(Vec2(brandX, headerY));
        brandX += width * brandScale + 4;
    };
    placeBrand(emblem, 22);
    placeBrand(wordmark, 94);
    brandHit->setVisible(!fighting);
    brandHit->setAnchorPoint(Vec2(0, .5f));
    brandHit->setContentSize(Size(std::max(0.f, brandX - left - 4), strip));
    brandHit->setPosition(Vec2(left, headerY));
    mode->setVisible(!fighting);
    if (!fighting)
        textAt(mode, "RAID · WITH A HOST", brandX, headerY - strip / 2, right - brandX, strip, gold, true);
    const bool board = data["scoreboard"].GetBool();
    const bool outcome = stage == "end" && !board;
    const bool resultsLayout = board || outcome;
    const bool split = resultsLayout && shortWindow;
    const bool paneChanged = split != splitBoard;
    splitBoard = split;
    resultsSide->setVisible(split);
    title->setVisible(!resultsLayout && !fighting);
    subtitle->setVisible(!resultsLayout && !fighting);
    const float head = resultsLayout ? strip : strip + 36 * font + (sub.empty() ? 0 : 18 * font);
    if (!fighting) {
        textAt(title, data["title"].GetString(), left, bottom + h - strip - 32 * font, w, 32 * font, gold,
               stage == "lobby");
        textAt(subtitle, sub, left, bottom + h - head, w, 20 * font, muted, stage == "lobby");
    }
    const Size viewport(w, fighting ? h : std::max(1.f, h - head - 4));
    const float sideWidth = split ? std::min(380.f, w * .34f) : 0;
    const float mainWidth = split ? w - 12 - sideWidth : (resultsLayout ? std::min(640.f, w) : w);
    const float padding = board ? (shortWindow ? 10.f : 16.f) : 0;
    // Keep the content inset, but let card shadows draw into the fight's outer padding.
    const float shadowGutter = fighting ? padX : 0;
    area->setPosition(Vec2(left - shadowGutter + (resultsLayout && !split ? (w - mainWidth) / 2 : 0), bottom));
    resultsSide->setPosition(Vec2(left + mainWidth + 12, bottom));
    const float colWidth = wide ? (w - 14) / 2 : w;
    const bool wideFight = fighting && wide;
    const float playerWidth = wideFight ? std::min(460.f, safeW * (shortWindow ? .5f : .46f)) : w;
    const float fieldWidth = wideFight ? w - playerWidth - 16 : w;
    const float headerHeight = 18 * font;
    float used[] = {fighting ? headerHeight + 8 : padding, padding};
    std::vector<Row> rows;
    int firstBottom = -1, beltRow = -1;
    for (const auto& group : data["groups"].GetArray()) {
        int col = (resultsLayout ? split : wide) ? group["side"].GetInt() : 0;
        std::string style = group["style"].GetString();
        float rh = rowHeight(style, shortWindow, font);
        if (style == "monsters" && wide)
            rh = std::max(48.f, viewport.height - used[0]);
        if (style == "line") {
            const auto& c = group["cells"][0];
            if (c["detail"].GetStringLength() || c["text"].GetStringLength() > 42)
                rh += 18 * font;
        }
        float heading = group["heading"].GetStringLength() ? 18 * font : 0;
        const std::string id = group["id"].GetString();
        if (id == "belt")
            heading = 0; // Inline in portrait, hidden on short windows.
        if (style == "outcome")
            rh = (shortWindow ? 36 : 72) + (shortWindow ? 32 : 48) * font;
        if (style == "message")
            rh = RaidMessagePanel::heightFor(font);
        if (board) {
            if (style == "scoreRow")
                rh = id == "stats" ? 18 * font : (shortWindow ? 28 : 36) * font;
            if (style == "boardTitle")
                rh = (shortWindow ? 37 : 50) * font;
            if (style == "victory")
                rh = (shortWindow ? 32 : 48) * font;
            if (id == "whole")
                rh = 16 * font;
        }
        float width = wideFight ? (col ? playerWidth : fieldWidth) : colWidth;
        float x = wideFight ? (col ? fieldWidth + 16 : 0) : col * (colWidth + 14);
        float top = used[col];
        int gridRows = 1;
        if (fighting && id == "hand") {
            x += 5;
            width -= 10; // Leave room for the gem outside the first card.
        }
        if (wideFight && col) {
            if (id != "message" && id != "party" && firstBottom < 0)
                firstBottom = static_cast<int>(rows.size());
            if (id == "hand") {
                rh = (shortWindow ? 100.f : (safeH < 720 ? 116.f : 140.f));
                top += 6;
            } else if (id == "party" && !shortWindow) {
                gridRows = (group["cells"].Size() + 1) / 2;
            } else if (id == "belt" && shortWindow) {
                beltRow = static_cast<int>(rows.size());
                const int slots = group["cells"].Size();
                width = std::min(width * .55f, slots * 32.f + (slots - 1) * 6.f + 6);
            } else if (id == "you" && beltRow >= 0) {
                auto& belt = rows[beltRow];
                top = belt.top;
                belt.top += std::max(0.f, (rh - belt.height) / 2);
                x += belt.width + 8;
                width -= belt.width + 8;
            }
        }
        if (resultsLayout) {
            width = (col == 0 ? mainWidth : sideWidth) - 2 * padding;
            x = padding;
        }
        rows.push_back({&group, x + shadowGutter, width, top, rh, heading, split ? col : 0});
        const float gap = wideFight ? 8 : (shortWindow ? 5 : 8);
        used[col] = std::max(used[col], top + rh * gridRows + 6 * (gridRows - 1) + heading + gap +
                                        (wideFight && id == "hand" ? 4 : 0));
    }
    if (wideFight) {
        // The two columns share a scroll surface so cards and potions can cross the gutter.
        used[0] -= 8;
        used[1] -= 8;
        if (firstBottom >= 0) {
            const float spacer = std::max(0.f, viewport.height - used[1]);
            for (size_t i = firstBottom; i < rows.size(); ++i)
                if ((*rows[i].data)["side"].GetInt() == 1) rows[i].top += spacer;
            used[1] += spacer;
        }
    } else if (fighting) {
        const float total = used[0];
        if (total < viewport.height) {
            // The SwiftUI monster panel takes the remaining height above the hand and
            // belt.
            const float extra = viewport.height - total;
            bool belowMonsters = false;
            for (auto& row : rows) {
                if (belowMonsters)
                    row.top += extra;
                if (std::string((*row.data)["id"].GetString()) == "monsters") {
                    row.height += extra;
                    belowMonsters = true;
                }
            }
            if (belowMonsters)
                used[0] += extra;
        } else if (total > viewport.height) {
            const float scale = std::max(.77f, (viewport.height - headerHeight) / (total - headerHeight));
            for (auto& row : rows) {
                row.top = headerHeight + (row.top - headerHeight) * scale;
                row.height *= scale;
                row.heading *= scale;
            }
            used[0] = headerHeight + (used[0] - headerHeight) * scale;
        }
    }
    placeScroll(area, Size(mainWidth + 2 * shadowGutter, viewport.height),
                (split ? used[0] : std::max(used[0], used[1])) + padding, changed || paneChanged);
    if (split)
        placeScroll(resultsSide, Size(sideWidth, viewport.height), used[1] + padding, changed || paneChanged);
    fightHeader->setVisible(fighting);
    if (fighting) {
        fightHeader->setContentSize(Size(fieldWidth, headerHeight));
        fightHeader->setPosition(Vec2(shadowGutter, area->getInnerContainerSize().height - headerHeight));
        fightHeader->apply(data, fieldWidth, uptimeMs(), stillFeedback);
    }
    for (int i = 0; i < 2; ++i) {
        auto ink = resultsPanels[i];
        ink->clear();
        if (!board || (i == 1 && !split))
            continue;
        auto scroll = i == 0 ? area : resultsSide;
        const auto size = scroll->getInnerContainerSize();
        const float height = used[i] + padding;
        roundedPanel(ink, Rect(1, size.height - height + 1, size.width - 2, height - 2), 12, panel,
                     Color4F(.72f, .56f, .20f, 1));
    }
    std::set<std::string> seen, named;
    std::vector<std::pair<std::string, int>> monsterChanges;
    waiting = nullptr;
    // The client numbers hits across rooms. A late snapshot may still contain a hit from the last fight.
    if (stage == "lobby")
        lastPop = -1;
    if (monsterScene)
        monsterScene->setVisible(false);
    if (messagePanel && (changed || resized))
        messagePanel->cancelPress();
    if (messagePanel)
        messagePanel->setVisible(false);
    if (history)
        history->setVisible(false);
    if (catchBar)
        catchBar->setVisible(false);
    for (const auto& row : rows) {
        const auto& group = *row.data;
        const std::string id = group["id"].GetString(), style = group["style"].GetString();
        const std::string heading = group["heading"].GetString();
        auto body = (row.pane ? resultsSide : area)->getInnerContainer();
        float x = row.x, y = body->getContentSize().height - row.top;
        const bool belt = style == "belt";
        const float beltLabel = belt && !shortWindow ? std::min(38.f * font, row.width * .22f) : 0;
        if (!heading.empty() && (!belt || beltLabel > 0)) {
            auto& lab = headings[id];
            if (!lab)
                lab = label(body, 12);
            attachTo(lab, body);
            const float labelHeight = belt ? row.height : row.heading;
            textAt(lab, heading, x, y - labelHeight, belt ? beltLabel : row.width, labelHeight, muted, true);
            named.insert(id);
        }
        y -= row.heading + row.height;
        if (style == "message") {
            if (!messagePanel) {
                messagePanel = RaidMessagePanel::create();
                body->addChild(messagePanel);
            }
            messagePanel->setPosition(Vec2(x, y));
            messagePanel->setVisible(true);
            messagePanel->apply(group["cells"], Size(row.width, row.height), density, font,
                                data["observed"].GetInt64(), context, reduced,
                                [this](const std::string& action) { send(action); });
            continue;
        }
        if (id == "monsters") {
            if (!monsterScene) {
                monsterScene = ui::Layout::create();
                monsterScene->setClippingEnabled(true);
                monsterScene->setTouchEnabled(false);
                // SwiftUI's RoomBackdropView shades the floor from mid-height down to 55% black.
                floorShade = LayerGradient::create(Color4B(0, 0, 0, 0), Color4B(0, 0, 0, 140), Vec2(0, -1));
                monsterScene->addChild(floorShade, 1);
                body->addChild(monsterScene, -1);
            }
            monsterScene->setContentSize(Size(row.width, row.height));
            monsterScene->setPosition(Vec2(x, y));
            monsterScene->setVisible(true);
            const std::string path = data["backdrop"].GetString();
            if (path != landscapePath) {
                if (landscape)
                    landscape->removeFromParent();
                landscape = path.empty() ? nullptr : Sprite::create(path);
                if (landscape) {
                    landscape->getTexture()->setAliasTexParameters();
                    monsterScene->addChild(landscape);
                }
                landscapePath = path;
            }
            floorShade->setVisible(landscape != nullptr);
            floorShade->setContentSize(Size(row.width, row.height / 2));
            if (landscape) {
                const auto size = landscape->getContentSize();
                landscape->setScale(std::max(row.width / size.width, row.height / size.height));
                landscape->setPosition(Vec2(row.width / 2, row.height / 2));
            }
        }
        const auto& cells = group["cells"];
        const int count = static_cast<int>(cells.Size());
        int columns = id == "heroes" ? std::max(3, count) : count;
        const bool partyGrid = wideFight && !shortWindow && id == "party";
        if (partyGrid) columns = 2;
        const bool monsterRow = style == "monsters";
        const float gap = style == "scoreRow" ? 0 : (monsterRow || (wideFight && style == "cards") ? 8 : (belt || style == "party" ? 6 : 5));
        float weights = std::max(1, columns);
        if (monsterRow && count > 1) {
            for (const auto& monster : cells.GetArray())
                if (monster["boss"].GetBool()) weights += .4f;
        }
        const float defaultWidth = std::max(1.f, (row.width - (columns - 1) * gap) / weights);
        float monsterX = x;
        const float firstY = y;
        for (int i = 0; i < count; ++i) {
            const auto& c = cells[i];
            float width = defaultWidth, cellX = x + i * (width + gap);
            if (partyGrid) {
                cellX = x + (i % columns) * (width + gap);
                y = firstY - (i / columns) * (row.height + 6);
            }
            if (monsterRow) {
                if (count > 1 && c["boss"].GetBool()) width *= 1.4f;
                cellX = monsterX;
                monsterX += width + gap;
            }
            if (outcome && id == "leave") {
                width = std::min(110.f, width);
                cellX = x + (row.width - width) / 2;
            } else if (belt) {
                width = clampf((row.width - beltLabel - (columns - 1) * gap) / columns, 1.f,
                               shortWindow ? 32.f : 40.f);
                cellX = x + beltLabel + i * (width + gap);
            } else if (style == "cards") {
                width = std::min(132.f, width);
                cellX = x + (row.width - columns * width - (columns - 1) * gap) / 2 + i * (width + gap);
            }
            if (style == "scoreRow") {
                const float stat = std::min(shortWindow ? 50.f : 56.f, row.width * .19f);
                const float ready = count == 5 ? std::min(26.f, row.width * .09f) : 0;
                const float hero = row.width - 2.8f * stat - ready;
                const float widths[] = {hero, stat, stat, .8f * stat, ready};
                cellX = x;
                for (int col = 0; col < i; ++col)
                    cellX += widths[col];
                width = widths[i];
            }
            const bool card = style == "cards";
            const std::string key =
                id + "/" + (card ? std::string(c["action"].GetString()) : std::to_string(i));
            seen.insert(key);
            auto& t = tiles[key];
            const bool added = !t.hit;
            if (added) {
                t.hit = RaidButton::create();
                t.hit->ignoreContentAdaptWithSize(false);
                t.hit->setAnchorPoint(Vec2::ZERO);
                body->addChild(t.hit);
                if (style == "party" || style == "monsters") {
                    t.badges = RaidBadges::create();
                    t.hit->addChild(t.badges, 4);
                }
                if (card) {
                    t.face = PlayingCard::create();
                    t.hit->addChild(t.face);
                    t.hit->setCascadeOpacityEnabled(true);
                } else {
                    t.ink = DrawNode::create();
                    t.hit->addChild(t.ink, 1);
                    t.name = label(
                        t.hit,
                        style == "monsters" || style == "party" ? 11 : style == "outcome"
                            ? 40
                            : (style == "victory" ? 30 : (style == "scoreRow" || style == "metrics" ? 13 : 15)));
                    if (t.badges)
                        t.name->enableWrap(false);
                    t.detail = label(t.hit, style == "monsters" ? 10 : (style == "party" ? 9 : 12));
                }
                t.hit->addTouchEventListener(
                    [this, key](Ref*, ui::Widget::TouchEventType e) { touch(key, e); });
            }
            attachTo(t.hit, body);
            t.action = c["action"].GetString();
            t.enabled = c["enabled"].GetBool();
            const bool picked = c["picked"].GetBool();
            std::string description = c["text"].GetString();
            const auto& spoken = c.HasMember("accessibility") ? c["accessibility"] : c["detail"];
            if (spoken.GetStringLength())
                description += std::string(", ") + spoken.GetString();
            if (style == "cards")
                description += ", cost " + std::to_string(c["cost"].GetInt());
            t.description = description;
            const auto action = t.action;
            sceneaccess::control(t.hit, context + "/" + key + "/" + action, description,
                                 action.empty() ? sceneaccess::Action{}
                                                : sceneaccess::Action([this, action] { send(action); }),
                                 action.empty() || t.enabled, picked);
            t.hit->setContentSize(Size(width, row.height));
            // Game sound: a card dealt into the hand on screen (not a whole new room's hand).
            if (added && card && !changed && !resized) SoundPlayer::shared().cue("ui.card.draw");
            if (added && card && !changed && !resized && !reduced) {
                t.hit->setCascadeOpacityEnabled(true);
                t.hit->setOpacity(0);
                t.hit->runAction(FadeIn::create(rrfx::handSeconds));
            }
            t.card = card;
            t.picked = picked;
            t.home = Vec2(cellX, y);
            const bool immediate = added || changed || resized || reduced;
            t.handX.target(cellX, !card || immediate ? 0 : rrfx::handSeconds);
            t.lift.target(card && (picked || (pressed == key && dragging)) ? 1 : 0,
                          immediate ? 0 : rrfx::liftSeconds);
            placeCard(t);
            t.hit->setPropagateTouchEvents(
                !(starts(t.action, "card/") || starts(t.action, "potion/") || starts(t.action, "catch/")));
            t.hit->setTouchEnabled(!t.action.empty() && t.enabled);
            if (card) {
                t.cost = c["cost"].GetInt();
                const auto& border = c["borders"];
                const PlayingCardContent content{c["text"].GetString(), c["detail"].GetString(), c["image"].GetString(),
                    c["frame"].GetString(), c["tag"].GetString(), t.cost, c["banner"].GetInt(),
                    border[0].GetInt(), border[1].GetInt(), border[2].GetInt(), border[3].GetInt()};
                t.face->layout(content, c.HasMember("hintColor") ? c["hintColor"].GetInt() : -1,
                               Size(width, row.height), density, font, shortWindow);
                continue;
            }
            std::string frame = c["frame"].GetString();
            if (style == "heroes" || style == "connection")
                frame = "ui/hero_card_frame.png";
            if (style == "party")
                frame = "ui/you_card_frame.png";
            if (style == "button" || belt)
                frame = "ui/button_frame.png";
            if (frame != t.framePath) {
                if (t.frame)
                    t.frame->removeFromParent();
                t.frame = nullptr;
                if (!frame.empty()) {
                    Rect caps = style == "button" || belt
                                    ? Rect(28, 24, 249, 77)
                                    : Rect(42, 51, 108, 158);
                    if (style == "party")
                        caps = Rect(26, 23, 324, 122);
                    t.frame = ui::Scale9Sprite::create(caps, frame);
                    if (t.frame)
                        t.hit->addChild(t.frame);
                }
                t.framePath = frame;
            }
            if (t.frame) {
                const float scale = belt ? .3f : .36f;
                t.frame->setOpacity(belt && !t.enabled ? 102 : 255);
                t.frame->setScale(scale);
                t.frame->setContentSize(Size(width / scale, row.height / scale));
                t.frame->setPosition(Vec2(width / 2, row.height / 2));
            }
            t.ink->clear();
            if (t.badges)
                t.badges->prepare(density, font);
            if (style != "monsters" && style != "line" && !resultsLayout && !t.frame)
                t.ink->drawSolidRect(Vec2::ZERO, Vec2(width, row.height), panel);
            if (picked && style != "metrics" && style != "scoreRow" && style != "party")
                t.ink->drawRect(Vec2(1, 1), Vec2(width - 1, row.height - 1), Color4F(gold));
            const std::string art = c["image"].GetString();
            if (t.art != art) {
                if (t.animated) {
                    t.animated->removeFromParent();
                    t.animated = nullptr;
                }
                if (t.image)
                    t.image->removeFromParent();
                t.image = art.empty() ? nullptr : Sprite::create(art);
                if (t.image) {
                    t.image->getTexture()->setAliasTexParameters();
                    t.hit->addChild(t.image, 2);
                }
                if (style == "monsters") {
                    t.animated = RaidMonsterSprite::create(c["artId"].GetInt(), t.image);
                    if (t.animated)
                        t.hit->addChild(t.animated, 2);
                }
                t.art = art;
            }
            float top = row.height - 3;
            if (t.image) {
                const float room = std::max(10.f, row.height - 37 * font);
                const auto size = t.image->getContentSize();
                t.image->setScale(std::min((width - 8) / size.width, room / size.height));
                t.image->setPosition(Vec2(width / 2, top - room / 2));
                top -= room;
            }
            const bool connection = style == "connection";
            const bool line = style == "line" || connection;
            const bool hasDetail = c["detail"].GetStringLength() != 0;
            float baseY = connection ? 122 : (c["meter"].GetDouble() >= 0 ? 6 : 2);
            float detailH =
                hasDetail ? std::max(10.f, (top - baseY) * (style == "choices" ? .65f : .48f)) : 0;
            const auto color =
                !t.enabled ? muted
                           : (picked || style == "button" || style == "choices" || connection ? gold : paper);
            std::string cellText = c["text"].GetString();
            if (id == "wait") {
                waiting = t.name;
                cellText += std::string(reduced ? 3 : int(elapsed * 2) % 4, '.');
            }
            if (!t.badges && style != "scoreRow") {
                textAt(t.name, cellText, 4, baseY + detailH, width - 8, std::max(8.f, top - baseY - detailH),
                       color, line);
                textAt(t.detail, c["detail"].GetString(), 4, baseY, width - 8, std::max(1.f, detailH), muted, line);
            }
            const float fraction = static_cast<float>(c["meter"].GetDouble());
            if (style == "monsters") {
                const int percent = std::lround(fraction * 100.f);
                if (t.monsterPercent >= 0 && t.monsterPercent != percent)
                    monsterChanges.emplace_back(key, percent - t.monsterPercent);
                t.monsterPercent = percent;
            }
            if (fraction >= 0) {
                if (!t.hpBar) {
                    t.hpBar = DrawNode::create();
                    t.hit->addChild(t.hpBar, 2);
                }
                t.hpBar->setPosition(Vec2(
                    4, style == "monsters" ? row.height - std::min(36 * font, row.height * .38f) - 4 : 1));
                t.hpBar->setContentSize(Size(std::max(0.f, width - 8), 4));
                t.hpBar->setColor(style == "monsters" ? Color3B(red) : Color3B(green));
                t.hp.target(std::min(1.f, fraction), immediate ? 0 : rrfx::healthSeconds);
                t.hpBar->setVisible(true);
                paintHp(t);
            } else if (t.hpBar)
                t.hpBar->setVisible(false);
            if (style == "monsters") {
                const bool boss = c["boss"].GetBool();
                const int statusRows = count > 1 && !wide ? 2 : 1;
                const float unit = std::min(font, (row.height - 22) / (30 + 13 * statusRows));
                const float strip = (30 + 13 * statusRows) * unit;
                roundedPanel(t.ink, Rect(3, row.height - strip - 2, width - 6, strip), 4,
                             Color4F(0, 0, 0, .4f), Color4F(0, 0, 0, 0), 0);
                const bool armed = c["armed"].GetBool();
                if (t.enabled && (armed || c["ability"].GetInt() != 0))
                    roundedPanel(t.ink, Rect(1.5f, 1.5f, width - 3, row.height - 3), 10,
                                 Color4F(0, 0, 0, 0), armed ? Color4F(gold) : Color4F(1, .48f, .27f, 1), 1.5f);
                const Color3B artTint = c["frozen"].GetBool() ? Color3B(166, 224, 255) : Color3B::WHITE;
                const std::string element = c["glow"].GetString();
                const Size artSize(width - 6, std::max(1.f, row.height - strip - 5));
                Rect artBox(3, 0, artSize.width, artSize.height);
                t.numberLane = t.secondNumberLane = Rect::ZERO;
                if (c.HasMember("separateHitNumbers") && c["separateHitNumbers"].GetBool())
                    artBox = placeOffice(artBox, landscape, t.animated, font, t.numberLane, t.secondNumberLane);
                if (t.enabled && !element.empty()) {
                    const auto color = raidElementColor(element);
                    if (!t.halo) {
                        t.halo = LayerRadialGradient::create();
                        t.hit->addChild(t.halo, 1);
                    }
                    t.halo->setStartColor(Color4B(color.r, color.g, color.b, 115));
                    t.halo->setEndColor(Color4B(color.r, color.g, color.b, 0));
                    t.halo->setContentSize(artBox.size);
                    t.halo->setRadius(std::min(artBox.size.width, artBox.size.height) / 2);
                    t.halo->setCenter(Vec2(artBox.size) * .5f);
                    t.halo->setPosition(artBox.origin);
                    t.halo->setVisible(true);
                } else if (t.halo) {
                    t.halo->setVisible(false);
                }
                if (t.animated) {
                    t.animated->setContentSize(artBox.size);
                    t.animated->setCascadeColorEnabled(true);
                    t.animated->setCascadeOpacityEnabled(true);
                    t.animated->setColor(artTint);
                    t.animated->setOpacity(t.enabled ? 255 : 77);
                    t.animated->setPosition(artBox.origin);
                    t.animated->observe(c["ability"].GetInt(), c["left"].GetInt(), c["windup"].GetInt(),
                                        c["frozen"].GetBool(), data["observed"].GetInt64(),
                                        data.HasMember("stillMonsterArt") && data["stillMonsterArt"].GetBool());
                }
                if (t.image) {
                    const auto size = t.image->getContentSize();
                    t.image->setScale(std::min(artBox.size.width / size.width, artBox.size.height / size.height));
                    t.image->setColor(artTint);
                    t.image->setOpacity(t.enabled ? 255 : 77);
                    t.image->setPosition(Vec2(artBox.getMidX(), artBox.getMinY() + size.height * t.image->getScale() / 2));
                }
                if (cellText != t.measuredTitle) {
                    t.measuredTitle = cellText;
                    t.name->setDimensions(0, 0);
                    t.name->setString(cellText);
                    t.titleWidth = t.name->getContentSize().width / density;
                }
                const Rect topLine(7, row.height - 2 - 18 * unit, width - 14, 16 * unit);
                const auto nameLine = t.badges->monsterTitle(topLine, t.titleWidth, boss);
                // A long boss name shares a fixed header with its crown on a compact cover.
                t.name->enableWrap(nameLine.size.width < .64f * t.titleWidth);
                textAt(t.name, cellText, nameLine.origin.x, nameLine.origin.y, nameLine.size.width,
                       nameLine.size.height, !t.enabled ? muted : (boss ? gold : paper));
                const float barY = topLine.getMinY() - 8 * unit;
                t.hpBar->setPosition(Vec2(7, barY));
                t.hpBar->setContentSize(Size(std::max(1.f, width - 14), 6 * unit));
                t.barEdge = raidMonsterColor(c["index"].GetInt());
                paintHp(t);
                const auto& status = t.badges->monsterStatus(t.detail, c["detail"].GetString(), width - 10, statusRows);
                textAt(t.detail, status, 5, row.height - strip, width - 10,
                       13 * statusRows * unit, raidElementColor(c["statusElement"].GetString()));
            }
            if (style == "death") {
                roundedPanel(t.ink, Rect(1, 1, width - 2, row.height - 2), 12, panel, red);
                const float icon = std::min(40.f, row.height / 2);
                drawDefeatSkull(t.ink, Vec2(width / 2 - icon - 22, row.height - icon - 3), icon);
                textAt(t.name, cellText, width / 2 - 20, row.height - icon - 3, 84, icon, Color4B(red));
                textAt(t.detail, c["detail"].GetString(), 12, 4, width - 24, row.height - icon - 8, paper);
            }
            if (style == "outcome") {
                const float icon = shortWindow ? 36 : 72;
                const Vec2 origin((width - icon) / 2, row.height - icon);
                if (c["defeat"].GetBool())
                    drawDefeatSkull(t.ink, origin, icon);
                else if (c["victory"].GetBool())
                    drawRaidCrown(t.ink, origin, icon);
                textAt(t.name, cellText, 0, 0, width, row.height - icon,
                       c["defeat"].GetBool() ? Color4B(red) : gold);
            } else if (outcome && style == "line") {
                const bool highlighted = id == "score" || id == "bossDefeated";
                textAt(t.name, cellText, 4, baseY + detailH, width - 8, top - baseY - detailH,
                       highlighted ? gold : (id == "roomsCleared" ? paper : muted));
            }
            if (belt) {
                t.name->setString(""); // The slot's accessible label includes the potion name.
                if (c.HasMember("potion")) {
                    const float u = std::min({3.f, width / 8, row.height / 8});
                    const Vec2 origin(width / 2 - 3 * u, row.height / 2 - 3 * u);
                    Color4F liquid = c["potion"].GetInt() == 601 ? red : Color4F(gold);
                    liquid.a = t.enabled ? 1.f : .4f;
                    t.ink->drawSolidRect(origin + Vec2(.5f * u, 0), origin + Vec2(5.5f * u, 3.5f * u),
                                         liquid);
                    t.ink->drawSolidRect(origin + Vec2(2 * u, 3.5f * u), origin + Vec2(4 * u, 5 * u), liquid);
                    t.ink->drawSolidRect(origin + Vec2(2 * u, 5 * u), origin + Vec2(4 * u, 6 * u),
                                         Color4F(1, 1, 1, liquid.a));
                }
            }
            if (style == "party") {
                const bool you = c.HasMember("power");
                const float pad = std::min(10.f, width * .06f);
                const bool full = !you && (wide ? safeH >= 720 && count <= 2 : safeH >= 770);
                const float side = full ? std::min({42.f * font, width - 2 * pad, row.height * .43f})
                                        : std::min({(you ? 38.f : 26.f) * font, row.height - 2 * pad, width * .30f});
                const Rect portrait(full ? (width - side) / 2 : pad,
                                    full ? row.height - side - 5 : (row.height - side) / 2, side, side);
                if (t.image) {
                    const auto size = t.image->getContentSize();
                    t.image->setScale(side / std::max(size.width, size.height));
                    t.image->setPosition(Vec2(portrait.getMidX(), portrait.getMidY()));
                }
                const float tx = full ? pad : pad + side + 5;
                const float span = std::max(1.f, width - tx - pad);
                const float line = full ? std::max(5.f, (portrait.getMinY() - pad) / 3)
                                        : (row.height - 2 * pad) / (you ? 3 : 2);
                const float hpY = pad + (you ? line : 0);
                const Rect header(tx, full ? portrait.getMinY() - line : row.height - pad - line, span, line);
                const std::string heroTitle = you ? c["youTitle"].GetString() : cellText;
                if (t.measuredTitle != heroTitle) {
                    t.measuredTitle = heroTitle;
                    t.name->setDimensions(0, 0);
                    t.name->setString(heroTitle);
                    t.titleWidth = t.name->getContentSize().width / density;
                }
                const auto titleLine = t.badges->heroTitle(c, header, portrait, Size(width, row.height),
                                                           t.titleWidth, full, stillFeedback);
                textAt(t.name, heroTitle, titleLine.origin.x, titleLine.origin.y,
                       titleLine.size.width, titleLine.size.height, seatColors[c["slot"].GetInt() % 4], !full);
                textAt(t.detail, c["detail"].GetString(), tx, hpY + 4, span, std::max(4.f, line - 3),
                       c["down"].GetBool() ? Color4B(255, 122, 69, 255) : paper, !full);
                if (!you && full) {
                    if (!t.tag) t.tag = label(t.hit, 8);
                    textAt(t.tag, c["className"].GetString(), tx, portrait.getMinY() - 2 * line, span, line, muted);
                    t.tag->setVisible(true);
                } else if (!you && t.tag) {
                    t.tag->setVisible(false);
                }
                if (c["armed"].GetBool()) {
                    const Rect border(1, 1, width - 2, row.height - 2);
                    if (you) {
                        for (float x = 1; x < width - 1; x += 8) {
                            for (float y : {1.f, row.height - 1})
                                t.ink->drawSegment(Vec2(x, y), Vec2(std::min(x + 5, width - 1), y), 1, green);
                        }
                        for (float y = 1; y < row.height - 1; y += 8) {
                            for (float x : {1.f, width - 1})
                                t.ink->drawSegment(Vec2(x, y), Vec2(x, std::min(y + 5, row.height - 1)), 1, green);
                        }
                    } else {
                        roundedPanel(t.ink, border, 10, Color4F(0, 0, 0, 0), Color4F(gold), 1.5f);
                    }
                }
                if (t.hpBar) {
                    t.hpBar->setPosition(Vec2(tx, hpY));
                    t.hpBar->setContentSize(Size(span, 4));
                    paintHp(t);
                }
                if (you) {
                    if (!t.tag)
                        t.tag = label(t.hit, 10);
                    const float labelWidth = span * .36f;
                    powerName = c["resource"].GetString();
                    powerTextBox = Rect(tx, pad, labelWidth, line);
                    if (!powerMeter) {
                        powerMeter = DrawNode::create();
                        t.hit->addChild(powerMeter, 2);
                    }
                    powerMeter->setPosition(Vec2(tx + labelWidth, pad + line * .25f));
                    powerMeter->setContentSize(Size(span - labelWidth, line * .5f));
                    const int rgb = c["powerColor"].GetInt();
                    powerMeter->setColor(Color3B((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255));
                }
            }
            if (style == "scoreRow") {
                const bool player = cells[0].HasMember("slot");
                const auto tint = player ? seatColors[cells[0]["slot"].GetUint() % 4] : muted;
                if (player && i == 0) {
                    const bool mine = cells[0]["mine"].GetBool();
                    Color4F fill = mine ? Color4F(tint) : Color4F::BLACK;
                    fill.a = .18f;
                    roundedPanel(t.ink, Rect(1, 1, row.width - 2, row.height - 2), 6, fill,
                                 mine ? Color4F(tint) : fill);
                }
                float tx = 3;
                if (t.image) {
                    const float side = std::min(row.height - 5, width * .3f);
                    const auto size = t.image->getContentSize();
                    t.image->setScale(side / std::max(size.width, size.height));
                    t.image->setPosition(Vec2(4 + side / 2, row.height / 2));
                    tx += side + 4;
                }
                const bool ready = count == 5 && i == 4;
                if (player && i >= 1 && i <= 3) {
                    scoreStat(t.name, t.ink, cellText, Size(width, row.height), picked, shortWindow, density, font);
                } else if (player && ready && c.HasMember("continued") && c["continued"].GetBool()) {
                    // Kinbrava Pixel has no checkmark glyph. Draw it at the score row's scale.
                    t.name->setString("");
                    const Vec2 center(width / 2, row.height / 2);
                    const float k = std::min(width, row.height) / 20;
                    const Vec2 elbow = center + Vec2(-k, -3 * k);
                    t.ink->drawSegment(center + Vec2(-5 * k, k), elbow, k, green);
                    t.ink->drawSegment(elbow, center + Vec2(6 * k, 5 * k), k, green);
                } else {
                    textAt(t.name, cellText, tx, 0, width - tx - 2, row.height,
                           !player ? muted : (i == 0 ? tint : paper), i == 0);
                    if (!player && i >= 1 && i <= 3)
                        t.name->setAlignment(TextHAlignment::RIGHT, TextVAlignment::CENTER);
                }
            }
            if (style == "victory") {
                t.name->setDimensions(0, 0);
                t.name->setTextColor(gold);
                const float side = std::min(row.height, (shortWindow ? 30.f : 44.f) * font);
                const float gap = 10 * font;
                const float natural = t.name->getContentSize().width;
                const float scale = std::min((shortWindow ? 28.f : 40.f) / (30 * density),
                                             std::max(1.f, width - side - gap) / std::max(1.f, natural));
                t.name->setScale(scale);
                const float textWidth = natural * scale;
                const float left = (width - textWidth - side - gap) / 2;
                drawRaidCrown(t.ink, Vec2(left, (row.height - side) / 2), side);
                t.name->setPosition(Vec2(left + side + gap + textWidth / 2, row.height / 2));
            }
            if (style == "boardTitle" || (board && style == "line")) {
                textAt(t.name, cellText, 3, baseY + detailH, width - 6, top - baseY - detailH,
                       style == "boardTitle" ? (data["finalBoard"].GetBool() ? paper : gold) : muted);
                textAt(t.detail, c["detail"].GetString(), 3, baseY, width - 6, detailH,
                       id == "summary" ? gold : paper);
            }
            if (style == "metrics" && t.image) {
                const float size = std::min(row.height * .66f, width * .26f);
                t.image->setScale(
                    size / std::max(t.image->getContentSize().width, t.image->getContentSize().height));
                t.image->setPosition(Vec2(size / 2 + 3, row.height / 2));
                textAt(t.name, cellText, size + 5, hasDetail ? row.height * .43f : 0, width - size - 7,
                       hasDetail ? row.height * .55f : row.height, paper, true);
                textAt(t.detail, c["detail"].GetString(), size + 5, 0, width - size - 7, row.height * .43f,
                       muted, true);
            }
            if (style == "metrics" && picked)
                drawStar(t.ink, Vec2(width * .19f, row.height / 2), std::min(7.f, width * .11f));
            if (c.HasMember("qr")) {
                const float available = std::min({shortWindow ? 132.f : 176.f, width - 10,
                                                  row.height - 40 * font});
                const float size = drawPrizeQr(t.ink, c["qr"], Vec2(width / 2, row.height / 2), available, density);
                const float y = (row.height - size) / 2;
                textAt(t.name, cellText, 4, y + size, width - 8, y, gold);
                textAt(t.detail, c["detail"].GetString(), 4, 0, width - 8, y, paper);
            }
            if (connection) {
                if (!history) {
                    history = DrawNode::create(2);
                    body->addChild(history, 2);
                }
                history->setVisible(true);
                history->clear();
                history->setPosition(Vec2(x + 16, y + 10));
                float gw = std::max(1.f, width - 32);
                history->drawSolidRect(Vec2::ZERO, Vec2(gw, 104), Color4F(0, 0, 0, .6f));
                drawRttGraph(history, data["history"], gw, 104, Color4F(gold), Color4F(muted));
            }
            if (id == "catch") {
                if (!catchBar) {
                    catchBar = DrawNode::create();
                    body->addChild(catchBar, 3);
                }
                catchBar->setPosition(Vec2(x + 5, y + 4));
                catchBar->setContentSize(Size(width - 10, 5));
                catchBar->setVisible(true);
            }
        }
    }
    for (auto it = tiles.begin(); it != tiles.end();) {
        if (seen.count(it->first)) {
            ++it;
            continue;
        }
        if (pressed == it->first)
            cancelGesture();
        if (it->first == "you/0") powerMeter = nullptr;
        auto outgoing = it->second.hit;
        if (it->second.card && !changed && !resized && !reduced) {
            outgoing->setTouchEnabled(false);
            sceneaccess::control(outgoing, "outgoing", "", {});
            outgoing->setName("outgoing-card");
            outgoing->setLocalZOrder(0);
            outgoing->setCascadeOpacityEnabled(true);
            outgoing->stopAllActions();
            outgoing->runAction(
                Sequence::create(FadeOut::create(rrfx::handSeconds), RemoveSelf::create(), nullptr));
        } else
            outgoing->removeFromParent();
        it = tiles.erase(it);
    }
    if (fighting) presentPower(uptimeMs(), true);
    for (auto it = headings.begin(); it != headings.end();) {
        if (named.count(it->first)) {
            ++it;
            continue;
        }
        it->second->removeFromParent();
        it = headings.erase(it);
    }
    for (const auto& pop : data["pops"].GetArray()) {
        int seq = pop["id"].GetInt();
        if (seq <= lastPop)
            continue;
        lastPop = seq;
        const std::string target = pop["target"].GetString();
        for (auto& entry : tiles) {
            if (entry.second.action != target)
                continue;
            const std::string kind = pop["kind"].GetString();
            const auto at = pop["at"].GetInt64();
            if (kind == "DAMAGE")
                entry.second.lastDamageAt = at;
            const int source = pop.HasMember("source") && pop["source"].IsInt() ? pop["source"].GetInt() : -1;
            showHit(entry.second, kind, pop["text"].GetString(), at, source,
                    starts(target, "monster/") && landscape != nullptr);
            break;
        }
    }
    // My hero's Raid moments (game sound plan 4), oldest first, ids growing for the life of the Kotlin process. A page
    // whose first snapshot is mid-run (fight, room results or the run's end: a relaunch, back from settings, a rebuilt
    // page) only primes the mark there, so it plays nothing old. A first snapshot in the lobby plays: the run's RUN_START
    // can land on it while the lobby still shows (Kotlin hears the PhaseChange before it sets the room), and a lobby list
    // holds nothing stale (Kotlin empties it on every Welcome, on LOBBY and on leaving). The mark is kept across stages.
    if (data.HasMember("sounds") && data["sounds"].IsArray()) {
        const bool play = soundsPrimed || stage == "lobby";
        for (const auto& sound : data["sounds"].GetArray()) {
            const int id = sound["id"].GetInt();
            if (id <= lastSound)
                continue;
            lastSound = id;
            if (play)
                SoundPlayer::shared().raid(sound["kind"].GetInt(), sound["element"].GetInt(), sound["weakness"].GetBool());
        }
        soundsPrimed = true;
    }
    // The host sends exact damage to the caster and monster HP percentages to the whole party.
    // Show the observed change for other hits and for recovery, retaining the units on screen.
    const auto observed = data["observed"].GetInt64();
    for (const auto& change : monsterChanges) {
        auto& tile = tiles.at(change.first);
        const int delta = change.second;
        if (delta < 0 && std::abs(observed - tile.lastDamageAt) < 350)
            continue;
        const auto text = (delta > 0 ? "+" : "") + std::to_string(delta) + "%";
        showHit(tile, delta > 0 ? "HEAL" : "DAMAGE", text, observed, -1, false);
    }
    catchAt = data["catchAt"].GetInt64();
    catchDuration = data["catchMs"].GetInt();
}

void RaidPage::showHit(const Tile& t, const std::string& type, const std::string& message, long long at,
                       int source, bool soft) {
    const auto size = t.hit->getContentSize();
    const float age = std::max(0.f, (uptimeMs() - at) / 1000.f);
    if (age >= 1)
        return;
    Color4B tint = type == "HEAL" ? Color4B(green) : gold;
    if (type == "DAMAGE") {
        tint = source >= 0 ? raidMonsterColor(source) : Color4B(255, 122, 69, 255);
    }
    if (reduced && message.empty())
        return;
    auto layer = t.hit->getChildByName("hit-feedback");
    if (!layer) {
        layer = Node::create();
        layer->setName("hit-feedback");
        sceneaccess::control(layer, "feedback", "", {});
        t.hit->addChild(layer, 5);
    }
    auto effect = Node::create();
    layer->addChild(effect);
    const Vec2 center(size.width / 2, size.height / 2);
    LayerRadialGradient* glow = nullptr;
    DrawNode* flash = nullptr;
    if (!reduced && soft) {
        glow = LayerRadialGradient::create(tint, Color4B(tint.r, tint.g, tint.b, 0),
                                           std::min(size.width, size.height) / 2, center, 0);
        glow->setContentSize(size);
        effect->addChild(glow);
    } else if (!reduced) {
        flash = DrawNode::create();
        roundedPanel(flash, Rect(Vec2::ZERO, size), 10, Color4F(tint), Color4F(tint));
        effect->addChild(flash);
    }
    Label* number = nullptr;
    Vec2 start = center;
    float travel = 40;
    if (!message.empty()) {
        auto numbers = t.hit->getChildByName("hit-numbers");
        if (!numbers) {
            numbers = Node::create();
            numbers->setName("hit-numbers");
            sceneaccess::control(numbers, "numbers", "", {});
            t.hit->addChild(numbers, 7);
        }
        const bool secondary = numbers->getChildByTag(1) && !numbers->getChildByTag(2);
        number = label(numbers, 24);
        number->setTag(secondary ? 2 : 1);
        const Rect lane = secondary ? t.secondNumberLane : t.numberLane;
        if (lane.size.width > 0) {
            // Leave room for the outline, shadow and the spring's largest scale.
            const float boxH = std::min(36 * font, lane.size.height * .62f);
            const float boxW = std::max(1.f, (lane.size.width - 6) / 1.14f);
            const float insetY = std::min(lane.size.height / 2, boxH * .57f + 3);
            start = Vec2(lane.getMidX(), lane.getMinY() + insetY);
            travel = std::min(40.f, (lane.size.height - 2 * insetY) / 1.05f);
            number->enableWrap(false);
            textAt(number, message, start.x - boxW / 2, start.y - boxH / 2, boxW, boxH, tint);
        } else {
            textAt(number, message, 0, center.y - 18 * font, size.width, 36 * font, tint);
        }
        number->enableOutline(Color4B::BLACK, std::max(1, int(std::lround(density))));
        number->enableShadow(Color4B::BLACK, Size(2 * density, -2 * density), 0);
    }
    const float baseScale = 1 / density;
    const bool still = stillFeedback;
    auto paint = [=](float time) {
        const float flashAlpha = 1 - rrfx::easeOut(time / .5f);
        if (glow)
            glow->setStartOpacity(static_cast<uint8_t>(140 * flashAlpha));
        if (flash)
            flash->setOpacity(static_cast<uint8_t>(115 * flashAlpha));
        if (number) {
            const float rise = still ? 0 : rrfx::spring(time, .9f, .3f);
            number->setPosition(start + Vec2(0, travel * rise));
            number->setScale(baseScale * (still ? 1 : .7f + .4f * rise));
            number->setOpacity(static_cast<uint8_t>(255 * rrfx::easeOut((1.2f - time) / .4f)));
        }
    };
    paint(age);
    effect->runAction(
        Sequence::create(ActionFloat::create(1.2f - age, age, 1.2f, paint),
                         CallFunc::create([number] {
                             if (number)
                                 number->removeFromParent();
                         }),
                         RemoveSelf::create(), nullptr));
}

void RaidPage::placeCard(Tile& t) {
    const float lift = std::max(t.lift.value(), t.botLift);
    const float scale = 1 + rrfx::liftScale * lift;
    Vec2 position(t.handX.value() - t.hit->getContentSize().width * (scale - 1) / 2,
                  t.home.y + rrfx::liftPoints * lift);
    position += t.dragOffset + t.botOffset;
    if (t.returnAge < rrfx::returnSettled)
        position += t.returnFrom * (1 - rrfx::spring(t.returnAge, rrfx::returnPeriod, 0));
    t.hit->setPosition(position);
    t.hit->setScale(scale);
    if (t.face) t.face->appearance(t.affordable, !t.enabled, lift);
    const bool moving = !t.dragOffset.isZero() || !t.botOffset.isZero() || t.returnAge < rrfx::returnSettled;
    t.hit->setLocalZOrder(moving ? 8 : (lift > 0 ? 3 : 0));
}

void RaidPage::paintHp(Tile& t) {
    const auto size = t.hpBar->getContentSize();
    t.hpBar->clear();
    const bool monster = t.monsterPercent >= 0;
    if (monster) {
        t.hpBar->drawSolidRect(Vec2::ZERO, Vec2(size), Color4F(t.barEdge));
        const Vec2 lo(1, 1), hi(std::max(1.f, size.width - 1), std::max(1.f, size.height - 1));
        t.hpBar->drawSolidRect(lo, hi, Color4F::BLACK);
        const float end = clampf(size.width * t.hp.value() - 1, 1, hi.x);
        if (end > 1) t.hpBar->drawSolidRect(lo, Vec2(end, hi.y), red);
        return;
    }
    t.hpBar->drawSolidRect(Vec2::ZERO, Vec2(size.width, size.height), Color4F::BLACK);
    t.hpBar->drawSolidRect(Vec2::ZERO, Vec2(size.width * t.hp.value(), size.height),
                           Color4F(t.hpBar->getColor()));
}

void RaidPage::resetBotTile() {
    const auto it = tiles.find(movingTile);
    if (it != tiles.end()) {
        it->second.botOffset = Vec2::ZERO;
        it->second.botLift = 0;
        placeCard(it->second);
    }
    movingTile.clear();
}

void RaidPage::updateBot(long long now) {
    const auto move = std::find_if(botMoves.rbegin(), botMoves.rend(), [now](const BotMove& g) {
        return now >= g.start && now <= g.release + 260;
    });
    if (move == botMoves.rend() || !pressed.empty()) {
        if (!movingTile.empty())
            resetBotTile();
        finger->setVisible(false);
        fingerStart = -1;
        return;
    }
    auto source = tiles.end();
    Tile* target = nullptr;
    for (auto it = tiles.begin(); it != tiles.end(); ++it) {
        const auto& action = it->second.action;
        if (action == move->source || (move->source.back() == '/' && starts(action, move->source.c_str())))
            source = it;
        if (!move->target.empty() && action == move->target)
            target = &it->second;
    }
    if (!movingTile.empty() && (source == tiles.end() || source->first != movingTile || now >= move->release))
        resetBotTile();
    Node* control = source == tiles.end() && messagePanel ? messagePanel->botControl(move->source) : nullptr;
    auto center = [this](const Tile& tile) {
        auto p = Vec2(tile.handX.value(), tile.home.y) + Vec2(tile.hit->getContentSize()) * .5f;
        return convertToNodeSpace(tile.hit->getParent()->convertToWorldSpace(p));
    };
    if (source != tiles.end() || control) {
        const auto from = control
            ? convertToNodeSpace(control->convertToWorldSpace(Vec2(control->getContentSize()) * .5f))
            : center(source->second);
        const auto to = target ? center(*target) : from;
        const float progress = float(now - move->press) / std::max(1LL, move->release - move->press);
        const float t = std::min(1.f, std::max(0.f, progress));
        const float eased = t * t * (3 - 2 * t);
        const float width = control ? control->getContentSize().width : source->second.hit->getContentSize().width;
        const float wobble = std::sin(t * 9.4f + (move->seed % 628) / 100.f) * .02f * std::sin(t * 3.14159265f);
        lastFinger = from + (to - from) * eased + Vec2(wobble * (width + 100) * 2, 0);
        fingerStart = move->start;
        if (move->drag && source != tiles.end() && now < move->release) {
            movingTile = source->first;
            source->second.botOffset = now < move->press ? Vec2::ZERO : lastFinger - from;
            source->second.botLift = now < move->press && source->second.card ? 1.f : 0.f;
            placeCard(source->second);
        }
    }
    finger->setVisible(fingerStart == move->start);
    if (!finger->isVisible())
        return;
    finger->setPosition(lastFinger);
    const int style = now < move->release ? 0 : (move->hit ? 1 : 2);
    if (style != fingerStyle) {
        fingerStyle = style;
        finger->clear();
        finger->drawSolidCircle(Vec2::ZERO, 33, 0, 40, Color4F(1, 1, 1, style == 0 ? .22f : .12f));
        finger->drawSolidCircle(Vec2::ZERO, 21, 0, 40, Color4F(1, 1, 1, .55f));
        const auto ring = style == 2 ? red : Color4F(gold);
        Vec2 previous(21, 0);
        for (int i = 1; i <= 40; ++i) {
            const float angle = 2.f * 3.14159265f * i / 40.f;
            const Vec2 next(21 * std::cos(angle), 21 * std::sin(angle));
            finger->drawSegment(previous, next, 1, ring);
            previous = next;
        }
    }
}

// Extrapolate the signed-in hero's power from the last authoritative state, exactly as
// TableClient.predictedPower does. A new snapshot can spend power or correct the projection.
void RaidPage::presentPower(long long now, bool refresh) {
    const auto elapsedMs = std::max(0LL, now - powerObserved);
    const auto milli = std::min(powerMaximum * 1000LL, powerTenths * 100LL + elapsedMs * powerRefill);
    // SwiftUI uses a 0.001-point tolerance for card availability.
    const int tenths = static_cast<int>(milli / 100);
    const int spendable = static_cast<int>((milli + 1) / 1000);
    if (!refresh && tenths == displayedTenths && spendable == displayedSpendable) return;
    const bool meterChanged = refresh || displayedTenths != tenths;
    displayedTenths = tenths;
    displayedSpendable = spendable;
    for (auto& entry : tiles) {
        auto& t = entry.second;
        if (!t.face) continue;
        const bool affordable = t.cost <= spendable;
        if (refresh || t.affordable != affordable) {
            t.affordable = affordable;
            t.face->appearance(affordable, !t.enabled, std::max(t.lift.value(), t.botLift));
            sceneaccess::describe(t.hit, t.description + (affordable ? "" : ", not enough power"));
        }
    }
    if (!powerMeter || !meterChanged || powerMaximum <= 0) return;
    auto& you = tiles.at("you/0");
    const auto value = powerName + " " + std::to_string(tenths / 10) + "/" + std::to_string(powerMaximum);
    textAt(you.tag, value, powerTextBox.origin.x, powerTextBox.origin.y, powerTextBox.size.width,
           powerTextBox.size.height, gold, true);
    sceneaccess::describe(you.hit, you.description + ", " + value);
    powerMeter->clear();
    const auto size = powerMeter->getContentSize();
    const float step = size.width / powerMaximum;
    for (int n = 0; n < powerMaximum; ++n) {
        const float x = n * step, width = std::max(0.f, step - 1);
        powerMeter->drawSolidRect(Vec2(x, 0), Vec2(x + width, size.height), Color4F::BLACK);
        const float fill = clampf(tenths / 10.f - n, 0, 1);
        if (fill > 0)
            powerMeter->drawSolidRect(Vec2(x, 0), Vec2(x + width * fill, size.height), Color4F(powerMeter->getColor()));
    }
}

void RaidPage::update(float dt) {
    const auto now = uptimeMs();
    updateBot(now);
    if (fightHeader->isVisible()) {
        fightHeader->tick(now);
        presentPower(now, false);
    }
    for (auto& entry : tiles) {
        auto& t = entry.second;
        if (t.lift.running() || t.handX.running() || t.returnAge < rrfx::returnSettled) {
            t.lift.advance(dt);
            t.handX.advance(dt);
            t.returnAge = std::min(rrfx::returnSettled, t.returnAge + dt);
            placeCard(t);
        }
        if (t.hp.running()) {
            t.hp.advance(dt);
            paintHp(t);
        }
    }
    const int tick = int(elapsed * 2);
    elapsed += dt;
    if (waiting && !reduced && tick != int(elapsed * 2))
        waiting->setString("Waiting for the host to start" + std::string(int(elapsed * 2) % 4, '.'));
    if (catchBar && catchBar->isVisible() && catchDuration > 0) {
        float w = catchBar->getContentSize().width;
        float pos = std::max(0.f, std::min(1.f, (uptimeMs() - catchAt) / catchDuration)) * w;
        catchBar->clear();
        catchBar->drawSolidRect(Vec2::ZERO, Vec2(w, 5), Color4F::BLACK);
        catchBar->drawSolidRect(Vec2(.5f * w, 0), Vec2(.7f * w, 5), Color4F(gold));
        catchBar->drawSolidRect(Vec2(pos - 1, -1), Vec2(pos + 1, 6), Color4F::WHITE);
    }
}
