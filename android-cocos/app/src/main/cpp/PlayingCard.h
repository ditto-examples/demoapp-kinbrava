#pragma once

#include "cocos2d.h"

struct PlayingCardContent {
    std::string name, rules, art, frame, tag;
    int cost, banner;
    int left, right, top, bottom;
};

// Each hand tile represents one card ID. Its static face can be composited once at display
// resolution, so power and selection affect the artwork, text, gem and tag together.
class PlayingCard final : public cocos2d::Node {
  public:
    CREATE_FUNC(PlayingCard);
    void layout(const PlayingCardContent& card, int hint, cocos2d::Size size, float density, float font, bool shortCard);
    void appearance(bool affordable, bool down, float lift);
    // The rendered face (its texture holds the card with an equal margin on every side, one texel per screen pixel), for a
    // card flight's copy; nullptr before layout.
    cocos2d::Sprite* faceSprite() const { return face ? face->getSprite() : nullptr; }

  private:
    cocos2d::RenderTexture* face = nullptr;
    cocos2d::RenderTexture* shadow = nullptr;
    void makeShadow();
    cocos2d::backend::UniformLocation shadowColorLocation, shadowStyleLocation;
    int hintColor = -1, lastHint = -1;
    bool lastDown = false;
    cocos2d::backend::UniformLocation toneLocation;
    float lastSaturation = -1, lastLift = -1;
    float faceDensity = 0, faceFont = 0;
    bool shortLayout = false;
};
