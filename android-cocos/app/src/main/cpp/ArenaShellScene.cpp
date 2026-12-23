#include "ArenaShellScene.h"
#include "LaunchSplash.h"
#include "PlayerPage.h"
#include "SettingsSheet.h"
#include "RaidPage.h"
#include "MeshPage.h"
#include "TournamentPage.h"
#include "AppDelegate.h"
#include "SoundPlayer.h"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <mutex>
#include <unordered_set>

#include <android/log.h>
#include <android/trace.h>
#include <jni.h>
#include <json/document.h>
#include <platform/android/jni/JniHelper.h>
#include <ui/UIScale9Sprite.h>

USING_NS_CC;

namespace {
constexpr char kFont[] = "kinbrava_pixel_regular.ttf";
constexpr char kMediumFont[] = "kinbrava_pixel_regular.ttf";
constexpr char kBoldFont[] = "kinbrava_pixel_bold.ttf";
constexpr char kLogTag[] = "RuneRaidCocos";

std::mutex replayMutex;
std::string replayJson;
std::unordered_set<Texture2D*> nearestTextures;

void ensureNearest(Texture2D* texture) {
    if (texture == nullptr) return;
    if (!nearestTextures.insert(texture).second) return;
    Texture2D::TexParams parameters = {
        backend::SamplerFilter::NEAREST,
        backend::SamplerFilter::NEAREST,
        backend::SamplerAddressMode::CLAMP_TO_EDGE,
        backend::SamplerAddressMode::CLAMP_TO_EDGE,
    };
    texture->setTexParameters(parameters);
}

void preloadCoreTextures() {
    auto cache = Director::getInstance()->getTextureCache();
    if (cache == nullptr) return;
    static const char* const kCoreAssets[] = {
        "branding/emblem.png",
        "branding/wordmark-stacked.png",
        "ui/message_frame.png",
        "ui/you_card_frame.png",
        "ui/card_frame_support.png",
        "ui/card_frame_fire.png",
        "ui/card_frame_ice.png",
        "ui/card_frame_poison.png",
        "ui/card_frame_steel.png",
        "ui/card_frame_gold.png",
        "ui/button_frame.png",
    };
    for (const char* asset : kCoreAssets) {
        ensureNearest(cache->addImage(asset));
    }
}

struct RectDp {
    float x = 0;
    float y = 0;
    float w = 0;
    float h = 0;

    RectDp() = default;
    RectDp(float xValue, float yValue, float wValue, float hValue)
        : x(xValue), y(yValue), w(wValue), h(hValue) {}
};

struct Context {
    Vec2 origin;
    float scale = 1.0f;
    float height = 0;
    float fontScale = 1.0f;
    float rawFontScale = 1.0f;
    float messageScale = 1.0f;

    Rect rect(const RectDp& value) const {
        return Rect(origin.x + value.x * scale,
                    origin.y + (height - value.y - value.h) * scale,
                    value.w * scale, value.h * scale);
    }
    Vec2 center(const RectDp& value) const {
        const auto r = rect(value);
        return Vec2(r.getMidX(), r.getMidY());
    }
    float dp(float value) const { return value * scale; }
    float sp(float value) const { return value * scale * fontScale; }
    float shellSp(float value) const { return value * scale * rawFontScale; }
    float messageSp(float value) const { return value * scale * messageScale; }
};

const rapidjson::Value* member(const rapidjson::Value& object, const char* name) {
    if (!object.IsObject()) return nullptr;
    const auto it = object.FindMember(name);
    return it == object.MemberEnd() ? nullptr : &it->value;
}

std::string text(const rapidjson::Value& object, const char* name, const char* fallback = "") {
    const auto value = member(object, name);
    return value != nullptr && value->IsString() ? value->GetString() : fallback;
}

double number(const rapidjson::Value& object, const char* name, double fallback = 0) {
    const auto value = member(object, name);
    return value != nullptr && value->IsNumber() ? value->GetDouble() : fallback;
}

bool boolean(const rapidjson::Value& object, const char* name, bool fallback = false) {
    const auto value = member(object, name);
    return value != nullptr && value->IsBool() ? value->GetBool() : fallback;
}

RectDp rectDp(const rapidjson::Value* value) {
    RectDp result;
    if (value == nullptr) return result;
    result.x = static_cast<float>(number(*value, "x"));
    result.y = static_cast<float>(number(*value, "y"));
    result.w = static_cast<float>(number(*value, "w"));
    result.h = static_cast<float>(number(*value, "h"));
    return result;
}

Color4B color(const std::string& hex, const Color4B& fallback = Color4B::WHITE) {
    if (hex.empty()) return fallback;
    char* end = nullptr;
    const auto value = std::strtoul(hex.c_str(), &end, 16);
    if (end == hex.c_str()) return fallback;
    return Color4B(static_cast<unsigned char>((value >> 16) & 0xff),
                   static_cast<unsigned char>((value >> 8) & 0xff),
                   static_cast<unsigned char>(value & 0xff), 255);
}

int packedRgb(const Color4B& c) {
    return (c.r << 16) | (c.g << 8) | c.b;
}

Color4B rgbColor(uint32_t rgb, float alpha = 255.0f) {
    return Color4B(static_cast<unsigned char>((rgb >> 16) & 0xff), static_cast<unsigned char>((rgb >> 8) & 0xff),
                   static_cast<unsigned char>(rgb & 0xff),
                   static_cast<unsigned char>(std::max(0.0f, std::min(255.0f, alpha))));
}

// The element's colour comes from the effects palette (cpp/fx), the one list both platforms share.
Color4B elementColor(const std::string& element) {
    return rgbColor(rrfx::elementColor(rrfx::elementFrom(element)));
}

using rrfx::clamp01;

void drawRing(DrawNode* node, const Vec2& center, float radius, float thickness, const Color4B& ink, int segments = 48) {
    if (node == nullptr || radius <= 0.5f || thickness <= 0.2f || ink.a == 0) return;
    const float inner = std::max(0.0f, radius - thickness);
    const Color4F fill(ink);
    constexpr float kTwoPi = 6.28318530718f;
    for (int i = 0; i < segments; ++i) {
        const float a0 = kTwoPi * static_cast<float>(i) / segments;
        const float a1 = kTwoPi * static_cast<float>(i + 1) / segments;
        const Vec2 quad[4] = {
            Vec2(center.x + std::cos(a0) * inner, center.y + std::sin(a0) * inner),
            Vec2(center.x + std::cos(a0) * radius, center.y + std::sin(a0) * radius),
            Vec2(center.x + std::cos(a1) * radius, center.y + std::sin(a1) * radius),
            Vec2(center.x + std::cos(a1) * inner, center.y + std::sin(a1) * inner),
        };
        node->drawSolidPoly(quad, 4, fill);
    }
}

void drawRoundedOutline(DrawNode* node, const Rect& rect, float radius, float thickness, const Color4B& ink) {
    if (node == nullptr || rect.size.width <= 0 || rect.size.height <= 0 || thickness <= 0 || ink.a == 0) return;
    const float r = std::max(0.0f, std::min(radius, std::min(rect.size.width, rect.size.height) * 0.5f));
    const float t = std::max(1.0f, thickness);
    const Color4F fill(ink);
    node->drawSolidRect(Vec2(rect.getMinX() + r, rect.getMaxY() - t), Vec2(rect.getMaxX() - r, rect.getMaxY()), fill);
    node->drawSolidRect(Vec2(rect.getMinX() + r, rect.getMinY()), Vec2(rect.getMaxX() - r, rect.getMinY() + t), fill);
    node->drawSolidRect(Vec2(rect.getMinX(), rect.getMinY() + r), Vec2(rect.getMinX() + t, rect.getMaxY() - r), fill);
    node->drawSolidRect(Vec2(rect.getMaxX() - t, rect.getMinY() + r), Vec2(rect.getMaxX(), rect.getMaxY() - r), fill);
    if (r > 0.5f) {
        constexpr int kCornerSegs = 8;
        constexpr float kHalfPi = 1.57079632679f;
        const float inner = std::max(0.0f, r - t);
        struct Corner { Vec2 c; float startAngle; };
        const Corner corners[4] = {
            {Vec2(rect.getMaxX() - r, rect.getMaxY() - r), 0.0f},
            {Vec2(rect.getMinX() + r, rect.getMaxY() - r), kHalfPi},
            {Vec2(rect.getMinX() + r, rect.getMinY() + r), kHalfPi * 2.0f},
            {Vec2(rect.getMaxX() - r, rect.getMinY() + r), kHalfPi * 3.0f},
        };
        for (const auto& corner : corners) {
            for (int i = 0; i < kCornerSegs; ++i) {
                const float a0 = corner.startAngle + kHalfPi * static_cast<float>(i) / kCornerSegs;
                const float a1 = corner.startAngle + kHalfPi * static_cast<float>(i + 1) / kCornerSegs;
                const Vec2 quad[4] = {
                    Vec2(corner.c.x + std::cos(a0) * inner, corner.c.y + std::sin(a0) * inner),
                    Vec2(corner.c.x + std::cos(a0) * r, corner.c.y + std::sin(a0) * r),
                    Vec2(corner.c.x + std::cos(a1) * r, corner.c.y + std::sin(a1) * r),
                    Vec2(corner.c.x + std::cos(a1) * inner, corner.c.y + std::sin(a1) * inner),
                };
                node->drawSolidPoly(quad, 4, fill);
            }
        }
    }
}

void nearest(Sprite* sprite) {
    if (sprite == nullptr) return;
    ensureNearest(sprite->getTexture());
}

Label* pixelLabel(const std::string& value, float size, const Color4B& ink = Color4B::WHITE,
                  bool bold = false, float width = 0) {
    auto label = Label::createWithTTF(value, bold ? kBoldFont : kFont, size,
                                      Size(width, 0), TextHAlignment::CENTER);
    if (label != nullptr) {
        label->setTextColor(ink);
        label->setAnchorPoint(Vec2::ANCHOR_MIDDLE);
    }
    return label;
}

Label* addLabel(Node* parent, const std::string& value, const Vec2& position, float size,
                const Color4B& ink = Color4B::WHITE, bool bold = false, float width = 0) {
    auto label = pixelLabel(value, size, ink, bold, width);
    if (label != nullptr) {
        label->setPosition(position);
        parent->addChild(label, 20);
    }
    return label;
}

void drawRectangle(DrawNode* node, const Rect& rect, const Color4B& fill) {
    if (node == nullptr || rect.size.width <= 0 || rect.size.height <= 0) return;
    node->drawSolidRect(rect.origin, Vec2(rect.getMaxX(), rect.getMaxY()), Color4F(fill));
}

void drawCircle(DrawNode* node, const Vec2& center, float radius, const Color4B& fill) {
    if (node == nullptr || radius <= 0) return;
    node->drawSolidCircle(center, radius, 0, 64, Color4F(fill));
}

void drawRoundedRectangle(DrawNode* node, const Rect& rect, const Color4B& fill, float radius) {
    if (node == nullptr || rect.size.width <= 0 || rect.size.height <= 0) return;
    const float r = std::max(0.0f, std::min(radius, std::min(rect.size.width, rect.size.height) * 0.5f));
    if (r <= 0) {
        drawRectangle(node, rect, fill);
        return;
    }
    const Color4F ink(fill);
    node->drawSolidRect(Vec2(rect.getMinX() + r, rect.getMinY()),
                        Vec2(rect.getMaxX() - r, rect.getMaxY()), ink);
    node->drawSolidRect(Vec2(rect.getMinX(), rect.getMinY() + r),
                        Vec2(rect.getMaxX(), rect.getMaxY() - r), ink);
    for (const auto& center : {Vec2(rect.getMinX() + r, rect.getMinY() + r),
                               Vec2(rect.getMaxX() - r, rect.getMinY() + r),
                               Vec2(rect.getMinX() + r, rect.getMaxY() - r),
                               Vec2(rect.getMaxX() - r, rect.getMaxY() - r)}) {
        node->drawSolidCircle(center, r, 0, 24, ink);
    }
}

void drawOutline(DrawNode* node, const Rect& rect, const Color4B& ink, float width = 1.0f) {
    if (node == nullptr || rect.size.width <= 0 || rect.size.height <= 0) return;
    const float w = std::max(1.0f, width);
    const Color4F fill(ink);
    node->drawSolidRect(rect.origin, Vec2(rect.getMinX() + w, rect.getMaxY()), fill);
    node->drawSolidRect(Vec2(rect.getMaxX() - w, rect.getMinY()), Vec2(rect.getMaxX(), rect.getMaxY()), fill);
    node->drawSolidRect(Vec2(rect.getMinX(), rect.getMaxY() - w), Vec2(rect.getMaxX(), rect.getMaxY()), fill);
    node->drawSolidRect(rect.origin, Vec2(rect.getMaxX(), rect.getMinY() + w), fill);
}

std::string javaString(JNIEnv* env, jstring value) {
    if (value == nullptr) return std::string();
    const jsize length = env->GetStringLength(value);
    const jchar* chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) return std::string();
    std::string result;
    for (jsize i = 0; i < length; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xd800 && cp <= 0xdbff && i + 1 < length) {
            const uint32_t low = chars[i + 1];
            if (low >= 0xdc00 && low <= 0xdfff) {
                cp = 0x10000 + ((cp - 0xd800) << 10) + (low - 0xdc00);
                ++i;
            }
        }
        if (cp <= 0x7f) result.push_back(static_cast<char>(cp));
        else if (cp <= 0x7ff) {
            result.push_back(static_cast<char>(0xc0 | (cp >> 6)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else if (cp <= 0xffff) {
            result.push_back(static_cast<char>(0xe0 | (cp >> 12)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        } else {
            result.push_back(static_cast<char>(0xf0 | (cp >> 18)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3f)));
            result.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3f)));
            result.push_back(static_cast<char>(0x80 | (cp & 0x3f)));
        }
    }
    env->ReleaseStringChars(value, chars);
    return result;
}

void leaveReplay() {
    JniMethodInfo method;
    if (!JniHelper::getStaticMethodInfo(method, "com/ditto/runeraid/cocos/CocosReplayBridge", "leave", "()V")) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "cannot find replay leave callback");
        return;
    }
    method.env->CallStaticVoidMethod(method.classID, method.methodID);
    if (method.env->ExceptionCheck()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "replay leave callback failed");
        method.env->ExceptionClear();
    }
    method.env->DeleteLocalRef(method.classID);
}

void selectReplay(bool selected) {
    JniMethodInfo method;
    if (!JniHelper::getStaticMethodInfo(method, "com/ditto/runeraid/cocos/CocosReplayBridge", "setSelected", "(Z)V")) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "cannot find replay selection callback");
        return;
    }
    method.env->CallStaticVoidMethod(method.classID, method.methodID, static_cast<jboolean>(selected));
    if (method.env->ExceptionCheck()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "replay selection callback failed");
        method.env->ExceptionClear();
    }
    method.env->DeleteLocalRef(method.classID);
}

// Task 6: a cast carries the slot of the hero it was dropped on (2v2's targets), or -1 for a tap or a card flung onto no
// hero, which Kotlin sends where a tap goes (the Arena's opponent; the tournament core's defaultTarget).
void castReplay(const std::string& cardId, int slot) {
    JniMethodInfo method;
    if (!JniHelper::getStaticMethodInfo(method, "com/ditto/runeraid/cocos/CocosReplayBridge", "cast", "(Ljava/lang/String;I)V")) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "cannot find replay cast callback");
        return;
    }
    jstring jCardId = method.env->NewStringUTF(cardId.c_str());
    method.env->CallStaticVoidMethod(method.classID, method.methodID, jCardId, static_cast<jint>(slot));
    if (jCardId != nullptr) method.env->DeleteLocalRef(jCardId);
    if (method.env->ExceptionCheck()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "replay cast callback failed");
        method.env->ExceptionClear();
    }
    method.env->DeleteLocalRef(method.classID);
}

// Task 6: an aim carries the slot of the hero under the dragged card, or -1 over none.
void aimReplay(const std::string& cardId, int slot, float progress) {
    JniMethodInfo method;
    if (!JniHelper::getStaticMethodInfo(method, "com/ditto/runeraid/cocos/CocosReplayBridge", "aim", "(Ljava/lang/String;IF)V")) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "cannot find replay aim callback");
        return;
    }
    jstring jCardId = method.env->NewStringUTF(cardId.c_str());
    method.env->CallStaticVoidMethod(method.classID, method.methodID, jCardId, static_cast<jint>(slot),
                                     static_cast<jfloat>(progress));
    if (jCardId != nullptr) method.env->DeleteLocalRef(jCardId);
    if (method.env->ExceptionCheck()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "replay aim callback failed");
        method.env->ExceptionClear();
    }
    method.env->DeleteLocalRef(method.classID);
}

void endAimReplay() {
    JniMethodInfo method;
    if (!JniHelper::getStaticMethodInfo(method, "com/ditto/runeraid/cocos/CocosReplayBridge", "endAim", "()V")) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "cannot find replay endAim callback");
        return;
    }
    method.env->CallStaticVoidMethod(method.classID, method.methodID);
    if (method.env->ExceptionCheck()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "replay endAim callback failed");
        method.env->ExceptionClear();
    }
    method.env->DeleteLocalRef(method.classID);
}
} // namespace

Scene* ArenaShellScene::createScene() {
    return ArenaShellScene::create();
}

std::string ArenaShellScene::currentReplayJson() {
    std::lock_guard<std::mutex> lock(replayMutex);
    return replayJson;
}

