// Pixel-space animation for art/menu/menu.png. All coordinates refer to the original
// illustration, before aspect fill. Keep the moon, masonry and silhouettes stationary.
#include "rrfx.h"
#include <algorithm>
#include <cmath>
#include <cstring>

namespace {
constexpr int width = RRFX_MENU_WIDTH, height = RRFX_MENU_HEIGHT;
constexpr double tau = 6.283185307179586;
struct Pixel {
    uint8_t r, g, b, a = 255;
};
static_assert(sizeof(Pixel) == 4);
constexpr Pixel gold{255, 196, 91}, pearl{255, 247, 209}, ink{9, 8, 19};

Pixel mix(Pixel a, Pixel b, double t) {
    auto channel = [t](int x, int y) { return uint8_t(x + (y - x) * t + .5); };
    return {channel(a.r, b.r), channel(a.g, b.g), channel(a.b, b.b)};
}

struct Castle {
    const Pixel* art;
    Pixel* frame;
    double time;
    Pixel& at(int x, int y) { return frame[y * width + x]; }

    void light(int x, int y, int radius, Pixel color, double power) {
        for (int j = std::max(0, y - radius); j <= std::min(height - 1, y + radius); ++j) {
            for (int i = std::max(0, x - radius); i <= std::min(width - 1, x + radius); ++i) {
                double f = 1.0 - double((i - x) * (i - x) + (j - y) * (j - y)) / (radius * radius);
                if (f <= 0) continue;
                Pixel& p = at(i, j);
                auto add = [f, power](int a, int b) { return uint8_t(std::min(255., a + b * f * f * power)); };
                p = {add(p.r, color.r), add(p.g, color.g), add(p.b, color.b)};
            }
        }
    }

    // Trace the moonlit edge in the original palette, excluding the star at (217,76).
    // The banks can then slide independently in front of the stationary moon. Keep
    // the outside ends pinned where they disappear behind the roof and offscreen.
    void bank(int anchor, int limit, int direction, int top, int bottom, double drift) {
        int shift = int(std::round(drift));
        for (int i = 0; i <= std::abs(limit - anchor) + shift; ++i) {
            int x = anchor + i * direction;
            int offset = std::min(shift, i * shift / (40 + shift));
            int sx = x - direction * offset;
            if (sx == x) continue;
            auto rim = [&](int column) {
                if ((column - limit) * direction > 0) return bottom + 1;
                int start = direction == 1 && column >= 190 ? 96 : top;
                for (int y = start; y <= bottom; ++y) {
                    Pixel p = art[y * width + column];
                    if (p.r > p.b && p.r > 115 && p.r < 230 && p.g < 210) return y;
                }
                return bottom + 1;
            };
            int from = rim(sx);
            for (int y = rim(x); y < from; ++y) {
                // Newly revealed sky above a lobe. Mirror the moon's clear upper rim.
                at(x, y) = y >= 110 ? art[(196 - y) * width + x] : art[y * width + sx];
            }
            for (int y = from; y <= bottom; ++y) {
                Pixel p = art[y * width + sx];
                // Below the thin tails, leave the moon and its halo where they were.
                if (y >= 127 && (p.r >= 230 || p.b > p.r + 9 || (p.r > 210 && p.g > 209))) continue;
                at(x, y) = p;
            }
        }
    }

    // A thin veil passing across the lunar disc, with stepped, tapering tails.
    void wisp(int y, double phase, int size) {
        double progress = std::fmod(phase, 1.);
        int center = 163 + int(progress * 250);
        double opacity = .46 * std::sin(progress * tau / 2);
        for (int i = -size; i < size; ++i) {
            int x = center + i;
            if (x < 154 || x >= width) continue;
            double u = double(i) / size;
            double a = 1 - u * u;
            int crest = int(a * (3.5 + 1.2 * std::cos(12 * u) + 1.4 * std::sin(6 * u)));
            for (int j = 0; j <= crest; ++j) {
                Pixel& p = at(x, y - j);
                p = mix(p, j == crest ? Pixel{241, 214, 177} : Pixel{100, 94, 120}, opacity * a);
            }
        }
    }

    // A tapered strip of cloth. The fly follows the hoist with a delay. Changing
    // the projected width and the light on each fold gives the fabric depth.
    void flag(int x, int y, int length, int hoist, Pixel cloth, double phase) {
        double wind = time * 3.9 + .5 * std::sin(time * 1.17) + phase;
        double gust = .8 + .2 * std::sin(time * 1.8 + phase);
        int span = length - int(2 + 2 * std::sin(wind));
        for (int i = 0; i <= span; ++i) {
            double u = double(i) / span;
            double fold = 8.5 * u - wind;
            double lift = gust * u * (4.4 * std::sin(fold) + 1.3 * std::sin(2 * fold + .4));
            int center = y + int(std::round(hoist * .5 + u * 3.5 + lift));
            int h = int(std::round(hoist * (1 - .78 * u * u) + u * std::cos(fold)));
            double shine = .5 + .5 * std::cos(fold + .6);
            Pixel face = mix(mix(ink, cloth, .54), cloth, std::round(shine * 5) / 5);
            Pixel hem = mix({119, 65, 32}, gold, shine);
            for (int j = 0; j <= h; ++j) {
                Pixel c = face;
                // A small gold lozenge stitched near the hoist.
                if (std::abs(i - 8) + std::abs(j - h / 2) == 3) c = hem;
                if (j == 1 || j == h - 1) c = hem;
                if (j == 0 || j == h || i == span) c = ink;
                at(x + i, center - h / 2 + j) = c;
            }
        }
    }

