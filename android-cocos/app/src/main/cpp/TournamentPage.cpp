// The PvP Tournament page (CocosTournamentScreen.kt builds the blocks; twin of RRNet TournamentLobbyView,
// TournamentLadderView, TourneyMatchCard and TourneyWatchScreen): one stacked column on the flat Arena background in the
// Swift palette. Every word and every enabled flag comes from Kotlin; nothing here decides a rule.
#include "TournamentPage.h"
#include "PlayerWidgets.h"
#include "RoundedPanel.h"
#include "SceneAccessibility.h"
#include "ui/CocosGUI.h"
#include <algorithm>
#include <vector>

USING_NS_CC;
using cocos2d::ui::Button;
using cocos2d::ui::ScrollView;
using namespace player::kit;

namespace {
namespace tourney {
const Color4B gold(255, 214, 94, 255), text(242, 235, 217, 255), muted(186, 173, 209, 255),
    warn(255, 122, 69, 255), ok(115, 217, 140, 255);
const Color4F panelFill(.13f, .10f, .18f, 1), clear(0, 0, 0, 0);

const Color4B& color(const std::string& name) {
    if (name == "ok") return ok;
    if (name == "warn") return warn;
    if (name == "gold") return gold;
    if (name == "muted") return muted;
    return text;
}

void press(Button* hit) {
    hit->addTouchEventListener([](Ref* sender, ui::Widget::TouchEventType type) {
        auto node = static_cast<Node*>(sender);
        if (type == ui::Widget::TouchEventType::MOVED) return;
        node->stopAllActions();
        node->runAction(EaseSineOut::create(ScaleTo::create(.08f, type == ui::Widget::TouchEventType::BEGAN ? .96f : 1.f)));
    });
}

// TourneyActionButton: the pixel button frame, the tourney_* icon and the title centred together, in the tint;
// dimmed when disabled.
float actionButton(Node* body, const rapidjson::Value& b, float w, float top, float font) {
    const bool enabled = b["enabled"].GetBool();
    const std::string title = b["text"].GetString(), action = b["action"].GetString();
    const float height = std::max(60.f, 38 + 22 * font);
    auto hit = textHit(body, action, w / 2, top - height / 2, w, height, title, false, enabled);
    if (auto border = ui::Scale9Sprite::create(Rect(28, 24, 249, 77), "ui/button_frame.png")) {
        border->setScale(.45f);
        border->setContentSize(Size(w / .45f, height / .45f));
        border->getSprite()->getTexture()->setAliasTexParameters();
        border->setPosition(Vec2(w / 2, height / 2));
        hit->addChild(border);
    }
    // Disabled: the icon in greys (Swift `.saturation(0)`). WATCH and STOP WATCHING have none ("").
    Node* icon = nullptr;
    const std::string art = b["icon"].GetString();
    if (art.empty()) {
    } else if (enabled) {
        icon = picture(hit, art, 32, 32);
    } else if (auto gray = ui::Scale9Sprite::create(art)) {
        gray->getTexture()->setAliasTexParameters();
        const auto size = gray->getContentSize();
        gray->setScale(32 / std::max(size.width, size.height));
        gray->setState(ui::Scale9Sprite::State::GRAY);
        hit->addChild(gray);
        icon = gray;
    }
    auto name = label(hit, title, 19 * font, enabled ? color(b["tint"].GetString()) : muted);
    const float iconSpace = icon ? 42 : 0;
    fit(name, std::max(1.f, w - 60 - iconSpace));
    const float group = iconSpace + name->getBoundingBox().size.width;
    const float start = (w - group) / 2;
    if (icon) icon->setPosition(Vec2(start + 16, height / 2));
    name->setAnchorPoint(Vec2(0, .5f));
    name->setPosition(Vec2(start + iconSpace, height / 2));
    if (!enabled) {
        hit->setCascadeOpacityEnabled(true);
        hit->setOpacity(140);
    }
    press(hit);
    return height;
}

// A card: title, where it is, and the count with its fill line; gold outline when selected; greyed (opacity 128) while a
// registration needs an update, and still selectable, to read why (Swift `TournamentCard`).
float card(Node* body, const rapidjson::Value& c, float w, float top, float font) {
    const bool selected = c["selected"].GetBool(), enabled = c["enabled"].GetBool(), greyed = c["greyed"].GetBool();
    const std::string title = c["title"].GetString(), place = c["place"].GetString(), line = c["line"].GetString();
    auto inner = Node::create();
    float y = -10;
    auto name = leftText(inner, title, 16 * font, greyed ? muted : gold, 10, y, w - 20, true);
    y -= name->getBoundingBox().size.height + 3;
    if (!place.empty()) {
        auto where = leftText(inner, place, 12 * font, muted, 10, y, w - 20, false);
        y -= where->getBoundingBox().size.height + 3;
    }
    auto fill = leftText(inner, line, 12 * font, greyed ? muted : text, 10, y, w - 20, true);
    y -= fill->getBoundingBox().size.height + 10;
    const float height = -y;
    std::string spoken = title;
    for (const auto& part : {place, line})
        if (!part.empty()) spoken += ", " + part;
    auto hit = textHit(body, c["action"].GetString(), w / 2, top - height / 2, w, height, spoken, selected, enabled);
    hit->setName(std::string("card-") + c["id"].GetString());
    auto ink = DrawNode::create(2);
    roundedPanel(ink, Rect(1, 1, w - 2, height - 2), 10, panelFill, selected ? Color4F(gold) : clear, selected ? 2 : 0);
    hit->addChild(ink, -1);
    hit->addChild(inner);
    inner->setPosition(Vec2(0, height));
    if (greyed) {
        hit->setCascadeOpacityEnabled(true);
        hit->setOpacity(128);
    }
    if (enabled) press(hit);
    return height;
}

// A waiting team's code: monospaced (as claim codes: in Pixelify some letters look alike), spaced, in gold; spoken
// letter by letter; "Give this code to your partner" under it.
float codePanel(Node* body, const rapidjson::Value& c, float w, float top, float font, float density) {
    const std::string value = c["text"].GetString();
    const float codeH = 52 * font, noteH = 18 * font, height = 12 + codeH + 4 + noteH + 12;
    auto ink = DrawNode::create();
    roundedPanel(ink, Rect(0, top - height, w, height), 10, panelFill, clear, 0);
    body->addChild(ink);
    auto letters = Node::create();
    letters->setContentSize(Size(w, codeH));
    letters->setPosition(Vec2(0, top - 12 - codeH));
    body->addChild(letters);
    const float step = 24 * font + 6;
    const float start = w / 2 - step * (value.size() - 1) / 2.f;
    for (size_t i = 0; i < value.size(); ++i) {
        auto glyph = Label::createWithSystemFont(std::string(1, value[i]), "monospace", 40 * font * density);
        glyph->setScale(1 / density);
        glyph->setTextColor(gold);
        glyph->setPosition(Vec2(start + i * step, codeH / 2));
        letters->addChild(glyph);
    }
    sceneaccess::control(letters, "tourney-team-code", c["spoken"].GetString(), {});
    auto note = label(body, c["note"].GetString(), 12 * font, muted);
    note->setPosition(Vec2(w / 2, top - 12 - codeH - 4 - noteH / 2));
    fit(note, w - 24);
    return height;
}

// The TEAM CODE field: a tappable underlined label that opens the code dialog (MainActivity): the code in gold
// monospace, or the placeholder in the pixel font, muted.
float codeField(Node* body, const rapidjson::Value& f, float w, float top, float font, float density) {
    const bool enabled = f["enabled"].GetBool();
    const std::string value = f["text"].GetString(), spoken = f["label"].GetString();
    const float height = std::max(56.f, 44 * font);
    auto hit = textHit(body, f["action"].GetString(), w / 2, top - height / 2, w, height,
                       value.empty() ? spoken : spoken + ", " + value, false, enabled);
    auto ink = DrawNode::create(2);
    roundedPanel(ink, Rect(1, 1, w - 2, height - 2), 10, panelFill, Color4F(.73f, .68f, .82f, .35f), 1.5f);
    hit->addChild(ink, -1);
    Label* shown;
    if (value.empty()) {
        shown = label(hit, f["placeholder"].GetString(), 16 * font, muted);
    } else {
        shown = Label::createWithSystemFont(value, "monospace", 28 * font * density);
        shown->setScale(1 / density);
        shown->setTextColor(gold);
        hit->addChild(shown);
    }
    shown->setPosition(Vec2(w / 2, height / 2 + 2));
    fit(shown, w - 32);
    const float underline = std::max(120.f, shown->getBoundingBox().size.width + 24);
    auto rule = LayerColor::create(enabled ? Color4B(gold.r, gold.g, gold.b, 150) : muted, underline, 2);
    rule->setPosition(Vec2((w - underline) / 2, height / 2 - shown->getBoundingBox().size.height / 2 - 2));
    hit->addChild(rule);
    if (!enabled) {
        hit->setCascadeOpacityEnabled(true);
        hit->setOpacity(140);
    }
    return height;
}

// One panel (Swift `TourneyMatchCard` / the watch card): an optional icon and title, then its lines; padding 14, gold
// outline for my match; read aloud as one element (`spoken`).
float panel(Node* body, const rapidjson::Value& p, float w, float top, float font) {
    const float pad = 14, inner = w - 2 * pad;
    auto box = Node::create();
    auto content = Node::create();
    box->addChild(content, 1);
    float y = 0;
    const std::string title = p["title"].GetString(), icon = p["icon"].GetString();
    if (!title.empty()) {
        Sprite* art = icon.empty() ? nullptr : picture(content, icon, 32, 32);
        auto name = label(content, title, p["titleSize"].GetFloat() * font, gold);
        const float iconSpace = art ? 40 : 0;
        fit(name, std::max(1.f, inner - iconSpace));
        const float rowH = std::max(art ? 32.f : 0.f, name->getBoundingBox().size.height);
        if (art) art->setPosition(Vec2(16, y - rowH / 2));
        name->setAnchorPoint(Vec2(0, .5f));
        name->setPosition(Vec2(iconSpace, y - rowH / 2));
        y -= rowH + 8;
    }
    for (const auto& l : p["lines"].GetArray()) {
        auto line = leftText(content, l["text"].GetString(), l["size"].GetFloat() * font, color(l["color"].GetString()),
                             0, y, inner, l["bold"].GetBool());
        y -= line->getBoundingBox().size.height + 8;
    }
    const float height = -(y + 8) + 2 * pad;
    box->setContentSize(Size(w, height));
    box->setPosition(Vec2(0, top - height));
    auto ink = DrawNode::create(2);
    const bool outline = p["outline"].GetBool();
    roundedPanel(ink, Rect(1, 1, w - 2, height - 2), 10, panelFill, outline ? Color4F(gold) : clear, outline ? 2 : 0);
    box->addChild(ink, 0);
    content->setPosition(Vec2(pad, height - pad));
    sceneaccess::control(box, p["id"].GetString(), p["spoken"].GetString(), {});
    body->addChild(box);
    return height;
}

// "Champion: Vex" in gold beside the champion's cup.
float champion(Node* body, const rapidjson::Value& c, float w, float top, float font) {
    auto art = picture(body, c["icon"].GetString(), 32, 32);
    const float iconSpace = art ? 40 : 0;
    auto text = leftText(body, c["text"].GetString(), 16 * font, gold, iconSpace, top, w - iconSpace, true);
    const float height = std::max(art ? 32.f : 0.f, text->getBoundingBox().size.height);
    text->setPositionY(top - (height - text->getBoundingBox().size.height) / 2);
    if (art) art->setPosition(Vec2(16, top - height / 2));
    return height;
}

// YOUR PATH / ALL MATCHES: 6 above, the optional 28 px icon, the heading in gold.
float section(Node* body, const rapidjson::Value& s, float w, float top, float font) {
    top -= 6;
    const std::string icon = s["icon"].GetString();
    Sprite* art = icon.empty() ? nullptr : picture(body, icon, 28, 28);
    const float iconSpace = art ? 36 : 0;
    auto text = label(body, s["text"].GetString(), 16 * font, gold);
    fit(text, std::max(1.f, w - iconSpace));
    const float height = std::max(art ? 28.f : 0.f, text->getBoundingBox().size.height);
    text->setAnchorPoint(Vec2(0, .5f));
    text->setPosition(Vec2(iconSpace, top - height / 2));
    if (art) art->setPosition(Vec2(14, top - height / 2));
    return height + 6;
}

// The check after a winner's name (Compose's drawn check; Swift's checkmark.circle.fill), gold, [size] square.
Node* check(float size) {
    auto ink = DrawNode::create(std::max(1.5f, size * .16f));
    ink->drawLine(Vec2(size * .12f, size * .45f), Vec2(size * .4f, size * .18f), Color4F(gold));
    ink->drawLine(Vec2(size * .4f, size * .18f), Vec2(size * .9f, size * .8f), Color4F(gold));
    ink->setContentSize(Size(size, size));
    return ink;
}

// "ROUND 1 · Vex ✓ against Mara": pieces laid left to right, wrapping between pieces; the winner gold with a check,
// the loser muted, an unknown name plain. Returns the height used (from [top] down).
float flow(Node* parent, const rapidjson::Value& m, float width, float top, float font) {
    struct Piece { std::string text; Color4B color; bool bold, check; };
    const std::string winner = m["winner"].GetString(), round = m["round"].GetString();
    auto nameColor = [&](const char* side) {
        return winner == side ? gold : !winner.empty() ? muted : text;
    };
    std::vector<Piece> pieces;
    if (!round.empty()) pieces.push_back({round + " · ", muted, false, false});
    pieces.push_back({m["a"].GetString(), nameColor("a"), true, false});
    if (winner == "a") pieces.push_back({"", gold, false, true});
    pieces.push_back({std::string(" ") + m["against"].GetString() + " ", muted, false, false});
    pieces.push_back({m["b"].GetString(), nameColor("b"), true, false});
    if (winner == "b") pieces.push_back({"", gold, false, true});
    float x = 0, y = top, lineH = 0, used = 0;
    const float checkSize = 14 * font;
    for (const auto& p : pieces) {
        Node* node;
        float pw, ph;
        if (p.check) {
            node = check(checkSize);
            parent->addChild(node);
            pw = checkSize + 4;
            ph = checkSize;
        } else {
            auto l = label(parent, p.text, 16 * font, p.color, p.bold);
            fit(l, width);
            node = l;
            pw = l->getBoundingBox().size.width;
            ph = l->getBoundingBox().size.height;
        }
        if (x > 0 && x + pw > width) {
            y -= lineH + 2;
            x = 0;
            lineH = 0;
        }
        lineH = std::max(lineH, ph);
        if (p.check) {
            node->setPosition(Vec2(x + 4, y - std::max(lineH, 16 * font * 1.2f) / 2 - checkSize / 2));
        } else {
            node->setAnchorPoint(Vec2(0, 1));
            node->setPosition(Vec2(x, y));
        }
        x += pw;
        used = top - y + lineH;
    }
    return used;
}

// One ladder row (Swift `MatchRow`): "Up next" over the match to play now, the line, the forfeit note under it; in YOUR
// PATH framed on a panel and outlined in gold while it is the next match. Read aloud as one element.
float matchRow(Node* body, const rapidjson::Value& m, float w, float top, float font) {
    const bool framed = m["framed"].GetBool(), next = m["next"].GetBool();
    const float pad = framed ? 10 : 0, inner = w - 2 * pad;
    auto row = Node::create();
    auto content = Node::create();
    row->addChild(content, 1);
    float y = 0;
    if (next) {
        y -= leftText(content, m["upNext"].GetString(), 12 * font, gold, 0, y, inner, true)->getBoundingBox().size.height + 2;
    }
    y -= flow(content, m, inner, y, font);
    const std::string note = m["line"].GetString();
    if (!note.empty()) {
        y -= 2;
        y -= leftText(content, note, 12 * font, muted, 0, y, inner, true)->getBoundingBox().size.height;
    }
    const float height = -y + 2 * pad;
    row->setContentSize(Size(w, height));
    row->setPosition(Vec2(0, top - height));
    content->setPosition(Vec2(pad, height - pad));
    if (framed) {
        auto ink = DrawNode::create(2);
        roundedPanel(ink, Rect(1, 1, w - 2, height - 2), 10, panelFill, next ? Color4F(gold) : clear, next ? 2 : 0);
        row->addChild(ink, 0);
    }
    sceneaccess::control(row, std::string(framed ? "tourney-path/" : "tourney-match/") + m["id"].GetString(),
                         m["spoken"].GetString(), {});
    body->addChild(row);
    return height;
}
} // namespace tourney
} // namespace

