#pragma once

#include "cocos2d.h"
#include "ui/CocosGUI.h"
#include "json/document.h"
#include <map>

class RaidMonsterSprite;

// Keeps controls alive across rr_live snapshots, including while a finger is holding a card.
class RaidPage final : public cocos2d::Node {
  public:
    CREATE_FUNC(RaidPage);
    bool init() override;
    void apply(const rapidjson::Document& data);
    void update(float dt) override;

  private:
    struct Tile {
        cocos2d::ui::Button* hit = nullptr;
        cocos2d::Label* name = nullptr;
        cocos2d::Label* detail = nullptr;
        cocos2d::Label* cost = nullptr;
        cocos2d::Sprite* image = nullptr;
        RaidMonsterSprite* animated = nullptr;
        cocos2d::ui::Scale9Sprite* frame = nullptr;
        cocos2d::DrawNode* ink = nullptr;
        std::string action, art, framePath;
        bool enabled = false;
    };
    cocos2d::ui::ScrollView *area = nullptr, *resultsSide = nullptr;
    cocos2d::DrawNode* resultsPanels[2] = {};
    bool splitBoard = false;
    cocos2d::LayerColor* background = nullptr;
    cocos2d::Label *title = nullptr, *subtitle = nullptr, *waiting = nullptr;
    cocos2d::ui::Button *leave = nullptr, *settings = nullptr, *presence = nullptr;
    cocos2d::Sprite *emblem = nullptr, *wordmark = nullptr;
    cocos2d::Label* mode = nullptr;
    cocos2d::DrawNode *history = nullptr, *catchBar = nullptr;
    cocos2d::ui::Layout* monsterScene = nullptr;
    cocos2d::Sprite* landscape = nullptr;
    std::string landscapePath;
    int lastPop = -1;
    cocos2d::Sprite* dragImage = nullptr;
    std::map<std::string, Tile> tiles;
    std::map<std::string, cocos2d::Label*> headings;
    std::string context, stage, pressed, heldAction;
    float density = 1, font = 1, elapsed = 0, lastAim = 0, catchDuration = 0;
    long long catchAt = 0;
    bool reduced = false, dragging = false;
    cocos2d::Vec2 start;
    cocos2d::Label* label(cocos2d::Node* parent, float sp);
    void touch(const std::string& key, cocos2d::ui::Widget::TouchEventType event);
    void cancelGesture();
    void send(const std::string& action);
};
