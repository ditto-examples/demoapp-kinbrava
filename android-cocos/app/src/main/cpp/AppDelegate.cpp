#include "AppDelegate.h"

#include "ArenaShellScene.h"
#include "SoundPlayer.h"

#include <android/log.h>
#include <GLES2/gl2.h>
#include <jni.h>
#include "renderer/backend/ProgramCache.h"

#include <atomic>
#include <functional>
#include <mutex>
#include <thread>

USING_NS_CC;

namespace {
std::mutex safeAreaMutex;
SafeAreaInsets safeArea;
std::atomic<bool> directorReady{false};
}

bool isCocosDirectorReady() {
    return directorReady.load(std::memory_order_acquire);
}

SafeAreaInsets currentSafeAreaInsets() {
    std::lock_guard<std::mutex> lock(safeAreaMutex);
    return safeArea;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_MainActivity_nativeSetSafeArea(
    JNIEnv*, jobject, jint left, jint top, jint right, jint bottom, jint gestureTop) {
    {
        std::lock_guard<std::mutex> lock(safeAreaMutex);
        if (safeArea.left == left && safeArea.top == top &&
            safeArea.right == right && safeArea.bottom == bottom && safeArea.gestureTop == gestureTop) return;
        safeArea.left = left;
        safeArea.top = top;
        safeArea.right = right;
        safeArea.bottom = bottom;
        safeArea.gestureTop = gestureTop;
    }
    __android_log_print(ANDROID_LOG_INFO, "RuneRaid",
                        "safe area px left=%d top=%d right=%d bottom=%d", left, top, right, bottom);
    if (!isCocosDirectorReady()) return;
    auto* director = Director::getInstance();
    auto* scheduler = director != nullptr ? director->getScheduler() : nullptr;
    if (scheduler != nullptr) {
        scheduler->performFunctionInCocosThread([] {
            ArenaShellScene::refreshRunningScene();
        });
    }
}

void AppDelegate::initGLContextAttrs() {
    GLContextAttrs attributes = {8, 8, 8, 8, 24, 8, 0};
    GLView::setGLContextAttrs(attributes);
}

bool AppDelegate::applicationDidFinishLaunching() {
    __android_log_print(ANDROID_LOG_INFO, "RuneRaid", "application launch thread=%zu",
                        std::hash<std::thread::id>()(std::this_thread::get_id()));
    auto director = Director::getInstance();
    auto view = director->getOpenGLView();
    if (view == nullptr) {
        view = GLViewImpl::create("Rune Raid");
        director->setOpenGLView(view);
    }

    director->setDisplayStats(false);
    director->setAnimationInterval(1.0 / 60.0);
    // Upstream Cocos2d-x 4.0 ProgramCache::init() compiles unused ProgramType::POSITION
    // (position_vert + positionColor_frag missing v_fragmentColor), failing link and leaving a
    // sticky GL_INVALID_VALUE (0x0501) from computeLocations() until the first LayerColor draw.
    backend::ProgramCache::getInstance();
    while (glGetError() != GL_NO_ERROR) {}
    const auto frame = view->getFrameSize();
    view->setDesignResolutionSize(frame.width, frame.height, ResolutionPolicy::NO_BORDER);
    // Director::init() and GLView setup have finished on the GL thread; UI-thread JNI calls can now
    // safely touch Director::getInstance()->getScheduler().
    directorReady.store(true, std::memory_order_release);
    director->runWithScene(ArenaShellScene::createScene());
    SoundPlayer::shared().start(); // game sound: the Director's player on this (the Cocos) thread
    return true;
}

void AppDelegate::applicationScreenSizeChanged(int newWidth, int newHeight) {
    __android_log_print(ANDROID_LOG_INFO, "RuneRaid", "surface size %d x %d", newWidth, newHeight);
    auto director = Director::getInstance();
    auto view = director->getOpenGLView();
    if (view == nullptr || newWidth <= 0 || newHeight <= 0) return;
    view->setFrameSize(newWidth, newHeight);
    view->setDesignResolutionSize(newWidth, newHeight, ResolutionPolicy::NO_BORDER);
    ArenaShellScene::refreshRunningScene();
}

void AppDelegate::applicationDidEnterBackground() {
    __android_log_print(ANDROID_LOG_INFO, "RuneRaid", "application background");
    Director::getInstance()->stopAnimation();
}

void AppDelegate::applicationWillEnterForeground() {
    __android_log_print(ANDROID_LOG_INFO, "RuneRaid", "application foreground");
    Director::getInstance()->startAnimation();
}
