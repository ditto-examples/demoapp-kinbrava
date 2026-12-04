#pragma once

#include "ui/CocosGUI.h"

// UIWidget normally reports a release outside its bounds as CANCELED. A dragged card
// still needs the release coordinates. An OS cancellation continues through onTouchCancelled.
class RaidButton final : public cocos2d::ui::Button {
  public:
    CREATE_FUNC(RaidButton);
    void onTouchEnded(cocos2d::Touch* touch, cocos2d::Event* event) override {
        if (!isPropagateTouchEvents())
            setHighlighted(true);
        cocos2d::ui::Button::onTouchEnded(touch, event);
    }
};
