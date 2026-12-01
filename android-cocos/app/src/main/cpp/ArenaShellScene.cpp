#include "ArenaShellScene.h"
#include "LaunchSplash.h"
#include "PlayerPage.h"
#include "RaidPage.h"
#include "MeshPage.h"
#include "AppDelegate.h"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <mutex>
#include <unordered_set>

#include <android/log.h>
#include <jni.h>
#include <json/document.h>
#include <platform/android/jni/JniHelper.h>
#include <ui/UIScale9Sprite.h>

USING_NS_CC;

namespace {
constexpr char kFont[] = "pixelify_sans_regular.ttf";
constexpr char kMediumFont[] = "pixelify_sans_medium.ttf";
constexpr char kBoldFont[] = "pixelify_sans_bold.ttf";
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

Color4B desaturated(const Color4B& source) {
    const float luminance = 0.3f * source.r + 0.59f * source.g + 0.11f * source.b;
    auto channel = [luminance](unsigned char value) {
        return static_cast<unsigned char>(std::max(0.0f, std::min(255.0f, luminance + (value - luminance) * 0.25f)));
    };
    return Color4B(channel(source.r), channel(source.g), channel(source.b), source.a);
}

Color4B elementColor(const std::string& element) {
    if (element == "fire") return color("FF613D");
    if (element == "ice") return color("73C7FF");
    if (element == "poison") return color("73E066");
    if (element == "physical") return color("CCC7BD");
    if (element == "holy") return color("FFD75E");
    return color("CCB8FF");
}

std::string groupedInt(int value) {
    const bool neg = value < 0;
    const std::string digits = std::to_string(std::abs(value));
    std::string out;
    out.reserve(digits.size() + digits.size() / 3 + 1);
    if (neg) out.push_back('-');
    for (size_t i = 0; i < digits.size(); ++i) {
        if (i > 0 && (digits.size() - i) % 3 == 0) out.push_back(',');
        out.push_back(digits[i]);
    }
    return out;
}

float clamp01(float v) {
    return std::max(0.0f, std::min(1.0f, v));
}

float easeOutCubic(float t) {
    const float u = 1.0f - clamp01(t);
    return 1.0f - u * u * u;
}

float easeOutBack(float t) {
    const float u = clamp01(t) - 1.0f;
    const float c1 = 1.70158f;
    const float c3 = c1 + 1.0f;
    return 1.0f + c3 * u * u * u + c1 * u * u;
}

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

void castReplay(const std::string& cardId) {
    JniMethodInfo method;
    if (!JniHelper::getStaticMethodInfo(method, "com/ditto/runeraid/cocos/CocosReplayBridge", "cast", "(Ljava/lang/String;)V")) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "cannot find replay cast callback");
        return;
    }
    jstring jCardId = method.env->NewStringUTF(cardId.c_str());
    method.env->CallStaticVoidMethod(method.classID, method.methodID, jCardId);
    if (jCardId != nullptr) method.env->DeleteLocalRef(jCardId);
    if (method.env->ExceptionCheck()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "replay cast callback failed");
        method.env->ExceptionClear();
    }
    method.env->DeleteLocalRef(method.classID);
}

void aimReplay(const std::string& cardId, float progress) {
    JniMethodInfo method;
    if (!JniHelper::getStaticMethodInfo(method, "com/ditto/runeraid/cocos/CocosReplayBridge", "aim", "(Ljava/lang/String;F)V")) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "cannot find replay aim callback");
        return;
    }
    jstring jCardId = method.env->NewStringUTF(cardId.c_str());
    method.env->CallStaticVoidMethod(method.classID, method.methodID, jCardId, static_cast<jfloat>(progress));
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