void ArenaShellScene::updateReplayJson(const std::string& json, bool behindSettings) {
    const auto enqueuedAt = std::chrono::steady_clock::now();
    if (!behindSettings) {
        std::lock_guard<std::mutex> lock(replayMutex);
        replayJson = json;
    }
    if (!isCocosDirectorReady()) return;
    auto director = Director::getInstance();
    auto scheduler = director != nullptr ? director->getScheduler() : nullptr;
    if (scheduler == nullptr) return;
    scheduler->performFunctionInCocosThread([json, enqueuedAt, behindSettings] {
        auto scene = dynamic_cast<ArenaShellScene*>(Director::getInstance()->getRunningScene());
        if (scene != nullptr) scene->applyReplayJson(json, enqueuedAt, behindSettings);
    });
}

void ArenaShellScene::clearReplayJson() {
    {
        std::lock_guard<std::mutex> lock(replayMutex);
        replayJson.clear();
    }
    if (!isCocosDirectorReady()) return;
    auto director = Director::getInstance();
    auto scheduler = director != nullptr ? director->getScheduler() : nullptr;
    if (scheduler == nullptr) return;
    scheduler->performFunctionInCocosThread([] {
        auto scene = dynamic_cast<ArenaShellScene*>(Director::getInstance()->getRunningScene());
        if (scene != nullptr) {
            scene->flushRenderLatencyLog("clear");
            scene->appliedRevision.clear();
            scene->resetFxState();
            scene->renderFallback();
        }
    });
}

bool ArenaShellScene::init() {
    if (!Scene::init()) return false;
    preloadCoreTextures();
    auto background = LayerColor::create(Color4B(22, 22, 26, 255));
    background->setName("arena-background");
    addChild(background, -10);
    ensureFxLayer();
    scheduleUpdate();
    auto listener = EventListenerTouchOneByOne::create();
    listener->setSwallowTouches(true);
    listener->onTouchBegan = CC_CALLBACK_2(ArenaShellScene::onTouchBegan, this);
    listener->onTouchMoved = CC_CALLBACK_2(ArenaShellScene::onTouchMoved, this);
    listener->onTouchEnded = CC_CALLBACK_2(ArenaShellScene::onTouchEnded, this);
    listener->onTouchCancelled = CC_CALLBACK_2(ArenaShellScene::onTouchCancelled, this);
    _eventDispatcher->addEventListenerWithSceneGraphPriority(listener, this);
    auto rendererListener = EventListenerCustom::create(EVENT_RENDERER_RECREATED, [](EventCustom*) {
        Director::getInstance()->startAnimation();
        __android_log_print(ANDROID_LOG_INFO, kLogTag, "EGL renderer recreated event received");
    });
    _eventDispatcher->addEventListenerWithSceneGraphPriority(rendererListener, this);
    auto afterDrawListener = EventListenerCustom::create(Director::EVENT_AFTER_DRAW, [this](EventCustom*) {
        if (pendingRenderSamples.empty()) return;
        const auto drawnAt = std::chrono::steady_clock::now();
        for (size_t i = 0; i < pendingRenderSamples.size(); ++i) {
            const PendingRenderSample& s = pendingRenderSamples[i];
            const auto totalNs = std::chrono::duration_cast<std::chrono::nanoseconds>(drawnAt - s.enqueuedAt).count();
            const auto queueNs = std::chrono::duration_cast<std::chrono::nanoseconds>(s.applyStart - s.enqueuedAt).count();
            const auto applyNs = std::chrono::duration_cast<std::chrono::nanoseconds>(s.applyEnd - s.applyStart).count();
            jniToDrawNsSamples.push_back(totalNs);
            const long long drawnNs = std::chrono::duration_cast<std::chrono::nanoseconds>(drawnAt.time_since_epoch()).count();
            if (s.sourceNs > 0 && drawnNs > s.sourceNs) sourceToDrawNsSamples.push_back(drawnNs - s.sourceNs);
            // Task 7 (perf): one trace counter sample per drawn revision, stamped at the draw, so a Perfetto window holds
            // exactly its own revisions (tools/perf/duel.sql). Values in microseconds; no-ops unless app tracing is on.
            if (ATrace_isEnabled()) {
                ATrace_setCounter("rr.jniToDrawUs", totalNs / 1000);
                // rr.updToDrawUs: the source was a received update (duel.sql pairs it with the hub's receive);
                // rr.tickToDrawUs: the revision's own publish (a clock second, the Arena).
                if (s.sourceNs > 0 && drawnNs > s.sourceNs)
                    ATrace_setCounter(s.sourceFromUpdate ? "rr.updToDrawUs" : "rr.tickToDrawUs", (drawnNs - s.sourceNs) / 1000);
            }
            queueToApplyNsSamples.push_back(queueNs);
            applyNsSamples.push_back(applyNs);
        }
        pendingRenderSamples.clear();
        if (jniToDrawNsSamples.size() % 50 == 0) {
            flushRenderLatencyLog("window50");
        }
    });
    _eventDispatcher->addEventListenerWithSceneGraphPriority(afterDrawListener, this);
    const auto json = currentReplayJson();
    if (json.empty()) renderFallback();
    else applyReplayJson(json);
    LaunchSplash::showOnColdLaunch(this);
    return true;
}

void ArenaShellScene::flushRenderLatencyLog(const char* reason) {
    if (jniToDrawNsSamples.empty()) return;
    auto pctMs = [](std::vector<long long> values, double p) -> double {
        if (values.empty()) return 0.0;
        std::sort(values.begin(), values.end());
        const size_t idx = static_cast<size_t>((values.size() - 1) * p);
        return static_cast<double>(values[idx]) / 1000000.0;
    };
    const double maxMs = static_cast<double>(*std::max_element(jniToDrawNsSamples.begin(), jniToDrawNsSamples.end())) / 1000000.0;
    __android_log_print(
        ANDROID_LOG_INFO,
        kLogTag,
        "DITTO_COCOS_RENDER_LATENCY reason=%s count=%zu jni_to_draw_ms=(p50=%.2f p95=%.2f p99=%.2f max=%.2f) "
        "queue_ms=(p50=%.2f p95=%.2f) apply_ms=(p50=%.2f p95=%.2f) source_to_draw_ms=(p50=%.2f p95=%.2f max=%.2f)",
        reason,
        jniToDrawNsSamples.size(),
        pctMs(jniToDrawNsSamples, 0.50),
        pctMs(jniToDrawNsSamples, 0.95),
        pctMs(jniToDrawNsSamples, 0.99),
        maxMs,
        pctMs(queueToApplyNsSamples, 0.50),
        pctMs(queueToApplyNsSamples, 0.95),
        pctMs(applyNsSamples, 0.50),
        pctMs(applyNsSamples, 0.95),
        pctMs(sourceToDrawNsSamples, 0.50),
        pctMs(sourceToDrawNsSamples, 0.95),
        pctMs(sourceToDrawNsSamples, 1.0));
    // Each line covers its own 50 revisions (Task 7 fix round 1: the lines were cumulative since the duel started).
    {
        sourceToDrawNsSamples.clear();
        jniToDrawNsSamples.clear();
        queueToApplyNsSamples.clear();
        applyNsSamples.clear();
    }
}

void ArenaShellScene::refreshRunningScene() {
    auto director = Director::getInstance();
    if (director == nullptr) return;
    auto scene = dynamic_cast<ArenaShellScene*>(director->getRunningScene());
    if (scene == nullptr) return;
    scene->getChildByName("arena-background")->setContentSize(director->getVisibleSize());
    if (!scene->draggingCard.empty()) {
        if (scene->aimActive) endAimReplay();
        scene->draggingCard.clear();
        scene->aimActive = false;
        scene->dragMoved = false;
        scene->cardReturns.clear();
    }
    if (auto splash = scene->getChildByName<LaunchSplash*>("launch-splash")) splash->layout();
    scene->appliedRevision.clear();
    const auto json = currentReplayJson();
    if (json.empty()) scene->renderFallback();
    else scene->applyReplayJson(json);
}

DrawNode* ArenaShellScene::acquireDrawNode(Node* parent, int z) {
    if (parent == nullptr) return nullptr;
    DrawNode* node = nullptr;
    if (drawPoolCursor < static_cast<size_t>(drawPool.size())) {
        node = drawPool.at(static_cast<ssize_t>(drawPoolCursor));
        node->clear();
        if (node->getParent() != nullptr) node->removeFromParent();
    } else {
        node = DrawNode::create();
        drawPool.pushBack(node);
    }
    ++drawPoolCursor;
    parent->addChild(node, z);
    return node;
}

ClippingNode* ArenaShellScene::acquireClippingNode(Node* parent, int z, DrawNode** outStencil) {
    if (parent == nullptr) return nullptr;
    ClippingNode* clip = nullptr;
    DrawNode* stencil = nullptr;
    if (clipPoolCursor < static_cast<size_t>(clipPool.size())) {
        clip = clipPool.at(static_cast<ssize_t>(clipPoolCursor));
        stencil = dynamic_cast<DrawNode*>(clip->getStencil());
        if (stencil == nullptr) {
            stencil = DrawNode::create();
            clip->setStencil(stencil);
        } else {
            stencil->clear();
        }
        clip->removeAllChildren();
        clip->setPosition(Vec2::ZERO);
        clip->setScale(1.0f);
        if (clip->getParent() != nullptr) clip->removeFromParent();
    } else {
        stencil = DrawNode::create();
        clip = ClippingNode::create(stencil);
        clipPool.pushBack(clip);
    }
    ++clipPoolCursor;
    if (outStencil != nullptr) *outStencil = stencil;
    parent->addChild(clip, z);
    return clip;
}

Sprite* ArenaShellScene::acquireSprite(Node* parent, const std::string& path, int z) {
    if (parent == nullptr || path.empty()) return nullptr;
    Texture2D* texture = nullptr;
    if (auto cache = Director::getInstance()->getTextureCache()) {
        texture = cache->addImage(path);
    }
    if (texture == nullptr) return nullptr;
    ensureNearest(texture);
    Sprite* sprite = nullptr;
    if (spritePoolCursor < static_cast<size_t>(spritePool.size())) {
        sprite = spritePool.at(static_cast<ssize_t>(spritePoolCursor));
        sprite->setTexture(texture);
        sprite->setTextureRect(Rect(Vec2::ZERO, texture->getContentSize()));
        sprite->setAnchorPoint(Vec2::ANCHOR_MIDDLE);
        sprite->setPosition(Vec2::ZERO);
        sprite->setScale(1.0f);
        sprite->setRotation(0.0f);
        sprite->setOpacity(255);
        sprite->setColor(Color3B::WHITE);
        sprite->setVisible(true);
        if (sprite->getParent() != nullptr) sprite->removeFromParent();
    } else {
        sprite = Sprite::createWithTexture(texture);
        if (sprite == nullptr) return nullptr;
        spritePool.pushBack(sprite);
    }
    ++spritePoolCursor;
    parent->addChild(sprite, z);
    return sprite;
}

ui::Scale9Sprite* ArenaShellScene::acquireScale9(const std::string& path, const Rect& rect,
                                                 const Rect& capInsets, float pixelScale) {
    if (path.empty()) return nullptr;
    auto& pool = scale9Pools[path];
    size_t& cursor = scale9PoolCursors[path];
    ui::Scale9Sprite* sprite = nullptr;
    if (cursor < static_cast<size_t>(pool.size())) {
        sprite = pool.at(static_cast<ssize_t>(cursor));
        if (sprite->getParent() != nullptr) sprite->removeFromParent();
        sprite->setOpacity(255);
        sprite->setColor(Color3B::WHITE);
        sprite->setVisible(true);
    } else {
        sprite = ui::Scale9Sprite::create(path);
        if (sprite == nullptr) return nullptr;
        pool.pushBack(sprite);
    }
    ++cursor;
    sprite->setCapInsets(capInsets);
    // Scale9Sprite's cap insets and content size are in texture points. Scaling the completed nine-slice
    // reproduces Compose FramePanel's dp-per-image-pixel borders instead of stretching the ornaments.
    const float scale = std::max(0.01f, pixelScale);
    sprite->setContentSize(Size(rect.size.width / scale, rect.size.height / scale));
    sprite->setScale(scale);
    sprite->setPosition(Vec2(rect.getMidX(), rect.getMidY()));
    nearest(sprite->getSprite());
    return sprite;
}

Label* ArenaShellScene::acquireLabel(Node* parent, const std::string& value, const char* face,
                                     float size, const Size& dimensions,
                                     TextHAlignment horizontal, TextVAlignment vertical,
                                     const Color4B& ink, bool wrap,
                                     Label::Overflow overflow, float lineHeight, int z) {
    if (parent == nullptr) return nullptr;
    Label* label = nullptr;
    const size_t poolCount = static_cast<size_t>(labelPool.size());
    if (labelPoolCursor < poolCount) {
        size_t chosen = labelPoolCursor;
        for (size_t i = labelPoolCursor; i < poolCount; ++i) {
            const auto& cfg = labelPool.at(static_cast<ssize_t>(i))->getTTFConfig();
            if (!cfg.distanceFieldEnabled && cfg.fontFilePath == face && std::fabs(cfg.fontSize - size) <= 0.01f) {
                chosen = i;
                break;
            }
        }
        if (chosen != labelPoolCursor) {
            labelPool.swap(static_cast<ssize_t>(labelPoolCursor), static_cast<ssize_t>(chosen));
        }
        label = labelPool.at(static_cast<ssize_t>(labelPoolCursor));
        if (label->getParent() != nullptr) label->removeFromParent();
        label->setUserObject(nullptr); // a reused label is plain text again (Task 7: no stale live region)
        if (label->getLabelEffectType() != LabelEffect::NORMAL) {
            label->disableEffect(LabelEffect::SHADOW);
        }
        label->setScale(1.0f);
        label->setRotation(0.0f);
        label->setOpacity(255);
        label->setColor(Color3B::WHITE);
        label->setVisible(true);
        const auto& cfg = label->getTTFConfig();
        if (cfg.distanceFieldEnabled || cfg.fontFilePath != face || std::fabs(cfg.fontSize - size) > 0.01f) {
            label->setTTFConfig(TTFConfig(face, size, GlyphCollection::DYNAMIC));
        }
    } else {
        label = Label::createWithTTF("", face, size);
        if (label == nullptr) return nullptr;
        labelPool.pushBack(label);
    }
    ++labelPoolCursor;
    label->setDimensions(dimensions.width, dimensions.height);
    label->setAlignment(horizontal, vertical);
    label->enableWrap(wrap);
    label->setOverflow(overflow);
    if (lineHeight > 0) label->setLineHeight(lineHeight);
    else if (auto* atlas = label->getFontAtlas()) label->setLineHeight(atlas->getLineHeight());
    label->setTextColor(ink);
    label->setAnchorPoint(Vec2::ANCHOR_BOTTOM_LEFT);
    label->setPosition(Vec2::ZERO);
    label->setString(value);
    parent->addChild(label, z);
    return label;
}

Node* ArenaShellScene::acquireContainerNode(Node* parent, int z) {
    if (parent == nullptr) return nullptr;
    Node* node = nullptr;
    if (nodePoolCursor < static_cast<size_t>(nodePool.size())) {
        node = nodePool.at(static_cast<ssize_t>(nodePoolCursor));
        node->removeAllChildren();
        if (node->getParent() != nullptr) node->removeFromParent();
        node->setPosition(Vec2::ZERO);
        node->setScale(1.0f);
        node->setRotation(0.0f);
        node->setOpacity(255);
        node->setColor(Color3B::WHITE);
        node->setVisible(true);
        node->setAnchorPoint(Vec2::ANCHOR_BOTTOM_LEFT);
        node->setCascadeOpacityEnabled(true);
    } else {
        node = Node::create();
        node->setCascadeOpacityEnabled(true);
        nodePool.pushBack(node);
    }
    ++nodePoolCursor;
    parent->addChild(node, z);
    return node;
}

void ArenaShellScene::resetPools() {
    opponentHpGauge = nullptr;
    for (auto* node : drawPool) {
        if (node == nullptr) continue;
        node->clear();
        if (node->getParent() != nullptr) node->removeFromParent();
    }
    drawPoolCursor = 0;
    for (auto* clip : clipPool) {
        if (clip == nullptr) continue;
        if (auto* stencil = dynamic_cast<DrawNode*>(clip->getStencil())) stencil->clear();
        clip->removeAllChildren();
        if (clip->getParent() != nullptr) clip->removeFromParent();
    }
    clipPoolCursor = 0;
    for (auto* sprite : spritePool) {
        if (sprite == nullptr) continue;
        if (sprite->getParent() != nullptr) sprite->removeFromParent();
    }
    spritePoolCursor = 0;
    for (auto& entry : scale9Pools) {
        for (auto* sprite : entry.second) {
            if (sprite == nullptr) continue;
            if (sprite->getParent() != nullptr) sprite->removeFromParent();
        }
    }
    for (auto& entry : scale9PoolCursors) {
        entry.second = 0;
    }
    for (auto* label : labelPool) {
        if (label == nullptr) continue;
        label->disableEffect(LabelEffect::SHADOW);
        if (label->getParent() != nullptr) label->removeFromParent();
    }
    labelPoolCursor = 0;
    for (auto* node : nodePool) {
        if (node == nullptr) continue;
        node->removeAllChildren();
        if (node->getParent() != nullptr) node->removeFromParent();
    }
    nodePoolCursor = 0;
}

struct ArenaSceneOps {
    static ui::Scale9Sprite* frame(ArenaShellScene& scene, const std::string& path, const Rect& rect,
                                    const Rect& capInsets, float pixelScale = 1.0f) {
        return scene.acquireScale9(path, rect, capInsets, pixelScale);
    }

