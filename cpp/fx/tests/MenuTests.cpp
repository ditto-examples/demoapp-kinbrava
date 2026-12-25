#include "TestMain.h"
#include "rrfx.h"
#include <cstring>
#include <vector>

TEST(menu_renders_from_the_original_and_keeps_the_pole_fixed) {
    std::vector<uint8_t> source(RRFX_MENU_BYTES, 0);
    for (size_t i = 3; i < source.size(); i += 4) source[i] = 255;
    auto pixel = [](int x, int y) { return 4 * (y * RRFX_MENU_WIDTH + x); };
    // An isolated warm cloud edge on an otherwise black sky.
    source[pixel(200, 105)] = 192;
    auto original = source;
    auto frame = source;
    rrfx_menu_frame(source.data(), frame.data(), 0);
    auto first = frame;
    CHECK(frame[pixel(212, 105)] == 192);
    rrfx_menu_frame(source.data(), frame.data(), 1);
    CHECK(frame[pixel(214, 105)] == 192);
    CHECK(frame[pixel(212, 105)] == 0);
    CHECK(source == original);
    bool waves = false;
    for (int y = 40; y < 68; ++y) {
        int pole = pixel(124, y);
        CHECK(std::memcmp(&frame[pole], &original[pole], 4) == 0);
        int fly = pixel(157, y);
        waves |= std::memcmp(&frame[fly], &first[fly], 16 * 4) != 0;
    }
    CHECK(waves);
    for (size_t i = 3; i < frame.size(); i += 4) CHECK(frame[i] == 255);
    rrfx_menu_frame(source.data(), frame.data(), 0);
    CHECK(frame == first);
}
