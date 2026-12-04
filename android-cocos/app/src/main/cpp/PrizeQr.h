#pragma once

#include "cocos2d.h"
#include "json/document.h"
#include <cmath>

// Keep the four-module quiet zone and whole device pixels per module for phone cameras.
inline float drawPrizeQr(cocos2d::DrawNode* ink, const rapidjson::Value& rows,
                         cocos2d::Vec2 center, float available, float density) {
    using namespace cocos2d;
    const int count = static_cast<int>(rows.Size());
    const float unit = std::max(1.f, std::floor(available * density / (count + 8))) / density;
    const float size = (count + 8) * unit;
    const Vec2 origin = center - Vec2(size / 2, size / 2);
    ink->drawSolidRect(origin, origin + Vec2(size, size), Color4F::WHITE);
    for (int y = 0; y < count; ++y) {
        for (int x = 0; x < count; ++x) {
            if (rows[y].GetString()[x] == '1') {
                Vec2 at = origin + Vec2((x + 4) * unit, (count + 3 - y) * unit);
                ink->drawSolidRect(at, at + Vec2(unit, unit), Color4F::BLACK);
            }
        }
    }
    return size;
}
