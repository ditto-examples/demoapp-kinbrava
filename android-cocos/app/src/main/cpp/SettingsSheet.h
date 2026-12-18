#pragma once

#include <chrono>
#include <string>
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
    void layoutHeader(const std::string& sdk, const rapidjson::Value* back, float width, float fontScale);
    cocos2d::LayerColor* shade = nullptr;
    cocos2d::Node* panel = nullptr;
    cocos2d::DrawNode* paper = nullptr;
    cocos2d::DrawNode* grabber = nullptr;
    Scroll* scroll = nullptr;
    cocos2d::Node* header = nullptr;
    cocos2d::Label* title = nullptr;
    cocos2d::Label* version = nullptr;
    cocos2d::Node* backRow = nullptr;
    std::string backKey;
    float backWidth = 0;
    cocos2d::ui::Layout* body = nullptr;
    cocos2d::RefPtr<cocos2d::ui::Layout> pending;
    cocos2d::Rect frame;
    /** The area under the grabber that the pinned header and the scrolling sections share. */
    cocos2d::Rect scrollArea;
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