    static Label* labelInRect(ArenaShellScene& scene, Node* parent, const std::string& value, const Rect& rect,
                              float size, const Color4B& ink = Color4B::WHITE, bool bold = false,
                              TextHAlignment horizontal = TextHAlignment::LEFT,
                              TextVAlignment vertical = TextVAlignment::CENTER, bool shrink = false,
                              const char* font = nullptr) {
        if (value.empty() || rect.size.width <= 0 || rect.size.height <= 0) return nullptr;
        const char* face = font != nullptr ? font : (bold ? kBoldFont : kFont);
        auto label = scene.acquireLabel(parent, value, face, size, rect.size, horizontal, vertical, ink,
                                        false, shrink ? Label::Overflow::SHRINK : Label::Overflow::CLAMP, 0.0f, 20);
        if (label != nullptr) label->setPosition(rect.origin);
        return label;
    }

    static Label* sizedLabelInRect(ArenaShellScene& scene, Node* parent, const std::string& value, const Rect& rect,
                                   float size, int maxLines, float lineHeight, const Color4B& ink,
                                   const char* face, TextHAlignment horizontal = TextHAlignment::LEFT,
                                   TextVAlignment vertical = TextVAlignment::CENTER) {
        if (value.empty() || rect.size.width <= 0 || rect.size.height <= 0) return nullptr;
        auto label = scene.acquireLabel(parent, value, face, size, rect.size, horizontal, vertical, ink,
                                        maxLines > 1, Label::Overflow::CLAMP, lineHeight, 20);
        if (label != nullptr) label->setPosition(rect.origin);
        return label;
    }

    static Sprite* fittedSprite(ArenaShellScene& scene, Node* parent, const std::string& path,
                                const Rect& rect, int z = 0) {
        auto sprite = scene.acquireSprite(parent, path, z);
        if (sprite == nullptr) return nullptr;
        const auto source = sprite->getContentSize();
        if (source.width <= 0 || source.height <= 0) {
            sprite->removeFromParent();
            return nullptr;
        }
        const float scale = std::min(rect.size.width / source.width, rect.size.height / source.height);
        sprite->setScale(scale);
        sprite->setPosition(Vec2(rect.getMidX(), rect.getMidY()));
        return sprite;
    }

    static Node* circularPortrait(ArenaShellScene& scene, Node* parent, DrawNode* ringBatch,
                                  const std::string& path, const Rect& rect, const Color4B& ring,
                                  float border, int clipZ = 11) {
        const Vec2 center(rect.getMidX(), rect.getMidY());
        const float radius = std::min(rect.size.width, rect.size.height) * 0.5f;
        drawCircle(ringBatch, center, radius, ring);
        DrawNode* stencil = nullptr;
        auto clip = scene.acquireClippingNode(parent, clipZ, &stencil);
        if (stencil != nullptr) {
            stencil->drawSolidCircle(Vec2(radius, radius), std::max(0.0f, radius - border), 0, 64,
                                     Color4F(Color4B::WHITE));
        }
        clip->setPosition(Vec2(center.x - radius, center.y - radius));
        auto sprite = scene.acquireSprite(clip, path, 0);
        if (sprite != nullptr) {
            const auto source = sprite->getContentSize();
            const float scale = std::max(rect.size.width / source.width, rect.size.height / source.height);
            sprite->setScale(scale);
            sprite->setPosition(Vec2(radius, radius));
        }
        return clip;
    }

    /** Texture-rect aspect-fill crop avoids an extra ClippingNode stencil pass per backdrop and card picture. */
    static Sprite* croppedBackdrop(ArenaShellScene& scene, Node* parent, DrawNode* fallbackOrShadeBatch,
                                   const std::string& path, const Rect& rect, float zoom = 1.0f,
                                   bool bottom = false, float shade = 0.0f, int z = 0) {
        if (rect.size.width <= 0 || rect.size.height <= 0) return nullptr;
        auto sprite = scene.acquireSprite(parent, path, z);
        if (sprite != nullptr) {
            const auto source = sprite->getContentSize();
            if (source.width > 0 && source.height > 0) {
                const float scale = std::max(rect.size.width / source.width, rect.size.height / source.height) * zoom;
                const float visW = std::min(source.width, rect.size.width / scale);
                const float visH = std::min(source.height, rect.size.height / scale);
                const float srcX = std::max(0.0f, (source.width - visW) * 0.5f);
                const float srcY = bottom ? std::max(0.0f, source.height - visH)
                                          : std::max(0.0f, (source.height - visH) * 0.5f);
                sprite->setTextureRect(Rect(srcX, srcY, visW, visH));
                sprite->setScale(scale);
                sprite->setPosition(Vec2(rect.getMidX(), rect.getMidY()));
            }
        } else {
            drawRectangle(fallbackOrShadeBatch, rect, Color4B(15, 13, 20, 255));
        }
        if (shade > 0) {
            drawRectangle(fallbackOrShadeBatch, rect, Color4B(0, 0, 0, static_cast<unsigned char>(shade * 255)));
        }
        return sprite;
    }

    /** Clips global-coordinate children to a panel, matching Compose's clipToBounds on short windows. */
    static Node* clippingGroup(ArenaShellScene& scene, Node* parent, const Rect& rect, int z) {
        DrawNode* stencil = nullptr;
        auto clip = scene.acquireClippingNode(parent, z, &stencil);
        if (stencil != nullptr) {
            stencil->drawSolidRect(rect.origin, Vec2(rect.getMaxX(), rect.getMaxY()), Color4F(Color4B::WHITE));
        }
        return clip;
    }


};

void drawRoundedBar(DrawNode* batch, const Rect& rect, float fraction, const Color4B& fill, float radius) {
    drawRoundedRectangle(batch, rect, Color4B(0, 0, 0, 140), radius);
    const float amount = std::max(0.0f, std::min(1.0f, fraction));
    if (amount > 0) {
        drawRoundedRectangle(batch, Rect(rect.origin, Size(rect.size.width * amount, rect.size.height)), fill, radius);
    }
}

void drawPowerPips(DrawNode* batch, const Rect& rect, double power, int maximum, const Color4B& fill, float gap) {
    if (maximum <= 0 || rect.size.width <= 0) return;
    const float slot = (rect.size.width - gap * (maximum - 1)) / maximum;
    for (int i = 0; i < maximum; ++i) {
        const Rect pip(rect.getMinX() + i * (slot + gap), rect.getMinY(), slot, rect.size.height);
        drawRectangle(batch, pip, Color4B(0, 0, 0, 128));
        const float amount = static_cast<float>(std::max(0.0, std::min(1.0, power - i)));
        if (amount > 0) drawRectangle(batch, Rect(pip.origin, Size(pip.size.width * amount, pip.size.height)), fill);
    }
}

Size ArenaShellScene::measureText(const std::string& value, const char* face, float size) {
    if (value.empty()) return Size::ZERO;
    const int qSize = static_cast<int>(std::lround(size * 100.0f));
    std::string key;
    key.reserve(value.size() + 32);
    key.append(face).push_back('|');
    key.append(std::to_string(qSize)).push_back('|');
    key.append(value);
    const auto cached = textSizeCache.find(key);
    if (cached != textSizeCache.end()) return cached->second;
    if (textSizeCache.size() > 512) textSizeCache.clear();

    if (scratchLabel == nullptr) {
        scratchLabel = Label::createWithTTF("", face, size);
        if (scratchLabel == nullptr) return Size::ZERO;
    } else {
        const auto& cfg = scratchLabel->getTTFConfig();
        if (cfg.distanceFieldEnabled || cfg.fontFilePath != face || std::fabs(cfg.fontSize - size) > 0.01f) {
            scratchLabel->setTTFConfig(TTFConfig(face, size, GlyphCollection::DYNAMIC));
        }
    }
    scratchLabel->setAlignment(TextHAlignment::CENTER, TextVAlignment::TOP);
    scratchLabel->setOverflow(Label::Overflow::NONE);
    scratchLabel->enableWrap(false);
    scratchLabel->setDimensions(0, 0);
    scratchLabel->setLineHeight(0);
    scratchLabel->setString(value);
    const Size measured = scratchLabel->getContentSize();
    textSizeCache.emplace(std::move(key), measured);
    return measured;
}

float ArenaShellScene::cachedSteppedFontSize(const std::string& value, const char* face, float minSize,
                                             float maxSize, float step, float width, float height,
                                             float lineHeight, int maxLines) {
    if (value.empty() || width <= 0 || height <= 0) return minSize;
    const int qMin = static_cast<int>(std::lround(minSize * 100.0f));
    const int qMax = static_cast<int>(std::lround(maxSize * 100.0f));
    const int qStep = static_cast<int>(std::lround(step * 100.0f));
    const int qWidth = static_cast<int>(std::lround(width * 10.0f));
    const int qHeight = static_cast<int>(std::lround(height * 10.0f));
    const int qLine = static_cast<int>(std::lround(lineHeight * 10.0f));
    std::string key;
    key.reserve(value.size() + 64);
    key.append(face).push_back('|');
    key.append(std::to_string(maxLines)).push_back('|');
    key.append(std::to_string(qMin)).push_back('|');
    key.append(std::to_string(qMax)).push_back('|');
    key.append(std::to_string(qStep)).push_back('|');
    key.append(std::to_string(qWidth)).push_back('|');
    key.append(std::to_string(qHeight)).push_back('|');
    key.append(std::to_string(qLine)).push_back('|');
    key.append(value);

    const auto it = fontSizeCache.find(key);
    if (it != fontSizeCache.end()) return it->second;

    if (fontSizeCache.size() > 512) fontSizeCache.clear();
    if (scratchLabel == nullptr) {
        scratchLabel = Label::createWithTTF("", face, maxSize);
    }

    float chosen = minSize;
    for (float size = maxSize; size > minSize + 0.001f; size -= step) {
        if (scratchLabel == nullptr) break;
        scratchLabel->setTTFConfig(TTFConfig(face, size, GlyphCollection::DYNAMIC));
        if (maxLines == 1) {
            scratchLabel->setAlignment(TextHAlignment::CENTER, TextVAlignment::TOP);
            scratchLabel->setOverflow(Label::Overflow::NONE);
            scratchLabel->enableWrap(false);
            scratchLabel->setDimensions(0, 0);
            scratchLabel->setLineHeight(0);
            scratchLabel->setString(value);
            if (scratchLabel->getContentSize().width <= width + 0.5f) {
                chosen = size;
                break;
            }
            continue;
        }
        scratchLabel->setAlignment(TextHAlignment::CENTER, TextVAlignment::TOP);
        scratchLabel->setDimensions(width, 0);
        scratchLabel->enableWrap(true);
        scratchLabel->setOverflow(Label::Overflow::RESIZE_HEIGHT);
        if (lineHeight > 0) scratchLabel->setLineHeight(lineHeight);
        scratchLabel->setString(value);
        if (scratchLabel->getStringNumLines() <= maxLines &&
            scratchLabel->getContentSize().height <= height + 0.5f) {
            chosen = size;
            break;
        }
    }
    fontSizeCache.emplace(std::move(key), chosen);
    return chosen;
}

void ArenaShellScene::renderFallback() {
    removeChildByName("settings-sheet");
    lobbyUnderSettings = nullptr;
    if (matchBrand) matchBrand->setVisible(false);
    if (duelFooter) duelFooter->setVisible(false);
    resetFxState();
    resetPools();
    if (replayRoot == nullptr) {
        replayRoot = Node::create();
        addChild(replayRoot, 1);
    } else {
        replayRoot->removeAllChildren();
    }
    cards.clear();
    dropTargets.clear();
    opponentRect = Rect::ZERO;
    backRect = Rect::ZERO;
    selectedCard.clear();
    draggingCard.clear();
    draggingAttack = true;
    aimActive = false;
    interactive = false;
    dragMoved = false;
    dragVelocityY = 0.0f;
    backPressed = false;
    opponentPressed = false;
    if (playerPage) {
        playerPage->removeFromParent();
        playerPage = nullptr;
    }
}

void ArenaShellScene::applyReplayJson(const std::string& json,
                                      std::chrono::steady_clock::time_point enqueuedAt, bool behindSettings) {
    auto sheet = getChildByName<SettingsSheet*>("settings-sheet");
    if (behindSettings && (!sheet || sheet->isClosing())) return;
    const auto applyStart = std::chrono::steady_clock::now();
    struct RenderSampleGuard {
        ArenaShellScene* scene;
        std::chrono::steady_clock::time_point enqueuedAt;
        std::chrono::steady_clock::time_point applyStart;
        bool record;
        ~RenderSampleGuard() {
            if (record && enqueuedAt.time_since_epoch().count() > 0) {
                PendingRenderSample sample;
                sample.enqueuedAt = enqueuedAt;
                sample.applyStart = applyStart;
                sample.applyEnd = std::chrono::steady_clock::now();
                sample.sourceNs = scene->renderSourceNs;
                sample.sourceFromUpdate = scene->renderSourceFromUpdate;
                scene->pendingRenderSamples.push_back(sample);
            }
        }
    } sampleGuard{this, enqueuedAt, applyStart, false};
    rapidjson::Document document;
    document.Parse(json.c_str());
    if (document.HasParseError() || !document.IsObject()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "invalid replay render snapshot");
        return;
    }
    if (behindSettings) {
        renderBase(document, sampleGuard.record);
        return;
    }
    if (document.HasMember("page") && text(document, "page") == "SETTINGS") {
        const bool resized = sheet && sheet->needsLayout();
        if (!sheet || resized || sheet->isClosing()) {
            const auto origin = JniHelper::callStaticStringMethod(
                "com/ditto/runeraid/cocos/CocosReplayBridge", "settingsBackdrop");
            rapidjson::Document backdrop;
            backdrop.Parse(origin.c_str());
            if (backdrop.IsObject()) {
                const auto route = text(backdrop, "page");
                const bool mounted = route.empty() ? !playerPage && replayRoot :
                    playerPage && (playerPage->getName() == route ||
                        (route == "RAID_TABLE" && dynamic_cast<RaidPage*>(playerPage)));
                if (resized || !mounted) renderBase(backdrop, sampleGuard.record);
            }
            if (playerPage && (playerPage->getName() == "RAID" || playerPage->getName() == "ARENA"))
                lobbyUnderSettings = playerPage;
        }
        if (!sheet) {
            sheet = SettingsSheet::create();
            addChild(sheet, 30, "settings-sheet");
        }
        sheet->present(document);
        return;
    }
    if (sheet) sheet->dismiss();
    renderBase(document, sampleGuard.record);
}

