#pragma once

#include "cocos2d.h"

// An overlay so live state and the screen underneath can advance during the intro.
class LaunchSplash final : public cocos2d::Node {
  public:
    static void showOnColdLaunch(cocos2d::Scene* scene);
    CREATE_FUNC(LaunchSplash);
    bool init() override;
    void layout();

  private:
    cocos2d::Sprite* glow = nullptr;
    cocos2d::Node* art = nullptr;
    cocos2d::Size lastSize;
    float lastDensity = 0;
    float lastFontScale = 0;
    int lastBottom = -1;
    bool leaving = false;
    void dismiss();
};
