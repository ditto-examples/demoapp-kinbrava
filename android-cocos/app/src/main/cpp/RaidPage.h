#pragma once

#include "cocos2d.h"
#include "rrfx/Motion.h"
#include "ui/CocosGUI.h"
#include "json/document.h"
#include <map>

class RaidMonsterSprite;
class RaidMessagePanel;
class RaidBadges;
class RaidFightHeader;
class PlayingCard;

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
        PlayingCard* face = nullptr;
        int cost = 0;
        bool affordable = true;
        std::string description;
        cocos2d::Label* tag = nullptr;

        cocos2d::Sprite* image = nullptr;
        RaidBadges* badges = nullptr;
        cocos2d::LayerRadialGradient* halo = nullptr;
        cocos2d::Color4B barEdge;
        float titleWidth = 0;
        std::string measuredTitle;
        RaidMonsterSprite* animated = nullptr;
        cocos2d::ui::Scale9Sprite* frame = nullptr;
        cocos2d::DrawNode* ink = nullptr;
        std::string action, art, framePath;
        bool enabled = false, card = false, picked = false;
        cocos2d::Vec2 botOffset;
        float botLift = 0;
        cocos2d::Rect numberLane, secondNumberLane;
        int monsterPercent = -1;
        long long lastDamageAt = -10000;
        cocos2d::Vec2 home, dragOffset, returnFrom;
        float returnAge = rrfx::returnSettled;
        rrfx::Tween lift, handX, hp;
        cocos2d::DrawNode* hpBar = nullptr;
    };
    cocos2d::ui::ScrollView *area = nullptr, *resultsSide = nullptr;
    cocos2d::DrawNode* resultsPanels[2] = {};
    bool splitBoard = false;
    cocos2d::LayerColor* background = nullptr;
    cocos2d::Label *title = nullptr, *subtitle = nullptr, *waiting = nullptr;
    cocos2d::ui::Button *leave = nullptr, *brandHit = nullptr, *settings = nullptr, *presence = nullptr;
    cocos2d::Sprite *emblem = nullptr, *wordmark = nullptr;
    cocos2d::Label* mode = nullptr;
    cocos2d::DrawNode *history = nullptr, *catchBar = nullptr;
    RaidFightHeader* fightHeader = nullptr;
    RaidMessagePanel* messagePanel = nullptr;
    cocos2d::ui::Layout* monsterScene = nullptr;
    cocos2d::Sprite* landscape = nullptr;
    cocos2d::LayerGradient* floorShade = nullptr;
    std::string landscapePath;
    struct BotMove {
        std::string source, target;
        long long start, press, release;
        int seed;
        bool drag, hit;
    };
    std::vector<BotMove> botMoves;
    cocos2d::DrawNode* finger = nullptr;
    cocos2d::Vec2 lastFinger;
    long long fingerStart = -1;
    int fingerStyle = -1;
    std::string movingTile;
    void updateBot(long long now);
    void resetBotTile();
    int lastPop = -1;
    // The newest "sounds" id played (or primed on a first snapshot that is mid-run); kept across stages.
    int lastSound = -1;
    bool soundsPrimed = false;
    bool stillFeedback = false;
    void placeCard(Tile& tile);
    void showHit(const Tile& tile, const std::string& type, const std::string& text, long long at, int source, bool soft);
    void paintHp(Tile& tile);
    void presentPower(long long now, bool refresh);
    long long powerObserved = 0;
    int powerTenths = 0, powerMaximum = 0, powerRefill = 0, displayedTenths = -1, displayedSpendable = -1;
    cocos2d::DrawNode* powerMeter = nullptr;
    cocos2d::Rect powerTextBox;
    std::string powerName;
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
