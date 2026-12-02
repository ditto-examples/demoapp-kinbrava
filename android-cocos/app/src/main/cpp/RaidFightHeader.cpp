#include "RaidFightHeader.h"
#include "RoundedPanel.h"
#include "SceneAccessibility.h"
#include <algorithm>
#include <ctime>

USING_NS_CC;
namespace {
const Color4B gold(255, 214, 94, 255), muted(186, 173, 209, 255), warn(255, 122, 69, 255);
}

void RaidFightHeader::configure(float density, float font, std::function<void()> openSettings) {
    settings = std::move(openSettings);
    auto button = [this] {
        auto b = ui::Button::create();
        b->ignoreContentAdaptWithSize(false);
        b->setAnchorPoint(Vec2::ZERO);
        addChild(b);
        return b;
    };
    auto label = [density, font](Node* parent, float sp, Color4B color) {
        auto l = Label::createWithTTF("", "pixelify_sans_bold.ttf", sp * density * font);
        l->setScale(1 / density);
        l->setTextColor(color);
        l->enableWrap(false);
        parent->addChild(l, 1);
        return l;
    };
    room = button();
    roomText = label(room, 12, muted);
    roomText->setAlignment(TextHAlignment::LEFT, TextVAlignment::CENTER);
    roomText->setOverflow(Label::Overflow::SHRINK);
    tapRoom = [this] {
        timespec ts{};
        clock_gettime(CLOCK_BOOTTIME, &ts);
        const auto now = ts.tv_sec * 1000LL + ts.tv_nsec / 1000000;
        taps.erase(std::remove_if(taps.begin(), taps.end(), [now](long long t) { return now - t > 3000; }),
                   taps.end());
        taps.push_back(now);
        if (taps.size() >= 5) {
            resetTaps();
            settings();
        }
    };
    room->addClickEventListener([this](Ref*) { tapRoom(); });
    clock = label(this, 12, muted);
    score = label(this, 12, gold);
    ping = label(this, 11, muted);
    bot = button();
    bot->setContentSize(Size(29 * font, 17 * font));
    auto botText = label(bot, 10, gold);
    botText->setString("BOT");
    botText->setPosition(bot->getContentSize() / 2);
    auto outline = DrawNode::create();
    bot->addChild(outline);
    roundedPanel(outline, Rect(Vec2(1, 1), bot->getContentSize() - Size(2, 2)), 5,
                 Color4F(1, .84f, .37f, .18f), Color4F(gold), 1.5f);
    bot->addClickEventListener([this](Ref*) { settings(); });
}

void RaidFightHeader::apply(const rapidjson::Value& page, float width, long long now, bool reduce) {
    const auto& hud = page["hud"];
    observed = page["observed"].GetInt64();
    remaining = hud["roomMs"].GetInt();
    enraged = hud["enraged"].GetBool();
    frozen = hud["cleared"].GetBool();
    still = reduce;
    clock->setVisible(enraged || remaining > 0);
    tick(now);
    score->setString(hud["score"].GetString());
    ping->setString(hud["ping"].GetString());
    ping->setVisible(!ping->getString().empty());
    const std::string level = hud["bot"].GetString();
    bot->setVisible(!level.empty());
    if (bot->isVisible())
        sceneaccess::control(bot, "botSettings", "Bot mode on, " + level + ". Tap to change or stop.", settings);
    const float height = getContentSize().height;
    float end = width;
    if (bot->isVisible()) {
        end -= bot->getContentSize().width;
        bot->setPosition(Vec2(end, (height - bot->getContentSize().height) / 2));
        end -= 6;
    }
    for (auto l : {ping, score, clock}) {
        if (!l->isVisible()) continue;
        const float span = l->getContentSize().width * l->getScale();
        end -= span;
        l->setPosition(Vec2(end + span / 2, height / 2));
        end -= 6;
    }
    end = std::max(1.f, end);
    const std::string title = page["title"].GetString(), kind = hud["kind"].GetString();
    roomText->setString(title);
    roomText->setTextColor(kind == "boss" ? gold : (kind == "elite" ? warn : muted));
    roomText->setDimensions(end / roomText->getScale(), height / roomText->getScale());
    roomText->setPosition(Vec2(end / 2, height / 2));
    room->setContentSize(Size(end, height));
    sceneaccess::control(room, "roomTitle", title, tapRoom);
}

void RaidFightHeader::tick(long long now) {
    if (!clock || !clock->isVisible()) return;
    if (enraged) {
        shownSecond = -1;
        clock->setString("ENRAGED!");
        clock->setTextColor(Color4B(237, 66, 67, 255));
        clock->setOpacity(still || (now / 333) % 2 == 0 ? 255 : 140);
        return;
    }
    const auto ms = std::max(0LL, remaining - (frozen ? 0LL : std::max(0LL, now - observed)));
    const int seconds = static_cast<int>((ms + 999) / 1000);
    if (seconds != shownSecond) {
        shownSecond = seconds;
        clock->setString(StringUtils::format("%d:%02d", seconds / 60, seconds % 60));
    }
    clock->setTextColor(ms <= 10000 ? warn : muted);
    clock->setOpacity(255);
}