void ArenaShellScene::renderBase(const rapidjson::Document& document, bool& record) {
    if (matchBrand && document.HasMember("page")) matchBrand->setVisible(false);
    if (duelFooter && document.HasMember("page")) duelFooter->setVisible(false);
    if (document.HasMember("page") && text(document, "page") == "PRESENCE") {
        auto mesh = dynamic_cast<MeshPage*>(playerPage);
        if (!mesh) {
            if (playerPage) playerPage->removeFromParent();
            if (replayRoot) replayRoot->setVisible(false);
            resetFxState();
            interactive = false;
            appliedRevision.clear();
            mesh = MeshPage::create();
            playerPage = mesh;
            addChild(mesh, 5);
        }
        mesh->apply(document);
        return;
    }
    if (document.HasMember("page") && text(document, "page") == "RAID_TABLE") {
        lobbyUnderSettings = nullptr;
        auto raid = dynamic_cast<RaidPage*>(playerPage);
        if (!raid) {
            if (playerPage) playerPage->removeFromParent();
            if (replayRoot) replayRoot->setVisible(false);
            resetFxState();
            interactive = false;
            appliedRevision.clear();
            raid = RaidPage::create();
            playerPage = raid;
            addChild(raid, 5);
        }
        raid->apply(document);
        return;
    }
    if (document.HasMember("page")) {
        auto previous = playerPage;
        const std::string route = document["page"].GetString();
        Node* priorLayout = previous && previous->getName() == route ? previous : nullptr;
        if (lobbyUnderSettings && lobbyUnderSettings->getName() == route) priorLayout = lobbyUnderSettings.get();
        playerPage = player::makePage(document, priorLayout);
        if (route != "CODES" && route != "LEADERBOARDS") lobbyUnderSettings = nullptr;
        if (previous) previous->removeFromParent();
        if (replayRoot) replayRoot->setVisible(false);
        resetFxState();
        interactive = false;
        appliedRevision.clear();
        addChild(playerPage, 5);
        return;
    }
    if (playerPage) {
        playerPage->removeFromParent();
        playerPage = nullptr;
    }
    lobbyUnderSettings = nullptr;
    if (replayRoot) replayRoot->setVisible(true);
    std::string revision = text(document, "revision");
    if (revision.empty() && member(document, "revision") != nullptr && member(document, "revision")->IsNumber()) {
        revision = std::to_string(static_cast<long long>(number(document, "revision")));
    }
    if (!revision.empty() && revision == appliedRevision) return;
    appliedRevision = revision;
    record = true;
    renderSourceNs = static_cast<long long>(number(document, "sourceNanos", 0));
    renderSourceFromUpdate = boolean(document, "sourceFromUpdate", false);
    const float prizeOffset = replayRoot && activeMatchId == text(document, "id")
        ? player::scrollOffset(replayRoot->getChildByName("arena-prize")) : 0.f;
    resetPools();
    if (replayRoot == nullptr) {
        replayRoot = Node::create();
        addChild(replayRoot, 1);
    } else {
        replayRoot->removeAllChildren();
    }
    // The hand being replaced (card flights: a card that leaves flies from where it stood).
    std::vector<CardHit> previousCards = std::move(cards);
    cards.clear();
    dropTargets.clear();
    fxOtherAnchors.clear();
    opponentRect = Rect::ZERO;
    backRect = Rect::ZERO;
    // Task 7: the slots of my card and the primary opponent's (the Arena's 0 and 1 when absent).
    if (const auto localSide = member(document, "local")) {
        const int slot = static_cast<int>(number(*localSide, "slot", 0));
        fxMySlot = slot >= 0 ? slot : 0;
    }
    if (const auto opponentSide = member(document, "opponent")) {
        const int slot = static_cast<int>(number(*opponentSide, "slot", 1));
        fxOppSlot = slot >= 0 ? slot : 1;
    }

    const auto frameOrigin = Director::getInstance()->getVisibleOrigin();
    const auto frameSize = Director::getInstance()->getVisibleSize();
    const auto insets = currentSafeAreaInsets();
    const float width = std::max(1.0f, frameSize.width - insets.left - insets.right);
    const float height = std::max(1.0f, frameSize.height - insets.top - insets.bottom);
    const auto viewport = member(document, "viewport");
    const float widthDp = viewport == nullptr ? width : static_cast<float>(number(*viewport, "widthDp", width));
    const float heightDp = viewport == nullptr ? height : static_cast<float>(number(*viewport, "heightDp", height));
    Context context;
    context.origin = Vec2(frameOrigin.x + insets.left, frameOrigin.y + insets.bottom);
    context.scale = width / std::max(1.0f, widthDp);
    context.height = heightDp;
    context.fontScale = viewport == nullptr ? 1.0f : static_cast<float>(number(*viewport, "fontScale", 1.0));
    context.rawFontScale = viewport == nullptr ? context.fontScale : static_cast<float>(number(*viewport, "rawFontScale", context.fontScale));
    context.messageScale = viewport == nullptr ? 1.0f : static_cast<float>(number(*viewport, "messageScale", 1.0));
    density = context.scale;
    fontScale = context.fontScale;
    fx_.setUnits(density, fontScale);

    const auto layout = member(document, "layout");
    if (layout == nullptr) return;
    const auto messageRect = rectDp(member(*layout, "message"));
    const auto backdropRect = rectDp(member(*layout, "backdrop"));
    const auto handRect = rectDp(member(*layout, "hand"));
    const auto partyRect = rectDp(member(*layout, "party"));
    const auto opponentLayout = member(*layout, "opponent");
    const auto partyLayout = member(*layout, "partyMember");
    const bool large = boolean(*layout, "large");
    const auto matchId = text(document, "id");
    const auto phase = text(document, "phase");
    const auto resultStr = text(document, "result");
    const bool nextReduced = boolean(document, "reducedEffects", false);
    if (nextReduced != reducedEffects) {
        reducedEffects = nextReduced;
        // Reduced clears the bolts, bursts, shake, fail shake and shimmer in the engine; the scene drops its returns.
        fx_.setLevel(reducedEffects ? rrfx::Level::Reduced : rrfx::Level::Full);
        if (reducedEffects) {
            cardReturns.clear();
            stopCardFlights();
            if (replayRoot != nullptr) replayRoot->setPosition(Vec2::ZERO);
        }
    }
    const bool newMatch = (!matchId.empty() && !activeMatchId.empty() && matchId != activeMatchId) ||
        ((currentPhase == "FINISHED" || currentPhase == "LIVE") &&
         (phase == "WAITING" || phase == "CONNECTING" || phase == "COUNTDOWN"));
    if (newMatch) {
        resetFxState();
    }
    if (!matchId.empty()) activeMatchId = matchId;
    // Game sound: the countdown starts (my match, not one I watch; a tournament duel's first snapshot is its countdown);
    // the Arena's result sting (a tournament phone's comes from Kotlin's TourneyResultSting, once per match id), not on the
    // first snapshot after a reattach.
    if (currentPhase != phase) {
        const bool watching = boolean(document, "spectating", false);
        if (phase == "COUNTDOWN" && !watching) SoundPlayer::shared().cue("ui.ready");
        if (phase == "FINISHED" && !currentPhase.empty() && matchId != "tournament") {
            if (resultStr == "WIN") SoundPlayer::shared().cue("sting.victory");
            else if (resultStr == "LOSE") SoundPlayer::shared().cue("sting.defeat");
        }
    }
    if (currentPhase != "FINISHED" && phase == "FINISHED") {
        // The result shimmer (full level only; the engine checks).
        const auto mrForResult = context.rect(messageRect);
        fx_.pushResult(resultStr == "WIN" ? 1 : (resultStr == "LOSE" ? -1 : 0), mrForResult.getMidX(),
                       mrForResult.getMidY(), mrForResult.size.height);
    }
    currentPhase = phase;
    currentResult = resultStr;
    messageRectPx = context.rect(messageRect);
    const Rect nextHand = context.rect(handRect);
    // A fold or rotation may rebuild the hand before Android delivers a touch end.
    if (!draggingCard.empty() && !handCenterRect.equals(nextHand)) {
        if (aimActive) endAimReplay();
        aimActive = false;
        dragMoved = false;
        draggingCard.clear();
    }
    handCenterRect = nextHand;

    interactive = boolean(document, "interactive", false);
    if (!interactive) {
        selectedCard.clear();
        if (aimActive) {
            aimActive = false;
            endAimReplay();
        }
        draggingCard.clear();
        draggingAttack = true;
        dragMoved = false;
        dragVelocityY = 0.0f;
        opponentPressed = false;
    }
    const auto accent = color(text(document, "messageAccent", "E0A13B"));

    // Every rectangle comes from Kotlin's production-layout twin. C++ only draws and measures content-sized labels.
    const Rect emblem = context.rect(rectDp(member(*layout, "brandEmblem")));
    const Rect wordmark = context.rect(rectDp(member(*layout, "brandWordmark")));
    ArenaSceneOps::fittedSprite(*this, replayRoot, "branding/emblem.png", emblem, 2);
    ArenaSceneOps::fittedSprite(*this, replayRoot, "branding/wordmark-stacked.png", wordmark, 2);
    if (boolean(document, "settingsShortcut", false)) {
        // Keep the touch listener alive when a match snapshot rebuilds the artwork between down and up.
        if (!matchBrand) {
            matchBrand = player::brandTarget([] {
                JniHelper::callStaticVoidMethod("com/ditto/runeraid/cocos/CocosReplayBridge", "pick",
                                                std::string("matchTitleTap"));
            });
            addChild(matchBrand, 2);
        }
        Rect bounds = emblem;
        bounds.merge(wordmark);
        matchBrand->setScale(density);
        matchBrand->setContentSize(bounds.size / density);
        matchBrand->setPosition(Vec2(bounds.getMidX(), bounds.getMidY()));
        matchBrand->setVisible(true);
    } else if (matchBrand) matchBrand->setVisible(false);
    // Task 5: STOP WATCHING under a watched tournament duel (none for the Arena).
    updateDuelFooter(document, member(*layout, "footer") ? context.rect(rectDp(member(*layout, "footer"))) : Rect::ZERO,
                     context.rawFontScale);
    ArenaSceneOps::labelInRect(*this, replayRoot, text(document, "header", "ARENA PVP · NO HOST"),
                               context.rect(rectDp(member(*layout, "header"))),
                               context.shellSp(14), color("FFD75E"), true, TextHAlignment::LEFT,
                               TextVAlignment::CENTER, true);

    const auto mr = context.rect(messageRect);
    auto shadowBatch = acquireDrawNode(replayRoot, 2);
    drawRectangle(shadowBatch, Rect(mr.origin + Vec2(context.dp(3), -context.dp(3)), mr.size), Color4B(0, 0, 0, 153));
    const auto message = ArenaSceneOps::frame(*this, "ui/message_frame.png", mr, Rect(35, 29, 291, 105), context.dp(0.3f));
    if (message != nullptr) replayRoot->addChild(message, 3);
    auto innerAccent = accent;
    innerAccent.a = 204;
    auto outlineBatch = acquireDrawNode(replayRoot, 4);
    drawOutline(outlineBatch, Rect(mr.origin + Vec2(context.dp(5), context.dp(5)),
                                   mr.size - Size(context.dp(10), context.dp(10))),
                innerAccent, context.dp(2));
    const auto lines = member(document, "message");
    std::string first = text(document, "messageFirst");
    std::string second;
    if (lines != nullptr && lines->IsArray()) {
        if (first.empty() && lines->Size() > 0 && (*lines)[0].IsString()) first = (*lines)[0].GetString();
        if (lines->Size() > 1 && (*lines)[1].IsString()) second = (*lines)[1].GetString();
    }
    const auto firstRect = context.rect(rectDp(member(*layout, "messageFirst")));
    auto firstLabel = ArenaSceneOps::sizedLabelInRect(*this, replayRoot, first, firstRect,
                                    cachedSteppedFontSize(first, kBoldFont, context.messageSp(9), context.messageSp(15),
                                                          context.messageSp(0.5f), firstRect.size.width, firstRect.size.height,
                                                          context.messageSp(17), 1),
                                    1, context.messageSp(17), color(text(document, "messageFirstColor", "B9AED0")), kBoldFont);
    // Task 7 (Decision 7): the watched winner line is a polite live region (Kotlin's `announce`); other lines are not.
    const auto announce = text(document, "announce");
    if (firstLabel && !announce.empty() && announce == first) sceneaccess::live(firstLabel, "announce", announce);
    const auto secondRect = context.rect(rectDp(member(*layout, "messageSecond")));
    ArenaSceneOps::sizedLabelInRect(*this, replayRoot, second, secondRect,
                                    cachedSteppedFontSize(second, kFont, context.messageSp(9), context.messageSp(15),
                                                          context.messageSp(0.5f), secondRect.size.width, secondRect.size.height,
                                                          context.messageSp(17), 1),
                                    1, context.messageSp(17), color("B9AED0"), kFont);

    const auto buttonText = text(document, "buttonText");
    if (!buttonText.empty()) {
        handFaces.clear();
        const auto available = context.rect(rectDp(member(*layout, "resultButton")));
        const auto prize = member(document, "prize");
        if (phase == "FINISHED" && prize && prize->IsObject()) {
            const float bottom = context.origin.y + context.dp(8);
            const Size panelSize(available.size.width / density,
                                std::max(1.f, (available.getMaxY() - bottom) / density));
            auto panel = player::arenaPrize(*prize, panelSize, density, context.rawFontScale,
                                            viewport && boolean(*viewport, "tight"), prizeOffset);
            panel->setPosition(Vec2(available.getMinX(), bottom));
            replayRoot->addChild(panel, 5);
        } else {
            const float fontSize = context.shellSp(14);
            const Size textSize = measureText(buttonText, kMediumFont, fontSize);
            // Material3 Button: 24 dp horizontal/8 dp vertical content padding, 58 × 40 dp minimum, full-corner shape.
            const float btnWidth = std::min(available.size.width,
                std::max(context.dp(58), textSize.width + context.dp(48)));
            const float btnHeight = std::max(context.dp(40), textSize.height + context.dp(16));
            const Rect button(available.getMidX() - btnWidth * 0.5f, available.getMaxY() - btnHeight, btnWidth, btnHeight);
            backRect = button;
            backLabel = buttonText;
            auto buttonBatch = acquireDrawNode(replayRoot, 3);
            drawRoundedRectangle(buttonBatch, button, color("D0BCFF"), button.size.height * 0.5f);
            ArenaSceneOps::labelInRect(*this, replayRoot, buttonText, button, fontSize, color("381E72"), false,
                                       TextHAlignment::CENTER, TextVAlignment::CENTER, false, kMediumFont);
        }
        stageRect = Rect::ZERO;
        this->partyRect = Rect::ZERO;
        oppHpBarRect = Rect::ZERO;
        localHpBarRect = Rect::ZERO;
        localPowerActive = false;
        oppGlowing = false;
        oppIncomingVisible = false;
        oppShielded = false;
        localShielded = false;
        updateFxClipRects();
        processPresentationEvents(document);
        renderFxFrame();
        fxHasState = true;
        return;
    }

    const auto stageAsset = text(document, "stageAsset", "backgrounds/background_arena_lava_bridge.png");
    if (auto cache = Director::getInstance()->getTextureCache()) {
        ensureNearest(cache->addImage(stageAsset));
    }
    const auto br = context.rect(backdropRect);
    stageRect = br;
    auto backdropGroup = ArenaSceneOps::clippingGroup(*this, replayRoot, br, 1);
    auto backdropBgBatch = acquireDrawNode(backdropGroup, 0);
    ArenaSceneOps::croppedBackdrop(*this, backdropGroup, backdropBgBatch, stageAsset, br, 1.0f, false, 0.0f, 0);
    auto backdropOutlineBatch = acquireDrawNode(backdropGroup, 5);
    drawOutline(backdropOutlineBatch, br, color("6B4A29"), context.dp(2));
    auto stageLabel = ArenaSceneOps::labelInRect(*this, backdropGroup, text(document, "stageTitle", "LAVA BRIDGE"),
                                                 context.rect(rectDp(member(*layout, "stageTitle"))), context.sp(13),
                                                 color("F2EAD8"), true, TextHAlignment::LEFT, TextVAlignment::CENTER, false);
    if (stageLabel != nullptr) stageLabel->enableShadow(Color4B::BLACK, Size(0, -3));
    // The tournament duel sends no clock while it isn't live (its countdown, a watched match's result).
    const auto clockText = text(document, "clock", "3:00");
    if (phase == "LIVE" && !clockText.empty()) {
        auto clockLabel = ArenaSceneOps::labelInRect(*this, backdropGroup, clockText,
                                                     context.rect(rectDp(member(*layout, "stageClock"))),
                                                     context.sp(18), color("FFD75E"), true, TextHAlignment::RIGHT,
                                                     TextVAlignment::CENTER, false);
        if (clockLabel != nullptr) clockLabel->enableShadow(Color4B::BLACK, Size(0, -3));
    }

    auto drawOpponent = [&](const rapidjson::Value* opponent, const rapidjson::Value* opponentLayout, bool primary) {
        const bool large = boolean(*opponentLayout, "large");
        const auto hit = context.rect(rectDp(member(*opponentLayout, "hit")));
        const auto panel = context.rect(rectDp(member(*opponentLayout, "card")));
        const bool compact = boolean(*opponentLayout, "compact");
        // Compose clips both the opponent and its hit target to the stage on short screens.
        const float left = std::max(hit.getMinX(), br.getMinX());
        const float bottom = std::max(hit.getMinY(), br.getMinY());
        const float right = std::min(hit.getMaxX(), br.getMaxX());
        const float top = std::min(hit.getMaxY(), br.getMaxY());
        if (primary) {
            opponentRect = right > left && top > bottom ? Rect(left, bottom, right - left, top - bottom) : Rect::ZERO;
            opponentLabel = text(*opponent, "name") + ", " + text(*opponent, "hpText");
        }
        const bool armed = !selectedCard.empty();
        const bool incoming = boolean(*opponent, "incomingVisible");
        const float radius = context.dp(12);
        const Color4B ring = armed ? color("FFD75E") :
            (incoming ? elementColor(text(*opponent, "incomingElement")) : Color4B(185, 174, 208, 128));
        const float border = context.dp(armed || incoming ? 3 : 1);
        auto opponentCardBatch = acquireDrawNode(backdropGroup, 8);
        drawRoundedRectangle(opponentCardBatch, panel, ring, radius);
        drawRoundedRectangle(opponentCardBatch, Rect(panel.origin + Vec2(border, border),
                                                     panel.size - Size(2 * border, 2 * border)),
                             Color4B(33, 25, 46, 225), std::max(0.0f, radius - border));
        const auto portraitRect = context.rect(rectDp(member(*opponentLayout, "portrait")));
        if (boolean(*opponent, "glowing")) {
            drawCircle(opponentCardBatch, Vec2(portraitRect.getMidX(), portraitRect.getMidY()),
                       portraitRect.size.width * 0.5f + context.dp(6), elementColor(text(*opponent, "weakness")));
        }
        ArenaSceneOps::circularPortrait(*this, backdropGroup, opponentCardBatch,
                                        text(*opponent, "portrait", "portraits/portrait_03.png"),
                                        portraitRect, color(text(*opponent, "portraitColor", "F2CC4D")),
                                        context.dp(3), 10);
        ArenaSceneOps::labelInRect(*this, backdropGroup, text(*opponent, "name", "Vex"),
                                   context.rect(rectDp(member(*opponentLayout, "name"))),
                                   context.sp(compact ? 14 : (large ? 22 : 16)),
                                   color("F2EAD8"), true, TextHAlignment::LEFT, TextVAlignment::CENTER, true);
        const auto classStatusText = text(*opponent, "classStatus", "Mage");
        const auto classTitleRect = context.rect(rectDp(member(*opponentLayout, "classTitle")));
        ArenaSceneOps::sizedLabelInRect(*this, backdropGroup, classStatusText, classTitleRect,
                                        cachedSteppedFontSize(classStatusText, kFont, context.sp(large ? 7.5f : 5),
                                                              context.sp(large ? 15 : 12), context.sp(0.5f),
                                                              classTitleRect.size.width, classTitleRect.size.height, 0, 1),
                                        1, 0, boolean(*opponent, "shielded") || boolean(*opponent, "guarded")
                                                  ? color("FFD75E") : color("B9AED0"), kFont);
        const auto weaknessStatusText = text(*opponent, "weaknessStatus", "no weakness showing");
        const auto weaknessRect = context.rect(rectDp(member(*opponentLayout, "weakness")));
        const char* weaknessFont = boolean(*opponent, "glowing") ? kBoldFont : kFont;
        ArenaSceneOps::sizedLabelInRect(*this, backdropGroup, weaknessStatusText, weaknessRect,
                                        cachedSteppedFontSize(weaknessStatusText, weaknessFont, context.sp(large ? 7.5f : 5),
                                                              context.sp(large ? 15 : 12), context.sp(0.5f),
                                                              weaknessRect.size.width, weaknessRect.size.height, 0, 1),
                                        1, 0, boolean(*opponent, "glowing") ? elementColor(text(*opponent, "weakness")) : color("B9AED0"),
                                        weaknessFont);
        auto opponentBarBatch = acquireDrawNode(backdropGroup, 12);
        const auto hpStrip = context.rect(rectDp(member(*opponentLayout, "hp")));
        drawRoundedRectangle(opponentBarBatch, hpStrip, Color4B(0, 0, 0, 140), context.dp(6));
        const auto hp = context.rect(rectDp(member(*opponentLayout, "hpBar")));
        const float oppTargetVal = static_cast<float>(number(*opponent, "hp"));
        const float oppMaxVal = std::max(1.0f, static_cast<float>(number(*opponent, "maxHp", 1)));
        if (primary) {
            oppCardRect = panel;
            oppPortraitCenter = Vec2(portraitRect.getMidX(), portraitRect.getMidY());
            oppPortraitRadius = std::min(portraitRect.size.width, portraitRect.size.height) * 0.5f;
            oppHpBarRect = hp;
            oppHpBarRadius = context.dp(3);
            opponentHpGauge = acquireDrawNode(backdropGroup, 13);
            updateFxAnchors();
            fx_.setHp(fxOppSlot, oppTargetVal, oppMaxVal);
            oppGlowing = boolean(*opponent, "glowing");
            oppWeaknessColor = elementColor(text(*opponent, "weakness"));
            oppShielded = boolean(*opponent, "shielded");
            oppKnockedOut = boolean(*opponent, "knockedOut");
            oppIncomingVisible = incoming;
            oppIncomingColor = elementColor(text(*opponent, "incomingElement"));
            oppIncomingBadgeRect = Rect::ZERO;
        }
        if (!primary) {
            // Task 7 (2v2): this opponent's anchor, by its slot.
            const int slot = static_cast<int>(number(*opponent, "slot", -1));
            if (slot >= 0) {
                rrfx::Anchor a;
                a.slot = slot;
                a.layer = rrfx::Layer::Stage;
                a.x = portraitRect.getMidX();
                a.y = portraitRect.getMidY();
                a.radius = std::min(portraitRect.size.width, portraitRect.size.height) * 0.5f;
                fxOtherAnchors.push_back(a);
            }
        }
        drawRoundedBar(primary ? opponentHpGauge : opponentBarBatch, hp,
                       (primary ? fx_.hp(fxOppSlot).shown() : oppTargetVal) / oppMaxVal,
                       color("D94040"), context.dp(3));
        ArenaSceneOps::labelInRect(*this, backdropGroup, text(*opponent, "hpText"),
                                   context.rect(rectDp(member(*opponentLayout, "hpText"))),
                                   context.sp(10), color("F2EAD8"), false,
                                   TextHAlignment::RIGHT, TextVAlignment::CENTER, true);
        if (incoming) {
            const auto available = context.rect(rectDp(member(*opponentLayout, "incoming")));
            const auto incomingText = text(*opponent, "incomingText", "INCOMING!");
            const float fontSize = context.dp(compact ? 11 : 13); // The badge deliberately ignores fontScale.
            const Size incomingSize = measureText(incomingText, kBoldFont, fontSize);
            const float badgeWidth = std::min(available.size.width, incomingSize.width + context.dp(20));
            const Rect badge(available.getMidX() - badgeWidth * 0.5f, available.getMinY(), badgeWidth, available.size.height);
            if (primary) oppIncomingBadgeRect = badge;
            auto incomingBatch = acquireDrawNode(backdropGroup, 18);
            drawRoundedRectangle(incomingBatch, badge, elementColor(text(*opponent, "incomingElement")),
                                 badge.size.height * 0.5f);
            const Rect badgeText(badge.origin + Vec2(context.dp(10), context.dp(1)),
                                 Size(std::max(0.0f, badge.size.width - context.dp(20)),
                                      std::max(0.0f, badge.size.height - context.dp(2))));
            ArenaSceneOps::labelInRect(*this, backdropGroup, incomingText, badgeText, fontSize, color("14101C"), true,
                                       TextHAlignment::CENTER, TextVAlignment::CENTER, false);
        }
        // Task 6 (2v2): a knocked-out opponent is dimmed (Compose's 0.55 alpha), a shade over its card and HP strip.
        if (boolean(*opponent, "dimmed")) {
            Rect shaded = panel;
            shaded.merge(hpStrip);
            drawRoundedRectangle(acquireDrawNode(backdropGroup, 21), shaded, Color4B(14, 10, 20, 115), radius);
        }
    };
    const auto opponent = member(document, "opponent");
    if (opponent && opponentLayout) {
        drawOpponent(opponent, opponentLayout, true);
        if (const auto others = member(document, "otherOpponents")) {
            for (const auto& entry : others->GetArray())
                drawOpponent(&entry["person"], &entry["geometry"], false);
        }
    } else {
        oppCardRect = Rect::ZERO;
        oppHpBarRect = Rect::ZERO;
        oppGlowing = false;
        oppShielded = false;
        oppKnockedOut = false;
        oppIncomingVisible = false;
        oppIncomingBadgeRect = Rect::ZERO;
    }

    // Arena revisions rebuild the scene graph. Keep only the current hand's rendered faces,
    // keyed by card ID, so power and weakness snapshots do not allocate new textures.
    auto previousFaces = std::move(handFaces);
    const auto hand = member(document, "hand");
    if (hand != nullptr && hand->IsArray()) {
        for (rapidjson::SizeType i = 0; i < hand->Size(); ++i) {
            const auto& value = (*hand)[i];
            const auto geometry = member(value, "geometry");
            if (geometry == nullptr) continue;
            const auto cr = context.rect(rectDp(member(*geometry, "bounds")));
            auto root = acquireContainerNode(replayRoot, 10);
            const Vec2 home(cr.getMidX(), cr.getMidY());
            root->setPosition(home);
            const auto id = text(value, "id");
            auto face = previousFaces.at(id);
            // Game sound: a card new to a hand that was showing (not a whole new hand after a reset or a new match).
            if (!face && !previousFaces.empty()) SoundPlayer::shared().cue("ui.card.draw");
            if (!face) face = PlayingCard::create();
            handFaces.insert(id, face);
            root->addChild(face);
            face->setPosition(-cr.size.width / 2, -cr.size.height / 2);
            face->setScale(density);
            const PlayingCardContent content{text(value, "name"), text(value, "summary"), text(value, "art"),
                text(value, "frame", "ui/card_frame_support.png"), text(value, "tag"), int(number(value, "cost")),
                packedRgb(color(text(value, "banner", "CCB8FF"))), int(number(value, "frameLeft", 27)),
                int(number(value, "frameRight", 27)), int(number(value, "frameTop", 26)), int(number(value, "frameBottom", 25))};
            const int hint = boolean(value, "glowMatch") ? packedRgb(elementColor(text(value, "element"))) : -1;
            face->layout(content, hint, cr.size / density, density, fontScale, number(*layout, "cardMaxHeight", 140) < 110);
            CardHit hit;
            hit.rect = cr;
            hit.id = id;
            hit.node = root;
            hit.home = home;
            hit.face = face;
            hit.affordable = boolean(value, "affordable", true);
            hit.accessibilityLabel = content.name + ", cost " + std::to_string(content.cost) + ", " +
                                     content.rules + (hit.affordable ? "" : ", not enough power");
            hit.attack = boolean(value, "attack", true);
            cards.push_back(hit);
            placeCard(hit);
        }
    }
    // Card flights: keep the face and home of each card that left the hand; a whole new hand (no card in common: a new
    // match) stops the flights.
    if (!previousCards.empty()) {
        bool kept = false, left = false;
        for (const auto& old : previousCards) {
            if (handFaces.at(old.id) != nullptr) kept = true;
            else left = true;
        }
        if (!kept) stopCardFlights();
        if (left) {
            retiredCards.clear();
            for (const auto& old : previousCards) {
                if (handFaces.at(old.id) != nullptr || old.face == nullptr) continue;
                if (auto* face = old.face->faceSprite()) {
                    RetiredCard r;
                    r.id = old.id;
                    r.texture = face->getTexture();
                    r.flipped = face->isFlippedY();
                    r.opacityModifyRGB = face->isOpacityModifyRGB();
                    r.blend = face->getBlendFunc();
                    r.home = old.shown;
                    r.scale = old.shownScale;
                    retiredCards.push_back(std::move(r));
                }
            }
            retiredAt = std::chrono::steady_clock::now();
        }
    }

    // Task 6 (2v2): the heroes a dragged card may land on, with the cards each may take (Kotlin's DuelSource.canTarget).
    if (const auto targets = member(document, "targets")) {
        if (targets->IsArray()) {
            for (const auto& value : targets->GetArray()) {
                DropTarget target;
                target.slot = static_cast<int>(number(value, "slot", -1));
                target.rect = context.rect(rectDp(member(value, "rect")));
                if (const auto ids = member(value, "cards")) {
                    if (ids->IsArray())
                        for (const auto& id : ids->GetArray())
                            if (id.IsString()) target.cards.emplace_back(id.GetString());
                }
                target.label = text(value, "label");
                if (const auto spoken = member(value, "actions")) {
                    if (spoken->IsArray())
                        for (const auto& line : spoken->GetArray())
                            if (line.IsString()) target.actions.emplace_back(line.GetString());
                }
                if (target.slot >= 0) dropTargets.push_back(std::move(target));
            }
        }
    }

    // Task 5, watching: no hand; its row says who is watched ("Watching: {a} against {b}"), as Swift's hand(…).
    const bool spectating = boolean(document, "spectating", false);
    fxWatching = spectating;
    if (spectating) {
        const auto row = text(document, "watchRow");
        const auto rowRect = context.rect(handRect);
        const Rect padded(rowRect.origin + Vec2(context.dp(8), 0),
                          Size(std::max(0.0f, rowRect.size.width - context.dp(16)), rowRect.size.height));
        ArenaSceneOps::sizedLabelInRect(*this, replayRoot, row, padded, context.sp(16), 2, context.sp(20), color("F2EAD8"),
                                        kBoldFont, TextHAlignment::CENTER, TextVAlignment::CENTER);
    }

    const auto party = context.rect(partyRect);
    this->partyRect = party;
    auto partyGroup = ArenaSceneOps::clippingGroup(*this, replayRoot, party, 1);
    auto partyBgBatch = acquireDrawNode(partyGroup, 0);
    ArenaSceneOps::croppedBackdrop(*this, partyGroup, partyBgBatch, stageAsset, party, 1.6f, true, 0.45f, 0);
    auto partyOutlineBatch = acquireDrawNode(partyGroup, 5);
    drawOutline(partyOutlineBatch, party, color("6B4A29"), context.dp(2));
    auto drawMember = [&](const rapidjson::Value* local, const rapidjson::Value* partyLayout, bool mine) {
        const auto memberRect = context.rect(rectDp(member(*partyLayout, "member")));
        auto partyFrame = ArenaSceneOps::frame(*this, "ui/you_card_frame.png", memberRect,
                                               Rect(26, 23, 323, 122), context.dp(0.28f));
        if (partyFrame != nullptr) partyGroup->addChild(partyFrame, 8);
        const auto portraitRect = context.rect(rectDp(member(*partyLayout, "portrait")));
        if (mine) {
            localPortraitCenter = Vec2(portraitRect.getMidX(), portraitRect.getMidY());
            localPortraitRadius = std::min(portraitRect.size.width, portraitRect.size.height) * 0.5f;
            localShielded = boolean(*local, "shielded");
            localKnockedOut = boolean(*local, "knockedOut");
        } else {
            // Task 7 (2v2): my partner's anchor (watching: side A's other hero), by its slot.
            const int slot = static_cast<int>(number(*local, "slot", -1));
            if (slot >= 0) {
                rrfx::Anchor a;
                a.slot = slot;
                a.layer = rrfx::Layer::Party;
                a.x = portraitRect.getMidX();
                a.y = portraitRect.getMidY();
                a.radius = std::min(portraitRect.size.width, portraitRect.size.height) * 0.5f;
                fxOtherAnchors.push_back(a);
            }
        }
        auto partyPortraitRingBatch = acquireDrawNode(partyGroup, 10);
        ArenaSceneOps::circularPortrait(*this, partyGroup, partyPortraitRingBatch,
                                        text(*local, "portrait", "portraits/portrait_02.png"), portraitRect,
                                        color(text(*local, "portraitColor", "66A6F2")),
                                        context.dp(std::max(1.0f, portraitRect.size.width / context.dp(30))), 11);

        const auto content = context.rect(rectDp(member(*partyLayout, "content")));
        const auto nameRect = context.rect(rectDp(member(*partyLayout, "name")));
        const auto displayName = text(*local, "displayName", "Rook (you)");
        const float nameSize = context.sp(!mine ? 12 : large ? 18 : 14);
        const float nameWidth = std::min(nameRect.size.width,
            measureText(displayName, kBoldFont, nameSize).width);
        ArenaSceneOps::labelInRect(*this, partyGroup, displayName,
                                   Rect(nameRect.origin, Size(nameWidth, nameRect.size.height)),
                                   nameSize, mine ? color("FFD75E") : color("F2EAD8"), true, TextHAlignment::LEFT, TextVAlignment::CENTER, false);
        const Rect afterName(nameRect.getMinX() + nameWidth + context.dp(6), nameRect.getMinY(),
                             std::max(0.0f, nameRect.getMaxX() - nameRect.getMinX() - nameWidth - context.dp(6)),
                             nameRect.size.height);
        const auto chips = member(*local, "chips");
        const bool hasChips = chips != nullptr && chips->IsArray() && chips->Size() > 0;
        const bool chipsLine = boolean(*partyLayout, "chipsLine");
        auto drawChips = [&](const Rect& target) {
            if (!hasChips || target.size.width <= 0) return;
            float x = target.getMinX();
            const float chipSize = context.sp(10);
            const float separatorWidth = measureText(" · ", kBoldFont, chipSize).width;
            for (rapidjson::SizeType i = 0; i < chips->Size(); ++i) {
                const auto& chip = (*chips)[i];
                const auto word = text(chip, "text");
                if (word.empty()) continue;
                if (x > target.getMinX()) {
                    ArenaSceneOps::labelInRect(*this, partyGroup, " · ",
                                               Rect(x, target.getMinY(), separatorWidth, target.size.height),
                                               chipSize, color("B9AED0"), true);
                    x += separatorWidth;
                }
                const float remaining = target.getMaxX() - x;
                if (remaining <= 0) break;
                ArenaSceneOps::labelInRect(*this, partyGroup, word,
                                           Rect(x, target.getMinY(), remaining, target.size.height),
                                           chipSize, color(text(chip, "color", "B9AED0")), true,
                                           TextHAlignment::LEFT, TextVAlignment::CENTER, false);
                x += std::min(remaining, measureText(word, kBoldFont, chipSize).width);
            }
        };
        if (!hasChips || chipsLine) {
            ArenaSceneOps::labelInRect(*this, partyGroup, text(*local, "classTitle", "Rogue"), afterName,
                                       context.sp(large ? 13 : 11), color("B9AED0"), false,
                                       TextHAlignment::LEFT, TextVAlignment::CENTER, false);
        } else {
            drawChips(afterName);
        }
        const auto chipLine = member(*partyLayout, "chips");
        if (chipsLine && chipLine != nullptr) drawChips(context.rect(rectDp(chipLine)));

        auto partyBarsBatch = acquireDrawNode(partyGroup, 15);
        const std::string hpText = text(*local, "hpText");
        const float hpSize = context.sp(large ? 13 : 11);
        const float hpWidth = std::min(content.size.width, std::ceil(measureText(hpText, kBoldFont, hpSize).width) + 2.0f);
        const auto hpSlot = context.rect(rectDp(member(*partyLayout, "hpText")));
        const Rect hpTextRect(content.getMaxX() - hpWidth, hpSlot.getMinY(), hpWidth, hpSlot.size.height);
        const auto oldHpBar = context.rect(rectDp(member(*partyLayout, "hpBar")));
        const Rect hpBar(content.getMinX(), oldHpBar.getMinY(),
                         std::max(0.0f, hpTextRect.getMinX() - content.getMinX() - context.dp(8)), oldHpBar.size.height);
        const float localTargetVal = static_cast<float>(number(*local, "hp"));
        const float localMaxVal = std::max(1.0f, static_cast<float>(number(*local, "maxHp", 1)));
        if (mine) {
            localHpBarRect = hpBar;
            localHpBarRadius = context.dp(3);
            updateFxAnchors(); // my slot is mine before its bar is set
            fx_.setHp(fxMySlot, localTargetVal, localMaxVal);
        }
        drawRoundedBar(partyBarsBatch, hpBar,
                       localTargetVal / localMaxVal,
                       color("73D98C"), context.dp(3));
        ArenaSceneOps::labelInRect(*this, partyGroup, hpText, hpTextRect, hpSize, color("F2EAD8"), true,
                                   TextHAlignment::RIGHT, TextVAlignment::CENTER, false);

        // Task 6 (2v2): a knocked-out hero is dimmed (Compose's 0.55 alpha), a shade over its whole card.
        if (boolean(*local, "dimmed")) {
            drawRoundedRectangle(acquireDrawNode(partyGroup, 21), memberRect, Color4B(14, 10, 20, 115), context.dp(10));
        }
        // A watched hero (Task 5): spectators get no power, so no gauge and no numbers (Swift `ArenaPartyMember.watched`).
        // My partner in 2v2 (Task 6): its power isn't on the wire, no gauge either.
        if ((mine && spectating) || !boolean(*local, "showsPower", true)) {
            if (mine) localPowerActive = false;
            return;
        }
        const auto powerInk = color(text(*local, "powerColor", "FF8C33"));
        const auto powerLabel = context.rect(rectDp(member(*partyLayout, "powerLabel")));
        const auto powerPipRect = context.rect(rectDp(member(*partyLayout, "powerPips")));
        const std::string powerName = text(*local, "powerLabel", "ACTION");
        const std::string powerText = text(*local, "powerText");
        const float powerSize = context.sp(12);
        const float numberWidth = std::min(content.size.width,
            std::ceil(measureText(powerText, kBoldFont, powerSize).width) + 2.0f);
        const Rect numbers(content.getMaxX() - numberWidth, powerLabel.getMinY(), numberWidth, powerLabel.size.height);
        // Task 5: the tournament duel's gauge refills locally between the host's States (`powerMilli`, Kotlin's DuelPower).
        const auto powerMilli = member(document, "powerMilli");
        const double targetPowerVal = mine && powerMilli && powerMilli->IsNumber() ? powerMilli->GetDouble() / 1000.0
                                                                                 : number(*local, "power");
        const int maxPowerVal = static_cast<int>(number(*local, "maxPower", 10));
        Rect resolvedPipsRect;
        if (boolean(*partyLayout, "roomy")) {
            const Rect label(content.getMinX(), powerLabel.getMinY(),
                             std::max(0.0f, numbers.getMinX() - content.getMinX() - context.dp(6)), powerLabel.size.height);
            ArenaSceneOps::labelInRect(*this, partyGroup, powerName, label, powerSize, color("B9AED0"), false,
                                       TextHAlignment::LEFT, TextVAlignment::CENTER, false);
            resolvedPipsRect = powerPipRect;
        } else {
            const float nameWidth = std::min(content.size.width,
                std::ceil(measureText(powerName, kFont, powerSize).width) + 2.0f);
            const Rect label(content.getMinX(), powerLabel.getMinY(), nameWidth, powerLabel.size.height);
            const float pipsX = label.getMaxX() + context.dp(8);
            resolvedPipsRect = Rect(pipsX, powerPipRect.getMinY(),
                                    std::max(0.0f, numbers.getMinX() - context.dp(8) - pipsX), powerPipRect.size.height);
            ArenaSceneOps::labelInRect(*this, partyGroup, powerName, label, powerSize, color("B9AED0"), false,
                                       TextHAlignment::LEFT, TextVAlignment::CENTER, false);
        }
        if (mine) {
            localPowerActive = true;
            localPowerRect = resolvedPipsRect;
            localPowerGap = context.dp(3);
            localPowerColor = powerInk;
            localPowerStatic = targetPowerVal;
            // Fold-in 1: the tournament duel refills the gauge in the engine until Kotlin's next revision (a whole
            // point's change), at the published rate, never past the next whole point. The Arena sends no rate.
            fx_.setPower(fxMySlot, targetPowerVal * 1000.0, number(document, "powerRefillPerSecond", 0), maxPowerVal);
        }
        drawPowerPips(partyBarsBatch, resolvedPipsRect, targetPowerVal, maxPowerVal, powerInk, context.dp(3));
        ArenaSceneOps::labelInRect(*this, partyGroup, powerText, numbers, powerSize, powerInk, true,
                                   TextHAlignment::RIGHT, TextVAlignment::CENTER, false);
    };
    const auto local = member(document, "local");
    if (phase == "LIVE" && local && partyLayout && partyRect.h > 0) {
        if (const auto team = member(document, "teammates")) {
            for (const auto& entry : team->GetArray())
                drawMember(&entry["person"], &entry["geometry"], false);
        }
        drawMember(local, partyLayout, true);
    } else {
        localHpBarRect = Rect::ZERO;
        localPowerActive = false;
        localShielded = false;
        localKnockedOut = false;
    }

    // Task 6 (2v2): each team's name over its heroes ("Tess & Gorin" over the opponents, mine at the party's top left).
    if (const auto captions = member(document, "teamCaptions")) {
        if (captions->IsArray()) {
            for (const auto& caption : captions->GetArray()) {
                auto label = ArenaSceneOps::labelInRect(
                    *this, replayRoot, text(caption, "text"), context.rect(rectDp(member(caption, "rect"))),
                    context.sp(static_cast<float>(number(caption, "size", 12))), color(text(caption, "color", "F2EAD8")), true,
                    text(caption, "align") == "center" ? TextHAlignment::CENTER : TextHAlignment::LEFT,
                    TextVAlignment::CENTER, true);
                if (label != nullptr && boolean(caption, "shadow")) label->enableShadow(Color4B::BLACK, Size(0, -3));
            }
        }
    }
    // Task 6 (2v2): the aim indicator, no aim lines (guide 06: no full-screen effects canvas on Android). Each hero aiming
    // a card is a small portrait on its target's card, ringed in the card's element colour, fainter early in the drag.
    // Static per revision (Kotlin steps the alpha); not collected for TalkBack (no accessibility key).
    if (const auto badges = member(document, "aimBadges")) {
        if (badges->IsArray() && badges->Size() > 0) {
            auto badgeBatch = acquireDrawNode(replayRoot, 20);
            for (const auto& badge : badges->GetArray()) {
                const auto rect = context.rect(rectDp(member(badge, "rect")));
                const float alpha = clamp01(static_cast<float>(number(badge, "alpha", 1)));
                Color4B ring = color(text(badge, "ring", "FFD75E"));
                ring.a = static_cast<unsigned char>(255 * alpha);
                const float border = context.dp(3);
                auto clip = ArenaSceneOps::circularPortrait(*this, replayRoot, badgeBatch, text(badge, "portrait"), rect, ring,
                                                            border, 21);
                drawCircle(badgeBatch, Vec2(rect.getMidX(), rect.getMidY()),
                           std::max(0.0f, std::min(rect.size.width, rect.size.height) * 0.5f - border),
                           Color4B(14, 10, 20, static_cast<unsigned char>(255 * alpha)));
                if (clip != nullptr)
                    for (auto child : clip->getChildren()) child->setOpacity(static_cast<uint8_t>(255 * alpha));
            }
        }
    }
    updateDragVisual();
    updateFxClipRects();
    processPresentationEvents(document);
    renderFxFrame();
    fxHasState = true;
}

