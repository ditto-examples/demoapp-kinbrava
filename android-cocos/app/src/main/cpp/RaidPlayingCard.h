#pragma once

#include "cocos2d.h"
#include "json/document.h"

// Each hand tile represents one card ID. Its static face can be composited once at display
// resolution, so power and selection affect the artwork, text, gem and tag together.
class RaidPlayingCard final : public cocos2d::Node {
  public:
    CREATE_FUNC(RaidPlayingCard);
    void layout(const rapidjson::Value& card, cocos2d::Size size, float density, float font, bool shortCard);
    void appearance(bool affordable, bool down, float lift);

  private:
    cocos2d::RenderTexture* face = nullptr;
    cocos2d::RenderTexture* shadow = nullptr;
    void makeShadow();
    cocos2d::backend::UniformLocation shadowColorLocation, shadowStyleLocation;
    int hintColor = -1, lastHint = -1;
    bool lastDown = false;
    cocos2d::backend::UniformLocation toneLocation;
    float lastSaturation = -1, lastLift = -1;
    bool shortLayout = false;
};
