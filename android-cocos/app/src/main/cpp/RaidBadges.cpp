#include "RaidBadges.h"
#include "RoundedPanel.h"
#include <algorithm>
#include <limits>
#include <time.h>

USING_NS_CC;
namespace {
const Color4F gold(1, .84f, .37f, 1), warn(1, .48f, .27f, 1), guard(1, .58f, 0, 1);
const Color4F dark(.08f, .06f, .11f, 1);
void chip(DrawNode* ink, Size size, Color4F fill) {
    roundedPanel(ink, Rect(Vec2::ZERO, size), 3, fill, Color4F(0, 0, 0, 0), 0);
}

void shieldIcon(DrawNode* ink) {
    const Vec2 vertices[] = {{1, 10}, {6, 12}, {11, 10}, {10, 5}, {6, 1}, {2, 5}};
    ink->drawSolidPoly(vertices, 6, gold);
}
} // namespace

Color4B raidMonsterColor(int index) {
    const Color4B colors[] = {
        {176, 124, 255, 255}, {54, 214, 195, 255}, {255, 95, 162, 255}, {255, 177, 59, 255}};
    return colors[(index % 4 + 4) % 4];
}

Color4B raidElementColor(const std::string& element) {
    if (element == "ICE") return Color4B(115, 199, 255, 255);
    if (element == "FIRE") return Color4B(255, 97, 61, 255);
    if (element == "POISON") return Color4B(115, 224, 102, 255);
    if (element == "HOLY") return Color4B(gold);
    if (element == "PHYSICAL") return Color4B(204, 199, 189, 255);
    return Color4B(186, 173, 209, 255);
}

void RaidBadges::prepare(float d, float f) {
    density = d;
    font = f;
    for (auto item : badges)
        if (item) item->setVisible(false);
}

Node* RaidBadges::badge(Kind kind) {
    auto& item = badges[kind];
    if (item) {
        item->setVisible(true);
        return item;
    }
    item = Node::create();
    addChild(item);
    auto ink = DrawNode::create();
    item->addChild(ink);
    if (kind == ShieldIcon || kind == FullShieldIcon || kind == GuardIcon || kind == TauntIcon) {
        item->setContentSize(Size(12, 12));
        if (kind == ShieldIcon || kind == FullShieldIcon) {
            if (kind == FullShieldIcon)
                ink->drawSolidCircle(Vec2(6, 6), 8, 0, 16, Color4F(.08f, .06f, .11f, .85f));
            shieldIcon(ink);
        } else if (kind == GuardIcon) {
            for (float x : {4.f, 8.f}) {
                ink->drawSolidCircle(Vec2(x, 8), 2, 0, 8, guard);
                ink->drawSolidCircle(Vec2(x, 3), 3, 0, 8, guard);
            }
        } else {
            ink->drawTriangle(Vec2(0, 1), Vec2(12, 1), Vec2(6, 11), warn);
            ink->drawSegment(Vec2(6, 4.8f), Vec2(6, 7.8f), .65f, dark);
            ink->drawDot(Vec2(6, 2.8f), .7f, dark);
        }
        return item;
    }
    const char* names[] = {"BOSS", "BOT", "", "", "", "", "SHIELD", "GUARDED", "TAUNT", "TARGET!"};
    const bool boss = kind == Boss;
    auto label = Label::createWithTTF(names[kind], "kinbrava_pixel_bold.ttf",
                                      (boss || kind == Target ? 10 : 8) * density);
    label->setScale(1 / density);
    label->setTextColor(boss ? Color4B(gold) : Color4B(dark));
    const float textWidth = label->getContentSize().width / density;
    const float inset = boss ? 5 : (kind == Target ? 6 : 4);
    const float lead = boss ? 17 : 0;
    const Size size(textWidth + 2 * inset + lead, boss ? 18 : (kind == Target ? 15 : 12));
    item->setContentSize(size);
    if (boss) {
        roundedPanel(ink, Rect(Vec2::ZERO, size), 4, Color4F(.08f, .06f, .11f, .85f), gold, .75f);
        drawRaidCrown(ink, Vec2(inset, 2), 14);
    } else {
        chip(ink, size, kind == Guarded ? guard : (kind == Taunt ? warn :
                        (kind == Bot ? Color4F(1, .84f, .37f, .85f) : gold)));
        if (kind == Target) {
            targetFlash = DrawNode::create();
            chip(targetFlash, size, warn);
            item->addChild(targetFlash);
        }
    }
    item->addChild(label, 1);
    label->setPosition(Vec2(inset + lead + textWidth / 2, size.height / 2));
    return item;
}

Rect RaidBadges::monsterTitle(Rect line, float titleWidth, bool boss) {
    if (!boss) return line;
    auto tag = badge(Boss);
    const auto size = tag->getContentSize();
    // Share a narrow title line between the crown and the name.
    const float natural = std::min(font, line.size.height / size.height);
    const float fit = line.size.width / std::max(1.f, titleWidth + (size.width + 4) * natural);
    const float scale = natural * std::min(1.f, fit);
    const float tagWidth = size.width * scale, gap = 4 * scale;
    const float nameWidth = std::min(titleWidth, std::max(1.f, line.size.width - tagWidth - gap));
    const float left = line.getMidX() - (tagWidth + gap + nameWidth) / 2;
    tag->setScale(scale);
    tag->setPosition(Vec2(left, line.getMidY() - size.height * scale / 2));
    return Rect(left + tagWidth + gap, line.getMinY(), nameWidth, line.size.height);
}

