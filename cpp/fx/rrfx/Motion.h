#pragma once
#include <algorithm>
#include <cmath>

namespace rrfx {
// The effects level: Reduced is the system's Reduce Motion (Apple) or Game Mode's rule (Android).
enum class Level { Full, Reduced };

// SwiftUI .easeOut is the cubic timing curve (0,0), (.58,1).
inline float easeOut(float time) {
    if (time <= 0 || time >= 1)
        return time <= 0 ? 0.f : 1.f;
    float low = 0, high = 1;
    for (int i = 0; i < 12; ++i) {
        const float t = (low + high) * .5f;
        const float x = t * t * (1.74f - .74f * t);
        if (x < time)
            low = t;
        else
            high = t;
    }
    const float t = (low + high) * .5f;
    return t * t * (3 - 2 * t);
}

// Unit step response of SwiftUI Spring(duration:bounce:) at zero initial velocity.
inline float spring(float seconds, float duration, float bounce) {
    const float t = 6.283185307f * std::max(0.f, seconds) / duration;
    const float damping = 1 - bounce;
    if (bounce == 0)
        return 1 - (1 + t) * std::exp(-t);
    const float frequency = std::sqrt(1 - damping * damping);
    return 1 -
           std::exp(-damping * t) * (std::cos(frequency * t) + damping / frequency * std::sin(frequency * t));
}

constexpr float liftSeconds = .15f, healthSeconds = .2f, handSeconds = .2f;
constexpr float liftPoints = 14.f, liftScale = .06f;
constexpr float returnPeriod = .2f, returnSettled = .3f;

// A repeated game snapshot must not restart the animation toward the same value.
struct Tween {
    float start = 0, end = 0, elapsed = 0, duration = 0;
    bool running() const { return elapsed < duration; }
    float value() const { return running() ? start + (end - start) * easeOut(elapsed / duration) : end; }
    void target(float next, float seconds) {
        if (seconds == 0) {
            start = end = next;
            elapsed = duration = 0;
        } else if (end != next) {
            start = value();
            end = next;
            elapsed = 0;
            duration = seconds;
        }
    }
    void advance(float dt) { elapsed = std::min(duration, elapsed + dt); }
};

inline float clamp01(float v) {
    return std::max(0.0f, std::min(1.0f, v));
}

inline float easeOutCubic(float t) {
    const float u = 1.0f - clamp01(t);
    return 1.0f - u * u * u;
}

inline float easeOutBack(float t) {
    const float u = clamp01(t) - 1.0f;
    const float c1 = 1.70158f;
    const float c3 = c1 + 1.0f;
    return 1.0f + c3 * u * u * u + c1 * u * u;
}
} // namespace rrfx
