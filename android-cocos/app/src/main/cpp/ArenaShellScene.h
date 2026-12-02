#pragma once

#include "cocos2d.h"
#include "SceneAccessibility.h"
#include "PlayingCard.h"
#include "CombatMotion.h"
#include "json/document.h"
#include "ui/UIScale9Sprite.h"

#include <chrono>
#include <string>
#include <unordered_map>
#include <vector>

/** The Cocos view of the Kotlin-owned offline replay. No game or layout rules live here. */
class ArenaShellScene final : public cocos2d::Scene {
public:
    static cocos2d::Scene* createScene();
    static void updateReplayJson(const std::string& json, bool behindSettings);
    static void clearReplayJson();
    static std::string currentReplayJson();
    static void refreshRunningScene();

    void accessibilityItems(std::vector<sceneaccess::Item>& items);
    bool init() override;
    void update(float dt) override;
    CREATE_FUNC(ArenaShellScene);

private:
    cocos2d::Node* playerPage = nullptr;
    struct CardHit {
        cocos2d::Rect rect;
        std::string id;
        std::string accessibilityLabel;
        cocos2d::Node* node = nullptr;
        cocos2d::Vec2 home;
        PlayingCard* face = nullptr;
        bool affordable = true;
        bool attack = true;
    };

    struct CardSnapAnim {
        std::string id;
        cocos2d::Vec2 offset;
        float age;
    };

    struct FxProjectile {
        cocos2d::Vec2 start;
        cocos2d::Vec2 end;
        cocos2d::Color4B color;
        float age;
        float anticipate;
        float duration;
        bool fromLocal;
        std::string cardId;
    };

    struct FxBurst {
        cocos2d::Vec2 center;
        float baseRadius;
        cocos2d::Color4B color;
        float age;
        float duration;
        int kind; // 0=hit, 1=block, 2=heal, 3=shield, 4=ko, 5=result
    };

    struct FxPop {
        std::string text;
        cocos2d::Vec2 origin;
        cocos2d::Color4B color;
        float age = 0.0f;
        float duration = 1.15f;
        float scalePeak = 1.15f;
        float risePx = 34.0f;
        bool plain = false;
        float fontSize = 18.0f;
    };

    cocos2d::Node* replayRoot = nullptr;
    cocos2d::Node* fxRoot = nullptr;
    cocos2d::ClippingNode* fxStageClip = nullptr;
    cocos2d::DrawNode* fxStageDraw = nullptr;
    cocos2d::ClippingNode* fxPartyClip = nullptr;
    cocos2d::DrawNode* fxPartyDraw = nullptr;
    cocos2d::DrawNode* fxOverlayDraw = nullptr;
    cocos2d::Vector<cocos2d::Label*> fxPopLabels;
    cocos2d::Vector<cocos2d::DrawNode*> drawPool;
    size_t drawPoolCursor = 0;
    cocos2d::Vector<cocos2d::ClippingNode*> clipPool;
    size_t clipPoolCursor = 0;
    cocos2d::Vector<cocos2d::Sprite*> spritePool;
    size_t spritePoolCursor = 0;
    std::unordered_map<std::string, cocos2d::Vector<cocos2d::ui::Scale9Sprite*>> scale9Pools;
    std::unordered_map<std::string, size_t> scale9PoolCursors;
    cocos2d::Vector<cocos2d::Label*> labelPool;
    size_t labelPoolCursor = 0;
    cocos2d::Vector<cocos2d::Node*> nodePool;
    size_t nodePoolCursor = 0;
    cocos2d::RefPtr<cocos2d::Label> scratchLabel;
    std::unordered_map<std::string, float> fontSizeCache;
    std::unordered_map<std::string, cocos2d::Size> textSizeCache;
    cocos2d::Rect opponentRect;
    cocos2d::Rect backRect;
    cocos2d::Node* matchBrand = nullptr;
    cocos2d::RefPtr<cocos2d::Node> lobbyUnderSettings;
    std::string backLabel, opponentLabel;
    void castTappedCard(const std::string& id, cocos2d::Vec2 origin);
    std::vector<CardHit> cards;
    cocos2d::Map<std::string, PlayingCard*> handFaces;
    std::string selectedCard;
    std::string draggingCard;
    bool draggingAttack = true;
    bool aimActive = false;
    bool interactive = false;
    cocos2d::Vec2 dragOrigin;
    cocos2d::Vec2 dragCurrent;
    std::chrono::steady_clock::time_point dragLastTime;
    std::chrono::steady_clock::time_point aimLastSentTime;
    float dragVelocityY = 0.0f;
    bool dragMoved = false;
    bool backPressed = false;
    bool opponentPressed = false;
    float density = 1.0f;
    float fontScale = 1.0f;
    std::string appliedRevision;

    // Stage 2 enhanced FX state (lives outside replayRoot/pools so snapshot updates don't wipe timelines).
    bool reducedEffects = false;
    std::string activeMatchId;
    std::string currentPhase;
    std::string currentResult;
    long long lastProcessedEventSeq = 0;
    float fxClock = 0.0f;
    bool fxHasState = false;
    bool fxNeedsClear = false;