// Give SHRINK explicit lines. Automatic wrapping can squeeze three tiny lines into a two-row strip.
const std::string& RaidBadges::monsterStatus(Label* label, const std::string& text, float width, int rows) {
    if (statusText == text && statusWidth == width && statusRows == rows)
        return wrappedStatus;
    statusText = wrappedStatus = text;
    statusWidth = width;
    statusRows = rows;
    label->enableWrap(false);
    if (rows == 1 || text.empty()) return wrappedStatus;

    label->setDimensions(0, 0);
    label->setString(text);
    if (label->getContentSize().width * label->getScale() <= width) return wrappedStatus;
    // Status phrases contain ordinary spaces. Balance the two rendered line widths at a word boundary.
    float best = std::numeric_limits<float>::max();
    size_t split = std::string::npos;
    for (auto i = text.find(' '); i != std::string::npos; i = text.find(' ', i + 1)) {
        label->setString(text.substr(0, i));
        const float first = label->getContentSize().width;
        label->setString(text.substr(i + 1));
        const float difference = std::abs(first - label->getContentSize().width);
        if (difference < best) {
            split = i;
            best = difference;
        }
    }
    if (split != std::string::npos) wrappedStatus[split] = '\n';
    return wrappedStatus;
}

Rect RaidBadges::heroTitle(const rapidjson::Value& c, Rect line, Rect portrait, Size tile, float titleWidth, bool full, bool steady) {
    const bool you = c.HasMember("power");
    auto flag = [&](const char* name) { return c.HasMember(name) && c[name].GetBool(); };
    if (flag("shield")) {
        auto shield = badge(full ? FullShieldIcon : ShieldIcon);
        float scale = std::min(font, portrait.size.width / 32);
        shield->setScale(scale);
        shield->setPosition(Vec2(portrait.getMaxX() - 11 * scale, portrait.getMinY()));
    }
    const bool pulse = flag("targeted") && !steady;
    if (pulse != pulsing) {
        pulsing = pulse;
        if (pulse) scheduleUpdate();
        else unscheduleUpdate();
    }
    if (flag("targeted")) {
        auto target = badge(Target);
        const auto size = target->getContentSize();
        float scale = std::min(font, tile.width / (size.width + 4));
        target->setScale(scale);
        target->setPosition(Vec2((tile.width - size.width * scale) / 2, tile.height - size.height * scale + 5));
        if (steady) targetFlash->setVisible(true);
        else update(0);
    }
    std::vector<Node*> row;
    if (flag("bot")) row.push_back(badge(Bot));
    if (you && flag("shield")) row.push_back(badge(Shield));
    if (flag("guarded")) row.push_back(badge(you ? Guarded : GuardIcon));
    if (flag("taunt")) row.push_back(badge(you ? Taunt : TauntIcon));
    if (row.empty()) return line;
    float natural = 0;
    for (auto item : row) natural += item->getContentSize().width + 2;
    const float nameReserve = std::min(titleWidth, line.size.width * .51f);
    const float scale = std::min({font, line.size.height / 13, (line.size.width - nameReserve) / natural});
    const float chipsWidth = natural * scale;
    const float nameWidth = std::max(1.f, std::min(titleWidth, line.size.width - chipsWidth));
    const float right = line.getMaxX();
    if (full)
        line.origin.x = line.getMidX() - (chipsWidth + nameWidth) / 2;
    line.size.width = nameWidth;
    float x = line.getMaxX();
    bool usedSpacer = false;
    const float botWidth = row.front() == badges[Bot] ? (row.front()->getContentSize().width + 2) * scale : 0;
    for (auto item : row) {
        if (you && item != badges[Bot] && !usedSpacer) {
            x = right - chipsWidth + botWidth;
            usedSpacer = true;
        }
        const Size size = item->getContentSize();
        item->setScale(scale);
        item->setPosition(Vec2(x + 2 * scale, line.getMidY() - size.height * scale / 2));
        x += (size.width + 2) * scale;
    }
    return line;
}

void RaidBadges::update(float) {
    timespec t{};
    clock_gettime(CLOCK_MONOTONIC, &t);
    targetFlash->setVisible((t.tv_sec * 3LL + (t.tv_nsec * 3LL / 1000000000)) % 2 == 0);
}

void drawRaidCrown(DrawNode* ink, Vec2 origin, float side) {
    // Occupied rows of SwiftUI's 16 x 16 PixelCrown, starting at pixel (2, 3).
    static constexpr char rows[][13] = {"#....##....#", "##..####..##", "###.####.###",
                                        "############", "############", "##XX####XX##",
                                        "##XX####XX##", "############", "############"};
    const float unit = side / 16;
    for (int y = 0; y < 9; ++y) {
        for (int x = 0; x < 12; ++x) {
            const char pixel = rows[y][x];
            if (pixel == '.')
                continue;
            const Vec2 at = origin + Vec2((x + 2) * unit, (12 - y) * unit);
            ink->drawSolidRect(at, at + Vec2(unit, unit), pixel == '#' ? gold : Color4F(.85f, .25f, .25f, 1));
        }
    }
}