void ArenaShellScene::updateReplayJson(const std::string& json) {
    const auto enqueuedAt = std::chrono::steady_clock::now();
    {
        std::lock_guard<std::mutex> lock(replayMutex);
        replayJson = json;
    }
    if (!isCocosDirectorReady()) return;
    auto director = Director::getInstance();
    auto scheduler = director != nullptr ? director->getScheduler() : nullptr;
    if (scheduler == nullptr) return;
    scheduler->performFunctionInCocosThread([json, enqueuedAt] {
        auto scene = dynamic_cast<ArenaShellScene*>(Director::getInstance()->getRunningScene());
        if (scene != nullptr) scene->applyReplayJson(json, enqueuedAt);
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
        "queue_ms=(p50=%.2f p95=%.2f) apply_ms=(p50=%.2f p95=%.2f)",
        reason,
        jniToDrawNsSamples.size(),
        pctMs(jniToDrawNsSamples, 0.50),
        pctMs(jniToDrawNsSamples, 0.95),
        pctMs(jniToDrawNsSamples, 0.99),
        maxMs,
        pctMs(queueToApplyNsSamples, 0.50),
        pctMs(queueToApplyNsSamples, 0.95),
        pctMs(applyNsSamples, 0.50),
        pctMs(applyNsSamples, 0.95));
    if (std::string(reason) == "clear") {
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
        scene->cardSnapAnims.clear();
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

    static void drawCostGem(ArenaShellScene& scene, Node* labelParent, DrawNode* batch, const Rect& rect,
                            int cost, float fontSize) {
        if (batch != nullptr) {
            const float w = rect.size.width;
            const float h = rect.size.height;
            auto polygon = [&](float inset, const Color4B& ink) {
                const float left = rect.getMinX() + inset;
                const float bottom = rect.getMinY() + inset;
                const float width = w - 2 * inset;
                const float height = h - 2 * inset;
                const float x = width * 0.3f;
                const float y = height * 0.3f;
                const Vec2 points[] = {
                    Vec2(left + x, bottom), Vec2(left + width - x, bottom),
                    Vec2(left + width, bottom + y), Vec2(left + width, bottom + height - y),
                    Vec2(left + width - x, bottom + height), Vec2(left + x, bottom + height),
                    Vec2(left, bottom + height - y), Vec2(left, bottom + y),
                };
                batch->drawPolygon(points, 8, Color4F(ink), 0, Color4F(ink));
            };
            polygon(0, color("E8C46B"));
            polygon(w * 0.06f, Color4B::BLACK);
            polygon(w * 0.12f, color("2E80D9"));
        }
        labelInRect(scene, labelParent, std::to_string(cost), rect, fontSize, Color4B::WHITE, true,
                    TextHAlignment::CENTER, TextVAlignment::CENTER, true);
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
    resetFxState();
    resetPools();
    if (replayRoot == nullptr) {
        replayRoot = Node::create();
        addChild(replayRoot, 1);
    } else {
        replayRoot->removeAllChildren();
    }
    cards.clear();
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
                                      std::chrono::steady_clock::time_point enqueuedAt) {
    const auto applyStart = std::chrono::steady_clock::now();
    struct RenderSampleGuard {
        ArenaShellScene* scene;
        std::chrono::steady_clock::time_point enqueuedAt;
        std::chrono::steady_clock::time_point applyStart;
        bool record;
        ~RenderSampleGuard() {
            if (record && enqueuedAt.time_since_epoch().count() > 0) {
                scene->pendingRenderSamples.push_back({
                    enqueuedAt,
                    applyStart,
                    std::chrono::steady_clock::now(),
                });
            }
        }
    } sampleGuard{this, enqueuedAt, applyStart, false};
    rapidjson::Document document;
    document.Parse(json.c_str());
    if (document.HasParseError() || !document.IsObject()) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "invalid replay render snapshot");
        return;
    }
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
        float offset = 0;
        if (playerPage) {
            if (playerPage->getName() == document["page"].GetString()) offset = player::scrollOffset(playerPage);
            playerPage->removeFromParent();
        }
        if (replayRoot) replayRoot->setVisible(false);
        resetFxState();
        interactive = false;
        appliedRevision.clear();
        playerPage = player::makePage(document,offset);
        addChild(playerPage, 5);
        return;
    }
    if (playerPage) {
        playerPage->removeFromParent();
        playerPage = nullptr;
    }
    if (replayRoot) replayRoot->setVisible(true);
    std::string revision = text(document, "revision");
    if (revision.empty() && member(document, "revision") != nullptr && member(document, "revision")->IsNumber()) {
        revision = std::to_string(static_cast<long long>(number(document, "revision")));
    }
    if (!revision.empty() && revision == appliedRevision) return;
    appliedRevision = revision;
    sampleGuard.record = true;
    const float prizeOffset = replayRoot && activeMatchId == text(document, "id")
        ? player::scrollOffset(replayRoot->getChildByName("arena-prize")) : 0.f;
    resetPools();
    if (replayRoot == nullptr) {
        replayRoot = Node::create();
        addChild(replayRoot, 1);
    } else {
        replayRoot->removeAllChildren();
    }
    cards.clear();
    opponentRect = Rect::ZERO;
    backRect = Rect::ZERO;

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
        if (reducedEffects) {
            fxProjectiles.clear();
            fxBursts.clear();
            cardSnapAnims.clear();
            shakeAge = 0.0f;
            shakeDuration = 0.0f;
            cardFailShakeAge = 0.0f;
            resultTransitionAge = 0.0f;
            resultTransitionDuration = 0.0f;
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
    if (currentPhase != "FINISHED" && phase == "FINISHED" && !reducedEffects) {
        resultTransitionAge = 0.0f;
        resultTransitionDuration = 0.34f;
        const auto mrForResult = context.rect(messageRect);
        const Color4B burstInk = resultStr == "WIN" ? color("FFD75E")
            : (resultStr == "LOSE" ? color("FF613D") : color("E0A13B"));
        fxBursts.push_back({Vec2(mrForResult.getMidX(), mrForResult.getMidY()),
                            std::max(context.dp(32), mrForResult.size.height * 0.45f),
                            burstInk, 0.0f, 0.38f, 5});
        if (fxBursts.size() > 8) fxBursts.erase(fxBursts.begin());
    }
    currentPhase = phase;
    currentResult = resultStr;
    messageRectPx = context.rect(messageRect);
    handCenterRect = context.rect(handRect);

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
    ArenaSceneOps::fittedSprite(*this, replayRoot, "branding/emblem.png",
                                context.rect(rectDp(member(*layout, "brandEmblem"))), 2);
    ArenaSceneOps::fittedSprite(*this, replayRoot, "branding/wordmark-stacked.png",
                                context.rect(rectDp(member(*layout, "brandWordmark"))), 2);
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
    ArenaSceneOps::sizedLabelInRect(*this, replayRoot, first, firstRect,
                                    cachedSteppedFontSize(first, kBoldFont, context.messageSp(9), context.messageSp(15),
                                                          context.messageSp(0.5f), firstRect.size.width, firstRect.size.height,
                                                          context.messageSp(17), 1),
                                    1, context.messageSp(17), color(text(document, "messageFirstColor", "B9AED0")), kBoldFont);
    const auto secondRect = context.rect(rectDp(member(*layout, "messageSecond")));
    ArenaSceneOps::sizedLabelInRect(*this, replayRoot, second, secondRect,
                                    cachedSteppedFontSize(second, kFont, context.messageSp(9), context.messageSp(15),
                                                          context.messageSp(0.5f), secondRect.size.width, secondRect.size.height,
                                                          context.messageSp(17), 1),
                                    1, context.messageSp(17), color("B9AED0"), kFont);

    const auto buttonText = text(document, "buttonText");
    if (!buttonText.empty()) {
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
    if (phase == "LIVE") {
        auto clockLabel = ArenaSceneOps::labelInRect(*this, backdropGroup, text(document, "clock", "3:00"),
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
                                        1, 0, boolean(*opponent, "shielded") ? color("FFD75E") : color("B9AED0"), kFont);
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
            oppMaxHp = oppMaxVal;
            if (!fxHasState || reducedEffects) {
                oppHpDisplay = oppTargetVal;
                oppHpTrail = oppTargetVal;
                oppTrailHold = 0.0f;
            } else if (oppTargetVal < oppHpTarget) {
                oppTrailHold = 0.14f;
                if (oppHpTrail < oppHpDisplay) oppHpTrail = oppHpDisplay;
            } else if (oppTargetVal > oppHpTarget) {
                oppHpTrail = std::max(oppHpTrail, oppHpDisplay);
            }
            opponentHpMotion.target(oppTargetVal,
                                    !fxHasState || reducedEffects ? 0.f : combatmotion::healthSeconds);
            oppHpTarget = oppTargetVal;
            oppGlowing = boolean(*opponent, "glowing");
            oppWeaknessColor = elementColor(text(*opponent, "weakness"));
            oppShielded = boolean(*opponent, "shielded");
            oppKnockedOut = boolean(*opponent, "knockedOut");
            oppIncomingVisible = incoming;
            oppIncomingColor = elementColor(text(*opponent, "incomingElement"));
            oppIncomingBadgeRect = Rect::ZERO;
        }
        drawRoundedBar(opponentBarBatch, hp,
                       oppTargetVal / oppMaxVal,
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

    // The hand's slots and every child rectangle are already constrained by Kotlin's Compose layout twin.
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
            auto localRect = [&](const char* name) {
                const auto global = context.rect(rectDp(member(*geometry, name)));
                return Rect(global.origin - home, global.size);
            };
            const std::string id = text(value, "id");
            const bool selected = id == selectedCard;
            if (selected || boolean(value, "glowMatch")) {
                const auto glow = selected ? color("FFD75E") : elementColor(text(value, "element"));
                const float spread = context.dp(selected ? 7 : 4);
                auto cardGlowBatch = acquireDrawNode(root, -4);
                for (int ring = 3; ring >= 1; --ring) {
                    const float g = spread * ring / 3.0f;
                    auto glowInk = glow;
                    glowInk.a = static_cast<unsigned char>(255 * (selected ? 0.28f : 0.20f) * (4 - ring) / 3.0f);
                    drawRoundedRectangle(cardGlowBatch, Rect(-cr.size.width * 0.5f - g, -cr.size.height * 0.5f - g,
                                                             cr.size.width + 2 * g, cr.size.height + 2 * g),
                                         glowInk, g + context.dp(4));
                }
            }
            const auto local = Rect(-cr.size.width * 0.5f, -cr.size.height * 0.5f, cr.size.width, cr.size.height);
            const float left = static_cast<float>(number(value, "frameLeft", 27));
            const float top = static_cast<float>(number(value, "frameTop", 26));
            const float right = static_cast<float>(number(value, "frameRight", 27));
            const float bottom = static_cast<float>(number(value, "frameBottom", 25));
            auto cardFrame = ArenaSceneOps::frame(*this, text(value, "frame", "ui/card_frame_support.png"), local,
                                                  Rect(left, top, 195 - left - right, 300 - top - bottom),
                                                  context.dp(static_cast<float>(number(value, "frameScale", 0.4))));
            if (cardFrame != nullptr) root->addChild(cardFrame, 0);

            const auto art = localRect("art");
            auto cardArtBgBatch = acquireDrawNode(root, 2);
            drawRectangle(cardArtBgBatch, art, Color4B::BLACK);
            ArenaSceneOps::croppedBackdrop(*this, root, cardArtBgBatch, text(value, "art"),
                                           localRect("picture"), 1.0f, false, 0.0f, 4);

            auto cardBoxBatch = acquireDrawNode(root, 6);
            drawOutline(cardBoxBatch, art, Color4B::BLACK, context.dp(1.5f));
            drawOutline(cardBoxBatch, Rect(art.origin + Vec2(context.dp(1.5f), context.dp(1.5f)),
                                           art.size - Size(context.dp(3), context.dp(3))),
                        color("C7A161"), context.dp(0.75f));

            const bool affordable = boolean(value, "affordable", true);
            const auto name = localRect("name");
            auto banner = color(text(value, "banner", "CCB8FF"));
            if (!affordable) banner = desaturated(banner);
            drawRectangle(cardBoxBatch, name, banner);
            drawOutline(cardBoxBatch, name, Color4B::BLACK, context.dp(1.5f));
            const Rect nameText(name.origin + Vec2(context.dp(2), context.dp(1.5f)),
                                name.size - Size(context.dp(4), context.dp(3)));
            const auto cardName = text(value, "name");
            ArenaSceneOps::sizedLabelInRect(*this, root, cardName, nameText,
                                            cachedSteppedFontSize(cardName, kBoldFont, context.sp(5), context.sp(10),
                                                                  context.sp(0.5f), nameText.size.width, nameText.size.height,
                                                                  context.sp(11), 1),
                                            1, context.sp(11), color("1A0F21"), kBoldFont, TextHAlignment::CENTER);
            const auto summary = localRect("summary");
            drawRectangle(cardBoxBatch, summary, color("F2E3BF"));
            drawOutline(cardBoxBatch, summary, Color4B::BLACK, context.dp(1.5f));
            const Rect summaryText(summary.origin + Vec2(context.dp(2), context.dp(2)),
                                   summary.size - Size(context.dp(4), context.dp(4)));
            const int rulesLines = number(*layout, "cardMaxHeight", 140) < 110 ? 2 : 3;
            const auto cardSummary = text(value, "summary");
            ArenaSceneOps::sizedLabelInRect(*this, root, cardSummary, summaryText,
                                            cachedSteppedFontSize(cardSummary, kMediumFont, context.sp(5), context.sp(9),
                                                                  context.sp(0.5f), summaryText.size.width, summaryText.size.height,
                                                                  context.sp(10), rulesLines),
                                            rulesLines, context.sp(10), color("2B1A0F"), kMediumFont, TextHAlignment::CENTER);

            auto cardOverlayBatch = acquireDrawNode(root, 18);
            ArenaSceneOps::drawCostGem(*this, root, cardOverlayBatch, localRect("cost"),
                                       static_cast<int>(number(value, "cost")), context.sp(13));

            const auto tag = localRect("tag");
            const auto tagText = text(value, "tag");
            const float tagWidth = measureText(tagText, kBoldFont, context.sp(7)).width + context.dp(10);
            const Rect pill(tag.getMidX() - tagWidth * 0.5f, tag.getMinY(), tagWidth, tag.size.height);
            drawRectangle(cardOverlayBatch, pill, Color4B::BLACK);
            drawOutline(cardOverlayBatch, pill, color("FFD75E"), context.dp(1));
            ArenaSceneOps::labelInRect(*this, root, tagText, pill, context.sp(7), color("FFD75E"), true,
                                       TextHAlignment::CENTER, TextVAlignment::CENTER, true);
            if (!affordable) root->setOpacity(140);
            CardHit hit;
            hit.rect = cr;
            hit.id = id;
            hit.node = root;
            hit.home = home;
            hit.accessibilityLabel = cardName + ", cost " +
                                     std::to_string(static_cast<int>(number(value, "cost"))) + ", " +
                                     cardSummary + (affordable ? "" : ", not enough power");
            hit.attack = boolean(value, "attack", true);
            cards.push_back(hit);
            placeCard(hit);
        }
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
            localMaxHp = localMaxVal;
            if (!fxHasState || reducedEffects) {
                localHpDisplay = localTargetVal;
                localHpTrail = localTargetVal;
                localTrailHold = 0.0f;
            } else if (localTargetVal < localHpTarget) {
                localTrailHold = 0.14f;
                if (localHpTrail < localHpDisplay) localHpTrail = localHpDisplay;
            } else if (localTargetVal > localHpTarget) {
                localHpTrail = std::max(localHpTrail, localHpDisplay);
            }
            localHpTarget = localTargetVal;
        }
        drawRoundedBar(partyBarsBatch, hpBar,
                       localTargetVal / localMaxVal,
                       color("73D98C"), context.dp(3));
        ArenaSceneOps::labelInRect(*this, partyGroup, hpText, hpTextRect, hpSize, color("F2EAD8"), true,
                                   TextHAlignment::RIGHT, TextVAlignment::CENTER, false);

        const auto powerInk = color(text(*local, "powerColor", "FF8C33"));
        const auto powerLabel = context.rect(rectDp(member(*partyLayout, "powerLabel")));
        const auto powerPipRect = context.rect(rectDp(member(*partyLayout, "powerPips")));
        const std::string powerName = text(*local, "powerLabel", "ACTION");
        const std::string powerText = text(*local, "powerText");
        const float powerSize = context.sp(12);
        const float numberWidth = std::min(content.size.width,
            std::ceil(measureText(powerText, kBoldFont, powerSize).width) + 2.0f);
        const Rect numbers(content.getMaxX() - numberWidth, powerLabel.getMinY(), numberWidth, powerLabel.size.height);
        const double targetPowerVal = number(*local, "power");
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
            localMaxPower = maxPowerVal;
            if (!fxHasState || reducedEffects) {
                localPowerDisplay = targetPowerVal;
                prevWholePower = static_cast<int>(std::floor(targetPowerVal));
            } else {
                const int whole = static_cast<int>(std::floor(targetPowerVal));
                if (whole > prevWholePower) powerPipFlash = 0.28f;
                prevWholePower = whole;
            }
            localPowerTarget = targetPowerVal;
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
    updateDragVisual();
    updateFxClipRects();
    processPresentationEvents(document);
    renderFxFrame();
    fxHasState = true;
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
    if (playerPage) return false;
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
    auto& lift = cardLifts[hit.id];
    lift.target(hit.id == selectedCard || dragging ? 1.f : 0.f,
                reducedEffects ? 0.f : combatmotion::liftSeconds);
    const float progress = lift.value();
    const float scale = 1 + combatmotion::liftScale * progress;
    Vec2 position = hit.home + Vec2(0, density * combatmotion::liftPoints * progress +
                                           hit.rect.size.height * (scale - 1) / 2);
    bool aboveHand = dragging;
    if (dragging) {
        position += dragCurrent - dragOrigin;
    } else {
        for (const auto& snap : cardSnapAnims) {
            if (snap.id != hit.id)
                continue;
            position += snap.offset * (1 - combatmotion::spring(snap.age, combatmotion::returnPeriod, 0));
            aboveHand = true;
            break;
        }
    }
    hit.node->setPosition(position);
    hit.node->setScale(scale);
    hit.node->setLocalZOrder(aboveHand ? 11 : 10);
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
        const float progress = (point.y - dragOrigin.y) / (density * 150.f);
        aimReplay(draggingCard, clamp01(progress));
    }
    updateDragVisual();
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
    const bool draggedToCast = dragMoved &&
        (opponentRect.containsPoint(point) || translation > 90 || projected > 260);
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
        setSelected(id);
    } else {
        if (draggedToCast) {
            lastCastCardId = id;
            lastCastOrigin = draggedPos;
            lastCastOriginAt = std::chrono::steady_clock::now();
            selectedCard.clear();
            selectReplay(false);
            castReplay(id);
        } else if (!reducedEffects) {
            returnDraggedCard(id);
        }
        refreshSelection();
    }
}

