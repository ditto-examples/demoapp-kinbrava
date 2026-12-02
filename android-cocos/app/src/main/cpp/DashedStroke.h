#pragma once

#include "cocos2d.h"
#include <algorithm>

// Carry the dash phase over each segment so the pattern follows the path.
class DashedStroke {
  public:
    DashedStroke(cocos2d::DrawNode* ink, const std::vector<float>& pattern, cocos2d::Color4F color, float radius)
        : ink(ink), pattern(pattern), color(color), radius(radius), remaining(pattern.front()) {}
    void segment(cocos2d::Vec2 a, cocos2d::Vec2 b) {
        const float length = a.distance(b);
        if (length < .001f)
            return;
        const cocos2d::Vec2 dir = (b - a) / length;
        float travelled = 0;
        while (travelled < length) {
            const float step = std::min(remaining, length - travelled);
            const cocos2d::Vec2 start = a + dir * travelled;
            travelled += step;
            if (index % 2 == 0)
                ink->drawSegment(start, a + dir * travelled, radius, color);
            remaining -= step;
            if (remaining < .001f) {
                index = (index + 1) % pattern.size();
                remaining = pattern[index];
            }
        }
    }

  private:
    cocos2d::DrawNode* ink;
    const std::vector<float>& pattern;
    cocos2d::Color4F color;
    float radius, remaining;
    size_t index = 0;
};
