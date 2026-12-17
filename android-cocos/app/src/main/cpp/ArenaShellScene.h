#pragma once

#include "cocos2d.h"
#include "SceneAccessibility.h"
#include "PlayingCard.h"
#include "rrfx/Fx.h"
#include "rrfx/Motion.h"
#include "rrfx/Pulse.h"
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
        // Where placeCard last drew it (its centre, lift and spring-back included) and at what scale: a card flight leaves
        // from there.
        mutable cocos2d::Vec2 shown;
        mutable float shownScale = 1.0f;
    };

    // A dropped card on its way home (rrfx::springBackFactor): which card, where it was let go, and since when.
    struct CardReturn {
        std::string id;
        cocos2d::Vec2 offset;
        float age;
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
    // Task 5: STOP WATCHING under a watched tournament duel. Kept outside replayRoot and rebuilt only when its words or
    // place change, so a press survives the duel's revisions (as matchBrand).
    cocos2d::Node* duelFooter = nullptr;
    std::string duelFooterKey;
    void updateDuelFooter(const rapidjson::Document& document, const cocos2d::Rect& rect, float font);
    cocos2d::RefPtr<cocos2d::Node> lobbyUnderSettings;
    std::string backLabel, opponentLabel;
    // Task 6 (2v2): every hero a dragged card may land on (the snapshot's `targets`, Kotlin's rects and canTarget). Empty
    // for the Arena and 1v1, whose one opponent is opponentRect.
    struct DropTarget {
        int slot = -1;
        cocos2d::Rect rect;
        std::vector<std::string> cards;
        // Task 7 (Decision 7): TalkBack reads the hero as [label] and offers one action per card ([actions], parallel to
        // [cards]: "Cast {card} on {name}", the shared words).
        std::string label;
        std::vector<std::string> actions;
        bool accepts(const std::string& card) const;
    };
    std::vector<DropTarget> dropTargets;
    int targetAt(const cocos2d::Vec2& point) const;
    void castTappedCard(const std::string& id, cocos2d::Vec2 origin, int slot = -1);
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

    // The hit effects, HP bars and power gauge (cpp/fx); the scene keeps where things are and draws what it says. Lives
    // outside replayRoot and the pools so snapshot updates don't wipe the timelines.
    rrfx::Engine fx_;
    bool reducedEffects = false;
    std::string activeMatchId;
    std::string currentPhase;
    std::string currentResult;
    bool fxHasState = false;
    bool fxNeedsClear = false;
    // Task 7: whose cards are which slots. The Arena: me 0, the opponent 1; a tournament match: the wire's slots (watching:
    // side A's hero is the "me" card, with no input). The other heroes' anchors (2v2) are collected as their cards draw.
    int fxMySlot = 0;
    int fxOppSlot = 1;
    std::vector<rrfx::Anchor> fxOtherAnchors;
    // Task 7: the snapshot's two numbered streams (side-based "events" and slot-based "fxInputs") each keep their own last
    // seq; the engine gets one increasing seq for both. Fix 1 (ruling A): the inputs' first list after a reset only sets
    // their floor (a scene rebuilt mid-match, a phone that joins late: no stale effects).
    long long lastEventSeq = 0;
    rrfx::InputGate fxInputGate;
    long long nextEngineSeq = 0;

    cocos2d::Rect stageRect;
    cocos2d::Rect oppCardRect;
    cocos2d::Vec2 oppPortraitCenter;
    float oppPortraitRadius = 0.0f;
    cocos2d::Rect oppHpBarRect;
    float oppHpBarRadius = 0.0f;
    cocos2d::DrawNode* opponentHpGauge = nullptr;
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
    bool localShielded = false;
    bool localKnockedOut = false;
    bool localPowerActive = false;
    cocos2d::Rect localPowerRect;
    float localPowerGap = 0.0f;
    cocos2d::Color4B localPowerColor = cocos2d::Color4B::WHITE;
    // What renderBase drew under the fx layer; the fx layer draws the gauge while it differs.
    double localPowerStatic = 0.0;
    cocos2d::Rect handCenterRect;
    cocos2d::Rect messageRectPx;

    std::vector<CardReturn> cardReturns;
    std::unordered_map<std::string, rrfx::Tween> cardLifts;
    std::string lastCastCardId;
    cocos2d::Vec2 lastCastOrigin;
    std::chrono::steady_clock::time_point lastCastOriginAt;
    // Whether my last cast was let go from a drag, and the card's scale where a tap cast it (a flight starts at it).
    bool lastCastDragged = false;
    float lastCastScale = 1.0f;
    // The drag marks: per card I let go from a drag, when. A card let go from a drag is at its target already: my first
    // admitted input for it uses the mark up and doesn't fly, however late it comes back (rrfx::kCastDragMarkKeepMs at
    // most). A tap of the card drops its mark.
    std::unordered_map<std::string, std::chrono::steady_clock::time_point> dragMarks;
    // Per card and caster, when my last admitted input of it came (flown or not): the same cast flies once within
    // rrfx::kCardFlightRepeatMs (an "all" card's hits may straddle a frame or a batch).
    struct SameCast {
        std::string id;
        int caster = -1;
        std::chrono::steady_clock::time_point at;
    };
    std::vector<SameCast> sameCasts;

    // The card flights (cpp/fx cardFlies / cardFlightAt): my card cast without a drag flies from its hand spot to its target,
    // a copy of its face (the card's rendered texture) on a fixed pool of sprites made once in fxRoot, over the effects.
    // Decorative: no TalkBack item.
    struct CardFlight {
        cocos2d::Sprite* sprite = nullptr;
        std::string id;
        cocos2d::Vec2 from, to;
        float baseScale = 1.0f;  // the card's drawn scale where it left (a picked card is lifted and larger)
        float ageMs = 0.0f;
        bool active = false;
    };
    CardFlight cardFlights[rrfx::kMaxCardFlights];
    // The cards the last hand change took out of the hand (their face and home): a cast whose input comes after its card
    // left (an auto-play cast) flies from there, within kCastOriginKeepMs of retiredAt.
    struct RetiredCard {
        std::string id;
        cocos2d::RefPtr<cocos2d::Texture2D> texture;
        bool flipped = false;
        bool opacityModifyRGB = false;
        cocos2d::BlendFunc blend = cocos2d::BlendFunc::ALPHA_PREMULTIPLIED;
        cocos2d::Vec2 home;
        float scale = 1.0f;
    };
    std::vector<RetiredCard> retiredCards;
    std::chrono::steady_clock::time_point retiredAt;
    bool fxWatching = false;
    void startCardFlight(rrfx::Source source, int caster, int target, bool poison, const std::string& cardId);
    void stepCardFlights(float dt);
    void stopCardFlights();
    bool anchorOf(int slot, cocos2d::Vec2& out) const;

    struct PendingRenderSample {
        std::chrono::steady_clock::time_point enqueuedAt;
        std::chrono::steady_clock::time_point applyStart;
        std::chrono::steady_clock::time_point applyEnd;
        // Task 7 (perf): the snapshot's `sourceNanos` (System.nanoTime(), CLOCK_MONOTONIC like steady_clock) when the
        // update it shows reached Kotlin; 0 when absent.
        long long sourceNs = 0;
        bool sourceFromUpdate = false;
    };
    std::vector<PendingRenderSample> pendingRenderSamples;
    long long renderSourceNs = 0;
    bool renderSourceFromUpdate = false;
    std::vector<long long> sourceToDrawNsSamples;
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
    void updateFxAnchors();
    void processPresentationEvents(const rapidjson::Document& document);
    const rrfx::Frame& renderFxFrame();
    cocos2d::Vec2 resolveCastOrigin(const std::string& cardId, bool fromLocal) const;
};
