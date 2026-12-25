#include "rrfx.h"
#include <memory>
#include "SceneAccessibility.h"
#include "PlayerPage.h"
#include "PlayingCard.h"
#include "PlayerWidgets.h"
#include "TournamentPage.h"
#include "RoundedPanel.h"
#include "DashedStroke.h"
#include "PrizeQr.h"
#include "RttGraph.h"
#include <chrono>
#include "AppDelegate.h"
#include "SoundPlayer.h"
#include "platform/android/jni/JniHelper.h"
#include "ui/CocosGUI.h"
#include <algorithm>
#include <array>
#include <map>
#include <cmath>

USING_NS_CC;
using cocos2d::ui::Button;
using cocos2d::ui::ScrollView;
namespace player {
namespace kit {
// File-local (not in PlayerWidgets.h): internal linkage.
namespace {
constexpr auto bridge = "com/ditto/runeraid/cocos/CocosReplayBridge";
const Color4B gold(255, 205, 93, 255), muted(185, 179, 195, 255);
} // namespace

Sprite* picture(Node* parent, const std::string& path, float width, float maxHeight) {
    auto item = Sprite::create(path);
    if (!item)
        return nullptr;
    item->getTexture()->setAliasTexParameters();
    const auto size = item->getContentSize();
    float scale = width / size.width;
    if (maxHeight > 0)
        scale = std::min(scale, maxHeight / size.height);
    item->setScale(scale);
    parent->addChild(item);
    return item;
}

Label* label(Node* parent, const std::string& text, float size, const Color4B& color, bool bold) {
    const float density = JniHelper::callStaticFloatMethod(bridge, "displayDensity");
    const char* face = bold || size >= 22 ? "kinbrava_pixel_bold.ttf" : "kinbrava_pixel_regular.ttf";
    // Use Android font fallback for Unicode names, including combining characters and joined emoji.
    const bool needsShaping = std::any_of(text.begin(), text.end(), [](unsigned char c) { return c >= 0x80; });
    auto item = needsShaping ? Label::createWithSystemFont(text, face, size * density)
                             : Label::createWithTTF(text, face, size * density);
    item->setScale(1 / density);
    item->setTextColor(color);
    parent->addChild(item);
    return item;
}

namespace {
void sparkle(DrawNode* draw, float x, float y, float radius) {
    const Vec2 points[] = {{x, y + radius}, {x + radius * .28f, y + radius * .28f},
                           {x + radius * .78f, y}, {x + radius * .28f, y - radius * .28f},
                           {x, y - radius}, {x - radius * .28f, y - radius * .28f},
                           {x - radius * .78f, y}, {x - radius * .28f, y + radius * .28f}};
    for (int i = 0; i < 8; ++i) draw->drawTriangle(Vec2(x, y), points[i], points[(i + 1) % 8], Color4F(gold));
}
} // namespace

void pick(const std::string& action) {
    // Game sound: every player-page tap clicks; a back button ("back", SETTINGS' and the mesh graph's) plays the back cue.
    const bool back = action == "back" || action == "dismissSettings" || action == "mesh/close";
    SoundPlayer::shared().cue(back ? "ui.back" : "ui.tap");
    JniHelper::callStaticVoidMethod(bridge, "pick", action);
}

sceneaccess::Action playerAction(const std::string& id) {
    return [id] { pick(id); };
}

void button(Node* parent, const std::string& text, const std::string& action, const std::string& icon,
            bool enabled, float x, float y, float w, float font, float height,
            ButtonContent alignment, const std::string& accessibility) {
    const Size size(w, height);
    auto hit = Button::create();
    hit->ignoreContentAdaptWithSize(false);
    hit->setContentSize(size);
    hit->setPosition(Vec2(x, y));
    hit->setPropagateTouchEvents(true);
    parent->addChild(hit);
    auto border = ui::Scale9Sprite::create(Rect(28, 24, 249, 77), "ui/button_frame.png");
    if (border) {
        const float pixel = alignment == ButtonContent::Leading ? .4f : (height < 50 ? .35f : .45f);
        border->setScale(pixel);
        border->setContentSize(Size(w / pixel, height / pixel));
        border->getSprite()->getTexture()->setAliasTexParameters();
        border->setPosition(Vec2(w / 2, height / 2));
        hit->addChild(border);
    }
    auto textX = 22.f;
    if (!icon.empty()) {
        auto sprite = picture(hit, icon, 38, 38);
        if (sprite)
            sprite->setPosition(Vec2(41, height / 2));
        textX += 50;
    }
    auto title = label(hit, text, font, enabled ? gold : muted);
    title->setAnchorPoint(Vec2(0, .5f));
    title->setPosition(Vec2(textX, height / 2));
    if (title->getBoundingBox().size.width > w - textX - 16) {
        title->setScale(title->getScale() *
                        std::max(.7f, (w - textX - 16) / title->getBoundingBox().size.width));
    }
    if (alignment != ButtonContent::Leading) {
        const bool sparkles = alignment == ButtonContent::Sparkles;
        const float width = title->getBoundingBox().size.width;
        const bool plus = alignment == ButtonContent::Plus;
        const float iconSpace = sparkles || plus ? 25 : 0;
        const float start = (w - width - iconSpace) / 2;
        title->setPositionX(start + iconSpace);
        if (plus) label(hit, "+", font, enabled ? gold : muted)->setPosition(Vec2(start + 9, height / 2));
        if (sparkles) {
            auto stars = DrawNode::create();
            sparkle(stars, start + 10, height / 2 - 2, 8);
            sparkle(stars, start + 16, height / 2 + 6, 4);
            sparkle(stars, start + 3, height / 2 + 5, 3);
            hit->addChild(stars);
        }
        if (!enabled) {
            hit->setCascadeOpacityEnabled(true);
            hit->setOpacity(140);
        }
    }
    hit->setTouchEnabled(enabled);
    sceneaccess::control(hit, action, accessibility.empty() ? text : accessibility, playerAction(action), enabled);
    hit->addTouchEventListener([](Ref* sender, ui::Widget::TouchEventType type) {
        auto node = static_cast<Node*>(sender);
        float scale = type == ui::Widget::TouchEventType::BEGAN ? .97f : 1.f;
        if (type != ui::Widget::TouchEventType::MOVED) {
            node->stopAllActions();
            node->runAction(EaseSineOut::create(ScaleTo::create(.1f, scale)));
        }
    });
    hit->addClickEventListener([action](Ref*) { pick(action); });
}

namespace {
struct Brand {
    Node* node;
    float height;
};

Brand brandBlock(bool large, float emblemWidth) {
    auto node = Node::create();
    auto word = picture(node, "branding/wordmark-stacked.png", large ? 230 : 190);
    auto emblem = picture(node, "branding/emblem.png", emblemWidth);
    float y = 0;
    if (word) {
        const auto h = word->getBoundingBox().size.height;
        word->setPosition(Vec2(0, -h / 2));
        auto shadow = Sprite::createWithTexture(word->getTexture());
        shadow->setColor(Color3B(9, 6, 22));
        shadow->setScale(word->getScale());
        shadow->setPosition(Vec2(0, -h / 2 - 3));
        node->addChild(shadow, -1);
        y += h;
    }
    if (emblem) {
        const auto h = emblem->getBoundingBox().size.height;
        emblem->setPosition(Vec2(0, -y - h / 2 + emblemWidth * .07f));
        y += h - emblemWidth * .14f;
    }
    return {node, y};
}

void footer(Node* parent, float x, float top, const std::string& code, const std::string& version, float font) {
    auto device = label(parent, "DEVICE CODE · #" + code, 14 * font, muted);
    device->setPosition(Vec2(x, top - device->getBoundingBox().size.height / 2));
    const float y = top - device->getBoundingBox().size.height - 10 - 9;
    auto logo = picture(parent, "branding/ditto-white.png", 66, 18);
    auto credit = label(parent, logo ? "Powered by" : "Powered by Ditto", 14 * font, Color4B::WHITE, false);
    const float logoSpace = logo ? logo->getBoundingBox().size.width + 8 : 0;
    credit->setPosition(Vec2(x - logoSpace / 2, y));
    if (logo) logo->setPosition(Vec2(x + (credit->getBoundingBox().size.width + 8) / 2, y));
    sceneaccess::control(credit, "ditto-credit", "Powered by Ditto", {});
    auto build = label(parent, version, 12 * font, muted, false);
    build->setPosition(Vec2(x, y - std::max(9.f, credit->getBoundingBox().size.height / 2) - 4 -
                                build->getBoundingBox().size.height / 2));
}
} // namespace

ScrollView* scroll(Node* parent, float x, float y, Size viewport, float height, float offset) {
    auto area = ScrollView::create();
    area->setName("page-scroll");
    area->setDirection(ScrollView::Direction::VERTICAL);
    area->setContentSize(viewport);
    area->setPosition(Vec2(x, y));
    area->setScrollBarEnabled(false);
    const float inner = std::max(height, viewport.height);
    area->setInnerContainerSize(Size(viewport.width, inner));
    area->setInnerContainerPosition(Vec2(0, std::min(0.f, viewport.height - inner + std::max(0.f, offset))));
    parent->addChild(area);
    return area;
}
Button* textHit(Node* parent, const std::string& action, float x, float y, float width, float height,
                const std::string& title, bool selected, bool enabled,
                sceneaccess::Action hold) {
    auto hit = Button::create();
    hit->ignoreContentAdaptWithSize(false);
    hit->setContentSize(Size(width, height));
    hit->setPosition(Vec2(x, y));
    hit->setPropagateTouchEvents(true);
    hit->setTouchEnabled(enabled);
    sceneaccess::control(hit, action, title, playerAction(action), enabled, selected, std::move(hold));
    parent->addChild(hit);
    hit->addClickEventListener([action](Ref*) { pick(action); });
    return hit;
}

void fit(Label* text, float width) {
    const float natural = text->getBoundingBox().size.width;
    if (natural > width && natural > 0) text->setScale(text->getScale() * width / natural);
}

Label* leftText(Node* parent, const std::string& value, float size, const Color4B& color,
                float x, float top, float width, bool bold) {
    auto line = label(parent, value, size, color, bold);
    line->setAnchorPoint(Vec2(0, 1));
    line->setMaxLineWidth(std::max(1.f, width) / line->getScale());
    line->setPosition(Vec2(x, top));
    return line;
}

namespace {
// The back button's row: 40 points, its word capped at 1.4× (as the chevron), so a large font never pushes the header off
// the screen; the tap target is 48 points, 4 above and 4 below the row (the content below starts 10 or more lower).
constexpr float backRowHeight = 40, backHitHeight = 48;
float backTextSize(float font) { return 15 * std::min(font, 1.4f); }
float backChevron(float font) { return 7 * std::min(font, 1.4f); }
float textWidth(const std::string& text, float size) {
    auto scratch = Node::create(); // never added to the scene: measuring only
    return label(scratch, text, size, gold)->getBoundingBox().size.width;
}
float backWidth(const std::string& word, float font) {
    return 4 + backChevron(font) + 8 + textWidth(word, backTextSize(font)) + 6;
}
struct BackWords {
    bool shown = true;
    std::string word = "MENU", spoken = "Back to the menu";
};
BackWords backWords(const rapidjson::Value* back) {
    BackWords words;
    if (back == nullptr || !back->IsObject()) return words;
    if (back->HasMember("shown")) words.shown = (*back)["shown"].GetBool();
    if (back->HasMember("word")) words.word = (*back)["word"].GetString();
    if (back->HasMember("spoken")) words.spoken = (*back)["spoken"].GetString();
    return words;
}
} // namespace

float backButton(Node* parent, float x, float top, float font, const std::string& word, const std::string& spoken,
                 std::function<void()> tap) {
    const float chevron = backChevron(font), mid = backHitHeight / 2;
    auto hit = Button::create();
    hit->ignoreContentAdaptWithSize(false);
    hit->setPropagateTouchEvents(true);
    auto title = label(hit, word, backTextSize(font), gold);
    title->setAnchorPoint(Vec2(0, .5f));
    const float textX = 4 + chevron + 8;
    title->setPosition(Vec2(textX, mid));
    const float width = textX + title->getBoundingBox().size.width + 6;
    auto arrow = DrawNode::create(2.5f);
    arrow->drawLine(Vec2(4 + chevron, mid + chevron), Vec2(4, mid), Color4F(gold));
    arrow->drawLine(Vec2(4, mid), Vec2(4 + chevron, mid - chevron), Color4F(gold));
    hit->addChild(arrow);
    hit->setContentSize(Size(width, backHitHeight));
    hit->setPosition(Vec2(x + width / 2, top - backRowHeight / 2));
    parent->addChild(hit, 2);
    auto press = tap ? std::move(tap) : std::function<void()>([] { pick("back"); });
    sceneaccess::control(hit, "back", spoken, press, true, false);
    hit->addClickEventListener([press](Ref*) { press(); });
    return width;
}

float backButton(Node* parent, float x, float top, float font, const rapidjson::Value* back,
                 std::function<void()> tap) {
    const auto words = backWords(back);
    if (!words.shown) return 0;
    return backButton(parent, x, top, font, words.word, words.spoken, std::move(tap));
}

bool backShown(const rapidjson::Value* back) { return backWords(back).shown; }

float joinHeader(Node* parent, float width, float top, float font, const std::string& title,
                 const rapidjson::Value* back) {
    const auto words = backWords(back);
    // The brand follows the back button (the old bare arrow took the first 40 points).
    const float shift = words.shown ? std::max(40.f, backWidth(words.word, font) + 4) - 40 : 0;
    if (words.shown) backButton(parent, 0, top, font, words.word, words.spoken);
    // Too narrow for the stacked wordmark (a long back word on a cover screen): the emblem alone.
    const bool wordmark = 182 + shift <= width;
    auto brand = player::brandTarget(playerAction("titleTap"));
    brand->setContentSize(Size(wordmark ? 134 : 36, 36));
    brand->setPosition(Vec2((wordmark ? 115 : 63) + shift, top - 20));
    parent->addChild(brand, 1);
    if (auto emblem = picture(parent, "branding/emblem.png", 30, 36))
        emblem->setPosition(Vec2(63 + shift, top - 20));
    if (wordmark)
        if (auto word = picture(parent, "branding/wordmark-stacked.png", 100, 36))
            word->setPosition(Vec2(132 + shift, top - 20));
    // The mode: in the row when it fits (shrunk to 80 % at most), else on its own lines under the row, wrapped, at full
    // size: never shrunk below a readable size (fix round 1).
    const float modeX = (wordmark ? 190 : 86) + shift, room = width - modeX, size = 15 * font;
    auto mode = label(parent, title, size, gold);
    const float natural = mode->getBoundingBox().size.width;
    if (natural * .8f <= room) {
        mode->setAnchorPoint(Vec2(0, .5f));
        mode->setPosition(Vec2(modeX, top - 20));
        fit(mode, room);
        return backRowHeight;
    }
    // Wrapped by its dimensions (a system-font label, for the "·", ignores a maximum line width).
    mode->setAnchorPoint(Vec2(0, 1));
    mode->setDimensions(std::max(1.f, width) / mode->getScale(), 0);
    mode->setPosition(Vec2(0, top - backRowHeight - 6));
    return backRowHeight + 6 + mode->getBoundingBox().size.height;
}

float joinHeaderHeight(float width, float font, const std::string& title, const rapidjson::Value* back) {
    // Measured by laying it out on a node that never joins the scene (no TalkBack items: they are collected from the scene).
    return joinHeader(Node::create(), width, 0, font, title, back);
}

namespace {
Node* hostCard(const rapidjson::Value& join, float w, float font) {
    auto card = Node::create();
    const Color4B paper(242, 235, 217, 255), ok(115, 217, 140, 255), warn(255, 122, 69, 255);
    float y = -12;
    auto heading = leftText(card, "HOST", 12 * font, muted, 12, y, w - 24, true);
    y -= heading->getBoundingBox().size.height + 8;
    const float btnWidth = std::min(78.f * font, w * .36f);
    const float field = std::max(1.f, w - btnWidth - 32);
    auto code = textHit(card, "code", 12 + field / 2, y - 21, field, 42,
                        join["code"].GetStringLength() ? std::string("Host code, ") + join["code"].GetString()
                                                       : "Host code");
    const std::string value = join["code"].GetString();
    auto fieldText = label(code, value.empty() ? "CODE" : value, 32 * font, value.empty() ? Color4B(78, 65, 89, 255) : gold);
    fieldText->setAnchorPoint(Vec2(0, .5f));
    fieldText->setPosition(Vec2(0, 21));
    fit(fieldText, field);
    button(card, "JOIN", "enterRaid", "", join["canJoin"].GetBool(), w - 12 - btnWidth / 2,
           y - 21, btnWidth, 15 * font, 46, ButtonContent::Center);
    y -= 50;
    auto phase = leftText(card, join["phase"].GetString(), 15 * font, join["connected"].GetBool() ? ok : paper,
                          12, y, w - 24, false);
    y -= phase->getBoundingBox().size.height;
    const std::string error = join["error"].GetString();
    if (!error.empty()) {
        auto message = leftText(card, error, 15 * font, warn, 12, y - 8, w - 24, false);
        y -= 8 + message->getBoundingBox().size.height;
    }
    float height = 12 - y;
    auto bg = DrawNode::create();
    const float radius = std::min(10.f, w / 2);
    const Vec2 centers[] = {{w - radius, -radius}, {radius, -radius},
                            {radius, radius - height}, {w - radius, radius - height}};
    std::array<Vec2, 28> outline;
    for (int corner = 0; corner < 4; ++corner) {
        for (int i = 0; i < 7; ++i) {
            const float angle = (corner + i / 6.f) * 1.5707963f;
            outline[corner * 7 + i] = centers[corner] + Vec2(std::cos(angle), std::sin(angle)) * radius;
        }
    }
    bg->drawPolygon(outline.data(), outline.size(), Color4F(.13f, .10f, .18f, 1),
                    .75f, Color4F(.73f, .68f, .82f, .35f));
    card->addChild(bg, -1);
    card->setContentSize(Size(w, height));
    return card;
}

// Cocos ScrollView consumes touches from its child buttons. Let vertical drags on a
// hero card reach the enclosing page while the shelf handles horizontal drags.
class HeroScrollView final : public ScrollView {
public:
    CREATE_FUNC(HeroScrollView);
protected:
    void interceptTouchEvent(Widget::TouchEventType event, Widget* sender, Touch* touch) override {
        const Vec2 delta = touch->getLocation() - sender->getTouchBeganPosition();
        if (event != Widget::TouchEventType::MOVED || std::abs(delta.x) >= std::abs(delta.y))
            ScrollView::interceptTouchEvent(event, sender, touch);
        if (event != Widget::TouchEventType::MOVED || std::abs(delta.y) > std::abs(delta.x))
            Layout::interceptTouchEvent(event, sender, touch);
    }
};
} // namespace

Node* heroShelf(const rapidjson::Value& heroes, float w, float font, ScrollView* previous) {
    auto shelf = ui::Layout::create();
    if (heroes.Empty()) {
        auto line = leftText(shelf, "Every adventure starts with a hero.", 15 * font, muted, 0, 0, w, false);
        float y = line->getBoundingBox().size.height + 8;
        button(shelf, "CREATE YOUR HERO", "new", "", true, w / 2, -y - 31, w, 19 * font, 62, ButtonContent::Sparkles);
        shelf->setContentSize(Size(w, y + 62));
        return shelf;
    }
    const float header = std::max(28.f, 22 * font);
    leftText(shelf, "YOUR HEROES", 12 * font, muted, 0, -6, w / 2, true);
    auto strip = HeroScrollView::create();
    strip->setName("hero-strip");
    strip->setDirection(ScrollView::Direction::HORIZONTAL);
    strip->setScrollBarEnabled(false);
    strip->setSwallowTouches(false);
    strip->setPropagateTouchEvents(true);
    const float height = 134 + 34 * font;
    strip->setContentSize(Size(w, height + 12));
    strip->setPosition(Vec2(0, -header - height - 12));
    const float inner = std::max(w, heroes.Size() * 146.f + 104.f);
    strip->setInnerContainerSize(Size(inner, height + 12));
    shelf->addChild(strip);
    float x = 0;
    for (const auto& hero : heroes.GetArray()) {
        const std::string id = hero["id"].GetString(), name = hero["name"].GetString();
        bool selected = hero["selected"].GetBool();
        auto tile =
            textHit(strip->getInnerContainer(), "select/" + id, x + 68, (height + 12) / 2, 136, height,
                    name + ", " + hero["class"].GetString(), selected, true, playerAction("edit/" + id));
        tile->setName(id);
        tile->setCascadeOpacityEnabled(true);
        const auto oldTile = previous ? previous->getInnerContainer()->getChildByName(id) : nullptr;
        const bool wasSelected = oldTile && oldTile->getChildByName("playing");
        const bool changed = oldTile && wasSelected != selected;
        const GLubyte opacity = selected ? 255 : 204;
        tile->setOpacity(changed ? oldTile->getOpacity() : opacity);
        if (changed) tile->runAction(EaseSineOut::create(FadeTo::create(.15f, opacity)));
        auto frame = ui::Scale9Sprite::create(Rect(42, 51, 108, 158), "ui/hero_card_frame.png");
        if (frame) {
            frame->setScale(.5f);
            frame->setContentSize(Size(272, height * 2));
            frame->setPosition(Vec2(68, height / 2));
            frame->getSprite()->getTexture()->setAliasTexParameters();
            tile->addChild(frame);
        }
        auto clip = ClippingNode::create();
        auto mask = DrawNode::create();
        mask->drawSolidCircle(Vec2::ZERO, 32, 0, 48, Color4F::WHITE);
        clip->setStencil(mask);
        clip->setPosition(Vec2(68, height - 56));
        tile->addChild(clip);
        picture(clip, hero["face"].GetString(), 64);
        const int rgb = hero["rim"].GetInt();
        auto rim = DrawNode::create(2);
        rim->drawCircle(Vec2(68, height - 56), 31, 0, 64, false,
                        Color4F(Color4B((rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255, 204)));
        tile->addChild(rim);
        auto title = label(tile, name, 15 * font, selected ? gold : Color4B::WHITE);
        if (changed) {
            title->setTextColor(Color4B::WHITE);
            title->setColor(wasSelected ? Color3B(gold) : Color3B::WHITE);
            title->runAction(EaseSineOut::create(TintTo::create(.15f, selected ? Color3B(gold) : Color3B::WHITE)));
        }
        title->setPosition(Vec2(68, height - 103));
        fit(title, 99);
        auto cls = label(tile, hero["class"].GetString(), 11 * font, muted);
        fit(cls, 80);
        float clsWidth = cls->getBoundingBox().size.width;
        if (auto emblem = picture(tile, hero["icon"].GetString(), 18))
            emblem->setPosition(Vec2(68 - (clsWidth + 3) / 2, 34));
        cls->setPosition(Vec2(78, 34));
        // Cancel the edit gesture when a horizontal drag turns into a shelf scroll.
        tile->addTouchEventListener([id](Ref* ref, ui::Widget::TouchEventType type) {
            auto node = static_cast<Button*>(ref);
            if (type == ui::Widget::TouchEventType::BEGAN) {
                node->scheduleOnce([id](float) {
                    pick("edit/" + id);
                }, .5f, "edit-hero");
            } else if (type != ui::Widget::TouchEventType::MOVED ||
                       node->getTouchMovePosition().distance(node->getTouchBeganPosition()) > 10) {
                node->unschedule("edit-hero");
            }
        });
        if (selected) {
            auto edit = textHit(shelf, "edit/" + id, w * .75f, -header / 2, w * .5f, header, "Edit " + name);
            auto editTitle = label(edit, "Edit " + name, 12 * font, gold);
            editTitle->setAnchorPoint(Vec2(1, .5f));
            editTitle->setPosition(Vec2(w * .5f, header / 2));
            fit(editTitle, w * .5f);
            strip->setInnerContainerPosition(Vec2(-clampf(x + 68 - w / 2, 0, inner - w), 0));
        }
        if (selected || changed) {
            auto decoration = Node::create();
            decoration->setCascadeOpacityEnabled(true);
            if (selected) decoration->setName("playing");
            tile->addChild(decoration, -1);
            auto glow = DrawNode::create();
            decoration->addChild(glow);
            for (int inset = 8; inset >= 1; --inset) {
                // The nine-slice frame has 7 dp of clear art on the sides and 9.5 dp at its ends.
                roundedPanel(glow, Rect(7 - inset, 9.5f - inset, 122 + 2 * inset, height - 19 + 2 * inset),
                             5 + inset, Color4F(1, .8f, .36f, .012f * (9 - inset)), Color4F(0,0,0,0), 0);
            }
            auto playing = DrawNode::create();
            tile->addChild(playing);
            roundedPanel(playing, Rect(37, height - 9, 62, 16), 8, Color4F(gold), Color4F(0,0,0,0), 0);
            playing->setCascadeOpacityEnabled(true);
            label(playing, "PLAYING", 10, Color4B::BLACK)->setPosition(Vec2(68, height - 1));
            if (changed) {
                for (auto item : {decoration, static_cast<Node*>(playing)}) {
                    item->setOpacity(selected ? 0 : 255);
                    item->runAction(EaseSineOut::create(FadeTo::create(.15f, selected ? 255 : 0)));
                }
            }
        }
        x += 146;
    }
    auto add = textHit(strip->getInnerContainer(), "new", x + 52, (height + 12) / 2, 104, 150, "New hero");
    auto border = DrawNode::create();
    auto outline = roundedOutline(Rect(1, 1, 102, 148), 9);
    const std::vector<float> dash{6, 5};
    DashedStroke stroke(border, dash, Color4F(1, .8f, .36f, .6f), 1);
    for (size_t i = 0; i < outline.size(); ++i)
        stroke.segment(outline[i], outline[(i + 1) % outline.size()]);
    add->addChild(border);
    label(add, "+", 28 * font, gold)->setPosition(Vec2(52, 91));
    auto newHero = label(add, "NEW\nHERO", 14 * font, gold);
    newHero->setAlignment(TextHAlignment::CENTER);
    newHero->setPosition(Vec2(52, 56));
    if (previous && previous->getContentSize().width == w) {
        strip->setInnerContainerPosition(Vec2(clampf(previous->getInnerContainerPosition().x, w - inner, 0), 0));
    }
    shelf->setContentSize(Size(w, header + height + 12));
    return shelf;
}

} // namespace kit
} // namespace player

using namespace player::kit;

namespace {
void arenaLobby(Node* page, const rapidjson::Value& lobby, const std::string& title, const rapidjson::Value* back,
                float x, float y, float w, float h, float font, float offset, ScrollView* previousStrip) {
    auto header = Node::create();
    page->addChild(header);
    header->setPosition(Vec2(x, y + h));
    const float headerHeight = joinHeader(header, w, 0, font, title, back);

    auto body = ui::Layout::create();
    float top = 0;
    auto shelf = heroShelf(lobby["heroes"], w, font, previousStrip);
    body->addChild(shelf);
    top -= shelf->getContentSize().height + 12;
    const bool hasHero = lobby["hasHero"].GetBool();
    const float buttonHeight = 40 + 22 * font;
    button(body, "CREATE A 1V1 MATCH", "create", "", hasHero && lobby["online"].GetBool(),
           w / 2, top - buttonHeight / 2, w, 19 * font, buttonHeight, ButtonContent::Plus);
    top -= buttonHeight + 12;
    // SwiftUI presents the 2v2 placeholder as a pixel button with an accessibility hint.
    button(body, "CREATE A 2V2 MATCH", "unavailable-2v2", "", true, w / 2, top - buttonHeight / 2,
           w, 19 * font, buttonHeight, ButtonContent::Plus, "CREATE A 2V2 MATCH, Not available yet");
    top -= buttonHeight + 12;
    auto notice = [&](const std::string& text) {
        if (!text.empty()) {
            auto warning = leftText(body, text, 13 * font, Color4B(255,122,69,255), 0, top, w, false);
            top -= warning->getBoundingBox().size.height + 12;
        }
    };
    notice(lobby["offline"].GetString());
    const float rowScale = clampf(font, 1.f, 1.3f);
    const float boxHeight = 18 + 44 * rowScale;
    auto frame = ui::Scale9Sprite::create(Rect(35, 29, 291, 105), "ui/message_frame.png");
    if (frame) {
        frame->setScale(.3f);
        frame->setContentSize(Size((w - 3) / .3f, boxHeight / .3f));
        frame->setPosition(Vec2((w - 3) / 2, top - boxHeight / 2));
        frame->getSprite()->getTexture()->setAliasTexParameters();
        body->addChild(frame);
    }
    const auto& lines = lobby["message"];
    for (unsigned i = 0; i < lines.Size(); ++i) {
        auto line = label(body, lines[i].GetString(), (i == 0 ? 16 : 14) * rowScale, i == 0 ? gold : muted, i == 0);
        line->setAnchorPoint(Vec2(0, .5f));
        line->setPosition(Vec2(14, top - 8 - (i == 0 ? 12 : 36) * rowScale));
        fit(line, w - 31);
    }
    top -= boxHeight + 15;
    for (const auto& match : lobby["matches"].GetArray()) {
        const bool joinable = match["joinable"].GetBool();
        const std::string name = match["name"].GetString(), detail = match["detail"].GetString();
        const std::string action = joinable ? "Join" : "needs update";
        const float height = std::max(56.f, 20 + 34 * font);
        auto tile = textHit(body, "match/" + std::string(match["id"].GetString()), w / 2, top - height / 2, w, height,
                            name + ", " + detail + ", " + action, false, joinable && hasHero);
        auto panel = DrawNode::create();
        roundedPanel(panel, Rect(0, 0, w, height), 10, Color4F(.13f,.10f,.18f,1), Color4F(0,0,0,0), 0);
        tile->addChild(panel, -1);
        if (auto portrait = picture(tile, match["face"].GetString(), 36))
            portrait->setPosition(Vec2(28, height / 2));
        auto hint = label(tile, action, 15 * font, joinable ? gold : muted);
        hint->setAnchorPoint(Vec2(1, .5f));
        hint->setPosition(Vec2(w - 10, height / 2));
        fit(hint, w * .3f);
        const float available = std::max(1.f, w - 72 - hint->getBoundingBox().size.width);
        auto hero = label(tile, name, 15 * font, Color4B::WHITE);
        auto description = label(tile, detail, 12 * font, muted, false);
        hero->setAnchorPoint(Vec2(0, 0));
        description->setAnchorPoint(Vec2(0, 1));
        hero->setPosition(Vec2(55, height / 2));
        description->setPosition(Vec2(55, height / 2));
        fit(hero, available);
        fit(description, available);
        if (!joinable) {
            tile->setCascadeOpacityEnabled(true);
            tile->setOpacity(128);
        }
        top -= height + 12;
    }
    notice(lobby["error"].GetString());
    auto area = scroll(page, x, y, Size(w, std::max(1.f, h - headerHeight - 10)), -top, offset);
    area->getInnerContainer()->addChild(body);
    body->setPositionY(area->getInnerContainerSize().height);
}

void raidJoin(Node* page, const rapidjson::Value& join, const rapidjson::Value* back, float x, float y, float w, float h,
              float font, bool shortWindow, float offset, ScrollView* previousStrip) {
    const float col = shortWindow ? (w - 16) / 2 : w;
    auto card = hostCard(join, col, font);
    auto shelf = heroShelf(join["heroes"], col, font, previousStrip);
    const float headerHeight = joinHeaderHeight(col, font, "RAID · WITH A HOST", back);
    const float cardBottom = headerHeight + 12 + card->getContentSize().height;
    const float shelfHeight = shelf->getContentSize().height;
    auto left = scroll(page, x, y, Size(col, h), cardBottom + (shortWindow ? 12 : shelfHeight + 24), offset);
    float top = left->getInnerContainerSize().height;
    auto content = left->getInnerContainer();
    joinHeader(content, col, top, font, "RAID · WITH A HOST", back);
    content->addChild(card);
    card->setPosition(Vec2(0, top - headerHeight - 12));
    if (shortWindow) {
        auto right = scroll(page, x + col + 16, y, Size(col, h), shelfHeight + 12, 0);
        right->setName("shelf-scroll");
        right->getInnerContainer()->addChild(shelf);
        shelf->setPosition(Vec2(0, right->getInnerContainerSize().height));
    } else {
        content->addChild(shelf);
        shelf->setPosition(Vec2(0, top - cardBottom - 12));
    }
}

void spellbook(Node* page, const rapidjson::Document& data, float x, float y, float w, float h, float font,
               float offset) {
    const Color4B ink(59, 38, 23, 255), faded(107, 79, 51, 255), brass(184, 133, 31, 255);
    const float pad = std::min(40.f, w * .12f);
    const float usable = w - 2 * pad;
    const float columnWidth = std::max(1.f, (usable - 32) / 5);
    const float diameter = std::min(52.f, columnWidth);
    const auto& rows = data["rows"];
    int classes = 0;
    for (const auto& row : rows.GetArray())
        if (std::string(row["action"].GetString()).find("class/") == 0)
            ++classes;
    const int faces = static_cast<int>(rows.Size()) - classes;
    const float heading = 46 * font;
    const float classHeight = std::max(56.f, 38 * font);
    const float faceHeight = (diameter + 8) * ((faces + 4) / 5);
    const bool canDelete = data["canDelete"].GetBool();
    // The standard back button above the book, top left (2026-12-17; it replaced the close button under SAVE).
    const float backRow = backRowHeight + 8;
    backButton(page, x, y + h, font, data.HasMember("back") ? &data["back"] : nullptr);
    h = std::max(1.f, h - backRow);
    const float need = 100 + heading + 154 * font + ((classes + 1) / 2) * (classHeight + 10) + faceHeight +
                       (canDelete ? 2 : 1) * 64 + 54;
    auto area = scroll(page, x, y, Size(w, h), need, offset);
    auto content = area->getInnerContainer();
    const float height = area->getInnerContainerSize().height;
    auto paper = LayerColor::create(Color4B(232, 212, 172, 255), w - 20, height - 20);
    paper->setPosition(10, 10);
    content->addChild(paper);
    auto edge = ui::Scale9Sprite::create(Rect(62, 64, 255, 372), "ui/spellbook_page.png");
    if (edge) {
        edge->setContentSize(Size(w, height));
        edge->setPosition(Vec2(w / 2, height / 2));
        content->addChild(edge);
    }
    float top = height - 48;
    auto line = [&](const std::string& text, float pt, const Color4B& color, float lineHeight) {
        auto item = label(content, text, pt * font, color);
        const float scale = item->getScale();
        item->setDimensions(usable / scale, lineHeight / scale);
        item->setAlignment(TextHAlignment::CENTER, TextVAlignment::CENTER);
        item->setPosition(Vec2(w / 2, top - lineHeight / 2));
        top -= lineHeight;
    };
    auto pick = [](Button* hit, const std::string& id, const std::string& title, bool selected = false) {
        sceneaccess::control(hit, id, title, playerAction(id), true, selected);
        hit->setPropagateTouchEvents(true);
        hit->addClickEventListener([id](Ref*) { player::kit::pick(id); });
    };
    line(data["title"].GetString(), 24, ink, heading);
    line("Write your name, choose your calling, and show your face.", 13, faded, 36 * font);
    line("NAME", 12, brass, 22 * font);
    auto name = Button::create();
    name->ignoreContentAdaptWithSize(false);
    name->setContentSize(Size(usable, 38 * font));
    name->setPosition(Vec2(w / 2, top - 19 * font));
    content->addChild(name);
    pick(name, "name",
         data["heroName"].GetStringLength() ? std::string("Hero name, ") + data["heroName"].GetString()
                                            : "Hero name");
    const std::string value = data["heroName"].GetString();
    auto field =
        label(name, value.empty() ? "your hero's name" : value, 24 * font, value.empty() ? faded : ink);
    field->setAnchorPoint(Vec2(0, .5f));
    field->setPosition(Vec2(0, 19 * font));
    name->addChild(LayerColor::create(ink, usable, 2));
    top -= 38 * font;
    line(data["nameHint"].GetString(), 11, faded, 32 * font);
    line("CALLING", 12, brass, 26 * font);
    for (int i = 0; i < classes; ++i) {
        const auto& row = rows[i];
        float width = (usable - 10) / 2;
        auto hit = Button::create();
        hit->ignoreContentAdaptWithSize(false);
        hit->setContentSize(Size(width, classHeight));
        hit->setPosition(Vec2(pad + width / 2 + (i % 2) * (width + 10), top - classHeight / 2));
        content->addChild(hit);
        pick(hit, row["action"].GetString(), row["text"].GetString(), !row["enabled"].GetBool());
        auto border = DrawNode::create();
        border->drawRect(Vec2::ZERO, Vec2(width, classHeight),
                         row["enabled"].GetBool() ? Color4F(faded) : Color4F(brass));
        hit->addChild(border);
        const float iconSize = std::min(44.f, width * .32f);
        auto icon = picture(hit, row["asset"].GetString(), iconSize, iconSize);
        if (icon)
            icon->setPosition(Vec2(5 + iconSize / 2, classHeight / 2));
        auto title = label(hit, row["text"].GetString(), 16 * font, ink);
        title->setAnchorPoint(Vec2(0, .5f));
        title->setPosition(Vec2(9 + iconSize, classHeight / 2));
        if (title->getBoundingBox().size.width > width - iconSize - 10)
            title->setScale(title->getScale() * (width - iconSize - 10) / title->getBoundingBox().size.width);
        if (i % 2 == 1 || i + 1 == classes)
            top -= classHeight + 10;
    }
    line(std::string("FACE · ") + data["face"].GetString(), 12, brass, 26 * font);
    for (int i = 0; i < faces; ++i) {
        const auto& row = rows[i + classes];
        auto hit = Button::create();
        hit->ignoreContentAdaptWithSize(false);
        hit->setContentSize(Size(diameter, diameter));
        hit->setPosition(Vec2(pad + columnWidth / 2 + (i % 5) * (columnWidth + 8), top - diameter / 2));
        content->addChild(hit);
        pick(hit, row["action"].GetString(), row["text"].GetString(), !row["enabled"].GetBool());
        auto clip = ClippingNode::create();
        auto disc = DrawNode::create();
        disc->drawSolidCircle(Vec2::ZERO, diameter / 2, 0, 40, Color4F::WHITE);
        clip->setStencil(disc);
        clip->setPosition(Vec2(diameter / 2, diameter / 2));
        hit->addChild(clip);
        picture(clip, row["asset"].GetString(), diameter);
        if (!row["enabled"].GetBool()) {
            auto ring = DrawNode::create(3);
            ring->drawCircle(Vec2(diameter / 2, diameter / 2), diameter / 2, 0, 40, false, Color4F(brass));
            hit->addChild(ring);
        }
        if (i % 5 == 4 || i + 1 == faces)
            top -= diameter + 8;
    }
    button(content, "SAVE", "save", "", true, w / 2, top - 28, usable, 18 * font);
    top -= 64;
    if (canDelete) button(content, "DELETE", "delete", "", true, w / 2, top - 28, usable, 15 * font);
}


struct StatsText {
    Node* content;
    float font, density;