void ArenaShellScene::updateDuelFooter(const rapidjson::Document& document, const Rect& rect, float font) {
    const auto button = member(document, "footer");
    if (!button || !button->IsObject() || rect.size.width <= 0 || rect.size.height <= 0) {
        if (duelFooter) duelFooter->setVisible(false);
        return;
    }
    // The page's own button (TournamentPage.cpp's TourneyActionButton) in dp, scaled to the scene's pixels. The font scale
    // is the snapshot viewport's (the configuration's, as displayFontScale), so no JNI call per revision (fold-in 7); a new
    // scale is part of the key and rebuilds the button.
    const std::string title = text(*button, "text"), action = text(*button, "action");
    const std::string key = title + "|" + action + "|" + std::to_string(int(rect.origin.x)) + "," +
        std::to_string(int(rect.origin.y)) + "," + std::to_string(int(rect.size.width)) + "," +
        std::to_string(int(rect.size.height)) + "|" + std::to_string(density) + "|" + std::to_string(font);
    if (!duelFooter) {
        duelFooter = Node::create();
        addChild(duelFooter, 2);
    }
    if (key != duelFooterKey) {
        duelFooterKey = key;
        duelFooter->removeAllChildren();
        duelFooter->setScale(density);
        duelFooter->setPosition(rect.origin);
        rapidjson::Document spec;
        spec.SetObject();
        auto& alloc = spec.GetAllocator();
        spec.AddMember("text", rapidjson::Value(title.c_str(), alloc), alloc);
        spec.AddMember("action", rapidjson::Value(action.c_str(), alloc), alloc);
        spec.AddMember("icon", rapidjson::Value("", alloc), alloc);
        spec.AddMember("tint", rapidjson::Value("warn", alloc), alloc);
        spec.AddMember("enabled", true, alloc);
        player::tournamentActionButton(duelFooter, spec, rect.size.width / density, rect.size.height / density, font);
    }
    duelFooter->setVisible(true);
}

