#pragma once

#include "cocos2d.h"
#include <algorithm>
#include <cmath>
#include <vector>

// Anti-aliased shapes for a DrawNode. Cocos2d-x 4's DrawNode shader has no edge smoothing
// (its smoothstep is commented out) and drawCircle / drawQuadBezier are one-pixel GL lines,
// so on a 2-3x screen every curve stair-steps. SmoothInk gives each edge a fringe one physical
// pixel wide whose alpha falls to zero; the GPU interpolates vertex colours, so the edge is
// smooth at any density. Colours are premultiplied, matching DrawNode's premultiplied blend.
class SmoothInk : public cocos2d::DrawNode {
  public:
    static SmoothInk* create() {
        auto ink = new (std::nothrow) SmoothInk();
        if (ink && ink->init()) {
            ink->autorelease();
            return ink;
        }
        delete ink;
        return nullptr;
    }

    // One physical pixel in this node's units (1 / (density × every scale above it)).
    void setPixel(float pixel) {
        px = std::max(1e-4f, pixel);
    }
    float pixel() const {
        return px;
    }

    // Convex polygon, counter-clockwise or clockwise; with `center`, any polygon every edge of
    // which that point can see (a star drawn from its middle).
    void fill(const std::vector<cocos2d::Vec2>& v, cocos2d::Color4F color, const cocos2d::Vec2* center = nullptr) {
        const int n = static_cast<int>(v.size());
        if (n < 3 || color.a <= 0)
            return;
        const float sign = signedArea(v) < 0 ? -1.f : 1.f;
        std::vector<cocos2d::Vec2> offsets(n);
        for (int i = 0; i < n; ++i)
            offsets[i] = miter(v[(i - 1 + n) % n], v[i], v[(i + 1) % n]) * sign;
        const cocos2d::Color4B solid = premultiplied(color), clear(0, 0, 0, 0);
        const float h = px / 2;
        if (center)
            for (int i = 0; i < n; ++i)
                tri(*center, solid, v[i] - offsets[i] * h, solid, v[(i + 1) % n] - offsets[(i + 1) % n] * h, solid);
        else
            for (int i = 1; i < n - 1; ++i)
                tri(v[0] - offsets[0] * h, solid, v[i] - offsets[i] * h, solid, v[i + 1] - offsets[i + 1] * h,
                    solid);
        for (int i = 0; i < n; ++i) {
            const int j = (i + 1) % n;
            quad(v[i] - offsets[i] * h, v[j] - offsets[j] * h, v[j] + offsets[j] * h, v[i] + offsets[i] * h, solid,
                 solid, clear, clear);
        }
        flush();
    }

    // A polyline `width` wide. Thinner than a pixel, it fades instead of breaking up.
    void stroke(const std::vector<cocos2d::Vec2>& v, bool closed, float width, cocos2d::Color4F color,
                bool round = false) {
        const int n = static_cast<int>(v.size());
        if (n < 2 || color.a <= 0)
            return;
        if (round && !closed && width >= px) {
            capsule(v, width, color);
            return;
        }
        if (width < px) {
            color.a *= width / px;
            width = px;
        }
        const float core = (width - px) / 2, edge = (width + px) / 2;
        std::vector<cocos2d::Vec2> offsets(n);
        for (int i = 0; i < n; ++i) {
            if (closed)
                offsets[i] = miter(v[(i - 1 + n) % n], v[i], v[(i + 1) % n]);
            else if (i == 0)
                offsets[i] = normal(v[0], v[1]);
            else if (i == n - 1)
                offsets[i] = normal(v[n - 2], v[n - 1]);
            else
                offsets[i] = miter(v[i - 1], v[i], v[i + 1]);
        }
        const cocos2d::Color4B solid = premultiplied(color), clear(0, 0, 0, 0);
        const int segments = closed ? n : n - 1;
        for (int i = 0; i < segments; ++i) {
            const int j = (i + 1) % n;
            const cocos2d::Vec2 a = v[i], b = v[j], oa = offsets[i], ob = offsets[j];
            quad(a + oa * core, b + ob * core, b - ob * core, a - oa * core, solid, solid, solid, solid);
            quad(a + oa * core, b + ob * core, b + ob * edge, a + oa * edge, solid, solid, clear, clear);
            quad(a - oa * core, b - ob * core, b - ob * edge, a - oa * edge, solid, solid, clear, clear);
        }
        if (!closed) {
            cap(v[0], v[0] - (v[1] - v[0]).getNormalized() * px, offsets[0], core, edge, solid);
            cap(v[n - 1], v[n - 1] + (v[n - 1] - v[n - 2]).getNormalized() * px, offsets[n - 1], core, edge, solid);
        }
        flush();
    }

