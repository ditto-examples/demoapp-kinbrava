#pragma once

#include "cocos2d.h"
#include "ui/CocosGUI.h"
#include "json/document.h"

class RaidFightHeader final : public cocos2d::Node {
  public:
    CREATE_FUNC(RaidFightHeader);
    void configure(float density, float font, std::function<void()> settings);
    void apply(const rapidjson::Value& page, float width, long long now, bool still);
    void tick(long long now);
    void resetTaps() { taps.clear(); }

  private:
    cocos2d::ui::Button *room = nullptr, *bot = nullptr;
    cocos2d::Label *roomText = nullptr, *clock = nullptr, *score = nullptr, *ping = nullptr;
    std::vector<long long> taps;
    std::function<void()> settings, tapRoom;
    long long observed = 0;
    int remaining = 0, shownSecond = -1;
    bool enraged = false, frozen = false, still = false;
};