void ArenaShellScene::setSelected(const std::string& id) {
    selectedCard = id == selectedCard ? std::string() : id;
    selectReplay(!selectedCard.empty());
    refreshSelection();
}

void ArenaShellScene::refreshSelection() {
    appliedRevision.clear();
    applyReplayJson(currentReplayJson());
}

bool ArenaShellScene::onTouchBegan(Touch* touch, Event*) {
    if (playerPage || getChildByName("settings-sheet")) return false;
    if (replayRoot == nullptr) return false;
    const auto point = touch->getLocation();
    if (backRect.containsPoint(point)) {
        backPressed = true;
        return true;
    }
    if (!interactive) return false;
    for (const auto& hit : cards) {
        if (hit.node == nullptr) continue;
        const auto local = Rect(-hit.rect.size.width * 0.5f, -hit.rect.size.height * 0.5f,
                                hit.rect.size.width, hit.rect.size.height);
        if (local.containsPoint(hit.node->convertToNodeSpace(point))) {
            draggingCard = hit.id;
            draggingAttack = hit.attack;
            dragOrigin = point;
            dragCurrent = point;
            dragVelocityY = 0.0f;
            dragMoved = false;
            aimActive = false;
            SoundPlayer::shared().cue("ui.card.pickup");
            if (!reducedEffects) updateDragVisual();
            return true;
        }
    }
    if (!selectedCard.empty() && opponentRect.containsPoint(point)) {
        opponentPressed = true;
        return true;
    }
    return false;
}

void ArenaShellScene::placeCard(const CardHit& hit) {
    const bool dragging = dragMoved && hit.id == draggingCard;
    const float progress = rrfx::cardLiftProgress(cardLifts[hit.id], hit.id == selectedCard || dragging, fx_.level());
    hit.face->appearance(hit.affordable, false, progress);
    const rrfx::CardLift lift = rrfx::liftFor(progress);
    const float scale = lift.scale;
    Vec2 position = hit.home + Vec2(0, density * lift.raise + hit.rect.size.height * (scale - 1) / 2);
    bool aboveHand = dragging;
    if (dragging) {
        position += dragCurrent - dragOrigin;
    } else {
        for (const auto& snap : cardReturns) {
            if (snap.id != hit.id)
                continue;
            position += snap.offset * rrfx::springBackFactor(snap.age);
            aboveHand = true;
            break;
        }
    }
    hit.node->setPosition(position);
    hit.node->setScale(scale);
    hit.node->setLocalZOrder(aboveHand ? 11 : 10);
    hit.shown = position;
    hit.shownScale = scale;
}

void ArenaShellScene::updateDragVisual() {
    if (draggingCard.empty()) return;
    bool found = false;
    for (auto& hit : cards) {
        if (hit.node == nullptr) continue;
        if (hit.id == draggingCard) {
            found = true;
            placeCard(hit);
        }
    }
    if (!found) {
        if (aimActive) {
            aimActive = false;
            endAimReplay();
        }
        draggingCard.clear();
        draggingAttack = true;
        dragMoved = false;
        dragVelocityY = 0.0f;
    }
}

void ArenaShellScene::onTouchMoved(Touch* touch, Event*) {
    if (draggingCard.empty()) return;
    if (!interactive) {
        if (aimActive) {
            aimActive = false;
            endAimReplay();
        }
        draggingCard.clear();
        draggingAttack = true;
        dragMoved = false;
        dragVelocityY = 0.0f;
        refreshSelection();
        return;
    }
    const auto point = touch->getLocation();
    const auto now = std::chrono::steady_clock::now();
    bool sendAim = false;
    if (!dragMoved && (point - dragOrigin).length() > density * 8) {
        // Compose starts its flick velocity when drag slop is crossed, not at the initial touch-down.
        dragMoved = true;
        SoundPlayer::shared().cue("ui.card.drag");
        dragVelocityY = 0.0f;
        dragLastTime = now;
        aimActive = true;
        sendAim = true;
    } else if (dragMoved) {
        const float seconds = std::chrono::duration<float>(now - dragLastTime).count();
        if (seconds > 0) {
            dragVelocityY = (point.y - dragCurrent.y) / seconds;
        }
        dragLastTime = now;
        if (std::chrono::duration_cast<std::chrono::milliseconds>(now - aimLastSentTime).count() >= 66) {
            aimActive = true;
            sendAim = true;
        }
    }
    dragCurrent = point;
    if (sendAim) {
        aimLastSentTime = now;
        if (dropTargets.empty()) {
            const float progress = (point.y - dragOrigin.y) / (density * 150.f);
            aimReplay(draggingCard, -1, clamp01(progress));
        } else {
            // 2v2 (Compose): the aim follows the hero under the finger (Kotlin keeps it only where the card may land);
            // over no hero it points where a tap would go, half drawn.
            const int over = targetAt(point);
            aimReplay(draggingCard, over, over >= 0 ? 1.f : .5f);
        }
    }
    updateDragVisual();
    // The 2v2 drop rings are an input cue, not an effect: drawn at every effects level (reduced runs no fx clock).
    if (reducedEffects && !dropTargets.empty() && dragMoved) renderFxFrame();
}

bool ArenaShellScene::DropTarget::accepts(const std::string& card) const {
    return std::find(cards.begin(), cards.end(), card) != cards.end();
}

int ArenaShellScene::targetAt(const Vec2& point) const {
    for (const auto& target : dropTargets)
        if (target.rect.containsPoint(point)) return target.slot;
    return -1;
}

void ArenaShellScene::onTouchEnded(Touch* touch, Event*) {
    const auto point = touch->getLocation();
    if (backPressed) {
        backPressed = false;
        if (backRect.containsPoint(point)) leaveReplay();
        return;
    }
    if (opponentPressed) {
        opponentPressed = false;
        if (interactive && opponentRect.containsPoint(point) && !selectedCard.empty()) {
            const std::string id = selectedCard;
            castTappedCard(id, resolveCastOrigin(id, true));
        }
        return;
    }
    if (draggingCard.empty()) return;
    const std::string id = draggingCard;
    const bool wasAiming = aimActive;
    // Project the upward release in points with the normal UIScrollView deceleration rate (0.998/ms).
    const float translation = (point.y - dragOrigin.y) / density;
    const float projected = translation + (std::chrono::steady_clock::now() - dragLastTime < std::chrono::milliseconds(100)
        ? dragVelocityY / density * .499f : 0.f);
    const bool flung = translation > 90 || projected > 260;
    // 2v2 (Task 6): dropped on a hero, cast there (Kotlin refuses a hero the card may not land on: "not now"); flung onto
    // no hero, where a tap would go. The Arena and 1v1: onto the opponent, or flung.
    const int dropSlot = dropTargets.empty() ? -1 : targetAt(point);
    const bool draggedToCast = dragMoved &&
        (dropTargets.empty() ? opponentRect.containsPoint(point) || flung : dropSlot >= 0 || flung);
    Vec2 cardHome = dragCurrent;
    for (const auto& hit : cards) {
        if (hit.id == id) {
            cardHome = hit.home;
            break;
        }
    }
    const Vec2 draggedPos = cardHome + (dragCurrent - dragOrigin);
    draggingCard.clear();
    draggingAttack = true;
    aimActive = false;
    if (wasAiming) endAimReplay();
    if (!interactive) {
        dragMoved = false;
        dragVelocityY = 0.0f;
        refreshSelection();
        return;
    }
    if (!dragMoved) {
        // 2v2: a tap casts where the core's defaultTarget says (Decision 9); 1v1 and the Arena pick the card.
        if (!dropTargets.empty()) castTappedCard(id, resolveCastOrigin(id, true));
        else setSelected(id);
    } else {
        if (draggedToCast) {
            lastCastCardId = id;
            lastCastOrigin = draggedPos;
            lastCastOriginAt = std::chrono::steady_clock::now();
            lastCastDragged = true;
            dragMarks[id] = lastCastOriginAt;
            // An independent drag does not disarm the card selected by a tap.
            SoundPlayer::shared().cue("ui.card.cast");
            castReplay(id, dropSlot);
        } else {
            SoundPlayer::shared().cue("ui.card.return");
            if (!reducedEffects) returnDraggedCard(id);
        }
        refreshSelection();
    }
}

void ArenaShellScene::returnDraggedCard(const std::string& id) {
    cardReturns.erase(std::remove_if(cardReturns.begin(), cardReturns.end(),
                                     [&](const CardReturn& snap) { return snap.id == id; }),
                      cardReturns.end());
    cardReturns.push_back({id, dragCurrent - dragOrigin, 0.f});
}

void ArenaShellScene::onTouchCancelled(Touch*, Event*) {
    if (interactive && dragMoved && !draggingCard.empty()) {
        SoundPlayer::shared().cue("ui.card.return");
        if (!reducedEffects) returnDraggedCard(draggingCard);
    }
    backPressed = false;
    opponentPressed = false;
    if (aimActive) {
        aimActive = false;
        endAimReplay();
    }
    draggingCard.clear();
    draggingAttack = true;
    dragMoved = false;
    dragVelocityY = 0.0f;
    refreshSelection();
}

void ArenaShellScene::ensureFxLayer() {
    if (fxRoot != nullptr) return;
    fxRoot = Node::create();
    addChild(fxRoot, 25);

    auto stageStencil = DrawNode::create();
    fxStageClip = ClippingNode::create(stageStencil);
    fxStageDraw = DrawNode::create();
    fxStageClip->addChild(fxStageDraw, 1);
    fxRoot->addChild(fxStageClip, 1);

    auto partyStencil = DrawNode::create();
    fxPartyClip = ClippingNode::create(partyStencil);
    fxPartyDraw = DrawNode::create();
    fxPartyClip->addChild(fxPartyDraw, 1);
    fxRoot->addChild(fxPartyClip, 2);

    fxOverlayDraw = DrawNode::create();
    fxRoot->addChild(fxOverlayDraw, 10);

    // The card flights' pool, over the bolts, bursts and pops (the card turns into the spell). Made once.
    for (auto& flight : cardFlights) {
        flight.sprite = Sprite::create();
        flight.sprite->setVisible(false);
        fxRoot->addChild(flight.sprite, 30);
    }
}

