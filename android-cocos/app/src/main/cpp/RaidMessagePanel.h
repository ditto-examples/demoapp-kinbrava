#pragma once

#include "cocos2d.h"
#include "ui/CocosGUI.h"
#include "json/document.h"
#include <functional>

// A persistent two-line panel. Only the clocks and timing bars change between host snapshots.
class RaidMessagePanel final : public cocos2d::Node {
  public:
    CREATE_FUNC(RaidMessagePanel);
    bool init() override;
    static float heightFor(float fontScale);
    void apply(const rapidjson::Value& cells, cocos2d::Size size, float density, float fontScale,
               long long observed, const std::string& context, bool reduced,
               std::function<void(const std::string&)> send);
    cocos2d::Node* botControl(const std::string& action) const;
    void cancelPress();
    void update(float dt) override;

  private:
    cocos2d::ui::Scale9Sprite *frame = nullptr, *buttonFrame = nullptr;
    cocos2d::ui::Button *catchHit = nullptr, *interrupt = nullptr;
    cocos2d::Label *warning = nullptr, *counter = nullptr, *clock = nullptr, *used = nullptr, *heal = nullptr,
                   *other = nullptr, *interruptText = nullptr;
    cocos2d::DrawNode *decoration = nullptr, *motion = nullptr;
    cocos2d::Rect warningRect, meter;
    cocos2d::Color4B accent;
    std::string catchAction, interruptAction, pressed, context;
    std::function<void(const std::string&)> send;
    long long observed = 0, catchAt = 0;
    int left = 0, windup = 0, duration = 0, lastTenth = -1;
    bool frozen = false, reduced = false;
    float density = 1;
};
