#pragma once
#include "cocos2d.h"
#include <functional>
#include <string>
#include <vector>

namespace sceneaccess {
using Action = std::function<void()>;
struct Item {
    std::string key, label;
    cocos2d::Rect bounds;
    Action click, hold, forward, backward;
    bool enabled = true, selected = false;
    bool button = false;
};

void control(cocos2d::Node* node, const std::string& key, const std::string& label, Action click,
             bool enabled = true, bool selected = false, Action hold = {},
             cocos2d::Rect localBounds = cocos2d::Rect::ZERO);
void describe(cocos2d::Node* node, const std::string& label);
void collect(cocos2d::Node* node, const std::string& route, std::vector<Item>& items);
} // namespace sceneaccess