    // A dashed polyline: `pattern` alternates on and off lengths, carried across points. An empty
    // pattern is a solid line; with round caps a 0-long dash is a dot (as in Core Graphics).
    void dashed(const std::vector<cocos2d::Vec2>& v, const std::vector<float>& pattern, float width,
                cocos2d::Color4F color, bool round = false) {
        if (v.size() < 2)
            return;
        if (pattern.empty()) {
            // The capsule fill fans from one middle point, so it only suits short, nearly straight
            // runs; a whole curved link is stroked, its square ends hidden under the nodes.
            stroke(v, false, width, color);
            if (round) {
                disc(v.front(), width / 2, color);
                disc(v.back(), width / 2, color);
            }
            return;
        }
        auto draw = [&](const std::vector<cocos2d::Vec2>& run) {
            if (run.size() < 2)
                return;
            float length = 0;
            for (size_t i = 1; i < run.size(); ++i)
                length += run[i - 1].distance(run[i]);
            if (length < width * .05f) {
                if (round)
                    disc(run.front(), width / 2, color);
            } else
                stroke(run, false, width, color, round);
        };
        size_t index = 0;
        float remaining = pattern.front();
        std::vector<cocos2d::Vec2> run{v.front()};
        for (size_t i = 1; i < v.size(); ++i) {
            const cocos2d::Vec2 a = v[i - 1], b = v[i];
            const float length = a.distance(b);
            float travelled = 0;
            while (length > 1e-4f && travelled < length) {
                const float step = std::min(remaining, length - travelled);
                travelled += step;
                remaining -= step;
                const cocos2d::Vec2 at = a + (b - a) * (travelled / length);
                if (index % 2 == 0)
                    run.push_back(at);
                if (remaining < 1e-3f) {
                    if (index % 2 == 0)
                        draw(run);
                    index = (index + 1) % pattern.size();
                    remaining = std::max(1e-3f, pattern[index]);
                    run.assign(1, at);
                }
            }
        }
        if (index % 2 == 0)
            draw(run);
    }

    void line(cocos2d::Vec2 a, cocos2d::Vec2 b, float width, cocos2d::Color4F color) {
        stroke({a, b}, false, width, color);
    }

    // Points of an arc, fine enough that no facet is visible at this pixel size.
    std::vector<cocos2d::Vec2> arc(cocos2d::Vec2 center, float radius, float from, float to) const {
        const float rp = std::max(1.f, radius / px);
        const float step = std::max(.05f, 2 * std::acos(std::max(-1.f, 1 - .2f / rp)));
        const int count = std::max(2, static_cast<int>(std::ceil(std::abs(to - from) / step)));
        std::vector<cocos2d::Vec2> points;
        points.reserve(count + 1);
        for (int i = 0; i <= count; ++i) {
            const float a = from + (to - from) * i / count;
            points.emplace_back(center.x + radius * std::cos(a), center.y + radius * std::sin(a));
        }
        return points;
    }

    void disc(cocos2d::Vec2 center, float radius, cocos2d::Color4F color) {
        auto points = arc(center, radius, 0, 6.2831853f);
        points.pop_back();
        fill(points, color);
    }

    void ring(cocos2d::Vec2 center, float radius, float width, cocos2d::Color4F color) {
        auto points = arc(center, radius, 0, 6.2831853f);
        points.pop_back();
        stroke(points, true, width, color);
    }

    std::vector<cocos2d::Vec2> roundedRect(const cocos2d::Rect& r, float radius) const {
        radius = std::max(0.f, std::min(radius, std::min(r.size.width, r.size.height) / 2));
        if (radius < px)
            return {r.origin, {r.getMaxX(), r.getMinY()}, {r.getMaxX(), r.getMaxY()}, {r.getMinX(), r.getMaxY()}};
        const cocos2d::Vec2 centers[] = {{r.getMaxX() - radius, r.getMinY() + radius},
                                         {r.getMaxX() - radius, r.getMaxY() - radius},
                                         {r.getMinX() + radius, r.getMaxY() - radius},
                                         {r.getMinX() + radius, r.getMinY() + radius}};
        std::vector<cocos2d::Vec2> outline;
        for (int corner = 0; corner < 4; ++corner) {
            const float start = (corner - 1) * 1.5707963f;
            for (const auto& point : arc(centers[corner], radius, start, start + 1.5707963f))
                if (outline.empty() || outline.back().distance(point) > px * .05f)
                    outline.push_back(point);
        }
        if (outline.size() > 3 && outline.back().distance(outline.front()) <= px * .05f)
            outline.pop_back();
        return outline;
    }

    // Fill plus a border centred on the edge, like roundedPanel's drawPolygon border.
    void panel(const cocos2d::Rect& r, float radius, cocos2d::Color4F fillColor, cocos2d::Color4F border,
               float borderWidth = 1) {
        fill(roundedRect(r, radius), fillColor);
        if (borderWidth > 0 && border.a > 0 && !(border == fillColor))
            stroke(roundedRect(r, radius), true, borderWidth * 2, border);
        else if (borderWidth > 0 && border.a > 0) {
            const cocos2d::Rect outer(r.origin.x - borderWidth, r.origin.y - borderWidth,
                                      r.size.width + 2 * borderWidth, r.size.height + 2 * borderWidth);
            fill(roundedRect(outer, radius + borderWidth), fillColor);
        }
    }