void ArenaShellScene::updateFxClipRects() {
    ensureFxLayer();
    if (auto* stencil = dynamic_cast<DrawNode*>(fxStageClip->getStencil())) {
        stencil->clear();
        if (stageRect.size.width > 0 && stageRect.size.height > 0) {
            stencil->drawSolidRect(stageRect.origin, Vec2(stageRect.getMaxX(), stageRect.getMaxY()),
                                   Color4F(Color4B::WHITE));
        }
    }
    if (auto* stencil = dynamic_cast<DrawNode*>(fxPartyClip->getStencil())) {
        stencil->clear();
        if (partyRect.size.width > 0 && partyRect.size.height > 0) {
            stencil->drawSolidRect(partyRect.origin, Vec2(partyRect.getMaxX(), partyRect.getMaxY()),
                                   Color4F(Color4B::WHITE));
        }
    }
}

void ArenaShellScene::resetFxState() {
    opponentHpGauge = nullptr;
    fxHasState = false;
    cards.clear();
    dropTargets.clear();
    handFaces.clear();
    cardLifts.clear();
    cardReturns.clear();
    stopCardFlights();
    retiredCards.clear();
    dragMarks.clear();
    sameCasts.clear();
    // Forgets every effect, the last seq, the cast origins and the HP and power tracks (their next value snaps).
    fx_.reset();
    lastEventSeq = 0;
    fxInputGate.reset();
    nextEngineSeq = 0;
    fxOtherAnchors.clear();
    if (replayRoot != nullptr) replayRoot->setPosition(Vec2::ZERO);
    if (fxStageDraw != nullptr) fxStageDraw->clear();
    if (fxPartyDraw != nullptr) fxPartyDraw->clear();
    if (fxOverlayDraw != nullptr) fxOverlayDraw->clear();
    for (auto* label : fxPopLabels) {
        if (label != nullptr) label->setVisible(false);
    }
    fxNeedsClear = false;
}

bool ArenaShellScene::hasActiveFx() const {
    // The engine: bolts, bursts, pops, the shakes, the shimmer, the HP bars and the gauge (its refill at every level).
    if (fx_.active()) return true;
    if (!reducedEffects) {
        if (!cardReturns.empty()) return true;
        for (const auto& flight : cardFlights)
            if (flight.active) return true;
        for (const auto& lift : cardLifts)
            if (lift.second.running())
                return true;
        if (interactive && (!selectedCard.empty() || !draggingCard.empty())) return true;
        if (oppGlowing || oppIncomingVisible || oppShielded || localShielded) return true;
    }
    return false;
}

void ArenaShellScene::updateFxAnchors() {
    // Heroes by slot (decision 3). The Arena: my slot is 0, at my portrait on the party; the primary opponent's is 1, at
    // its portrait on the stage. A tournament match: the wire's slots, every hero at its own card (Task 7); watching, side
    // A's hero on the "me" card is "me". Without a portrait, the middle of the party or the stage.
    rrfx::Anchor mine;
    mine.slot = fxMySlot;
    mine.isMe = true;
    mine.layer = rrfx::Layer::Party;
    mine.x = localPortraitRadius > 0.0f ? localPortraitCenter.x : partyRect.getMidX();
    mine.y = localPortraitRadius > 0.0f ? localPortraitCenter.y : partyRect.getMidY();
    mine.radius = localPortraitRadius;
    rrfx::Anchor theirs;
    theirs.slot = fxOppSlot;
    theirs.layer = rrfx::Layer::Stage;
    theirs.x = oppPortraitRadius > 0.0f ? oppPortraitCenter.x : stageRect.getMidX();
    theirs.y = oppPortraitRadius > 0.0f ? oppPortraitCenter.y : stageRect.getMidY();
    theirs.radius = oppPortraitRadius;
    std::vector<rrfx::Anchor> anchors{mine, theirs};
    for (const auto& other : fxOtherAnchors)
        if (other.slot != fxMySlot && other.slot != fxOppSlot) anchors.push_back(other);
    fx_.setAnchors(anchors);
    // NO POWER shows over the hand while there is one (Task 7: else over my portrait).
    if (!cards.empty() && handCenterRect.size.width > 0.0f && handCenterRect.size.height > 0.0f)
        fx_.setHandRect(handCenterRect.getMidX(), handCenterRect.getMaxY());
    else
        fx_.clearHandRect();
}

bool ArenaShellScene::anchorOf(int slot, Vec2& out) const {
    if (slot == fxMySlot) {
        out = localPortraitRadius > 0.0f ? localPortraitCenter : Vec2(partyRect.getMidX(), partyRect.getMidY());
        return true;
    }
    if (slot == fxOppSlot) {
        out = oppPortraitRadius > 0.0f ? oppPortraitCenter : Vec2(stageRect.getMidX(), stageRect.getMidY());
        return true;
    }
    for (const auto& other : fxOtherAnchors) {
        if (other.slot == slot) {
            out = Vec2(other.x, other.y);
            return true;
        }
    }
    return false;
}

// My card's input was admitted: it flies to its target's anchor unless a drag let it go there or it is the same cast again
// (rrfx::cardFlies, with the card's drag mark, used up here, and the last time this cast came), from where I let it go (a
// tap, a press on the opponent, a TalkBack action), else from where it is drawn in the hand, else from where it was drawn
// in the hand just replaced (an auto-play cast); lift and scale included. Swift twin: DuelScene.startCardFlight; MonoGame:
// DesktopGame.StartCardFlight.
void ArenaShellScene::startCardFlight(rrfx::Source source, int caster, int target, bool poison, const std::string& cardId) {
    if (cardId.empty()) return;
    const int mine = fxWatching ? -1 : fxMySlot;
    // Only a cast of my card counts (and uses its mark up); a reduced level flies nothing.
    if (!rrfx::cardFlies(source, caster, mine, poison, -1.0f, -1.0f, fx_.level())) return;
    const auto now = std::chrono::steady_clock::now();
    const auto msSince = [&now](std::chrono::steady_clock::time_point at) {
        return static_cast<float>(std::chrono::duration_cast<std::chrono::milliseconds>(now - at).count());
    };
    float markMs = -1.0f;
    if (const auto mark = dragMarks.find(cardId); mark != dragMarks.end()) {
        markMs = msSince(mark->second);
        dragMarks.erase(mark);
    }
    float sinceMs = -1.0f;
    bool noted = false;
    for (auto& same : sameCasts) {
        if (same.id != cardId || same.caster != caster) continue;
        sinceMs = msSince(same.at);
        same.at = now;
        noted = true;
        break;
    }
    if (!noted) sameCasts.push_back(SameCast{cardId, caster, now});
    if (!rrfx::cardFlies(source, caster, mine, poison, markMs, sinceMs, fx_.level())) return;
    Vec2 to;
    if (!anchorOf(target, to)) return;
    const auto keptMs = std::chrono::duration_cast<std::chrono::milliseconds>(now - lastCastOriginAt).count();
    const bool kept = !lastCastDragged && lastCastCardId == cardId && keptMs >= 0 && keptMs <= rrfx::kCastOriginKeepMs;
    Texture2D* texture = nullptr;
    bool flipped = false, opacityModifyRGB = false, haveFrom = kept;
    BlendFunc blend = BlendFunc::ALPHA_PREMULTIPLIED;
    Vec2 from = lastCastOrigin;
    float scale = lastCastScale;
    for (const auto& hit : cards) {
        if (hit.id != cardId || hit.face == nullptr) continue;
        if (auto* face = hit.face->faceSprite()) {
            texture = face->getTexture();
            flipped = face->isFlippedY();
            opacityModifyRGB = face->isOpacityModifyRGB();
            blend = face->getBlendFunc();
        }
        if (!haveFrom) {
            from = hit.shown;
            scale = hit.shownScale;
        }
        haveFrom = true;
        break;
    }
    const auto retiredMs = std::chrono::duration_cast<std::chrono::milliseconds>(now - retiredAt).count();
    if (texture == nullptr && retiredMs >= 0 && retiredMs <= rrfx::kCastOriginKeepMs) {
        for (const auto& r : retiredCards) {
            if (r.id != cardId) continue;
            texture = r.texture.get();
            flipped = r.flipped;
            opacityModifyRGB = r.opacityModifyRGB;
            blend = r.blend;
            if (!haveFrom) {
                from = r.home;
                scale = r.scale;
            }
            haveFrom = true;
            break;
        }
    }
    if (texture == nullptr || !haveFrom) return;
    // A free sprite, else the oldest flight's.
    CardFlight* slot = &cardFlights[0];
    for (auto& flight : cardFlights) {
        if (!flight.active) {
            slot = &flight;
            break;
        }
        if (flight.ageMs > slot->ageMs) slot = &flight;
    }
    ensureFxLayer();
    slot->sprite->setTexture(texture);
    slot->sprite->setTextureRect(Rect(Vec2::ZERO, texture->getContentSize()));
    slot->sprite->setFlippedY(flipped);
    // The face's own blending (a RenderTexture's sprite is premultiplied): the copy looks as the card does.
    slot->sprite->setBlendFunc(blend);
    slot->sprite->setOpacityModifyRGB(opacityModifyRGB);
    slot->sprite->setPosition(from);
    slot->sprite->setScale(scale);
    slot->sprite->setOpacity(255);
    slot->sprite->setVisible(true);
    slot->id = cardId;
    slot->from = from;
    slot->to = to;
    slot->baseScale = scale;
    slot->ageMs = 0.0f;
    slot->active = true;
}

// Moves each flight to where rrfx::cardFlightAt says (hidden once over, and at once when reduced). Allocates nothing.
void ArenaShellScene::stepCardFlights(float dt) {
    for (auto& flight : cardFlights) {
        if (!flight.active) continue;
        flight.ageMs += dt * 1000.0f;
        const rrfx::CardFlight at = rrfx::cardFlightAt(flight.from.x, flight.from.y, flight.to.x, flight.to.y, flight.ageMs,
                                                       fx_.level());
        if (at.done) {
            flight.active = false;
            flight.sprite->setVisible(false);
            continue;
        }
        flight.sprite->setPosition(at.x, at.y);
        flight.sprite->setScale(flight.baseScale * at.scale);
        flight.sprite->setOpacity(static_cast<uint8_t>(std::lround(255.0f * at.alpha)));
    }
}

void ArenaShellScene::stopCardFlights() {
    for (auto& flight : cardFlights) {
        flight.active = false;
        if (flight.sprite != nullptr) flight.sprite->setVisible(false);
    }
}

Vec2 ArenaShellScene::resolveCastOrigin(const std::string& cardId, bool fromLocal) const {
    if (!fromLocal) {
        if (oppPortraitRadius > 0.0f) return oppPortraitCenter;
        if (oppCardRect.size.width > 0.0f) return Vec2(oppCardRect.getMidX(), oppCardRect.getMidY());
        return Vec2(stageRect.getMidX(), stageRect.getMidY());
    }
    if (!cardId.empty() && lastCastCardId == cardId) {
        const auto ageMs = std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now() - lastCastOriginAt).count();
        if (ageMs >= 0 && ageMs <= rrfx::kCastOriginKeepMs) return lastCastOrigin;
    }
    if (!cardId.empty()) {
        for (const auto& hit : cards) {
            if (hit.id == cardId) return hit.home;
        }
    }
    if (handCenterRect.size.width > 0.0f) return Vec2(handCenterRect.getMidX(), handCenterRect.getMidY());
    return localPortraitRadius > 0.0f ? localPortraitCenter : Vec2::ZERO;
}

void ArenaShellScene::processPresentationEvents(const rapidjson::Document& document) {
    updateFxAnchors();

    // Decision 3: the side-based events (the offline replay and cppDitto) become effect events by
    // slot. LOCAL is my anchor's slot, OPPONENT the primary opponent's (the Arena's 0 and 1; a tournament's wire slots).
    // Each stream keeps its own last seq; the engine gets one increasing seq, and keeps the backlog rule.
    const auto* events = member(document, "events");
    if (events != nullptr && events->IsArray() && !events->Empty()) {
        std::vector<rrfx::Event> mapped;
        mapped.reserve(events->Size());
        long long newest = lastEventSeq;
        long long groupSeq = -1;     // the snapshot's seq of the group being mapped
        long long engineSeq = 0;     // its engine seq
        for (rapidjson::SizeType i = 0; i < events->Size(); ++i) {
            const auto& ev = (*events)[i];
            const auto* seqMember = member(ev, "seq");
            if (seqMember == nullptr || !seqMember->IsNumber()) continue;
            const long long seq = static_cast<long long>(seqMember->GetDouble());
            if (seq <= lastEventSeq) continue;
            rrfx::Event e;
            if (!rrfx::kindFrom(text(ev, "kind"), e.kind)) continue;
            // Events with one seq stay one group.
            if (seq != groupSeq) {
                groupSeq = seq;
                engineSeq = ++nextEngineSeq;
            }
            newest = std::max(newest, seq);
            e.seq = engineSeq;
            e.actor = text(ev, "actor") == "LOCAL" ? fxMySlot : fxOppSlot;
            e.target = text(ev, "target") == "OPPONENT" ? fxOppSlot : fxMySlot;
            e.element = rrfx::elementFrom(text(ev, "element"));
            e.amount = static_cast<int>(number(ev, "amount", 0));
            e.weakness = boolean(ev, "weakness", false);
            e.siphon = boolean(ev, "siphon", false);
            e.reflected = static_cast<int>(number(ev, "reflected", 0));
            e.label = text(ev, "label");
            // The bolt leaves from the card that was cast (mine) or the opponent's portrait.
            if (e.kind == rrfx::Kind::Cast && e.actor != e.target && !reducedEffects) {
                const Vec2 origin = resolveCastOrigin(text(ev, "cardId"), e.actor == fxMySlot);
                fx_.setCastOrigin(e.actor, origin.x, origin.y, e.seq);
            }
            if (e.kind == rrfx::Kind::Cast)
                startCardFlight(e.actor != e.target ? rrfx::Source::ArenaCast : rrfx::Source::SelfCast, e.actor, e.target,
                                false, text(ev, "cardId"));
            mapped.push_back(std::move(e));
        }
        lastEventSeq = newest;
        if (!mapped.empty()) {
            fx_.pushEvents(mapped);
            for (const auto& e : mapped) SoundPlayer::shared().fx(e); // game sound: each new effect event
        }
    }

    // Task 7: the raw inputs by slot (the Arena client's, or the tournament match's hits and partner cards); the module maps
    // each to its effects and supplies every word.
    const auto* inputs = member(document, "fxInputs");
    const bool hasInputs = inputs != nullptr && inputs->IsArray();
    // Fix 1 (ruling A): the first list since a reset is the backlog of a match already under way: it sets the floor only.
    long long newestInput = 0;
    if (hasInputs) {
        for (rapidjson::SizeType i = 0; i < inputs->Size(); ++i) {
            const auto* seqMember = member((*inputs)[i], "seq");
            if (seqMember != nullptr && seqMember->IsNumber())
                newestInput = std::max(newestInput, static_cast<long long>(seqMember->GetDouble()));
        }
    }
    if (fxInputGate.prime(newestInput) || !hasInputs) return;
    for (rapidjson::SizeType i = 0; i < inputs->Size(); ++i) {
        const auto& value = (*inputs)[i];
        const auto* seqMember = member(value, "seq");
        if (seqMember == nullptr || !seqMember->IsNumber()) continue;
        const long long seq = static_cast<long long>(seqMember->GetDouble());
        if (!fxInputGate.admit(seq)) continue;
        rrfx::Input in;
        if (!rrfx::sourceFrom(text(value, "source"), in.source)) continue;
        in.seq = ++nextEngineSeq;
        in.caster = static_cast<int>(number(value, "caster", -1));
        in.target = static_cast<int>(number(value, "target", -1));
        in.aimed = static_cast<int>(number(value, "aimed", -1));
        in.label = text(value, "label");
        in.element = rrfx::elementFrom(text(value, "element"));
        in.amount = static_cast<int>(number(value, "amount", 0));
        in.weakness = boolean(value, "weakness", false);
        in.blocked = boolean(value, "blocked", false);
        in.knockedOut = boolean(value, "knockedOut", false);
        in.poison = boolean(value, "poison", false);
        in.siphon = boolean(value, "siphon", false);
        in.reflected = static_cast<int>(number(value, "reflected", 0));
        rrfx::selfEffectFrom(text(value, "selfEffect"), in.selfEffect);
        in.healed = static_cast<int>(number(value, "healed", 0));
        in.power = static_cast<int>(number(value, "power", 0));
        in.revived = boolean(value, "revived", false);
        in.shielded = boolean(value, "shielded", false);
        in.guarded = boolean(value, "guarded", false);
        // The Arena's bolt leaves at the cast: from the card I cast, or the opponent's portrait (decision 5).
        if (in.source == rrfx::Source::ArenaCast && in.caster != in.target && !reducedEffects) {
            const Vec2 origin = resolveCastOrigin(text(value, "cardKey"), in.caster == fxMySlot);
            fx_.setCastOrigin(in.caster, origin.x, origin.y, in.seq);
        }
        fx_.push(in);
        startCardFlight(in.source, in.caster, in.target, in.poison, text(value, "cardKey"));
        for (const auto& e : rrfx::map(in)) SoundPlayer::shared().fx(e); // game sound: the input's effect events
    }
}

