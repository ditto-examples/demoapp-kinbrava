#include "RaidMonsterSprite.h"
#include "platform/android/jni/JniHelper.h"
#include "json/document.h"
#include <algorithm>
#include <time.h>

USING_NS_CC;
namespace {
constexpr auto animator = "com/ditto/runeraid/cocos/CocosMonsterPose";
int64_t elapsedMs() {
    timespec ts{};
    clock_gettime(CLOCK_BOOTTIME, &ts);
    return ts.tv_sec * 1000LL + ts.tv_nsec / 1000000L;
}
} // namespace

RaidMonsterSprite* RaidMonsterSprite::create(int artId, Sprite* fallback) {
    const auto manifest = "animations/monster_" + std::to_string(artId) + ".json";
    auto files = FileUtils::getInstance();
    if (!files->isFileExist(manifest))
        return nullptr;
    const auto description = files->getStringFromFile(manifest);
    int actor = JniHelper::callStaticIntMethod(animator, "create", description);
    if (!actor)
        return nullptr;
    auto node = new RaidMonsterSprite;
    node->init();
    node->actor = actor;
    rapidjson::Document meta;
    meta.Parse(description.c_str());
    node->displayUnits = meta["displayUnits"].GetInt();
    const float canvas = meta["canvas"].GetInt();
    auto bounds = [canvas](const rapidjson::Value& crop) {
        return Rect(crop[0].GetInt() / canvas, 1 - (crop[1].GetInt() + crop[3].GetInt()) / canvas,
                    crop[2].GetInt() / canvas, crop[3].GetInt() / canvas);
    };
    node->poseBounds = bounds(meta["idle"]["crop"]);
    for (const auto& clip : meta["clips"].GetArray())
        node->poseBounds.merge(bounds(clip["crop"]));
    node->fallback = fallback;
    node->art = Sprite::create();
    node->art->setVisible(false);
    node->addChild(node->art);
    node->scheduleUpdate();
    node->autorelease();
    return node;
}

RaidMonsterSprite::~RaidMonsterSprite() {
    if (actor)
        JniHelper::callStaticVoidMethod(animator, "remove", actor);
    if (art) art->setTexture(static_cast<Texture2D*>(nullptr));
    // Drop the cache ownership of our sheets. Another visible monster retains its active texture.
    if (auto director = Director::getInstance()) {
        auto cache = director->getTextureCache();
        if (cache)
            for (const auto& path : requested) {
                auto texture = cache->getTextureForKey(path);
                if (texture && texture->getReferenceCount() == 1)
                    cache->removeTextureForKey(path);
            }
    }
}

void RaidMonsterSprite::observe(int ability, int left, int windup, bool frozen, int64_t received, bool useStill) {
    if (observed != received) {
        // Cocos v4 infers Java long from native long, which is only 32 bits on two Android ABIs.
        JniMethodInfo method;
        if (JniHelper::getStaticMethodInfo(method, animator, "observe", "(IIIIZJ)V")) {
            method.env->CallStaticVoidMethod(method.classID, method.methodID, actor, ability, left, windup,
                                             static_cast<jboolean>(frozen), static_cast<jlong>(received));
            method.env->DeleteLocalRef(method.classID);
        }
        observed = received;
        // Idle blinks and releases already have a deadline. An ordinary idle snapshot needn't wake them.
        if (!useStill && (ability || lastAbility))
            nextFrame = 0;
        lastAbility = ability;
    }
    if (still != useStill) {
        still = useStill;
        nextFrame = 0;
    }
    fit();
}

void RaidMonsterSprite::fit() {
    float side = std::min(getContentSize().width, getContentSize().height);
    float scale = side / canvas;
    art->setScale(scale);
    art->setPosition(Vec2((getContentSize().width - side) / 2 + (crop.origin.x + crop.size.width / 2) * scale,
                          side - (crop.origin.y + crop.size.height / 2) * scale));
}

void RaidMonsterSprite::update(float) {
    const int64_t now = elapsedMs();
    bool changed = now >= nextFrame;
    if (changed) {
        const auto json = JniHelper::callStaticStringMethod(animator, "frame", actor, still);
        rapidjson::Document frame;
        frame.Parse(json.c_str());
        if (!frame.IsObject())
            return;
        nextFrame = now + frame["wait"].GetInt();
        sheet = frame["sheet"].GetString();
        cell = Rect(frame["x"].GetInt(), frame["y"].GetInt(), frame["w"].GetInt(), frame["h"].GetInt());
        crop = Rect(frame["left"].GetInt(), frame["top"].GetInt(), cell.size.width, cell.size.height);
        canvas = frame["canvas"].GetInt();
    } else if (art->isVisible() || sheet.empty())
        return;
    auto cache = Director::getInstance()->getTextureCache();
    const bool firstUse = requested.insert(sheet).second;
    if (auto texture = cache->getTextureForKey(sheet)) {
        if (art->getTexture() != texture) {
            texture->setAliasTexParameters();
            art->setTexture(texture);
        }
        art->setTextureRect(cell);
        fit();
        art->setVisible(true);
        if (fallback)
            fallback->setVisible(false);
    } else {
        if (firstUse)
            cache->addImageAsync(sheet, [](Texture2D*) {});
        art->setVisible(false);
        if (fallback)
            fallback->setVisible(true);
    }
}
