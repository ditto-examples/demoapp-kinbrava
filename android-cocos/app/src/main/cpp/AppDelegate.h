#pragma once

#include "cocos2d.h"

struct SafeAreaInsets {
    int left = 0;
    int top = 0;
    int right = 0;
    int bottom = 0;
    int gestureTop = 0;
};

SafeAreaInsets currentSafeAreaInsets();
bool isCocosDirectorReady();

class AppDelegate final : private cocos2d::Application {
public:
    AppDelegate() = default;
    ~AppDelegate() override = default;

    void initGLContextAttrs() override;
    bool applicationDidFinishLaunching() override;
    void applicationScreenSizeChanged(int newWidth, int newHeight) override;
    void applicationDidEnterBackground() override;
    void applicationWillEnterForeground() override;
};
