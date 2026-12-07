#include "SceneAccessibility.h"
#include "AppDelegate.h"
#include "ArenaShellScene.h"
#include "ui/CocosGUI.h"
#include "json/stringbuffer.h"
#include "json/writer.h"
#include <jni.h>
#include <algorithm>
#include <cmath>

USING_NS_CC;
namespace sceneaccess {
namespace {
struct Control : Ref {
    Item item;
};

Rect intersect(Rect a, Rect b) {
    const float x = std::max(a.getMinX(), b.getMinX()), y = std::max(a.getMinY(), b.getMinY());
    return Rect(x, y, std::max(0.f, std::min(a.getMaxX(), b.getMaxX()) - x),
                std::max(0.f, std::min(a.getMaxY(), b.getMaxY()) - y));
}

Rect world(Node* n, Rect local) {
    return RectApplyAffineTransform(local, n->getNodeToWorldAffineTransform());
}

void visit(Node* node, const std::string& route, const std::string& path, Rect clip, std::vector<Item>& out) {
    if (!node->isVisible() || !node->getDisplayedOpacity())
        return;
    auto data = dynamic_cast<Control*>(node->getUserObject());
    auto scroll = dynamic_cast<ui::ScrollView*>(node);
    auto layout = dynamic_cast<ui::Layout*>(node);
    const Rect local(Vec2::ZERO, node->getContentSize());
    if (scroll || (layout && layout->isClippingEnabled()))
        clip = intersect(clip, world(node, local));
    if (clip.size.width <= 0 || clip.size.height <= 0)
        return;
    if (data) {
        Item item = data->item;
        item.key = route + "/" + item.key;
        item.bounds = intersect(world(node, item.bounds.equals(Rect::ZERO) ? local : item.bounds), clip);
        if (item.bounds.size.width >= 1 && item.bounds.size.height >= 1 && !item.label.empty())
            out.push_back(std::move(item));
        return;
    }
    if (auto label = dynamic_cast<Label*>(node)) {
        const auto& value = label->getString();
        Rect bounds = intersect(world(node, local), clip);
        if (!value.empty() && bounds.size.width >= 1 && bounds.size.height >= 1) {
            Item item;
            item.key = route + "/text/" + path;
            item.label = value;
            item.bounds = bounds;
            out.push_back(std::move(item));
        }
        return;
    }
    if (scroll) {
        const auto view = scroll->getContentSize(), inner = scroll->getInnerContainerSize();
        const bool horizontal = scroll->getDirection() == ui::ScrollView::Direction::HORIZONTAL;
        const auto pos = scroll->getInnerContainerPosition();
        const float extent = horizontal ? inner.width - view.width : inner.height - view.height;
        const float offset = horizontal ? -pos.x : extent + pos.y;
        if (extent > 1) {
            Item item;
            item.key = route + "/scroll/" + path;
            item.label = horizontal ? "Scroll horizontally" : "Scroll vertically";
            item.bounds = clip;
            auto move = [=](float sign) {
                const float step = (horizontal ? view.width : view.height) * .8f;
                const float target = std::max(0.f, std::min(extent, offset + sign * step));
                scroll->stopAutoScroll();
                scroll->setInnerContainerPosition(horizontal ? Vec2(-target, pos.y)
                                                             : Vec2(pos.x, target - extent));
            };
            if (offset < extent - 1)
                item.forward = [move] { move(1); };
            if (offset > 1)
                item.backward = [move] { move(-1); };
            out.push_back(std::move(item));
        }
    }
    // A cached texture displays one sprite. Its source labels are in offscreen pixel
    // coordinates; the owning card publishes the combined description and hit target.
    auto texture = dynamic_cast<RenderTexture*>(node);
    if (texture && !texture->isAutoDraw())
        return;
    unsigned index = 0;
    for (auto child : node->getChildren())
        visit(child, route, path + "." + std::to_string(index++), clip, out);
}
} // namespace

void control(Node* node, const std::string& key, const std::string& label, Action click, bool enabled,
             bool selected, Action hold, Rect bounds) {
    auto data = dynamic_cast<Control*>(node->getUserObject());
    if (!data) {
        data = new Control;
        node->setUserObject(data);
        data->release();
    }
    auto& item = data->item;
    item.key = key;
    item.label = label;
    item.click = std::move(click);
    item.hold = std::move(hold);
    item.button = bool(item.click) || bool(item.hold);
    item.enabled = enabled;
    item.selected = selected;
    item.bounds = bounds;
    item.live = false;
    item.actions.clear();
}

void describe(Node* node, const std::string& label) {
    if (auto data = dynamic_cast<Control*>(node->getUserObject()))
        data->item.label = label;
}

void live(Node* node, const std::string& key, const std::string& label) {
    if (!node) return;
    control(node, key, label, {});
    if (auto data = dynamic_cast<Control*>(node->getUserObject())) data->item.live = true;
}

void collect(Node* node, const std::string& route, std::vector<Item>& items) {
    if (node)
        visit(node, route, "0", Rect(Vec2::ZERO, Director::getInstance()->getVisibleSize()), items);
}
} // namespace sceneaccess

