#pragma once
#include "cocos2d.h"
#include <set>
#include <cstdint>

// Draws a cropped sheet at its original place in the square monster canvas.
// The Kotlin MonsterAnimator owns the pose and wakes this node at frame boundaries.
class RaidMonsterSprite final : public cocos2d::Node {
  public:
    static RaidMonsterSprite* create(int artId, cocos2d::Sprite* fallback);
    ~RaidMonsterSprite() override;
    void observe(int ability, int left, int windup, bool frozen, int64_t received, bool useStill);
    void update(float dt) override;
    float displayUnits = 220;
    // Union of the sheet crops in normalized canvas coordinates (Cocos origin at bottom left).
    cocos2d::Rect poseBounds{0, 0, 1, 1};

  private:
    int actor = 0;
    int64_t observed = -1, nextFrame = 0;
    int lastAbility = 0;
    bool still = false;
    cocos2d::Sprite *art = nullptr, *fallback = nullptr;
    std::set<std::string> requested;
    std::string sheet;
    cocos2d::Rect cell, crop;
    int canvas = 1;
    void fit();
};