namespace player {
float tournamentActionButton(Node* parent, const rapidjson::Value& button, float w, float top, float font) {
    return tourney::actionButton(parent, button, w, top, font);
}

void tournamentPage(Node* page, const rapidjson::Value& lobby, const std::string& title, float x, float y, float w,
                    float h, float font, float density, float offset, ScrollView* previousStrip) {
    auto header = Node::create();
    page->addChild(header);
    header->setPosition(Vec2(x, y + h));
    // Decision 5: no back button during my duel; while watching it reads "‹ TOURNAMENT", spoken "Stop watching" (Back
    // stops watching); else the standard "‹ MENU" (2026-12-17).
    const rapidjson::Value* back = lobby.HasMember("back") ? &lobby["back"] : nullptr;
    const bool showBack = back == nullptr || (*back)["shown"].GetBool();
    joinHeader(header, w, 0, font, title, back, showBack);

    auto body = ui::Layout::create();
    float top = 0;
    for (const auto& block : lobby["blocks"].GetArray()) {
        const std::string kind = block["kind"].GetString();
        if (kind == "shelf") {
            auto shelf = heroShelf(block["heroes"], w, font, previousStrip);
            body->addChild(shelf);
            shelf->setPositionY(top);
            top -= shelf->getContentSize().height;
        } else if (kind == "heading") {
            top -= leftText(body, block["text"].GetString(), 16 * font, tourney::gold, 0, top, w, true)
                       ->getBoundingBox().size.height;
        } else if (kind == "empty") {
            auto line = leftText(body, block["text"].GetString(), 16 * font, tourney::muted, 12, top - 12, w - 24, false);
            const float height = line->getBoundingBox().size.height + 24;
            auto ink = DrawNode::create();
            roundedPanel(ink, Rect(0, top - height, w, height), 10, tourney::panelFill, tourney::clear, 0);
            body->addChild(ink, -1);
            top -= height;
        } else if (kind == "card") {
            top -= tourney::card(body, block, w, top, font);
        } else if (kind == "line") {
            const bool caption = std::string(block["style"].GetString()) == "caption";
            auto line = leftText(body, block["text"].GetString(), (caption ? 13 : 16) * font,
                                 tourney::color(block["color"].GetString()), 0, top, w, true);
            // Task 7 (Decision 7): the booth's correction is a polite live region (announced once, when it appears).
            if (block.HasMember("announce") && block["announce"].IsBool() && block["announce"].GetBool())
                sceneaccess::live(line, "tourney-announce", block["text"].GetString());
            top -= line->getBoundingBox().size.height;
        } else if (kind == "code") {
            top -= tourney::codePanel(body, block, w, top, font, density);
        } else if (kind == "field") {
            top -= tourney::codeField(body, block, w, top, font, density);
        } else if (kind == "button") {
            top -= tourney::actionButton(body, block, w, top, font);
        } else if (kind == "panel") {
            top -= tourney::panel(body, block, w, top, font);
        } else if (kind == "champion") {
            top -= tourney::champion(body, block, w, top, font);
        } else if (kind == "section") {
            top -= tourney::section(body, block, w, top, font);
        } else if (kind == "round") {
            top -= 2;
            top -= leftText(body, block["text"].GetString(), 12 * font, tourney::muted, 0, top, w, true)
                       ->getBoundingBox().size.height;
        } else if (kind == "match") {
            top -= tourney::matchRow(body, block, w, top, font);
        } else if (kind == "permissions") {
            top -= leftText(body, block["text"].GetString(), 15 * font, tourney::warn, 0, top, w, false)
                       ->getBoundingBox().size.height + 8;
            const float height = std::max(48.f, 34 + 14 * font);
            button(body, block["button"].GetString(), block["action"].GetString(), "", true, w / 2, top - height / 2, w,
                   15 * font, height, ButtonContent::Center);
            top -= height;
        } else {
            continue;
        }
        top -= 12;
    }
    auto area = scroll(page, x, y, Size(w, std::max(1.f, h - 50)), -top, offset);
    area->getInnerContainer()->addChild(body);
    body->setPositionY(area->getInnerContainerSize().height);
}
} // namespace player
