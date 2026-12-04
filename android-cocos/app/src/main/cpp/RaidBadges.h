#pragma once

#include "cocos2d.h"
#include "json/document.h"
#include <array>

// Non-interactive decorations. The tile owns the hit target and accessibility description.
class RaidBadges final : public cocos2d::Node {
  public:
    CREATE_FUNC(RaidBadges);
    void prepare(float density, float font);
    cocos2d::Rect monsterTitle(cocos2d::Rect line, float titleWidth, bool boss);
    cocos2d::Rect heroTitle(const rapidjson::Value& cell, cocos2d::Rect line, cocos2d::Rect portrait,
                            cocos2d::Size tile, float titleWidth, bool full, bool steady);
    const std::string& monsterStatus(cocos2d::Label* label, const std::string& text, float width, int rows);
    void update(float dt) override;

  private:
    enum Kind { Boss, Bot, ShieldIcon, FullShieldIcon, GuardIcon, TauntIcon, Shield, Guarded, Taunt, Target, Count };
    std::array<cocos2d::Node*, Count> badges{};
    cocos2d::DrawNode* targetFlash = nullptr;
    float density = 1, font = 1;
    bool pulsing = false;
    std::string statusText, wrappedStatus;
    float statusWidth = -1;
    int statusRows = 0;
    cocos2d::Node* badge(Kind kind);
};

void drawRaidCrown(cocos2d::DrawNode* ink, cocos2d::Vec2 origin, float side);
cocos2d::Color4B raidMonsterColor(int index);
cocos2d::Color4B raidElementColor(const std::string& element);