void ArenaShellScene::returnDraggedCard(const std::string& id) {
    cardSnapAnims.erase(std::remove_if(cardSnapAnims.begin(), cardSnapAnims.end(),
                                       [&](const CardSnapAnim& snap) { return snap.id == id; }),
                        cardSnapAnims.end());
    cardSnapAnims.push_back({id, dragCurrent - dragOrigin, 0.f});
}

void ArenaShellScene::onTouchCancelled(Touch*, Event*) {
    if (interactive && dragMoved && !draggingCard.empty() && !reducedEffects)
        returnDraggedCard(draggingCard);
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
    lastProcessedEventSeq = 0;
    fxHasState = false;
    cardLifts.clear();
    cardSnapAnims.clear();
    fxProjectiles.clear();
    fxBursts.clear();
    fxPops.clear();
    shakeAge = 0.0f;
    shakeDuration = 0.0f;
    shakeAmp = 0.0f;
    cardFailShakeAge = 0.0f;
    resultTransitionAge = 0.0f;
    resultTransitionDuration = 0.0f;
    oppTrailHold = 0.0f;
    localTrailHold = 0.0f;
    powerPipFlash = 0.0f;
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
    if (!fxProjectiles.empty() || !fxBursts.empty() || !fxPops.empty()) return true;
    if (shakeDuration > 0.0f || cardFailShakeAge > 0.0f || resultTransitionDuration > 0.0f) return true;
    if (!reducedEffects) {
        if (!cardSnapAnims.empty()) return true;
        for (const auto& lift : cardLifts)
            if (lift.second.running())
                return true;
        if (opponentHpMotion.running())
            return true;
        if (std::fabs(oppHpDisplay - oppHpTarget) > 0.25f || std::fabs(oppHpTrail - oppHpDisplay) > 0.25f) return true;
        if (std::fabs(localHpDisplay - localHpTarget) > 0.25f || std::fabs(localHpTrail - localHpDisplay) > 0.25f) return true;
        if (std::fabs(localPowerDisplay - localPowerTarget) > 0.005 || powerPipFlash > 0.0f) return true;
        if (interactive && (!selectedCard.empty() || !draggingCard.empty())) return true;
        if (oppGlowing || oppIncomingVisible || oppShielded || localShielded) return true;
    }
    return false;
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
        if (ageMs >= 0 && ageMs <= 600) return lastCastOrigin;
    }
    if (!cardId.empty()) {
        for (const auto& hit : cards) {
            if (hit.id == cardId) return hit.home;
        }
    }
    if (handCenterRect.size.width > 0.0f) return Vec2(handCenterRect.getMidX(), handCenterRect.getMidY());
    return localPortraitRadius > 0.0f ? localPortraitCenter : Vec2::ZERO;
}