    void banners() {
        // Restore the sky behind the five painted pennants. Sample along the
        // cloud strata on either side of each mast, leaving the poles intact.
        for (int y = 46; y <= 63; ++y)
            std::fill_n(&at(125, y), 49, at(175, y));
        for (int y = 117; y <= 131; ++y)
            std::fill_n(&at(56, y), 35, at(92, y));
        for (int y = 182; y <= 196; ++y)
            for (int x = 197; x < 234; ++x)
                at(x, y) = y < 184 || x > 216 + (y - 184) ? at(237, y)
                           : y < 186 + (x - 197) / 5      ? Pixel{225, 200, 152}
                                                          : at(x, 197);
        for (int y = 191; y <= 206; ++y)
            for (int x = 371; x < 409; ++x)
                at(x, y) = x + (y - 191) < 386 ? at(x, 190) : at(410, y);
        for (int y = 257; y <= 274; ++y)
            for (int x = 253; x < 293; ++x)
                at(x, y) = y < 263 ? at(294, y) : at(x, 275);
        flag(125, 46, 49, 12, {124, 83, 163}, 0);
        flag(56, 117, 35, 10, {87, 78, 147}, 1.3);
        flag(197, 182, 37, 10, {53, 150, 158}, .8);
        flag(371, 191, 38, 10, {166, 54, 48}, 1.9);
        flag(253, 257, 39, 12, {175, 61, 46}, 2.4);
    }

    void lights() {
        const int stars[][2] = {{153, 38},  {199, 50},  {230, 34},  {255, 13}, {388, 60},
                                {189, 148}, {223, 153}, {300, 191}, {259, 229}};
        int i = 0;
        for (auto& star : stars) {
            int x = star[0], y = star[1];
            double pulse = std::pow(.5 + .5 * std::sin(time * (1.1 + i * .07) + i * 3.8), 6);
            light(x, y, 8, pearl, .45 * pulse);
            for (int j = -4; j <= 4; ++j) {
                double strength = pulse * (1 - .15 * std::abs(j));
                at(x, y + j) = mix(at(x, y + j), pearl, strength);
                if (std::abs(j) < 4) at(x + j, y) = mix(at(x + j, y), pearl, strength);
            }
            ++i;
        }
        // Occasional airborne embers in the foreground. Each fades completely
        // before it wraps and travels at its own speed.
        for (int n = 0; n < 35; ++n) {
            double t = std::fmod(time / (6 + n % 7) + n * .618, 1.);
            int x = 12 + (n * 113) % 382 + int(22 * t + 6 * std::sin(n + t * 7));
            int y = 164 + (n * 79) % 405 - int(t * 74);
            double f = std::pow(std::sin(t * tau / 2), 2);
            light(x, y, 5, gold, .33 * f);
            at(x, y) = mix(at(x, y), pearl, f);
            if (n % 3 == 0) at(x, y + 1) = mix(at(x, y + 1), gold, f * .8);
        }
        for (int x : {206, 374}) {
            double t = 9 * time + x;
            double flame = .5 + .28 * std::sin(t) + .22 * std::sin(2.4 * t);
            light(x, 526, 30, {255, 117, 24}, .15 + .43 * flame);
            for (int j = 0; j < 10 + int(6 * flame); ++j) {
                int tip = x + int(j * .18 * std::sin(t - j * .4));
                at(tip, 528 - j) = j < 10 ? pearl : gold;
            }
        }
        double rune = .25 + .19 * std::sin(time * 1.4);
        for (int x : {273, 314})
            for (int y = 487; y < height; y += 18)
                light(x, y, 16, {172, 68, 229}, rune);
    }
};
} // namespace

void rrfx_menu_frame(const uint8_t* source, uint8_t* destination, double seconds) {
    std::memcpy(destination, source, RRFX_MENU_BYTES);
    if (!(seconds >= 0) || !std::isfinite(seconds)) return;
    Castle scene{reinterpret_cast<const Pixel*>(source), reinterpret_cast<Pixel*>(destination), seconds};
    scene.bank(147, 299, 1, 65, 137, 12 + 12 * std::sin(seconds * .18));
    scene.bank(399, 300, -1, 78, 131, 9 + 9 * std::sin(seconds * .145 + .4));
    scene.wisp(91, seconds / 37, 49);
    scene.wisp(110, seconds / 51 + .54, 68);
    scene.banners();
    scene.lights();
}