  private:
    float px = 1;
    std::vector<cocos2d::V2F_C4B_T2F> pending;

    static cocos2d::Color4B premultiplied(cocos2d::Color4F c) {
        return cocos2d::Color4B(cocos2d::Color4F(c.r * c.a, c.g * c.a, c.b * c.a, c.a));
    }
    static float signedArea(const std::vector<cocos2d::Vec2>& v) {
        float sum = 0;
        for (size_t i = 0; i < v.size(); ++i) {
            const auto& a = v[i];
            const auto& b = v[(i + 1) % v.size()];
            sum += a.x * b.y - b.x * a.y;
        }
        return sum;
    }
    // Unit normal on the right of a→b (outward for a counter-clockwise outline).
    static cocos2d::Vec2 normal(cocos2d::Vec2 a, cocos2d::Vec2 b) {
        const cocos2d::Vec2 d = (b - a).getNormalized();
        return cocos2d::Vec2(d.y, -d.x);
    }
    // Offset of unit perpendicular distance from both edges at the corner b, capped at 3.
    static cocos2d::Vec2 miter(cocos2d::Vec2 a, cocos2d::Vec2 b, cocos2d::Vec2 c) {
        cocos2d::Vec2 n1 = normal(a, b), n2 = normal(b, c);
        if (a.equals(b))
            n1 = n2;
        if (b.equals(c))
            n2 = n1;
        cocos2d::Vec2 m = n1 + n2;
        const float len = m.length();
        if (len < 1e-4f)
            return n1;
        m = m / len;
        const float cosHalf = std::max(1.f / 3, m.dot(n1));
        return m / cosHalf;
    }
    void tri(cocos2d::Vec2 a, cocos2d::Color4B ca, cocos2d::Vec2 b, cocos2d::Color4B cb, cocos2d::Vec2 c,
             cocos2d::Color4B cc) {
        const cocos2d::Tex2F zero(0, 0);
        pending.push_back({a, ca, zero});
        pending.push_back({b, cb, zero});
        pending.push_back({c, cc, zero});
    }
    void quad(cocos2d::Vec2 a, cocos2d::Vec2 b, cocos2d::Vec2 c, cocos2d::Vec2 d, cocos2d::Color4B ca,
              cocos2d::Color4B cb, cocos2d::Color4B cc, cocos2d::Color4B cd) {
        tri(a, ca, b, cb, c, cc);
        tri(a, ca, c, cc, d, cd);
    }
    // An open polyline with round ends, filled as one outline from its middle point.
    void capsule(const std::vector<cocos2d::Vec2>& v, float width, cocos2d::Color4F color) {
        const int n = static_cast<int>(v.size());
        const float hw = width / 2;
        std::vector<cocos2d::Vec2> side(n);
        for (int i = 0; i < n; ++i)
            side[i] = i == 0 ? normal(v[0], v[1]) : i == n - 1 ? normal(v[n - 2], v[n - 1]) : miter(v[i - 1], v[i], v[i + 1]);
        std::vector<cocos2d::Vec2> outline;
        for (int i = 0; i < n; ++i)
            outline.push_back(v[i] + side[i] * hw);
        auto turn = [&](cocos2d::Vec2 at, cocos2d::Vec2 from) {
            const float start = std::atan2(from.y, from.x);
            auto points = arc(at, hw, start, start + 3.1415927f);
            outline.insert(outline.end(), points.begin() + 1, points.end() - 1);
        };
        turn(v[n - 1], side[n - 1]);
        for (int i = n - 1; i >= 0; --i)
            outline.push_back(v[i] - side[i] * hw);
        turn(v[0], -side[0]);
        cocos2d::Vec2 middle = v[n / 2];
        if (n == 2)
            middle = (v[0] + v[1]) / 2;
        fill(outline, color, &middle);
    }
    void cap(cocos2d::Vec2 end, cocos2d::Vec2 out, cocos2d::Vec2 n, float core, float edge, cocos2d::Color4B solid) {
        const cocos2d::Color4B clear(0, 0, 0, 0);
        quad(end + n * core, end - n * core, out - n * core, out + n * core, solid, solid, clear, clear);
        quad(end + n * core, end + n * edge, out + n * core, out + n * core, solid, clear, clear, clear);
        quad(end - n * core, end - n * edge, out - n * core, out - n * core, solid, clear, clear, clear);
    }
    void flush() {
        if (pending.empty())
            return;
        const int count = static_cast<int>(pending.size());
        ensureCapacity(count);
        std::copy(pending.begin(), pending.end(), _buffer + _bufferCount);
        _customCommand.updateVertexBuffer(_buffer + _bufferCount, _bufferCount * sizeof(cocos2d::V2F_C4B_T2F),
                                          count * sizeof(cocos2d::V2F_C4B_T2F));
        _bufferCount += count;
        _customCommand.setVertexDrawInfo(0, _bufferCount);
        _dirty = true;
        pending.clear();
    }
};
