#pragma once

#include "cocos2d.h"
#include "json/document.h"

// Right-align the same 60 one-second samples and 100 ms guide as SwiftUI's RttSparkline.
inline void drawRttGraph(cocos2d::DrawNode* ink, const rapidjson::Value& samples, float width, float height,
                         cocos2d::Color4F trace, cocos2d::Color4F guideColor) {
    using cocos2d::Vec2;
    int peak = 100;
    for (const auto& sample : samples.GetArray())
        peak = std::max(peak, sample.GetInt());
    const float guide = height * 100 / peak;
    for (float x = 0; x < width; x += 6)
        ink->drawLine(Vec2(x, guide), Vec2(std::min(x + 3, width), guide), guideColor);
    Vec2 previous;
    for (unsigned i = 0; i < samples.Size(); ++i) {
        Vec2 point((60.f - samples.Size() + i) * width / 59, height * samples[i].GetInt() / peak);
        if (i) ink->drawLine(previous, point, trace);
        previous = point;
    }
}
