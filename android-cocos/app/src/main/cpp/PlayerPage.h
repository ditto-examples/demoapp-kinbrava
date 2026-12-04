#pragma once
#include "cocos2d.h"
#include "json/document.h"
#include "ui/UIButton.h"
#include "ui/UILayout.h"

namespace player {
cocos2d::ui::Layout* settingsContent(const rapidjson::Document& data, float width, float font, float density);
cocos2d::ui::Button* brandTarget(std::function<void()> tap);
cocos2d::Node* makePage(const rapidjson::Document& snapshot, cocos2d::Node* previous);
float scrollOffset(cocos2d::Node* page);
cocos2d::Node* arenaPrize(const rapidjson::Value& prize, cocos2d::Size viewport, float density, float font,
                         bool compact, float offset);
} // namespace player