void ArenaShellScene::update(float dt) {
    const float clampedDt = std::max(0.0f, std::min(dt, 0.05f));
    if (clampedDt <= 0.0f) return;
    if (!hasActiveFx()) {
        if (fxNeedsClear) {
            if (replayRoot != nullptr) replayRoot->setPosition(Vec2::ZERO);
            renderFxFrame();
            fxNeedsClear = false;
        }
        return;
    }

    fxNeedsClear = true;
    const bool opponentBarMoved = fx_.hp(fxOppSlot).animating();
    fx_.step(dt); // clamps dt to 0.05 itself

    if (!reducedEffects) {
        for (auto& entry : cardLifts)
            entry.second.advance(dt);
        for (auto& snap : cardReturns)
            snap.age += dt;
        cardReturns.erase(std::remove_if(cardReturns.begin(), cardReturns.end(),
                                         [](const CardReturn& snap) { return snap.age >= rrfx::returnSettled; }),
                          cardReturns.end());
        for (const auto& hit : cards)
            placeCard(hit);
        stepCardFlights(dt);

        const auto& opponentHp = fx_.hp(fxOppSlot);
        if (opponentHpGauge && (opponentBarMoved || opponentHp.animating())) {
            opponentHpGauge->clear();
            drawRoundedBar(opponentHpGauge, oppHpBarRect, opponentHp.shown() / opponentHp.max(),
                           rgbColor(rrfx::palette::hpRed), oppHpBarRadius);
        }
    }

    const rrfx::Frame& frame = renderFxFrame();
    // NO POWER's card shake, on every card but the dragged one (placeCard put them home this frame).
    if (frame.cardFailOffsetX != 0.0f) {
        for (const auto& hit : cards) {
            if (hit.node != nullptr && hit.id != draggingCard) {
                hit.node->setPositionX(hit.node->getPositionX() + frame.cardFailOffsetX);
            }
        }
    }
    if (replayRoot != nullptr) replayRoot->setPosition(Vec2(frame.shakeX, frame.shakeY));
}

const rrfx::Frame& ArenaShellScene::renderFxFrame() {
    ensureFxLayer();
    fxStageDraw->clear();
    fxPartyDraw->clear();
    fxOverlayDraw->clear();
    const rrfx::Frame& frame = fx_.frame();
    const double clock = fx_.clock();
    const rrfx::Level level = fx_.level();
    auto styleOf = [&](rrfx::PulseKind kind, uint32_t baseRgb = 0, bool hovered = false, bool allowed = false) {
        return rrfx::pulse(kind, clock, level, baseRgb, hovered, allowed);
    };

    if (fxHasState) {
        // 1. Stage-clipped opponent pulses: weakness halo, shield rim, INCOMING! outline, the 1v1 target ring.
        if (oppGlowing && oppPortraitRadius > 0.0f) {
            const auto s = styleOf(rrfx::PulseKind::WeaknessHalo, static_cast<uint32_t>(packedRgb(oppWeaknessColor)));
            if (s.visible)
                drawRing(fxStageDraw, oppPortraitCenter, oppPortraitRadius + density * s.pad, density * s.thickness,
                         rgbColor(s.rgb, s.alpha), 48);
        }

        if (oppShielded && oppPortraitRadius > 0.0f) {
            const auto s = styleOf(rrfx::PulseKind::OpponentShield);
            if (s.visible)
                drawRing(fxStageDraw, oppPortraitCenter, oppPortraitRadius + density * s.pad, density * s.thickness,
                         rgbColor(s.rgb, s.alpha), 48);
        }

        if (oppIncomingVisible && oppIncomingBadgeRect.size.width > 0.0f) {
            const auto s = styleOf(rrfx::PulseKind::Incoming, static_cast<uint32_t>(packedRgb(oppIncomingColor)));
            if (s.visible) {
                const float pad = density * s.pad;
                drawRoundedOutline(fxStageDraw,
                                   Rect(oppIncomingBadgeRect.origin - Vec2(pad, pad),
                                        oppIncomingBadgeRect.size + Size(2 * pad, 2 * pad)),
                                   oppIncomingBadgeRect.size.height * 0.5f + pad, density * s.thickness,
                                   rgbColor(s.rgb, s.alpha));
            }
        }

        // Task 6 (2v2): while a card is dragged, every hero it may land on is ringed in gold, the one under the finger
        // brighter, or in the warning colour where it may not land (a drop there says "not now"). Compose `dropRing`.
        // An input cue, drawn at every effects level.
        if (interactive && !dropTargets.empty() && !draggingCard.empty() && dragMoved) {
            const int over = targetAt(dragCurrent);
            for (const auto& target : dropTargets) {
                const auto s = styleOf(rrfx::PulseKind::DropRing, 0, target.slot == over, target.accepts(draggingCard));
                if (!s.visible) continue;
                drawRoundedOutline(fxOverlayDraw, target.rect, density * s.radius, density * s.thickness,
                                   rgbColor(s.rgb, s.alpha));
            }
        }

        if (interactive && dropTargets.empty() && oppCardRect.size.width > 0.0f) {
            const bool draggingAttackCard = !draggingCard.empty() && draggingAttack && dragMoved;
            const bool armed = !selectedCard.empty();
            if (draggingAttackCard || (armed && !reducedEffects)) {
                const bool hovered = draggingAttackCard && opponentRect.containsPoint(dragCurrent);
                const auto s = styleOf(rrfx::PulseKind::TargetRing, 0, hovered, true);
                const float expand = density * s.pad;
                drawRoundedOutline(fxStageDraw,
                                   Rect(oppCardRect.origin - Vec2(expand, expand),
                                        oppCardRect.size + Size(2 * expand, 2 * expand)),
                                   density * s.radius, density * s.thickness, rgbColor(s.rgb, s.alpha));
            }
        }

        // 2. Party-clipped local animations: HP easing + damage trail, smooth power pips, shield rim.
        const auto& hp = fx_.hp(fxMySlot);
        if (!reducedEffects && localHpBarRect.size.width > 0 && hp.animating()) {
            drawRoundedRectangle(fxPartyDraw, localHpBarRect,
                                 rgbColor(rrfx::palette::trackDark, rrfx::palette::hpTrackAlpha), localHpBarRadius);
            const float trailFrac = clamp01(hp.trail() / hp.max());
            if (trailFrac > 0.0f) {
                drawRoundedRectangle(
                    fxPartyDraw,
                    Rect(localHpBarRect.origin, Size(localHpBarRect.size.width * trailFrac, localHpBarRect.size.height)),
                    rgbColor(rrfx::palette::gold), localHpBarRadius);
            }
            const float dispFrac = clamp01(hp.shown() / hp.max());
            if (dispFrac > 0.0f) {
                drawRoundedRectangle(
                    fxPartyDraw,
                    Rect(localHpBarRect.origin, Size(localHpBarRect.size.width * dispFrac, localHpBarRect.size.height)),
                    rgbColor(rrfx::palette::heal), localHpBarRadius);
            }
        }

        // Drawn over renderBase's pips while the gauge moves, and while it shows other than they do (a local refill since
        // the last revision, at every effects level).
        const auto& power = fx_.power(fxMySlot);
        const bool gaugeMoved = std::fabs(power.shown() - localPowerStatic) > 0.005;
        if (localPowerActive && localPowerRect.size.width > 0.0f &&
            (gaugeMoved || (!reducedEffects && power.animating()))) {
            const int maxPower = power.max();
            if (maxPower > 0) {
                const float slot = (localPowerRect.size.width - localPowerGap * (maxPower - 1)) / maxPower;
                for (int i = 0; i < maxPower; ++i) {
                    const Rect pip(localPowerRect.getMinX() + i * (slot + localPowerGap),
                                   localPowerRect.getMinY(), slot, localPowerRect.size.height);
                    drawRectangle(fxPartyDraw, pip, rgbColor(rrfx::palette::trackDark, rrfx::palette::powerTrackAlpha));
                }
            }
            drawPowerPips(fxPartyDraw, localPowerRect, power.shown(), maxPower, localPowerColor, localPowerGap);
            if (power.pipFlash() > 0.0f && maxPower > 0) {
                const float slot = (localPowerRect.size.width - localPowerGap * (maxPower - 1)) / maxPower;
                const Rect pip(localPowerRect.getMinX() + power.flashPip() * (slot + localPowerGap),
                               localPowerRect.getMinY(), slot, localPowerRect.size.height);
                drawRectangle(fxPartyDraw, pip,
                              rgbColor(rrfx::palette::gleam, rrfx::palette::gleamAlpha * power.pipFlash()));
            }
        }

        if (localShielded && localPortraitRadius > 0.0f) {
            const auto s = styleOf(rrfx::PulseKind::MyShield);
            if (s.visible)
                drawRing(fxPartyDraw, localPortraitCenter, localPortraitRadius + density * s.pad, density * s.thickness,
                         rgbColor(s.rgb, s.alpha), 48);
        }

        // 3. Dragged card aura & aim tether (unclipped overlay).
        if (!reducedEffects && !draggingCard.empty() && dragMoved) {
            for (const auto& hit : cards) {
                if (hit.id == draggingCard) {
                    const Vec2 pos = hit.node->getPosition();
                    const bool hovered = dropTargets.empty() ? draggingAttack && opponentRect.containsPoint(dragCurrent)
                                                             : targetAt(dragCurrent) >= 0;
                    const auto s = styleOf(rrfx::PulseKind::DragAura, 0, hovered);
                    const float pad = density * s.pad;
                    drawRoundedOutline(fxOverlayDraw,
                                       Rect(pos.x - hit.rect.size.width * 0.5f - pad,
                                            pos.y - hit.rect.size.height * 0.5f - pad,
                                            hit.rect.size.width + 2 * pad,
                                            hit.rect.size.height + 2 * pad),
                                       density * s.radius, density * s.thickness, rgbColor(s.rgb, s.alpha));
                    // The Arena's tether to its one opponent (Cocos only; 2v2 has rings and badges instead, no aim lines).
                    if (dropTargets.empty() && draggingAttack && oppPortraitRadius > 0.0f) {
                        const Vec2 target = oppPortraitCenter;
                        const int dots = 5;
                        for (int d = 1; d <= dots; ++d) {
                            const float u = static_cast<float>(d) / (dots + 1);
                            const Vec2 p = pos.lerp(target, u);
                            drawCircle(fxOverlayDraw, p, density * (hovered ? 3.5f : 2.5f),
                                       rgbColor(hovered ? rrfx::palette::gold : rrfx::palette::elementNone,
                                                static_cast<float>(static_cast<unsigned char>(
                                                    (hovered ? 180 : 110) * (0.4f + 0.6f * u)))));
                        }
                    }
                    break;
                }
            }
        }

        // 4. The engine's bolts and bursts. Every layer draws on the unclipped overlay, as before: a bolt flies from the
        // hand to the stage (or back), and a burst may stand past its portrait's panel, so a clipped node would cut them.
        for (const auto& d : frame.drawables) {
            if (d.shape == rrfx::Shape::Disc)
                drawCircle(fxOverlayDraw, Vec2(d.x, d.y), d.radius, rgbColor(d.rgb, d.alpha));
            else if (d.shape == rrfx::Shape::Ring)
                drawRing(fxOverlayDraw, Vec2(d.x, d.y), d.radius, d.thickness, rgbColor(d.rgb, d.alpha), d.segments);
        }
    }

    // 5. The engine's pops (numbers and words) on the pooled labels.
    size_t used = 0;
    for (const auto& d : frame.drawables) {
        if (d.shape != rrfx::Shape::Text) continue;
        Label* label = nullptr;
        if (used < static_cast<size_t>(fxPopLabels.size())) {
            label = fxPopLabels.at(static_cast<ssize_t>(used));
        } else if (fxPopLabels.size() < 12) {
            label = Label::createWithTTF("", kBoldFont, d.textSize);
            if (label != nullptr) {
                label->setAnchorPoint(Vec2::ANCHOR_MIDDLE);
                // The pops' shadow is the module's (rrfx/Palette.h, single source with SpriteKit).
                label->enableShadow(rgbColor(rrfx::palette::popShadow), Size(0, density * rrfx::palette::popShadowDy));
                fxRoot->addChild(label, 20);
                fxPopLabels.pushBack(label);
            }
        }
        if (label == nullptr) continue;
        ++used;

        const auto& cfg = label->getTTFConfig();
        if (cfg.distanceFieldEnabled || cfg.fontFilePath != kBoldFont || std::fabs(cfg.fontSize - d.textSize) > 0.5f) {
            label->setTTFConfig(TTFConfig(kBoldFont, d.textSize, GlyphCollection::DYNAMIC));
        }
        label->setString(d.text);
        label->setTextColor(rgbColor(d.rgb));
        label->setPosition(Vec2(d.x, d.y));
        label->setScale(d.scale);
        label->setOpacity(static_cast<unsigned char>(std::max(0.0f, std::min(255.0f, d.alpha))));
        label->setVisible(true);
    }
    for (size_t i = used; i < static_cast<size_t>(fxPopLabels.size()); ++i) {
        if (auto* label = fxPopLabels.at(static_cast<ssize_t>(i))) {
            label->setVisible(false);
        }
    }
    return frame;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeRenderReplay(JNIEnv* env, jobject, jstring json, jboolean behindSettings) {
    ArenaShellScene::updateReplayJson(javaString(env, json), behindSettings);
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeClearReplay(JNIEnv*, jobject) {
    ArenaShellScene::clearReplayJson();
}

void ArenaShellScene::castTappedCard(const std::string& id, Vec2 origin, int slot) {
    lastCastCardId = id;
    lastCastOrigin = origin;
    lastCastScale = 1.0f;
    // Where the card is drawn (a picked card is lifted and larger): its bolt and its flight leave from there.
    for (const auto& hit : cards) {
        if (hit.id != id || hit.node == nullptr) continue;
        lastCastOrigin = hit.shown;
        lastCastScale = hit.shownScale;
        break;
    }
    lastCastOriginAt = std::chrono::steady_clock::now();
    lastCastDragged = false;
    dragMarks.erase(id);
    selectedCard.clear();
    selectReplay(false);
    SoundPlayer::shared().cue("ui.card.cast");
    castReplay(id, slot);
    refreshSelection();
}

void ArenaShellScene::accessibilityItems(std::vector<sceneaccess::Item>& items) {
    if (auto intro = getChildByName("launch-splash")) {
        sceneaccess::collect(intro, "splash", items);
    } else if (auto sheet = getChildByName<SettingsSheet*>("settings-sheet")) {
        if (!sheet->isClosing()) sceneaccess::collect(sheet, "SETTINGS", items);
    } else if (playerPage) {
        auto mesh = dynamic_cast<MeshPage*>(playerPage);
        sceneaccess::collect(mesh ? mesh->accessibleRoot() : playerPage, playerPage->getName(), items);
    } else {
        sceneaccess::collect(matchBrand, "arena", items);
        if (duelFooter && duelFooter->isVisible()) sceneaccess::collect(duelFooter, "arena", items);
        sceneaccess::collect(replayRoot, "arena", items);
        const std::string prefix = "match/" + activeMatchId + "/";
        if (backRect.size.width > 0) {
            sceneaccess::Item item;
            item.key = prefix + "leave";
            item.label = backLabel;
            item.bounds = backRect;
            item.button = true;
            item.click = [] { leaveReplay(); };
            items.push_back(std::move(item));
        }
        for (const auto& hit : cards) {
            sceneaccess::Item item;
            const std::string id = hit.id;

            item.key = prefix + "card/" + id;
            item.label = hit.accessibilityLabel;
            item.bounds = RectApplyAffineTransform(Rect(-hit.rect.size.width / 2, -hit.rect.size.height / 2,
                                                        hit.rect.size.width, hit.rect.size.height),
                                                   hit.node->getNodeToWorldAffineTransform());
            item.button = true;
            item.enabled = interactive;
            item.selected = selectedCard == id;
            // 2v2 (targets present): a tap casts at once where the core sends a tap, as a touch tap does; the heroes'
            // actions pick a target. 1v1 and the Arena keep tap-to-select, then "Cast on …".
            if (dropTargets.empty()) item.click = [this, id] { setSelected(id); };
            else item.click = [this, id] { castTappedCard(id, resolveCastOrigin(id, true), -1); };
            items.push_back(std::move(item));
        }
        // Task 7 (Decision 7), 2v2: each hero is read once ([DropTarget::label]) and offers "Cast {card} on {name}" for
        // every card that may land on it; the action casts there as a drop does.
        for (const auto& target : dropTargets) {
            if (target.label.empty()) continue;
            sceneaccess::Item item;
            item.key = prefix + "hero/" + std::to_string(target.slot);
            item.label = target.label;
            item.bounds = target.rect;
            item.enabled = interactive;
            const int slot = target.slot;
            for (size_t i = 0; i < target.cards.size() && i < target.actions.size(); ++i) {
                const std::string id = target.cards[i];
                item.actions.push_back({target.actions[i], [this, id, slot] {
                    castTappedCard(id, resolveCastOrigin(id, true), slot);
                }});
            }
            items.push_back(std::move(item));
        }
        if (interactive && !selectedCard.empty() && opponentRect.size.width > 0 && dropTargets.empty()) {
            sceneaccess::Item item;
            const std::string id = selectedCard;
            item.key = prefix + "target/" + id;
            item.label = "Cast on " + opponentLabel;
            item.bounds = opponentRect;
            item.button = true;
            item.click = [this, id] { castTappedCard(id, resolveCastOrigin(id, true)); };
            items.push_back(std::move(item));
        }
    }
}