void ArenaShellScene::triggerShake(float amplitudeDp, float duration) {
    if (reducedEffects || amplitudeDp <= 0.0f || duration <= 0.0f) return;
    const float ampPx = amplitudeDp * density;
    if (shakeDuration <= 0.0f || ampPx >= shakeAmp) {
        shakeAmp = ampPx;
    }
    shakeAge = 0.0f;
    shakeDuration = std::max(shakeDuration, duration);
}

void ArenaShellScene::spawnPop(const std::string& value, const Vec2& origin, const Color4B& ink,
                               float fontSize, bool plain) {
    if (value.empty()) return;
    if (fxPops.size() >= 10) {
        fxPops.erase(fxPops.begin());
    }
    const float scatterX = plain ? 0.0f : static_cast<float>((fxPops.size() % 3) - 1) * density * 10.0f;
    FxPop pop;
    pop.text = value;
    pop.origin = origin + Vec2(scatterX, 0.0f);
    pop.color = ink;
    pop.age = 0.0f;
    pop.duration = 1.15f;
    pop.scalePeak = plain ? 1.0f : 1.18f;
    pop.risePx = plain ? 0.0f : density * 34.0f;
    pop.plain = plain;
    pop.fontSize = std::max(10.0f, fontSize);
    fxPops.push_back(std::move(pop));
}

