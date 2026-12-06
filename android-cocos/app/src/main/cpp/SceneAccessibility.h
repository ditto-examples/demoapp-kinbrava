#pragma once
#include "cocos2d.h"
#include <functional>
#include <string>
#include <vector>

namespace sceneaccess {
using Action = std::function<void()>;
/** A TalkBack custom action (Decision 7): its spoken [label], from Kotlin's shared words, and what it does. */
struct CustomAction {
    std::string label;
    Action run;
};
struct Item {
    std::string key, label;
    cocos2d::Rect bounds;
    Action click, hold, forward, backward;
    bool enabled = true, selected = false;
    bool button = false;
    /** A polite live region: TalkBack announces the label when it appears or changes (Decision 7). */
    bool live = false;
    /** TalkBack's Actions menu on this item, in order. An item with actions also speaks for the text inside it. */
    std::vector<CustomAction> actions;
};

void control(cocos2d::Node* node, const std::string& key, const std::string& label, Action click,
             bool enabled = true, bool selected = false, Action hold = {},
             cocos2d::Rect localBounds = cocos2d::Rect::ZERO);
void describe(cocos2d::Node* node, const std::string& label);
/** Marks [node] (usually a Label) as a polite live region read as [label]; [key] keeps it the same view across rebuilds. */
void live(cocos2d::Node* node, const std::string& key, const std::string& label);
void collect(cocos2d::Node* node, const std::string& route, std::vector<Item>& items);
} // namespace sceneaccess