    cocos2d::Rect stageRect;
    cocos2d::Rect oppCardRect;
    cocos2d::Vec2 oppPortraitCenter;
    float oppPortraitRadius = 0.0f;
    cocos2d::Rect oppHpBarRect;
    float oppHpBarRadius = 0.0f;
    float oppHpDisplay = 0.0f;
    float oppHpTrail = 0.0f;
    float oppHpTarget = 0.0f;
    float oppMaxHp = 1.0f;
    float oppTrailHold = 0.0f;
    bool oppGlowing = false;
    cocos2d::Color4B oppWeaknessColor = cocos2d::Color4B::WHITE;
    bool oppShielded = false;
    bool oppKnockedOut = false;
    bool oppIncomingVisible = false;
    cocos2d::Rect oppIncomingBadgeRect;
    cocos2d::Color4B oppIncomingColor = cocos2d::Color4B::WHITE;

    cocos2d::Rect partyRect;
    cocos2d::Vec2 localPortraitCenter;
    float localPortraitRadius = 0.0f;
    cocos2d::Rect localHpBarRect;
    float localHpBarRadius = 0.0f;
    float localHpDisplay = 0.0f;
    float localHpTrail = 0.0f;
    float localHpTarget = 0.0f;
    float localMaxHp = 1.0f;
    float localTrailHold = 0.0f;
    bool localShielded = false;
    bool localKnockedOut = false;
    bool localPowerActive = false;
    cocos2d::Rect localPowerRect;
    float localPowerGap = 0.0f;
    cocos2d::Color4B localPowerColor = cocos2d::Color4B::WHITE;
    double localPowerDisplay = 0.0;
    double localPowerTarget = 0.0;
    int localMaxPower = 10;
    int prevWholePower = 0;
    float powerPipFlash = 0.0f;
    cocos2d::Rect handCenterRect;
    cocos2d::Rect messageRectPx;

    std::vector<CardSnapAnim> cardSnapAnims;
    std::unordered_map<std::string, combatmotion::Tween> cardLifts;
    combatmotion::Tween opponentHpMotion;
    std::string lastCastCardId;
    cocos2d::Vec2 lastCastOrigin;
    std::chrono::steady_clock::time_point lastCastOriginAt;

    std::vector<FxProjectile> fxProjectiles;
    std::vector<FxBurst> fxBursts;
    std::vector<FxPop> fxPops;
    float shakeAge = 0.0f;
    float shakeDuration = 0.0f;
    float shakeAmp = 0.0f;
    float cardFailShakeAge = 0.0f;
    float resultTransitionAge = 0.0f;
    float resultTransitionDuration = 0.0f;

    struct PendingRenderSample {
        std::chrono::steady_clock::time_point enqueuedAt;
        std::chrono::steady_clock::time_point applyStart;
        std::chrono::steady_clock::time_point applyEnd;
    };
    std::vector<PendingRenderSample> pendingRenderSamples;
    std::vector<long long> jniToDrawNsSamples;
    std::vector<long long> queueToApplyNsSamples;
    std::vector<long long> applyNsSamples;

    friend struct ArenaSceneOps;

    cocos2d::DrawNode* acquireDrawNode(cocos2d::Node* parent, int z);
    cocos2d::ClippingNode* acquireClippingNode(cocos2d::Node* parent, int z, cocos2d::DrawNode** outStencil);
    cocos2d::Sprite* acquireSprite(cocos2d::Node* parent, const std::string& path, int z);
    cocos2d::ui::Scale9Sprite* acquireScale9(const std::string& path, const cocos2d::Rect& rect,
                                             const cocos2d::Rect& capInsets, float pixelScale = 1.0f);
    cocos2d::Label* acquireLabel(cocos2d::Node* parent, const std::string& value, const char* face,
                                 float size, const cocos2d::Size& dimensions,
                                 cocos2d::TextHAlignment horizontal, cocos2d::TextVAlignment vertical,
                                 const cocos2d::Color4B& ink, bool wrap,
                                 cocos2d::Label::Overflow overflow, float lineHeight, int z = 20);
    cocos2d::Node* acquireContainerNode(cocos2d::Node* parent, int z);
    void resetPools();
    cocos2d::Size measureText(const std::string& value, const char* face, float size);
    float cachedSteppedFontSize(const std::string& value, const char* face, float minSize, float maxSize,
                                float step, float width, float height, float lineHeight, int maxLines);
    void applyReplayJson(const std::string& json,
                         std::chrono::steady_clock::time_point enqueuedAt = {}, bool behindSettings = false);
    void flushRenderLatencyLog(const char* reason);
    void renderBase(const rapidjson::Document& document, bool& record);
    void renderFallback();
    bool onTouchBegan(cocos2d::Touch* touch, cocos2d::Event* event);
    void onTouchMoved(cocos2d::Touch* touch, cocos2d::Event* event);
    void onTouchEnded(cocos2d::Touch* touch, cocos2d::Event* event);
    void onTouchCancelled(cocos2d::Touch* touch, cocos2d::Event* event);
    void setSelected(const std::string& id);
    void refreshSelection();
    void returnDraggedCard(const std::string& id);
    void updateDragVisual();
    void placeCard(const CardHit& hit);
    void ensureFxLayer();
    void updateFxClipRects();
    void resetFxState();
    bool hasActiveFx() const;
    void processPresentationEvents(const rapidjson::Document& document);
    void spawnPop(const std::string& value, const cocos2d::Vec2& origin, const cocos2d::Color4B& ink,
                  float fontSize, bool plain);
    void triggerShake(float amplitudeDp, float duration);
    void renderFxFrame();
    cocos2d::Vec2 resolveCastOrigin(const std::string& cardId, bool fromLocal) const;
};
