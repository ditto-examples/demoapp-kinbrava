#pragma once

#include <chrono>
#include "AppDelegate.h"
#include "json/document.h"
#include "ui/UIScrollView.h"

class SettingsSheet final : public cocos2d::Node {
public:
    CREATE_FUNC(SettingsSheet);
    bool init() override;
    bool needsLayout() const;
    bool isClosing() const { return closing; }
    void present(const rapidjson::Document& snapshot);
    void dismiss();

private:
    class Scroll;
    void position(float fraction);
    void animate(float target, float duration);
    void requestDismiss();
    void begin(cocos2d::Touch* touch, bool eligible);
    bool move(cocos2d::Touch* touch);
    void finish(cocos2d::Touch* touch, bool cancelled);
    void installContent();
    cocos2d::LayerColor* shade = nullptr;
    cocos2d::Node* panel = nullptr;
    cocos2d::DrawNode* paper = nullptr;
    cocos2d::DrawNode* grabber = nullptr;
    Scroll* scroll = nullptr;
    cocos2d::RefPtr<cocos2d::ui::Layout> pending;
    cocos2d::Rect frame;
    SafeAreaInsets safe;
    cocos2d::Size screen;
    float density = 0, fraction = 1, contentX = 0, contentTop = 20;
    bool regular = false, closing = false, waiting = false;
    int finger = -1;
    bool eligible = false, dragging = false, outside = false;
    cocos2d::Vec2 start;
    float startFraction = 0, lastPull = 0, speed = 0;
    std::chrono::steady_clock::time_point lastMove;
};