void ArenaShellScene::processPresentationEvents(const rapidjson::Document& document) {
    const auto* events = member(document, "events");
    if (events == nullptr || !events->IsArray() || events->Empty()) return;

    std::vector<const rapidjson::Value*> fresh;
    long long maxSeq = lastProcessedEventSeq;
    for (rapidjson::SizeType i = 0; i < events->Size(); ++i) {
        const auto& ev = (*events)[i];
        const auto* seqMember = member(ev, "seq");
        if (seqMember == nullptr || !seqMember->IsNumber()) continue;
        const long long seq = static_cast<long long>(seqMember->GetDouble());
        if (seq > lastProcessedEventSeq) {
            fresh.push_back(&ev);
            if (seq > maxSeq) maxSeq = seq;
        }
    }
    if (fresh.empty()) return;
    lastProcessedEventSeq = maxSeq;

    // Skip intermediate catch-up backlog so newer authoritative state isn't buried under stale FX.
    const size_t startIndex = fresh.size() > 4 ? fresh.size() - 2 : 0;
    const Vec2 oppTarget = oppPortraitRadius > 0.0f
        ? oppPortraitCenter
        : Vec2(stageRect.getMidX(), stageRect.getMidY());
    const Vec2 localTarget = localPortraitRadius > 0.0f
        ? localPortraitCenter
        : Vec2(partyRect.getMidX(), partyRect.getMidY());
    const float oppR = std::max(density * 20.0f, oppPortraitRadius);
    const float localR = std::max(density * 20.0f, localPortraitRadius);

    for (size_t i = startIndex; i < fresh.size(); ++i) {
        const auto& ev = *fresh[i];
        const std::string kind = text(ev, "kind");
        const std::string actor = text(ev, "actor");
        const std::string target = text(ev, "target");
        const std::string cardId = text(ev, "cardId");
        const std::string elem = text(ev, "element");
        const int amount = static_cast<int>(number(ev, "amount", 0));
        const bool weakness = boolean(ev, "weakness", false);
        const bool siphon = boolean(ev, "siphon", false);
        const int reflected = static_cast<int>(number(ev, "reflected", 0));
        const std::string label = text(ev, "label");

        const bool fromLocal = actor == "LOCAL";
        const bool targetsOpp = target == "OPPONENT";
        const Vec2 targetCenter = targetsOpp ? oppTarget : localTarget;
        const float targetR = targetsOpp ? oppR : localR;
        const Color4B elemInk = elem.empty() ? color("CCB8FF") : elementColor(elem);

        if (kind == "CAST") {
            if (actor != target) {
                if (!reducedEffects) {
                    const Vec2 origin = resolveCastOrigin(cardId, fromLocal);
                    if (fxProjectiles.size() >= 6) fxProjectiles.erase(fxProjectiles.begin());
                    fxProjectiles.push_back({origin, targetCenter, elemInk, 0.0f, 0.05f, 0.22f, fromLocal, cardId});
                }
            } else if (!label.empty()) {
                const Vec2 popOrigin = (fromLocal ? localTarget : oppTarget) + Vec2(0.0f, targetR * 0.6f);
                spawnPop(label, popOrigin, color("FFD75E"), density * fontScale * 14.0f, reducedEffects);
            }
        } else if (kind == "HIT") {
            fxProjectiles.erase(
                std::remove_if(fxProjectiles.begin(), fxProjectiles.end(),
                               [&](const FxProjectile& p) { return p.fromLocal == fromLocal; }),
                fxProjectiles.end());
            if (!reducedEffects) {
                if (fxBursts.size() >= 8) fxBursts.erase(fxBursts.begin());
                fxBursts.push_back({targetCenter, targetR, elemInk, 0.0f, weakness ? 0.34f : 0.25f, 0});
                triggerShake(weakness ? 7.5f : 3.5f, weakness ? 0.22f : 0.14f);
                if (siphon) {
                    const Vec2 actorPortrait = fromLocal ? localTarget : oppTarget;
                    const float actorR = fromLocal ? localR : oppR;
                    if (fxBursts.size() >= 8) fxBursts.erase(fxBursts.begin());
                    fxBursts.push_back({actorPortrait, actorR * 0.9f, color("73D98C"), 0.0f, 0.26f, 2});
                }
            }
            if (amount > 0) {
                std::string popText = "-" + groupedInt(amount);
                if (weakness) popText += " x3!";
                const Color4B popInk = weakness ? color("FFD75E") : color("FF613D");
                const float popSp = weakness ? 20.0f : 17.0f;
                const float settleY = reducedEffects ? targetR * 0.7f : targetR * 0.45f;
                spawnPop(popText, targetCenter + Vec2(0.0f, settleY), popInk, density * fontScale * popSp, reducedEffects);
            }
            if (reflected > 0) {
                const Vec2 actorPortrait = fromLocal ? localTarget : oppTarget;
                const float actorR = fromLocal ? localR : oppR;
                spawnPop("REFLECT -" + groupedInt(reflected), actorPortrait + Vec2(0.0f, actorR * 0.5f),
                         color("FFD75E"), density * fontScale * 13.0f, reducedEffects);
            }
        } else if (kind == "BLOCK") {
            fxProjectiles.erase(
                std::remove_if(fxProjectiles.begin(), fxProjectiles.end(),
                               [&](const FxProjectile& p) { return p.fromLocal == fromLocal; }),
                fxProjectiles.end());
            if (!reducedEffects) {
                if (fxBursts.size() >= 8) fxBursts.erase(fxBursts.begin());
                fxBursts.push_back({targetCenter, targetR, color("73C7FF"), 0.0f, 0.26f, 1});
                triggerShake(2.0f, 0.10f);
            }
            spawnPop(label.empty() ? "BLOCKED!" : label,
                     targetCenter + Vec2(0.0f, targetR * 0.55f),
                     color("73C7FF"), density * fontScale * 16.0f, reducedEffects);
        } else if (kind == "HEAL") {
            if (!reducedEffects) {
                if (fxBursts.size() >= 8) fxBursts.erase(fxBursts.begin());
                fxBursts.push_back({targetCenter, targetR, color("73D98C"), 0.0f, 0.30f, 2});
            }
            const std::string popText = label.empty() ? ("+" + groupedInt(amount)) : label;
            spawnPop(popText, targetCenter + Vec2(0.0f, targetR * 0.55f),
                     color("73D98C"), density * fontScale * 17.0f, reducedEffects);
        } else if (kind == "SHIELD") {
            if (!reducedEffects) {
                if (fxBursts.size() >= 8) fxBursts.erase(fxBursts.begin());
                fxBursts.push_back({targetCenter, targetR, color("FFD75E"), 0.0f, 0.28f, 3});
            }
            spawnPop(label.empty() ? "SHIELD" : label,
                     targetCenter + Vec2(0.0f, targetR * 0.55f),
                     color("FFD75E"), density * fontScale * 15.0f, reducedEffects);
        } else if (kind == "KO") {
            if (!reducedEffects) {
                if (fxBursts.size() >= 8) fxBursts.erase(fxBursts.begin());
                fxBursts.push_back({targetCenter, targetR * 1.15f, color("FF613D"), 0.0f, 0.42f, 4});
                triggerShake(9.0f, 0.28f);
            }
            spawnPop("K.O.!", targetCenter + Vec2(0.0f, targetR * 0.25f),
                     color("FFD75E"), density * fontScale * 22.0f, reducedEffects);
        } else if (kind == "FAIL") {
            if (!reducedEffects) cardFailShakeAge = 0.18f;
            const Vec2 handOrigin(handCenterRect.size.width > 0 ? handCenterRect.getMidX() : localTarget.x,
                                  handCenterRect.size.height > 0 ? handCenterRect.getMaxY() - density * 12.0f : localTarget.y + localR);
            spawnPop(label.empty() ? "NO POWER" : label, handOrigin,
                     color("FF9E45"), density * fontScale * 15.0f, reducedEffects);
        }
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
    fxClock += clampedDt;

    if (!reducedEffects) {
        for (auto& entry : cardLifts)
            entry.second.advance(dt);
        for (auto& snap : cardSnapAnims)
            snap.age += dt;
        cardSnapAnims.erase(
            std::remove_if(cardSnapAnims.begin(), cardSnapAnims.end(),
                           [](const CardSnapAnim& snap) { return snap.age >= combatmotion::returnSettled; }),
            cardSnapAnims.end());
        for (const auto& hit : cards)
            placeCard(hit);

        const float hpEase = 1.0f - std::exp(-18.0f * clampedDt);
        const float trailEase = 1.0f - std::exp(-7.0f * clampedDt);
        opponentHpMotion.advance(dt);
        oppHpDisplay = opponentHpMotion.value();
        if (oppTrailHold > 0.0f) {
            oppTrailHold = std::max(0.0f, oppTrailHold - clampedDt);
        } else if (oppHpTrail > oppHpDisplay + 0.25f) {
            oppHpTrail += (oppHpDisplay - oppHpTrail) * trailEase;
        } else {
            oppHpTrail = oppHpDisplay;
        }

        if (std::fabs(localHpDisplay - localHpTarget) > 0.25f) {
            localHpDisplay += (localHpTarget - localHpDisplay) * hpEase;
        } else {
            localHpDisplay = localHpTarget;
        }
        if (localTrailHold > 0.0f) {
            localTrailHold = std::max(0.0f, localTrailHold - clampedDt);
        } else if (localHpTrail > localHpDisplay + 0.25f) {
            localHpTrail += (localHpDisplay - localHpTrail) * trailEase;
        } else {
            localHpTrail = localHpDisplay;
        }

        const double powerEase = 1.0 - std::exp(-14.0 * clampedDt);
        if (std::fabs(localPowerDisplay - localPowerTarget) > 0.005) {
            localPowerDisplay += (localPowerTarget - localPowerDisplay) * powerEase;
        } else {
            localPowerDisplay = localPowerTarget;
        }
        if (powerPipFlash > 0.0f) {
            powerPipFlash = std::max(0.0f, powerPipFlash - clampedDt);
        }
    }

    for (auto it = fxProjectiles.begin(); it != fxProjectiles.end();) {
        it->age += clampedDt;
        if (it->age >= it->anticipate + it->duration) it = fxProjectiles.erase(it);
        else ++it;
    }

    for (auto it = fxBursts.begin(); it != fxBursts.end();) {
        it->age += clampedDt;
        if (it->age >= it->duration) it = fxBursts.erase(it);
        else ++it;
    }

    for (auto it = fxPops.begin(); it != fxPops.end();) {
        it->age += clampedDt;
        if (it->age >= it->duration) it = fxPops.erase(it);
        else ++it;
    }

    Vec2 rootOffset = Vec2::ZERO;
    if (shakeDuration > 0.0f) {
        shakeAge += clampedDt;
        if (shakeAge >= shakeDuration) {
            shakeAge = 0.0f;
            shakeDuration = 0.0f;
            shakeAmp = 0.0f;
        } else {
            const float decay = 1.0f - (shakeAge / shakeDuration);
            const float amp = shakeAmp * decay;
            rootOffset.x += std::sin(shakeAge * 68.0f) * amp;
            rootOffset.y += std::cos(shakeAge * 54.0f) * amp * 0.65f;
        }
    }
    if (cardFailShakeAge > 0.0f) {
        cardFailShakeAge = std::max(0.0f, cardFailShakeAge - clampedDt);
        if (cardFailShakeAge > 0.0f) {
            const float ox = std::sin(cardFailShakeAge * 90.0f) * density * 4.0f * (cardFailShakeAge / 0.18f);
            for (const auto& hit : cards) {
                if (hit.node != nullptr && hit.id != draggingCard) {
                    hit.node->setPositionX(hit.node->getPositionX() + ox);
                }
            }
        }
    }
    if (replayRoot != nullptr) replayRoot->setPosition(rootOffset);

    if (resultTransitionDuration > 0.0f) {
        resultTransitionAge += clampedDt;
        if (resultTransitionAge >= resultTransitionDuration) {
            resultTransitionAge = 0.0f;
            resultTransitionDuration = 0.0f;
        }
    }

    renderFxFrame();
}

void ArenaShellScene::renderFxFrame() {
    ensureFxLayer();
    fxStageDraw->clear();
    fxPartyDraw->clear();
    fxOverlayDraw->clear();

    if (fxHasState) {
        // 1. Stage-clipped opponent animations: HP easing + damage trail, weakness pulse, shield rim,
        // incoming pulse, valid target ring, and hit/block/heal/shield/KO portrait bursts.
        if (oppHpBarRect.size.width > 0 && oppMaxHp > 0 && !reducedEffects) {
            const bool animatingOppHp = std::fabs(oppHpDisplay - oppHpTarget) > 0.25f ||
                std::fabs(oppHpTrail - oppHpDisplay) > 0.25f;
            if (animatingOppHp) {
                drawRoundedRectangle(fxStageDraw, oppHpBarRect, Color4B(24, 18, 34, 220), oppHpBarRadius);
                const float trailFrac = clamp01(oppHpTrail / oppMaxHp);
                if (trailFrac > 0.0f) {
                    drawRoundedRectangle(
                        fxStageDraw,
                        Rect(oppHpBarRect.origin, Size(oppHpBarRect.size.width * trailFrac, oppHpBarRect.size.height)),
                        color("FFD75E"),
                        oppHpBarRadius);
                }
                const float dispFrac = clamp01(oppHpDisplay / oppMaxHp);
                if (dispFrac > 0.0f) {
                    drawRoundedRectangle(
                        fxStageDraw,
                        Rect(oppHpBarRect.origin, Size(oppHpBarRect.size.width * dispFrac, oppHpBarRect.size.height)),
                        color("D94040"),
                        oppHpBarRadius);
                }
            }
        }

        if (!reducedEffects && oppGlowing && oppPortraitRadius > 0.0f) {
            const float pulse = 0.5f + 0.5f * std::sin(fxClock * 5.2f);
            Color4B halo = oppWeaknessColor;
            halo.a = static_cast<unsigned char>(90 + 110 * pulse);
            drawRing(fxStageDraw, oppPortraitCenter, oppPortraitRadius + density * (6.0f + 3.5f * pulse),
                     density * 2.5f, halo, 48);
        }

        if (!reducedEffects && oppShielded && oppPortraitRadius > 0.0f) {
            const float pulse = 0.5f + 0.5f * std::sin(fxClock * 4.4f + 1.0f);
            Color4B ward = color("73C7FF");
            ward.a = static_cast<unsigned char>(120 + 95 * pulse);
            drawRing(fxStageDraw, oppPortraitCenter, oppPortraitRadius + density * 4.0f,
                     density * 2.4f, ward, 48);
        }

        if (!reducedEffects && oppIncomingVisible && oppIncomingBadgeRect.size.width > 0.0f) {
            const float pulse = 0.5f + 0.5f * std::sin(fxClock * 11.0f);
            Color4B glow = oppIncomingColor;
            glow.a = static_cast<unsigned char>(85 + 110 * pulse);
            const float pad = density * (2.0f + 2.0f * pulse);
            drawRoundedOutline(
                fxStageDraw,
                Rect(oppIncomingBadgeRect.origin - Vec2(pad, pad),
                     oppIncomingBadgeRect.size + Size(2 * pad, 2 * pad)),
                oppIncomingBadgeRect.size.height * 0.5f + pad,
                density * 2.0f,
                glow);
        }

        if (interactive && oppCardRect.size.width > 0.0f) {
            const bool draggingAttackCard = !draggingCard.empty() && draggingAttack && dragMoved;
            const bool armed = !selectedCard.empty();
            if (draggingAttackCard || (armed && !reducedEffects)) {
                const bool hovered = draggingAttackCard && opponentRect.containsPoint(dragCurrent);
                const float pulse = reducedEffects ? 0.5f : (0.5f + 0.5f * std::sin(fxClock * 7.0f));
                Color4B targetRing = hovered ? color("FFFFFF") : color("FFD75E");
                targetRing.a = hovered ? 235 : static_cast<unsigned char>(115 + 95 * pulse);
                const float expand = hovered ? density * 4.0f : density * (2.0f + 2.0f * pulse);
                drawRoundedOutline(
                    fxStageDraw,
                    Rect(oppCardRect.origin - Vec2(expand, expand),
                         oppCardRect.size + Size(2 * expand, 2 * expand)),
                    density * 14.0f,
                    density * (hovered ? 3.0f : 2.2f),
                    targetRing);
            }
        }

        // 2. Party-clipped local animations: HP easing + damage trail, smooth power pips, shield rim.
        if (!reducedEffects && localHpBarRect.size.width > 0 && localMaxHp > 0) {
            const bool animatingLocalHp = std::fabs(localHpDisplay - localHpTarget) > 0.25f ||
                std::fabs(localHpTrail - localHpDisplay) > 0.25f;
            if (animatingLocalHp) {
                drawRoundedRectangle(fxPartyDraw, localHpBarRect, Color4B(24, 18, 34, 220), localHpBarRadius);
                const float trailFrac = clamp01(localHpTrail / localMaxHp);
                if (trailFrac > 0.0f) {
                    drawRoundedRectangle(
                        fxPartyDraw,
                        Rect(localHpBarRect.origin, Size(localHpBarRect.size.width * trailFrac, localHpBarRect.size.height)),
                        color("FFD75E"),
                        localHpBarRadius);
                }
                const float dispFrac = clamp01(localHpDisplay / localMaxHp);
                if (dispFrac > 0.0f) {
                    drawRoundedRectangle(
                        fxPartyDraw,
                        Rect(localHpBarRect.origin, Size(localHpBarRect.size.width * dispFrac, localHpBarRect.size.height)),
                        color("73D98C"),
                        localHpBarRadius);
                }
            }
        }

        if (!reducedEffects && localPowerActive && localPowerRect.size.width > 0.0f &&
            (std::fabs(localPowerDisplay - localPowerTarget) > 0.005 || powerPipFlash > 0.0f)) {
            if (localMaxPower > 0) {
                const float slot = (localPowerRect.size.width - localPowerGap * (localMaxPower - 1)) / localMaxPower;
                for (int i = 0; i < localMaxPower; ++i) {
                    const Rect pip(localPowerRect.getMinX() + i * (slot + localPowerGap),
                                   localPowerRect.getMinY(), slot, localPowerRect.size.height);
                    drawRectangle(fxPartyDraw, pip, Color4B(24, 18, 34, 235));
                }
            }
            drawPowerPips(fxPartyDraw, localPowerRect, localPowerDisplay, localMaxPower, localPowerColor, localPowerGap);
            if (powerPipFlash > 0.0f && localMaxPower > 0) {
                const int latestPip = std::max(0, std::min(localMaxPower - 1, prevWholePower - 1));
                const float slot = (localPowerRect.size.width - localPowerGap * (localMaxPower - 1)) / localMaxPower;
                const Rect pip(localPowerRect.getMinX() + latestPip * (slot + localPowerGap),
                               localPowerRect.getMinY(), slot, localPowerRect.size.height);
                Color4B gleam = color("FFF4C2");
                gleam.a = static_cast<unsigned char>(190 * clamp01(powerPipFlash / 0.28f));
                drawRectangle(fxPartyDraw, pip, gleam);
            }
        }

        if (!reducedEffects && localShielded && localPortraitRadius > 0.0f) {
            const float pulse = 0.5f + 0.5f * std::sin(fxClock * 4.4f);
            Color4B ward = color("FFD75E");
            ward.a = static_cast<unsigned char>(120 + 95 * pulse);
            drawRing(fxPartyDraw, localPortraitCenter, localPortraitRadius + density * 4.0f,
                     density * 2.4f, ward, 48);
        }

        // 3. Dragged card aura & aim tether (unclipped overlay).
        if (!reducedEffects && !draggingCard.empty() && dragMoved) {
            for (const auto& hit : cards) {
                if (hit.id == draggingCard) {
                    const Vec2 pos = hit.node->getPosition();
                    const bool hovered = draggingAttack && opponentRect.containsPoint(dragCurrent);
                    Color4B aura = hovered ? color("FFFFFF") : color("FFD75E");
                    aura.a = hovered ? 140 : 95;
                    const float pad = density * 5.0f;
                    drawRoundedOutline(
                        fxOverlayDraw,
                        Rect(pos.x - hit.rect.size.width * 0.5f - pad,
                             pos.y - hit.rect.size.height * 0.5f - pad,
                             hit.rect.size.width + 2 * pad,
                             hit.rect.size.height + 2 * pad),
                        density * 8.0f,
                        density * 2.5f,
                        aura);
                    if (draggingAttack && oppPortraitRadius > 0.0f) {
                        const Vec2 target = oppPortraitCenter;
                        const int dots = 5;
                        for (int d = 1; d <= dots; ++d) {
                            const float u = static_cast<float>(d) / (dots + 1);
                            const Vec2 p = pos.lerp(target, u);
                            Color4B dotInk = hovered ? color("FFD75E") : color("CCB8FF");
                            dotInk.a = static_cast<unsigned char>((hovered ? 180 : 110) * (0.4f + 0.6f * u));
                            drawCircle(fxOverlayDraw, p, density * (hovered ? 3.5f : 2.5f), dotInk);
                        }
                    }
                    break;
                }
            }
        }

        // 4. Cast anticipation & travel/trail projectiles.
        for (const auto& proj : fxProjectiles) {
            if (proj.age < proj.anticipate) {
                const float u = clamp01(proj.age / std::max(0.01f, proj.anticipate));
                Color4B charge = proj.color;
                charge.a = static_cast<unsigned char>(210 * (1.0f - u * 0.35f));
                drawCircle(fxOverlayDraw, proj.start, density * (6.0f + 10.0f * u), charge);
                Color4B core(255, 255, 255, static_cast<unsigned char>(220 * u));
                drawCircle(fxOverlayDraw, proj.start, density * 4.5f, core);
            } else {
                const float t = clamp01((proj.age - proj.anticipate) / std::max(0.01f, proj.duration));
                const float arc = std::sin(t * 3.14159265f) * density * 24.0f * (proj.fromLocal ? -1.0f : 1.0f);
                auto samplePos = [&](float u) {
                    const Vec2 linear = proj.start.lerp(proj.end, u);
                    const float curve = std::sin(u * 3.14159265f) * density * 24.0f * (proj.fromLocal ? -1.0f : 1.0f);
                    return Vec2(linear.x + curve * 0.4f, linear.y);
                };
                const Vec2 head = samplePos(t);
                (void)arc;
                for (int k = 4; k >= 1; --k) {
                    const float tu = std::max(0.0f, t - k * 0.06f);
                    const Vec2 tp = samplePos(tu);
                    Color4B trail = proj.color;
                    trail.a = static_cast<unsigned char>(160 * (5 - k) / 5.0f);
                    drawCircle(fxOverlayDraw, tp, density * (9.0f - k * 1.3f), trail);
                }
                Color4B outer = proj.color;
                outer.a = 235;
                drawCircle(fxOverlayDraw, head, density * 10.5f, outer);
                drawCircle(fxOverlayDraw, head, density * 5.0f, Color4B(255, 255, 255, 240));
            }
        }

        // 5. Impact / block / heal / shield / KO / victory bursts.
        for (const auto& burst : fxBursts) {
            const float u = clamp01(burst.age / std::max(0.01f, burst.duration));
            const float ease = easeOutCubic(u);
            if (burst.kind == 0 || burst.kind == 4) { // hit or KO
                Color4B flash = burst.color;
                flash.a = static_cast<unsigned char>((burst.kind == 4 ? 190 : 140) * (1.0f - u));
                drawCircle(fxOverlayDraw, burst.center, burst.baseRadius * (0.75f + 0.35f * ease), flash);
                Color4B ring = burst.kind == 4 ? color("FFD75E") : burst.color;
                ring.a = static_cast<unsigned char>(230 * (1.0f - u));
                drawRing(fxOverlayDraw, burst.center, burst.baseRadius * (0.7f + 0.85f * ease),
                         density * (burst.kind == 4 ? 4.5f : 3.2f) * (1.0f - 0.5f * u), ring, 40);
            } else if (burst.kind == 1 || burst.kind == 3) { // block or shield
                Color4B ward = burst.color;
                ward.a = static_cast<unsigned char>(220 * (1.0f - u));
                drawRing(fxOverlayDraw, burst.center, burst.baseRadius * (0.85f + 0.55f * ease),
                         density * 3.5f, ward, 6);
                Color4B inner = burst.color;
                inner.a = static_cast<unsigned char>(90 * (1.0f - u));
                drawCircle(fxOverlayDraw, burst.center, burst.baseRadius * 0.9f, inner);
            } else if (burst.kind == 2) { // heal
                Color4B ring = burst.color;
                ring.a = static_cast<unsigned char>(200 * (1.0f - u));
                drawRing(fxOverlayDraw, burst.center + Vec2(0.0f, density * 14.0f * ease),
                         burst.baseRadius * (0.65f + 0.45f * ease), density * 2.5f, ring, 32);
                for (int p = -1; p <= 1; ++p) {
                    const Vec2 pt = burst.center + Vec2(p * burst.baseRadius * 0.45f,
                                                        density * (8.0f + 26.0f * ease));
                    Color4B spark = burst.color;
                    spark.a = static_cast<unsigned char>(210 * (1.0f - u));
                    drawCircle(fxOverlayDraw, pt, density * 3.0f, spark);
                }
            } else if (burst.kind == 5) { // finished result shimmer
                Color4B shimmer = burst.color;
                shimmer.a = static_cast<unsigned char>(175 * (1.0f - u));
                drawRing(fxOverlayDraw, burst.center, burst.baseRadius * (0.6f + 1.1f * ease),
                         density * 3.0f * (1.0f - 0.4f * u), shimmer, 48);
            }
        }
    }

    // 6. Floating damage / heal / block / shield / KO / NO POWER pops.
    for (size_t i = 0; i < fxPops.size(); ++i) {
        const auto& pop = fxPops[i];
        Label* label = nullptr;
        if (i < static_cast<size_t>(fxPopLabels.size())) {
            label = fxPopLabels.at(static_cast<ssize_t>(i));
        } else if (fxPopLabels.size() < 12) {
            label = Label::createWithTTF("", kBoldFont, pop.fontSize);
            if (label != nullptr) {
                label->setAnchorPoint(Vec2::ANCHOR_MIDDLE);
                label->enableShadow(Color4B::BLACK, Size(0, -3));
                fxRoot->addChild(label, 20);
                fxPopLabels.pushBack(label);
            }
        }
        if (label == nullptr) continue;

        const auto& cfg = label->getTTFConfig();
        if (cfg.distanceFieldEnabled || cfg.fontFilePath != kBoldFont || std::fabs(cfg.fontSize - pop.fontSize) > 0.5f) {
            label->setTTFConfig(TTFConfig(kBoldFont, pop.fontSize, GlyphCollection::DYNAMIC));
        }
        label->setString(pop.text);
        label->setTextColor(pop.color);

        const float u = clamp01(pop.age / std::max(0.01f, pop.duration));
        float scale = 1.0f;
        float offsetY = 0.0f;
        float alpha = 1.0f;
        if (!pop.plain) {
            const float riseT = easeOutBack(std::min(1.0f, pop.age / 0.24f));
            offsetY = pop.risePx * clamp01(pop.age / 0.42f);
            scale = 0.72f + (pop.scalePeak - 0.72f) * riseT;
            if (pop.age > 0.24f) {
                const float settle = clamp01((pop.age - 0.24f) / 0.14f);
                scale = pop.scalePeak + (1.0f - pop.scalePeak) * settle;
            }
        }
        if (u > 0.68f) {
            alpha = 1.0f - clamp01((u - 0.68f) / 0.32f);
        }
        label->setPosition(pop.origin + Vec2(0.0f, offsetY));
        label->setScale(scale);
        label->setOpacity(static_cast<unsigned char>(255 * alpha));
        label->setVisible(true);
    }
    for (size_t i = fxPops.size(); i < static_cast<size_t>(fxPopLabels.size()); ++i) {
        if (auto* label = fxPopLabels.at(static_cast<ssize_t>(i))) {
            label->setVisible(false);
        }
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeRenderReplay(JNIEnv* env, jobject, jstring json) {
    ArenaShellScene::updateReplayJson(javaString(env, json));
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeClearReplay(JNIEnv*, jobject) {
    ArenaShellScene::clearReplayJson();
}

void ArenaShellScene::castTappedCard(const std::string& id, Vec2 origin) {
    lastCastCardId = id;
    lastCastOrigin = origin;
    lastCastOriginAt = std::chrono::steady_clock::now();
    selectedCard.clear();
    selectReplay(false);
    castReplay(id);
    refreshSelection();
}

void ArenaShellScene::accessibilityItems(std::vector<sceneaccess::Item>& items) {
    if (auto intro = getChildByName("launch-splash")) {
        sceneaccess::collect(intro, "splash", items);
    } else if (playerPage) {
        auto mesh = dynamic_cast<MeshPage*>(playerPage);
        sceneaccess::collect(mesh ? mesh->accessibleRoot() : playerPage, playerPage->getName(), items);
    } else {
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
            item.click = [this, id] { setSelected(id); };
            items.push_back(std::move(item));
        }
        if (interactive && !selectedCard.empty() && opponentRect.size.width > 0) {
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
