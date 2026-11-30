#pragma once
#include "cocos2d.h"
#include "json/document.h"

namespace player {
cocos2d::Node* makePage(const rapidjson::Document& snapshot, float scrollOffset = 0);
float scrollOffset(cocos2d::Node* page);
} // namespace player
