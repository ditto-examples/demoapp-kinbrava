#pragma once

#include "cocos2d.h"
#include <algorithm>
#include <cmath>

inline void roundedPanel(cocos2d::DrawNode* ink, const cocos2d::Rect& rect, float radius, cocos2d::Color4F fill,
                         cocos2d::Color4F border, float borderWidth = 1) {
    using cocos2d::Vec2;
    Vec2 outline[20];
    radius = std::min(radius, std::min(rect.size.width, rect.size.height) / 2);
    const Vec2 centers[] = {{rect.getMaxX() - radius, rect.getMaxY() - radius},
                            {rect.getMinX() + radius, rect.getMaxY() - radius},
                            {rect.getMinX() + radius, rect.getMinY() + radius},
                            {rect.getMaxX() - radius, rect.getMinY() + radius}};
    for (int corner = 0; corner < 4; ++corner)
        for (int i = 0; i < 5; ++i) {
            const float angle = (corner + i / 4.f) * 1.5707963f;
            outline[corner * 5 + i] =
                centers[corner] + Vec2(std::cos(angle) * radius, std::sin(angle) * radius);
        }
    ink->drawPolygon(outline, 20, fill, borderWidth, border);
}