    Label* operator()(const std::string& value, float left, float bottom, float span, float height,
                    float sp, Color4B color, TextHAlignment align = TextHAlignment::LEFT) const {
        auto t = label(content, value, sp * font, color);
        t->setDimensions(std::max(1.f, span) * density, height * density);
        t->setOverflow(Label::Overflow::SHRINK);
        t->setAlignment(align, TextVAlignment::CENTER);
        t->setPosition(Vec2(left + span / 2, bottom + height / 2));
        return t;
    }
};

// The stats screens' header: the standard back button top left, then the title (2026-12-17: no CLOSE).
float statsHeader(Node* content, const char* title, const rapidjson::Value* back, float width, float top, float header,
                  float font, float density) {
    const StatsText text{content, font, density};
    const float backWidth = backButton(content, 0, top - std::max(0.f, header - backRowHeight) / 2, font, back);
    const float left = backWidth + 12;
    text(title, left, top - header, std::max(1.f, width - left), header, 24, gold);
    return top - header - 12;
}

// Match the nine-slice caps in the game's UI manifest.
void tutorialFrame(Node* parent, const std::string& name, float x, float bottom, float w, float h) {
    Rect caps(28, 24, 249, 77);
    if (name == "message_frame") caps = Rect(35, 29, 291, 105);
    else if (name == "you_card_frame") caps = Rect(26, 23, 324, 122);
    else if (name == "card_frame_gold") caps = Rect(19, 19, 157, 263);
    else if (name == "card_frame_fire") caps = Rect(27, 30, 141, 244);
    else if (name == "card_frame_poison") caps = Rect(32, 29, 132, 239);
    else if (name.find("card_frame_") == 0) caps = Rect(27, 26, 141, 249);
    auto frame = ui::Scale9Sprite::create(caps, "ui/" + name + ".png");
    if (!frame) return;
    const float scale = w < 160 ? .31f : .38f;
    frame->setScale(scale);
    frame->setContentSize(Size(w / scale, h / scale));
    frame->getSprite()->getTexture()->setAliasTexParameters();
    frame->setPosition(Vec2(x + w / 2, bottom + h / 2));
    parent->addChild(frame);
}

// Guide cards have room for every effect, including both halves of a hybrid spell.
float guideEffectHeight(const rapidjson::Value& effect, float font) {
    return (effect["text"].GetStringLength() > 28 ? 44.f : 30.f) * std::max(1.f, font);
}

float guideHeight(const rapidjson::Value& card, float font) {
    float height = 32 + 102 * std::max(1.f, font);
    for (const auto& effect : card["effects"].GetArray()) height += guideEffectHeight(effect, font);
    return height;
}

void guideCard(Node* content, const StatsText& text, const rapidjson::Value& card,
               float bottom, float width, float height, float font) {
    const float scale = std::max(1.f, font);
    const float pad = 17, inner = width - 2 * pad, art = std::min(60.f, inner * .25f);
    float y = bottom + height - 16;
    if (auto image = picture(content, std::string("cards/") + card["art"].GetString() + ".png", art, art))
        image->setPosition(Vec2(pad + art / 2, y - 30 * scale));
    text(card["label"].GetString(), pad + art + 12, y - 30 * scale, inner - art - 12, 30 * scale, 21, gold);
    text(card["detail"].GetString(), pad + art + 12, y - 60 * scale, inner - art - 12, 30 * scale, 17, Color4B::WHITE);
    y -= 66 * scale;
    auto icon = [&](const rapidjson::Value& item, float left, float mid, float size) {
        const auto path = std::string("icons/") + item["icon"].GetString() + ".png";
        if (auto image = picture(content, path, size, size))
            image->setPosition(Vec2(left + size / 2, mid));
    };
    for (const auto& effect : card["effects"].GetArray()) {
        const float line = guideEffectHeight(effect, font);
        y -= line;
        icon(effect, pad, y + line / 2, 24);
        text(effect["text"].GetString(), pad + 32, y, inner - 32, line, 17, Color4B::WHITE);
    }
    auto separator = LayerColor::create(Color4B(240, 228, 208, 65), inner, 1);
    separator->setPosition(Vec2(pad, y - 5));
    content->addChild(separator);
    const float slot = std::min(132.f, inner / card["modes"].Size());
    float x = pad;
    for (const auto& mode : card["modes"].GetArray()) {
        icon(mode, x, bottom + 16 + 13 * scale, 19);
        text(mode["text"].GetString(), x + 23, bottom + 16, slot - 26, 26 * scale, 13, Color4B::WHITE);
        x += slot;
    }
}

// The entire training room is a drop target, as is the YOU strip. Keep both
// stationary while a card is held. No scroll view or live Raid session here.
void practicePage(Node* page, const rapidjson::Document& data, float x, float y,
                  float w, float h, float font, float density) {
    const auto& fight = data["fight"];
    const auto& rows = data["rows"];
    const auto& monster = rows[0][0];
    const auto& hero = rows[rows.Size() - 2][0];
    const auto& hand = rows[rows.Size() - 3];
    const StatsText text{page, font, density};
    const bool wide = w > h && w >= 510;
    const float width = std::min(w, wide ? 980.f : 580.f);
    x += (w - width) / 2;
    const float back = backButton(page, x + 10, y + h - 4, font, &data["back"]);
    tutorialFrame(page, "button_frame", x, y + h - 46, back + 20, 44);
    text(data["title"].GetString(), x + back + 24, y + h - 46, width - back - 24, 44,
         21, gold, TextHAlignment::RIGHT);
    h -= 54;
    const float side = wide ? (width - 14) / 2 : width, right = x + width - side;
    const float footer = h < 290 ? 37 : 46, heroH = h < 290 ? 60 : 74;
    const float cardY = y + footer + heroH + 16;
    const float cardH = std::clamp(wide ? h - footer - heroH - 22 : h * .255f, 80.f, 196.f);
    const float prompt = std::min(104.f, std::max(70.f, h * .155f));
    const float bottom = wide ? y : cardY + cardH + 18;
    const bool party = fight.HasMember("ally");
    const bool arena = fight.HasMember("arena") && fight["arena"].GetBool();
    const bool ice = arena && fight["ice"].GetBool();
    const std::string resource = arena ? fight["powerName"].GetString() : party ? "Holy Light" : "Action";
    const float extra = rows.Size() == 5 || party ? 51 : 0;
    const Rect room(x, bottom + extra, side, std::max(42.f, y + h - prompt - 7 - bottom - extra));
    const Rect you(right, y + footer + 6, side, heroH);
    const std::string target = fight["target"].GetString();
    const std::string miss = fight["miss"].GetString();
    auto fill = [page](Rect box, Color4B color) {
        auto layer = LayerColor::create(color, box.size.width, box.size.height);
        layer->setPosition(box.origin);
        page->addChild(layer);
    };
    auto control = [&](const rapidjson::Value& item, Rect box, bool panel) {
        const std::string title = item["label"].GetString(), id = std::string("learn/") + item["action"].GetString();
        const bool focus = item["focus"].GetBool();
        if (panel) {
            tutorialFrame(page, item["frame"].GetString(), box.getMinX(), box.getMinY(), box.size.width, box.size.height);
            if (auto art = picture(page, std::string("icons/") + item["art"].GetString() + ".png", 25, 25))
                art->setPosition(Vec2(box.getMinX() + 24, box.getMidY()));
            text(title, box.getMinX() + 39, box.getMinY() + 6, box.size.width - 49, box.size.height - 12, 16,
                 focus ? Color4B::BLACK : gold, TextHAlignment::CENTER);
        }
        auto spoken = title + " " + item["detail"].GetString();
        auto hit = textHit(page, id, box.getMidX(), box.getMidY(), box.size.width, box.size.height, spoken, focus);
        sceneaccess::control(hit, id + "/" + title, spoken, playerAction(id), true, focus);
    };
    tutorialFrame(page, "message_frame", x, y + h - prompt, side, prompt);
    auto message = data["prompt"].GetString();
    auto hint = text(message, x + 15, y + h - prompt + 10, side - 30, prompt - 20, 17,
                     Color4B::WHITE, TextHAlignment::CENTER);
    sceneaccess::live(hint, "practice-prompt", message);
    auto crop = ui::Layout::create();
    crop->setContentSize(room.size);
    crop->setPosition(room.origin);
    crop->setClippingEnabled(true);
    page->addChild(crop);
    const auto backdrop = fight.HasMember("wing") ? fight["wing"].GetString() : "training_hall";
    if (auto art = picture(crop, std::string("backgrounds/background_") + backdrop + ".png", side)) {
        art->setScale(std::max(art->getScale(), room.size.height / art->getContentSize().height));
        art->setPosition(room.size / 2);
    }
    const float top = room.getMaxY();
    const bool pair = fight.HasMember("other"), done = data.HasMember("award");
    const float lane = pair ? side / 2 : side;
    std::map<std::string, Rect> boxes{{"you", you}};
    std::vector<Rect> selected;
    auto addTarget = [&](const std::string& key, const rapidjson::Value& item, Rect box) {
        if (done) return;
        boxes[key] = box;
        if (target == key || item["focus"].GetBool()) selected.push_back(box);
        control(item, box, false);
    };
    if (!done) {
        const float bar = pair ? 49 : 38;
        fill(Rect(x, top - bar, side, bar), Color4B(0, 0, 0, 196));
        for (int i = 0; i < (pair ? 2 : 1); ++i) {
            const auto& foe = i ? fight["other"] : monster;
            const float left = x + lane * i;
            const int hp = foe["meter"].GetInt();
            text(foe["label"].GetString(), left + 8, top - (pair ? 22 : 28), pair ? lane - 16 : lane / 2 - 8,
                 pair ? 20 : 25, 16, Color4B::WHITE, pair ? TextHAlignment::CENTER : TextHAlignment::LEFT);
            text(foe["detail"].GetString(), left + (pair ? 7 : lane / 2), top - (pair ? 40 : 28),
                 pair ? lane - 14 : lane / 2 - 8, pair ? 18 : 25, 15, ice ? Color4B(121, 226, 255, 255) : fight["fire"].GetBool() || pair ? gold : Color4B::WHITE,
                 pair ? TextHAlignment::CENTER : TextHAlignment::RIGHT);
            fill(Rect(left + 8, top - bar + 4, (lane - 16) * hp / 100, 5), Color4B(217, 53, 66, 255));
            const auto foeArt = std::string(arena ? "portraits/" : "monsters/") + foe["art"].GetString() + ".png";
            const float height = std::max(1.f, room.size.height - bar - 6);
            if (auto enemy = picture(page, foeArt, lane - 8, arena ? height * .8f : height)) {
                enemy->setPosition(Vec2(left + lane / 2, room.getMidY() - bar / 2));
                if (!hp) enemy->setOpacity(65);
                if (arena) {
                    auto frame = DrawNode::create();
                    const Rect bounds = enemy->getBoundingBox();
                    frame->setLineWidth(3 * density);
                    const auto color = ice ? Color4B(104, 222, 255, 255) :
                        fight["fire"].GetBool() ? Color4B(255, 102, 43, 255) : muted;
                    frame->drawRect(bounds.origin, Vec2(bounds.getMaxX(), bounds.getMaxY()), Color4F(color));
                    page->addChild(frame);
                } else if (fight["fire"].GetBool()) enemy->setColor(Color3B(255, 165, 125));
            }
            addTarget(i ? "other" : "enemy", foe, Rect(left, room.getMinY(), lane, room.size.height));
        }
    } else {
        const auto& award = data["award"];
        const bool lost = award.HasMember("lost") && award["lost"].GetBool();
        const bool motion = !data.HasMember("reduced") || !data["reduced"].GetBool();
        SoundPlayer::shared().cue(lost ? "sting.defeat" : "sting.victory");
        fill(room, Color4B(15, 8, 26, 161));
        const float icon = std::clamp(room.size.height - 88, 14.f, 78.f);
        const float center = room.getMidY();
        if (auto trophy = picture(page, std::string("icons/") + award["art"].GetString() + ".png", icon, icon)) {
            trophy->setPosition(Vec2(room.getMidX(), center + 38));
            if (!motion) {
                trophy->setOpacity(0);
                trophy->runAction(FadeIn::create(.35f));
            } else {
                float scale = trophy->getScale();
                trophy->setScale(.1f);
                trophy->runAction(EaseBackOut::create(ScaleTo::create(.48f, scale)));
            }
        }
        auto title = text(award["detail"].GetString(), x + 4, center - icon / 2 + 4, side - 8, 32,
                          24, gold, TextHAlignment::CENTER);
        title->setOpacity(0);
        title->runAction(FadeIn::create(.45f));
        if (!lost) {
            // Keep a gold burst around the medal even with reduced effects.
            for (int i = 0; i < 16; ++i) {
                const float a = i * 0.3926991f;
                const float r = (i % 2 ? .71f : .86f) * icon;
                auto star = LayerColor::create(i % 2 ? gold : Color4B::WHITE, 4, 4);
                star->setPosition(Vec2(room.getMidX() + r * std::cos(a), center + 38 + r * .58f * std::sin(a)));
                page->addChild(star);
            }
        }
        if (!lost && motion) {
            for (int i = 0; i < 48; ++i) {
                auto spark = LayerColor::create(i % 3 == 0 ? Color4B::WHITE : i % 3 == 1 ? gold : Color4B(67, 232, 213, 255),
                                                3 + i % 4, 4 + i % 6);
                spark->setPosition(Vec2((i * 41 % 53) * side / 53, room.size.height + 10));
                crop->addChild(spark, 1);
                spark->runAction(Sequence::create(DelayTime::create((i % 13) * .075f),
                    Spawn::create(MoveBy::create(1.3f + i % 4 * .22f, Vec2(i % 2 ? 38 : -38, -room.size.height - 24)),
                                  RotateBy::create(1.9f, 450), nullptr), RemoveSelf::create(), nullptr));
            }
        }
        control(award, Rect(x + side * .12f, center - icon / 2 - 42, side * .76f, 44), true);
    }
    const bool interrupt = rows.Size() == 5;
    if (party) {
        const auto& mate = fight["ally"];
        const float span = interrupt ? side * .54f : side;
        const Rect box(x, bottom, span, 45);
        tutorialFrame(page, "you_card_frame", x, bottom, span, 45);
        if (auto icon = picture(page, "icons/class_warrior.png", 29, 29))
            icon->setPosition(Vec2(x + 23, bottom + 22));
        text(mate["label"].GetString(), x + 42, bottom + 23, span - 54, 16, 14, gold);
        text(mate["detail"].GetString(), x + 42, bottom + 10, span - 54, 14, 12, Color4B::WHITE);
        fill(Rect(x + 42, bottom + 7, (span - 54) * mate["meter"].GetInt() / 100, 4), Color4B(107, 216, 135, 255));
        addTarget("ally", mate, box);
    }
    if (interrupt) {
        const float start = party ? side * .54f + 4 : 0;
        control(rows[1][0], Rect(x + start, bottom, side - start, 44), true);
    }
    tutorialFrame(page, "you_card_frame", right, you.getMinY(), side, heroH);
    if (auto icon = picture(page, std::string(arena ? "portraits/" : "icons/") + hero["art"].GetString() + ".png", 38, 38))
        icon->setPosition(Vec2(right + 31, you.getMidY()));
    text(hero["label"].GetString(), right + 56, you.getMaxY() - 27, side - 70, 18, 14, gold);
    const float gauge = side - 193;
    for (int i = 0; i < 2; ++i) {
        const float line = you.getMinY() + 8 + (1 - i) * (heroH - 36) / 2;
        const int n = fight[i ? "power" : "hp"].GetInt(), cap = fight[i ? "cap" : "maxHp"].GetInt();
        text(i ? resource : "HP", right + 56, line, 49, 16, 12, muted);
        fill(Rect(right + 107, line + 3, gauge, 10), Color4B(32, 30, 40, 255));
        fill(Rect(right + 107, line + 3, gauge * n / cap, 10),
             i ? (arena ? Color4B(79, 167, 255, 255) : Color4B(255, 142, 49, 255)) : Color4B(107, 216, 135, 255));
        if (i) for (int j = 1; j < cap; ++j)
            fill(Rect(right + 107 + gauge * j / cap, line + 3, 2, 10), Color4B(24, 21, 36, 255));
        text(std::to_string(n) + "/" + std::to_string(cap), right + side - 84, line, 70, 16, 13,
             Color4B::WHITE, TextHAlignment::RIGHT);
    }
    addTarget("you", hero, you);
    for (int i = 0; i < 2; ++i)
        control(rows[rows.Size() - 1][i], Rect(right + i * (side + 6) / 2, y, (side - 6) / 2, footer), true);

    auto ring = DrawNode::create();
    page->addChild(ring);
    auto highlight = [=](const Rect* over) {
        ring->clear();
        auto outline = [=](Rect box, Color4F color) {
            ring->drawRect(box.origin, Vec2(box.getMaxX(), box.getMaxY()), color);
        };
        ring->setLineWidth(2 * density);
        for (auto box : selected) outline(box, Color4F(gold));
        if (over) {
            ring->setLineWidth(4 * density);
            outline(*over, Color4F::GREEN);
        }
    };
    highlight(nullptr);
    const float cardW = (side - 18) / 4;
    auto active = std::make_shared<int>(-1);
    // A snapshot replacement must never remove the face under a finger.
    if (data.HasMember("tick")) {
        const std::string tick = std::string("learnTick/") + data["tick"].GetString();
        page->schedule([active, tick](float) {
            if (*active < 0) JniHelper::callStaticVoidMethod("com/ditto/runeraid/cocos/CocosReplayBridge", "pick", tick);
        }, data.HasMember("tickMs") ? .1f : 1.f, "tutorial-clock");
    }
    for (int i = 0; i < 4; ++i) {
        const auto& c = hand[i];
        const auto& b = c["borders"];
        const PlayingCardContent content{c["label"].GetString(), c["summary"].GetString(), c["image"].GetString(),
            c["cardFrame"].GetString(), c["tag"].GetString(), c["cost"].GetInt(), c["banner"].GetInt(),
            b[0].GetInt(), b[1].GetInt(), b[2].GetInt(), b[3].GetInt()};
        const std::string tap = std::string("learn/") + c["action"].GetString();
        std::vector<std::pair<Rect, std::string>> drops;
        for (const auto& entry : boxes) {
            auto key = entry.first.c_str();
            if (c.HasMember("drops") && c["drops"].HasMember(key))
                drops.emplace_back(entry.second, c["drops"][key].GetString());
            else if (c.HasMember("drop") && entry.first == target)
                drops.emplace_back(entry.second, c["drop"].GetString());
        }
        const bool focus = c.HasMember("drop") || c["focus"].GetBool();
        const bool affordable = content.cost <= fight["power"].GetInt();
        const Rect box(right + i * (cardW + 6), cardY + (focus ? 6 : 0), cardW, cardH);
        auto face = PlayingCard::create();
        page->addChild(face, 1);
        face->setPosition(box.origin);
        face->layout(content, focus ? 0xffcd5d : -1, box.size, density, font, cardH < 110);
        face->appearance(affordable, false, focus ? 1 : 0);
        if (done) continue;
        const auto spoken = content.name + ", " + std::to_string(content.cost) + " " + resource + ". " + content.rules;
        sceneaccess::control(face, "learn/card/" + content.name, spoken, playerAction(tap), true, focus);
        auto listener = EventListenerTouchOneByOne::create();
        listener->setSwallowTouches(true);
        listener->onTouchBegan = [=](Touch* touch, Event*) {
            if (*active != -1 || !box.containsPoint(page->convertToNodeSpace(touch->getLocation()))) return false;
            *active = touch->getID();
            return true;
        };
        listener->onTouchMoved = [=](Touch* touch, Event*) {
            const auto point = page->convertToNodeSpace(touch->getLocation());
            auto delta = point - page->convertToNodeSpace(touch->getStartLocation());
            if (face->getLocalZOrder() == 1) {
                if (delta.length() < 7) return;
                SoundPlayer::shared().cue("ui.card.drag");
                face->setLocalZOrder(3);
            }
            face->setPosition(box.origin + delta);
            highlight(nullptr);
            for (const auto& drop : drops)
                if (drop.first.containsPoint(point)) highlight(&drop.first);
        };
        auto reset = [=] {
            *active = -1;
            face->setLocalZOrder(1);
            face->setPosition(box.origin);
            highlight(nullptr);
        };
        listener->onTouchCancelled = [=](Touch*, Event*) { reset(); };
        listener->onTouchEnded = [=](Touch* touch, Event*) {
            const bool moved = face->getLocalZOrder() != 1;
            reset();
            if (!moved) return pick(tap);
            std::string drop;
            for (const auto& option : drops)
                if (option.first.containsPoint(page->convertToNodeSpace(touch->getLocation()))) drop = option.second;
            const bool landed = !drop.empty();
            SoundPlayer::shared().cue(landed ? "ui.card.cast" : "ui.card.return");
            pick("learn/" + (landed ? drop : miss));
        };
        page->getEventDispatcher()->addEventListenerWithSceneGraphPriority(listener, face);
    }
}

void tutorialPage(Node* page, const rapidjson::Document& data, float x, float y,
                  float w, float h, float font, float density) {
    const float width = std::min(w, 600.f);
    const auto& rows = data["rows"];
    const float prompt = std::max(112.f, 108 * font);
    auto height = [font](const rapidjson::Value& row) {
        if (row[0].HasMember("effects")) return guideHeight(row[0], font);
        if (row.Size() == 4) return 130.f;
        if (row.Size() == 3) return 86.f;
        if (!row[0]["detail"].GetStringLength()) return 54.f;
        return row[0]["meter"].GetInt() >= 0 ? 92.f : 80.f;
    };
    float need = 60 + prompt;
    for (const auto& row : rows.GetArray()) need += height(row) + 8;
    auto content = scroll(page, x + (w - width) / 2, y, Size(width, h), need, 0)->getInnerContainer();
    const StatsText text{content, font, density};
    float top = content->getContentSize().height;
    const float backWidth = backButton(content, 10, top - 4, font, &data["back"]);
    tutorialFrame(content, "button_frame", 0, top - 46, backWidth + 20, 44);
    text(data["title"].GetString(), backWidth + 30, top - 48, width - backWidth - 30, 48, 22, gold);
    top -= 56;
    const auto message = data["prompt"].GetString();
    tutorialFrame(content, "message_frame", 0, top - prompt, width, prompt);
    auto hint = text(message, 20, top - prompt + 13, width - 40, prompt - 26, 17,
                     Color4B::WHITE, TextHAlignment::CENTER);
    sceneaccess::live(hint, "practice-prompt", message);
    top -= prompt + 5;
    auto rect = [&](float left, float bottom, float span, float tall, Color4B color) {
        auto layer = LayerColor::create(color, span, tall);
        layer->setPosition(Vec2(left, bottom));
        content->addChild(layer);
    };
    for (const auto& row : rows.GetArray()) {
        const float span = (width + 6) / row.Size() - 6, tall = height(row);
        const bool hand = row.Size() == 4;
        float left = 0;
        top -= tall;
        for (const auto& item : row.GetArray()) {
            const std::string art = item["art"].GetString(), action = item["action"].GetString();
            const std::string title = item["label"].GetString(), detail = item["detail"].GetString();
            const bool focus = item["focus"].GetBool(), monster = art.find("monster_") == 0;
            tutorialFrame(content, item["frame"].GetString(), left, top, span, tall);
            if (item.HasMember("effects")) {
                guideCard(content, text, item, top, span, tall, font);
                continue;
            }
            const bool mode = row.Size() == 3, vertical = hand || mode;
            const float size = monster ? 66 : mode ? 32 : row.Size() == 2 ? 30 : hand ? std::min(46.f, span - 18) : 50;
            const auto path = (monster ? "monsters/" : art.find("card_") == 0 ? "cards/" : "icons/") + art + ".png";
            if (auto image = picture(content, path, size, size))
                image->setPosition(Vec2(left + (vertical ? span / 2 : size / 2 + 13),
                                        top + (vertical ? tall - size / 2 - 11 : tall / 2)));
            const float pad = vertical ? 9 : size + 17;
            const float inside = span - pad - 10;
            const float block = hand ? 61 : mode ? 32 : tall - 20;
            const float sub = detail.empty() ? 0 : hand ? 21 : block / 2;
            const Color4B ink(40, 20, 34, 255);
            text(title, left + pad, top + 10 + sub, inside, block - sub, vertical ? 14 : 17,
                 focus ? ink : gold, TextHAlignment::CENTER);
            if (sub) text(detail, left + pad, top + 10, inside, sub, 14,
                          focus ? ink : Color4B::WHITE, TextHAlignment::CENTER);
            const int meter = item["meter"].GetInt();
            if (meter > 0) rect(left + pad, top + 11, inside * meter / 100, 4,
                                monster ? Color4B(232, 68, 68, 255) : focus ? ink : gold);
            if (!action.empty()) {
                // Several incorrect targets share a hint destination. Give each its own TalkBack key.
                const auto id = "learn/" + action;
                const auto spoken = title + " " + detail;
                auto hit = textHit(content, id, left + span / 2, top + tall / 2, span, tall, spoken, focus);
                sceneaccess::control(hit, id + "/" + title, spoken, playerAction(id), true, focus);
            }
            left += span + 6;
        }
        top -= 8;
    }
}

void prizeHistory(Node* page, const rapidjson::Document& data, float x, float y, float w, float h,
                  float font, float density, float offset) {
    const auto& cards = data["cards"];
    const float width = std::min(w, 688.f), pad = std::min(12.f, width * .04f);
    const float header = std::max(46.f, 38 * font);
    const float intro = 44 * font, meta = 22 * font, summary = 35 * font, codeRow = 40 * font, note = 32 * font;
    const float qr = std::min(200.f, width - pad * 2);
    auto cardHeight = [&](const rapidjson::Value& c) {
        return 2 * pad + meta + summary + (c.HasMember("code") ? codeRow : 0)
             + (c.HasMember("note") ? note : 0) + (c.HasMember("qr") ? qr + 10 : 0);
    };
    float need = header + 12 + intro + (cards.Empty() ? 56 * font : 0);
    for (const auto& c : cards.GetArray()) need += cardHeight(c) + 12;
    auto content = scroll(page, x + (w - width) / 2, y, Size(width, h), need, offset)->getInnerContainer();
    const StatsText text{content, font, density};
    const rapidjson::Value* back = data.HasMember("back") ? &data["back"] : nullptr;
    float top = statsHeader(content, "MY CODES", back, width, content->getContentSize().height, header, font, density);
    text("Your hero's prize codes from past runs and Arena matches on this device. Show one to a host to claim a prize.",
         0, top - intro, width, intro, 11, muted);
    top -= intro;
    if (cards.Empty())
        text(data["loading"].GetBool() ? "Checking…" : "No codes yet. Finish a run or an Arena match to get one.",
             0, top - 56 * font, width, 56 * font, 15, muted);
    for (const auto& c : cards.GetArray()) {
        auto panel = DrawNode::create();
        content->addChild(panel, -1);
        const auto fill = Color4F(.13f, .10f, .18f, 1);
        roundedPanel(panel, Rect(1, top - cardHeight(c), width - 2, cardHeight(c)), 10, fill, fill);
        const float inner = width - 2 * pad, kind = std::min(56 * font, inner * .22f);
        top -= pad;
        text(c["kind"].GetString(), pad, top - meta, kind, meta, 12, gold);
        text(c["when"].GetString(), pad + kind, top - meta, inner * .65f - kind, meta, 12, muted);
        text(c["outcome"].GetString(), pad + inner * .65f, top - meta, inner * .35f, meta, 12,
             Color4B::WHITE, TextHAlignment::RIGHT);
        top -= meta;
        text(c["summary"].GetString(), pad, top - summary, inner, summary, 15, Color4B::WHITE);
        top -= summary;
        if (c.HasMember("code")) {
            const bool expanded = c.HasMember("qr");
            const float qrButton = std::min(inner * .27f, 92.f * font);
            const float claimed = c["claimed"].GetStringLength() ? std::min(inner * .25f, 105 * font) : 0;
            const float codeWidth = inner - qrButton - claimed - 4;
            const std::string action = c["action"].GetString();
            auto code = Label::createWithSystemFont(c["code"].GetString(), "monospace", 18 * font * density);
            code->setScale(1 / density);
            code->setTextColor(gold);
            code->setAnchorPoint(Vec2(0, .5f));
            code->setPosition(Vec2(pad, top - codeRow / 2));
            fit(code, codeWidth);
            content->addChild(code);
            auto hit = Button::create();
            hit->ignoreContentAdaptWithSize(false);
            hit->setContentSize(Size(codeWidth, codeRow));
            hit->setPosition(Vec2(pad + codeWidth / 2, top - codeRow / 2));
            hit->setPropagateTouchEvents(true);
            content->addChild(hit);
            sceneaccess::control(hit, "copy/" + action,
                                 std::string("Copy prize code ") + c["code"].GetString(),
                                 playerAction("copy/" + action), true, false, playerAction("copy/" + action));
            std::chrono::steady_clock::time_point start;
            hit->addTouchEventListener([action, start, density]
                                       (Ref* sender, ui::Widget::TouchEventType type) mutable {
                using namespace std::chrono;
                auto widget = static_cast<Button*>(sender);
                if (type == ui::Widget::TouchEventType::BEGAN) start = steady_clock::now();
                if (type == ui::Widget::TouchEventType::ENDED && steady_clock::now() - start >= milliseconds(500)
                    && widget->getTouchEndPosition().distance(widget->getTouchBeganPosition()) < 10 * density)
                    pick("copy/" + action);
            });
            if (claimed > 0)
                text(c["claimed"].GetString(), pad + codeWidth, top - codeRow, claimed, codeRow,
                     12, Color4B(115, 217, 140, 255), TextHAlignment::CENTER);
            button(content, expanded ? "HIDE QR" : "QR", action, "", true, width - pad - qrButton / 2,
                   top - codeRow / 2, qrButton, 13 * font, codeRow - 2, ButtonContent::Center);
            top -= codeRow;
            if (expanded) {
                drawPrizeQr(panel, c["qr"], Vec2(width / 2, top - 5 - qr / 2), qr, density);
                top -= qr + 10;
            }
        }
        if (c.HasMember("note")) {
            text(c["note"].GetString(), pad, top - note, inner, note, 11,
                 c.HasMember("code") ? Color4B(255, 123, 69, 255) : muted);
            top -= note;
        }
        top -= pad + 12;
    }
}

ui::Layout* buildSettingsContent(const rapidjson::Document& data, float width, float font, float density) {
    const Color4B bright(255, 214, 94, 255), paper(242, 235, 217, 255), dark(20, 15, 28, 255);
    const float pad = std::min(14.f, width * .05f);
    const float inner = width - 2 * pad;
    auto content = ui::Layout::create();
    content->setAnchorPoint(Vec2::ZERO);
    const StatsText text{content, font, density};
    float top = -14;
    for (const auto& section : data["sections"].GetArray()) {
        const float sectionTop = top;
        top -= pad;
        text(section["title"].GetString(), pad, top - 25 * font, inner, 25 * font, 20, bright);
        top -= 25 * font + 10;
        for (const auto& row : section["rows"].GetArray()) {
            const std::string style = row["style"].GetString();
            const auto& cells = row["cells"];
            if (style == "peer") {
                const auto& c = cells[0];
                auto card = DrawNode::create();
                content->addChild(card);
                const float height = 52 + 75 * font;
                const Color4F fill(.13f, .10f, .18f, 1);
                roundedPanel(card, Rect(pad, top - height, inner, height), 8, fill, fill);
                card->drawSolidCircle(Vec2(pad + 12, top - 16 * font), 4.5f, 0, 16,
                    c["connected"].GetBool() ? Color4F(.45f,.85f,.55f,1) : Color4F(1,.48f,.27f,1));
                text(c["text"].GetString(), pad + 23, top - 32 * font, inner * .72f - 23, 32 * font, 15, paper);
                text(c["rtt"].GetString(), pad + inner * .72f, top - 32 * font, inner * .28f - 8, 32 * font,
                     22, bright, TextHAlignment::RIGHT);
                text(c["hint"].GetString(), pad + 8, top - 52 * font, inner - 16, 20 * font, 12, bright);
                auto graph = DrawNode::create(2);
                card->addChild(graph);
                graph->setPosition(Vec2(pad + 8, top - 52 * font - 44));
                drawRttGraph(graph, c["history"], inner - 16, 44, Color4F(bright), Color4F(.73f,.68f,.82f,.35f));
                text(c["rates"].GetString(), pad + 8, top - height + 3, inner - 16, 23 * font, 11, muted);
                top -= height + 10;
                continue;
            }
            if (style == "note" || style == "label") {
                const bool heading = style == "label";
                auto t = label(content, cells[0]["text"].GetString(), (heading ? 13 : 12) * font, muted, heading);
                t->setDimensions(inner * density, 0);
                t->setAlignment(TextHAlignment::LEFT, TextVAlignment::TOP);
                t->setAnchorPoint(Vec2(0, 1));
                t->setPosition(Vec2(pad, top));
                top -= std::max((heading ? 16 : 15) * font, t->getBoundingBox().size.height) + 10;
                continue;
            }
            const bool radio = style == "radio", picks = style == "picks";
            const int count = static_cast<int>(cells.Size());
            const int columns = std::max(1, std::min(count, int((inner + 8) / (65 * font + 8))));
            const float cellW = (inner + 8) / columns - 8;
            const float height = radio ? 52 + std::max(48.f, 57 * font) : (picks ? std::max(52.f, 44 * font) : std::max(44.f, 37 * font));
            for (int index = 0; index < count; ++index) {
                const auto& cell = cells[index];
                const bool selected = cell["selected"].GetBool(), enabled = cell["enabled"].GetBool();
                const std::string title = cell["text"].GetString(), action = cell["action"].GetString();
                const float left = pad + (index % columns) * (cellW + 8);
                const float center = left + cellW / 2, middle = top - height / 2;
                if (radio || picks) {
                    auto ink = DrawNode::create();
                    content->addChild(ink);
                    const Rect rect(left + 1, top - height + 1, cellW - 2, height - 2);
                    const Color4F outline(1,.84f,.37f,selected ? .9f : .4f);
                    if (picks) {
                        // The pixel button (as MY CODES), with a gold face when selected (ui/button_frame_on), as Swift ConfigPick.
                        auto tile = ui::Scale9Sprite::create(Rect(28, 24, 249, 77), selected ? "ui/button_frame_on.png" : "ui/button_frame.png");
                        if (tile) {
                            tile->setScale(.35f);
                            tile->setContentSize(Size(rect.size.width / .35f, rect.size.height / .35f));
                            tile->setPosition(Vec2(rect.getMidX(), rect.getMidY()));
                            tile->getSprite()->getTexture()->setAliasTexParameters();
                            if (!enabled) tile->setOpacity(110);
                            content->addChild(tile);
                        } else roundedPanel(ink, rect, 10, selected ? Color4F(bright) : Color4F(.13f,.10f,.18f,1), outline);
                    } else roundedPanel(ink, rect, 10, Color4F(.13f,.10f,.18f,1), outline);
                    const auto color = !enabled ? muted : (picks && selected ? dark : paper);
                    if (radio) {
                        if (selected) {
                            auto frame = ui::Scale9Sprite::create(Rect(42, 51, 108, 158), "ui/hero_card_frame.png");
                            if (frame) {
                                frame->setScale(.5f);
                                frame->setContentSize(Size(cellW * 2, height * 2));
                                frame->setPosition(Vec2(center, middle));
                                frame->getSprite()->getTexture()->setAliasTexParameters();
                                if (!enabled) frame->setOpacity(110);
                                content->addChild(frame);
                            }
                        }
                        const float inset = std::min(24.f, cellW * .07f);
                        const float iconSize = std::min(48.f, cellW * .15f);
                        if (auto icon = picture(content, cell["icon"].GetString(), iconSize, iconSize)) {
                            icon->setPosition(Vec2(left + inset + iconSize / 2, middle));
                            if (!selected || !enabled) icon->setOpacity(110);
                        }
                        const float badge = std::min(52.f, cellW * .17f);
                        const float pillH = std::min(27 * font, height - 20);
                        const float pillX = left + cellW - inset - badge;
                        auto pill = DrawNode::create();
                        content->addChild(pill);
                        const Color4F pillColor = selected ? Color4F(.45f,.85f,.55f,1) : Color4F(0,0,0,.4f);
                        roundedPanel(pill, Rect(pillX, middle - pillH / 2, badge, pillH), pillH / 2, pillColor, pillColor);
                        text(selected ? "ON" : "OFF", pillX, middle - pillH / 2, badge, pillH,
                             15, selected ? dark : muted, TextHAlignment::CENTER);
                        const float tx = left + inset + iconSize + 10;
                        const float available = pillX - tx - 5;
                        text(title, tx, middle + 3 * font, available, 24 * font, 18, selected ? bright : paper);
                        text(enabled ? cell["hint"].GetString() : "Not available on this device.", tx,
                             middle - 32 * font, available, 36 * font, 11, muted);
                    } else {
                        const bool hint = cell["hint"].GetStringLength() > 0;
                        text(title, left + 3, hint ? middle : top - height, cellW - 6, hint ? height * .46f : height,
                             13, color, TextHAlignment::CENTER);
                        if (hint) text(cell["hint"].GetString(), left + 3, top - height + 3, cellW - 6,
                                       height * .45f, 9, color, TextHAlignment::CENTER);
                    }
                    const std::string hint =
                        !enabled && radio ? "Not available on this device." : cell["hint"].GetString();
                    textHit(content, action, center, middle, cellW, height,
                            hint.empty() ? title : title + ", " + hint, selected, enabled);
                } else {
                    button(content, title, action, "", enabled, center, middle, cellW, 15 * font,
                           height, ButtonContent::Center);
                }
                if (index % columns == columns - 1 || index + 1 == count) top -= height + 10;
            }
        }
        top -= pad - 10;
        auto panel = DrawNode::create();
        content->addChild(panel, -1);
        roundedPanel(panel, Rect(1, top, width - 2, sectionTop - top), 12,
                     Color4F(.13f,.10f,.18f,.55f), Color4F(1,.84f,.37f,.25f));
        top -= 14;
    }
    // No CLOSE at the end (2026-12-17): the header's standard back button leaves (SettingsSheet).
    content->setContentSize(Size(width, 8 - top));
    return content;
}

void leaderboard(Node* page, const rapidjson::Document& data, float x, float y, float w, float h,
                 float font, float density, float offset) {
    const Color4B boardGold(255, 214, 94, 255), boardText(242, 235, 217, 255), boardBg(20, 15, 28, 255);
    const Color4F boardPanel(.13f, .10f, .18f, 1);
    const float width = std::min(w, 688.f);
    const float pad = std::min(14.f, width * .05f);
    const float header = std::max(46.f, 38 * font);
    const float rowHeight = std::max(38.f, 35 * font);
    const bool hasEvent = data["event"].GetStringLength() > 0;
    const float filterHeight = (hasEvent ? 53 : 32) * font;
    const float noteHeight = 36 * font;
    const auto& sections = data["sections"];
    const auto sectionHeight = [&](const rapidjson::Value& section) {
        return 2 * pad + 26 * font + section["entries"].Size() * rowHeight;
    };
    float need = header + 12 + filterHeight + noteHeight;
    for (const auto& section : sections.GetArray())
        need += sectionHeight(section) + 14;
    if (sections.Empty())
        need += 58 * font;
    auto area = scroll(page, x + (w - width) / 2, y, Size(width, h), need, offset);
    auto content = area->getInnerContainer();
    float top = content->getContentSize().height;
    const StatsText text{content, font, density};
    top = statsHeader(content, "LEADERBOARD", data.HasMember("back") ? &data["back"] : nullptr, width, top, header, font,
                      density);
    if (hasEvent) {
        const float choice = (width - 8) / 2;
        for (int i = 0; i < 2; ++i) {
            const bool selected = data["allTime"].GetBool() == (i == 1);
            const float left = i * (choice + 8);
            const Rect rect(left, top - filterHeight + 5, choice, filterHeight - 5);
            auto ink = DrawNode::create();
            content->addChild(ink, -1);
            auto border = Color4F(boardGold);
            border.a = selected ? 1 : .4f;
            roundedPanel(ink, rect, 10, selected ? Color4F(boardGold) : boardPanel, border, 1.5f);
            const auto foreground = selected ? boardBg : boardText;
            text(i ? "ALL TIME" : data["event"].GetString(), left + 4, top - filterHeight * .58f,
                 choice - 8, filterHeight * .53f, 13, foreground, TextHAlignment::CENTER);
            text(i ? "every record" : "this event", left + 4, rect.getMinY(), choice - 8,
                 filterHeight * .38f, 9, foreground, TextHAlignment::CENTER);
            textHit(content, i ? "allTime" : "thisEvent", rect.getMidX(), rect.getMidY(), choice,
                    rect.size.height, i ? "All time" : data["event"].GetString(), selected);
        }
    } else {
        text("ALL TIME · no event set (System Configuration → EVENT)", 0, top - filterHeight,
             width, filterHeight, 12, muted);
    }
    top -= filterHeight;
    text("Bot runs and matches are never ranked. Updates as records sync in.", 0, top - noteHeight,
         width, noteHeight, 12, muted);
    top -= noteHeight;
    if (sections.Empty())
        text("No ranked runs or matches yet.", 0, top - 58 * font, width, 58 * font, 15, muted);
    for (const auto& section : sections.GetArray()) {
        const float sectionH = sectionHeight(section);
        auto panel = DrawNode::create();
        content->addChild(panel, -1);
        roundedPanel(panel, Rect(1, top - sectionH, width - 2, sectionH), 12, boardPanel,
                     Color4F(1.f, .84f, .37f, .25f));
        top -= pad;
        text(section["title"].GetString(), pad, top - 26 * font, width - pad * 2, 26 * font, 18, gold);
        top -= 26 * font;
        for (const auto& entry : section["entries"].GetArray()) {
            const int rank = entry["rank"].GetInt();
            const float rankW = std::min(26.f * font, width * .1f);
            text(std::to_string(rank), pad, top - rowHeight, rankW, rowHeight, 18,
                 rank == 1 ? gold : muted, TextHAlignment::RIGHT);
            float left = pad + rankW + 8;
            if (entry["portrait"].GetStringLength()) {
                const float side = std::min(30.f, width * .09f);
                if (auto face = picture(content, entry["portrait"].GetString(), side, side))
                    face->setPosition(Vec2(left + side / 2, top - rowHeight / 2));
                left += side + 8;
            }
            const float valueW = std::min(85.f * font, width * .24f);
            const float names = width - pad - left - valueW - 4;
            text(entry["name"].GetString(), left, top - rowHeight * .57f, names,
                 rowHeight * .57f, 15, Color4B::WHITE);
            text(entry["detail"].GetString(), left, top - rowHeight, names, rowHeight * .43f, 11, muted);
            text(entry["value"].GetString(), width - pad - valueW, top - rowHeight, valueW,
                 rowHeight, 17, gold, TextHAlignment::RIGHT);
            top -= rowHeight;
        }
        top -= pad + 14;
    }
}

} // namespace

namespace player {
ui::Layout* settingsContent(const rapidjson::Document& data, float width, float font, float density) {
    return buildSettingsContent(data, width, font, density);
}

Button* brandTarget(std::function<void()> tap) {
    auto hit = Button::create();
    hit->ignoreContentAdaptWithSize(false);
    hit->setPropagateTouchEvents(true);
    sceneaccess::control(hit, "brand", "Kinbrava Mesh", tap);
    // A swipe can start and end on the wide wordmark. Count only completed taps.
    bool moved = false;
    hit->addTouchEventListener([tap, moved](Ref* sender, ui::Widget::TouchEventType type) mutable {
        auto button = static_cast<Button*>(sender);
        if (type == ui::Widget::TouchEventType::BEGAN) moved = false;
        if (type == ui::Widget::TouchEventType::MOVED) {
            const auto start = button->convertToNodeSpace(button->getTouchBeganPosition());
            const auto now = button->convertToNodeSpace(button->getTouchMovePosition());
            if (start.distance(now) > 10) moved = true;
        }
        if (type == ui::Widget::TouchEventType::ENDED && !moved) tap();
    });
    return hit;
}

float scrollOffset(Node* page) {
    if (!page)
        return 0;
    auto area = dynamic_cast<ScrollView*>(page->getChildByName("page-scroll"));
    if (!area)
        return 0;
    return area->getInnerContainerPosition().y + area->getInnerContainerSize().height -
           area->getContentSize().height;
}

Node* arenaPrize(const rapidjson::Value& prize, Size viewport, float density, float font, bool compact,
                float offset) {
    auto page = Node::create();
    page->setName("arena-prize");
    page->setScale(density);
    const bool recorded = prize["code"].IsString();
    const float width = std::min(420.f, viewport.width);
    const float qr = std::min(compact ? 132.f : 176.f, width - 24);
    const float titleH = 30 * font, codeH = 34 * font, noteH = 34 * font;
    const bool unranked = recorded && !prize["ranked"].GetBool();
    const std::string claimed = prize["claimed"].GetString();
    const float panelH = 24 + titleH + 8 + noteH + (recorded ? qr + codeH + 16 : 0)
                         + (unranked ? noteH + 8 : 0) + (claimed.empty() ? 0 : noteH + 8);
    const float buttonH = std::max(44.f, 34 * font);
    auto content = scroll(page, (viewport.width-width)/2, 0, Size(width, viewport.height),
                          panelH + 20 + buttonH, offset)->getInnerContainer();
    float top = content->getContentSize().height;
    auto panel = DrawNode::create();
    content->addChild(panel, -1);
    roundedPanel(panel, Rect(1, top-panelH+1, width-2, panelH-2), 12, Color4F(.13f,.1f,.18f,1),
                 Color4F(1,.84f,.37f,recorded ? .8f : .3f), 2);
    const StatsText text{content, font, density};
    top -= 12;
    auto line = [&](const std::string& value, float height, float sp, Color4B ink) {
        text(value, 12, top-height, width-24, height, sp, ink, TextHAlignment::CENTER);
        top -= height + 8;
    };
    line(recorded ? "SAVE THIS CODE TO CLAIM A PRIZE" : "SAVING YOUR PRIZE CODE…", titleH,
         compact ? 14 : 17, recorded ? gold : muted);
    if (recorded) {
        drawPrizeQr(panel, prize["qr"], Vec2(width/2, top-qr/2), qr, density);
        top -= qr + 8;
        const std::string value = prize["code"].GetString();
        auto code = Label::createWithSystemFont(value, "monospace", (compact ? 20 : 26)*font*density);
        code->setScale(1/density);
        fit(code, width-24);
        code->setPosition(Vec2(width/2, top-codeH/2));
        content->addChild(code);
        std::string spoken = "Prize code";
        for (char digit : value) spoken += std::string(" ") + digit;
        sceneaccess::control(code, "result-code", spoken, {});
        top -= codeH + 8;
    }
    line(recorded ? "Take a screenshot. Whoever shows this code at a host claims the prize."
                  : "It shows here once this match's record is saved.", noteH, 11, muted);
    if (unranked) line("Bots played, so this one isn't on the leaderboard.", noteH, 11, Color4B(255,122,69,255));
    if (!claimed.empty()) line(claimed, noteH, 12, Color4B(115,217,140,255));
    button(content, "Back to the lobby", "arena-result/leave", "", true, width/2, top-16-buttonH/2,
           std::min(width, 220.f), 15*font, buttonH, ButtonContent::Center);
    return page;
}

namespace {
// Decode once per menu. The sprite owns its clock and a private texture, so
// leaving the page releases both without changing the shared PNG cache.
Sprite* castle(Node* parent, float screenW, bool still) {
    constexpr auto path = "backgrounds/background_menu.png";
    if (still) return picture(parent, path, screenW);
    auto image = std::make_shared<Image>();
    if (!image->initWithImageFile(path) || image->getWidth() != RRFX_MENU_WIDTH ||
        image->getHeight() != RRFX_MENU_HEIGHT || image->getPixelFormat() != backend::PixelFormat::RGBA8888 ||
        image->getDataLen() != RRFX_MENU_BYTES)
        return picture(parent, path, screenW);
    auto texture = new Texture2D();
    texture->autorelease();
    if (!texture->initWithImage(image.get())) return picture(parent, path, screenW);
    texture->setAliasTexParameters();
    auto sprite = Sprite::createWithTexture(texture);
    sprite->setScale(screenW / sprite->getContentSize().width);
    parent->addChild(sprite);
    auto pixels = std::make_shared<std::vector<uint8_t>>(RRFX_MENU_BYTES);
    sprite->schedule([image, pixels, texture](float) {
        const auto now = std::chrono::steady_clock::now().time_since_epoch();
        rrfx_menu_frame(image->getData(), pixels->data(), std::chrono::duration<double>(now).count());
        texture->updateWithData(pixels->data(), 0, 0, RRFX_MENU_WIDTH, RRFX_MENU_HEIGHT);
    }, 1.f / RRFX_MENU_FPS, "castle");
    return sprite;
}
} // namespace

Node* makePage(const rapidjson::Document& data, Node* previous) {
    const float offset = scrollOffset(previous);
    auto previousStrip = previous ? utils::findChild<ScrollView*>(previous, "hero-strip") : nullptr;
    auto page = Node::create();
    const std::string route = data["page"].GetString();
    page->setName(route);
    const bool menu = route == "MENU";
    const float d = JniHelper::callStaticFloatMethod(bridge, "displayDensity");
    const float font = JniHelper::callStaticFloatMethod(bridge, "displayFontScale");
    const auto px = Director::getInstance()->getVisibleSize();
    const auto safe = currentSafeAreaInsets();
    page->setScale(d);
    float screenW = px.width / d, screenH = px.height / d;
    float w = (px.width - safe.left - safe.right) / d, h = (px.height - safe.top - safe.bottom) / d;
    float x = safe.left / d + 16, y = safe.bottom / d;
    bool wide = w >= 600 && w >= h * .85f;
    bool tight = h < (wide ? 520 : 720);
    bool shortWindow = wide && tight;
    const bool large = std::min(w, h) >= 600;
    y += shortWindow ? 8 : 16;
    w = std::max(1.f, w - 32);
    h = std::max(1.f, h - (shortWindow ? 16 : 32));
    auto bg = LayerColor::create(
        (data.HasMember("join") || route == "LEADERBOARDS" || route == "CODES") ? Color4B(20, 15, 28, 255) : menu ? Color4B::BLACK : (route == "ARENA" || route == "TOURNAMENT" ? Color4B(22, 22, 26, 255) : Color4B(26, 21, 36, 255)),
        screenW, screenH);
    page->addChild(bg);
    if (menu || (route == "TUTORIAL" && !data.HasMember("fight"))) {
        auto art = menu ? castle(bg, screenW, data.HasMember("still") && data["still"].GetBool())
                        : picture(bg, "backgrounds/background_training_hall.png", screenW);
        if (art) {
            art->setScale(std::max(art->getScale(), screenH / art->getContentSize().height));
            art->setPosition(Vec2(screenW / 2, menu ? screenH - art->getBoundingBox().size.height / 2 : screenH / 2));
        }
        auto scrim = LayerGradient::create(Color4B(0, 0, 0, menu ? 82 : 128), Color4B(0, 0, 0, menu ? 199 : 204), Vec2(0, -1));
        scrim->setContentSize(Size(screenW, screenH));
        bg->addChild(scrim);
    }
    // The page's standard back button (Kotlin `CocosBack`: where Back goes); none on the Main screen.
    const rapidjson::Value* back = data.HasMember("back") ? &data["back"] : nullptr;
    if (data.HasMember("join")) {
        raidJoin(page, data["join"], back, x, y, w, h, font, shortWindow, offset, previousStrip);
        return page;
    }
    if (data.HasMember("arenaLobby")) {
        arenaLobby(page, data["arenaLobby"], data["title"].GetString(), back, x, y, w, h, font, offset, previousStrip);
        return page;
    }
    if (data.HasMember("tournament")) {
        tournamentPage(page, data["tournament"], data["title"].GetString(), x, y, w, h, font, d, offset, previousStrip);
        return page;
    }
    if (route == "TUTORIAL") {
        if (data.HasMember("fight")) practicePage(page, data, x, y, w, h, font, d);
        else tutorialPage(page, data, x, y, w, h, font, d);
        return page;
    }
    if (route == "CODES") {
        prizeHistory(page, data, x, y, w, h, font, d, offset);
        return page;
    }
    if (route == "LEADERBOARDS") {
        leaderboard(page, data, x, y, w, h, font, d, offset);
        return page;
    }
    if (route == "HERO") {
        spellbook(page, data, safe.left / d + 8, safe.bottom / d + 12,
                  std::max(1.f, (px.width - safe.left - safe.right) / d - 16),
                  std::max(1.f, (px.height - safe.top - safe.bottom) / d - 24), font, offset);
        return page;
    }
    const auto& rows = data["rows"];
    const float rowsHeight = rows.Size() ? rows.Size() * 64.f - 8 : 0;
    Brand brand = menu ? brandBlock(large, shortWindow ? std::min(150.f, h * .45f)
                                                       : (large   ? 210
                                                          : tight ? 120
                                                                  : 160))
                       : Brand{nullptr, 0};
    const std::string code = data["device"].GetString();
    const std::string clientVersion = menu ? data["clientVersion"].GetString() : "";
    const float footerHeight = 18 * font + 10 + std::max(18.f, 18 * font) + 4 + 15 * font;
    float need = rowsHeight;
    if (menu && !shortWindow)
        need += brand.height + footerHeight + 28;
    else if (!menu)
        need += 48;
    else
        need += 8;
    float col = menu && shortWindow ? (w - 24) / 2 : w;
    // Off the Main screen: the standard back button top left, over the page (2026-12-17); none where Back is blocked
    // (the Raid page reconnecting to its table: LEAVE is the way out).
    const float backRow = menu || !backShown(back) ? 0 : backRowHeight + 8;
    if (!menu) backButton(page, x, y + h, font, back);
    auto area = scroll(page, x + (menu && shortWindow ? col + 24 : 0), y, Size(col, std::max(1.f, h - backRow)), need,
                       offset);
    auto content = area->getInnerContainer();
    float top = (std::max(h, need) + need) / 2;
    if (menu && shortWindow) {
        const float brandTop = y + (h + brand.height + 10 + footerHeight) / 2;
        page->addChild(brand.node);
        brand.node->setPosition(Vec2(x + col / 2, brandTop));
        footer(page, x + col / 2, brandTop - brand.height - 10, code, clientVersion, font);
        top -= 4;
    } else if (menu) {
        content->addChild(brand.node);
        brand.node->setPosition(Vec2(col / 2, top));
        top -= brand.height + 14;
    } else {
        label(content, data["title"].GetString(), 20 * font, gold)->setPosition(Vec2(col / 2, top - 10));
        top -= 36;
    }
    for (const auto& row : rows.GetArray()) {
        std::string action = row["action"].GetString();
        if (!action.empty()) {
            button(content, row["text"].GetString(), action, row["asset"].GetString(),
                   row["enabled"].GetBool(), col / 2, top - 28, std::min(340.f, col), 18 * font);
        } else {
            auto item = label(content, row["text"].GetString(), 16 * font, muted);
            item->setDimensions(std::min(340.f, col) * d, 56 * d);
            item->setAlignment(TextHAlignment::CENTER, TextVAlignment::CENTER);
            item->setPosition(Vec2(col / 2, top - 28));
        }
        top -= 64;
    }
    if (menu && !shortWindow)
        footer(content, col / 2, top - 6, code, clientVersion, font);
    return page;
}
} // namespace player