namespace {
std::vector<sceneaccess::Item> current() {
    std::vector<sceneaccess::Item> out;
    if (!isCocosDirectorReady())
        return out;
    auto scene = dynamic_cast<ArenaShellScene*>(Director::getInstance()->getRunningScene());
    if (scene)
        scene->accessibilityItems(out);
    // Some renderers paint a title and hint as siblings underneath a transparent hit target.
    // Expose the button with its full description once, including when it is disabled.
    // A hero card with TalkBack actions (2v2) speaks for its own name and HP the same way.
    std::vector<Rect> buttons;
    for (const auto& item : out)
        if (item.button || !item.actions.empty())
            buttons.push_back(item.bounds);
    out.erase(std::remove_if(out.begin(), out.end(),
                             [&](const sceneaccess::Item& item) {
                                 if (item.button || item.forward || item.backward || item.live ||
                                     !item.actions.empty())
                                     return false;
                                 return std::any_of(buttons.begin(), buttons.end(), [&](const Rect& button) {
                                     return button.containsPoint(item.bounds.origin) &&
                                            button.containsPoint(
                                                Vec2(item.bounds.getMaxX(), item.bounds.getMaxY()));
                                 });
                             }),
              out.end());
    return out;
}
} // namespace

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ditto_runeraid_cocos_SceneAccessibility_nativeSnapshot(JNIEnv* env, jobject) {
    auto items = current();
    rapidjson::StringBuffer buffer;
    rapidjson::Writer<rapidjson::StringBuffer> json(buffer);
    const float height = isCocosDirectorReady() ? Director::getInstance()->getVisibleSize().height : 0;
    json.StartArray();
    for (const auto& item : items) {
        json.StartArray();
        json.String(item.key.c_str());
        json.String(item.label.c_str());
        json.Int(int(std::floor(item.bounds.getMinX())));
        json.Int(int(std::floor(height - item.bounds.getMaxY())));
        json.Int(int(std::ceil(item.bounds.getMaxX())));
        json.Int(int(std::ceil(height - item.bounds.getMinY())));
        json.Int((item.click ? 1 : 0) | (item.hold ? 2 : 0) | (item.forward ? 4 : 0) |
                 (item.backward ? 8 : 0) | (item.enabled ? 16 : 0) | (item.selected ? 32 : 0) |
                 (item.button ? 64 : 0) | (item.live ? 128 : 0) | (item.actions.empty() ? 0 : 256));
        if (!item.actions.empty()) {
            json.StartArray();
            for (const auto& action : item.actions)
                json.String(action.label.c_str());
            json.EndArray();
        }
        json.EndArray();
    }
    json.EndArray();
    auto bytes = env->NewByteArray(buffer.GetSize());
    if (bytes)
        env->SetByteArrayRegion(bytes, 0, buffer.GetSize(),
                                reinterpret_cast<const jbyte*>(buffer.GetString()));
    return bytes;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_SceneAccessibility_nativeAct(JNIEnv* env, jobject, jbyteArray id, jint action) {
    std::string key(env->GetArrayLength(id), '\0');
    if (key.empty())
        return;
    env->GetByteArrayRegion(id, 0, key.size(), reinterpret_cast<jbyte*>(&key[0]));
    for (const auto& item : current()) {
        if (!item.enabled || item.key != key)
            continue;
        const auto& run = action == 1   ? item.click
                          : action == 2 ? item.hold
                          : action == 4 ? item.forward
                                        : item.backward;
        if (run)
            run();
        return;
    }
}

// A TalkBack custom action, by its words: the list TalkBack showed may be older than the scene (the hand changed), so
// the action runs only when the item still offers those exact words; otherwise nothing happens (like a refused drop).
extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_SceneAccessibility_nativeCustomAction(JNIEnv* env, jobject, jbyteArray id, jbyteArray label) {
    auto read = [env](jbyteArray bytes) {
        std::string out(env->GetArrayLength(bytes), '\0');
        if (!out.empty()) env->GetByteArrayRegion(bytes, 0, out.size(), reinterpret_cast<jbyte*>(&out[0]));
        return out;
    };
    const std::string key = read(id), words = read(label);
    if (key.empty() || words.empty())
        return;
    for (const auto& item : current()) {
        if (!item.enabled || item.key != key)
            continue;
        for (const auto& action : item.actions)
            if (action.label == words && action.run) {
                action.run();
                return;
            }
        return;
    }
}
