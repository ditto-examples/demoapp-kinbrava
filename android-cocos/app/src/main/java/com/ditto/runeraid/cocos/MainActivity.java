package com.ditto.runeraid.cocos;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;

import org.cocos2dx.lib.Cocos2dxActivity;

/** Cocos shell with an explicitly launched Stage 1B native Ditto smoke. */
public final class MainActivity extends Cocos2dxActivity {
    private static final String TAG = "RuneRaidCocos";
    private static final String EGL_RECREATE_EXTRA = "cocosEglRecreate";
    private static final String ARENA_REPLAY_EXTRA = "arenaReplay";
    private static final String EFFECTS_EXTRA = "effects";

    private String replayMode;
    private boolean liveArenaMode;
    private int safeLeft;
    private int safeTop;
    private int safeRight;
    private int safeBottom;

    private native void nativeSetSafeArea(int left, int top, int right, int bottom);

    /** Called by the Kotlin replay bridge on the main thread; C++ consumes it at a frame boundary. */
    public native void nativeRenderReplay(String json);

    /** Clears only renderer state after an explicit leave or an ordinary, non-replay launch. */
    public native void nativeClearReplay();

    /** The production shell keeps Android's bars; the Cocos base activity's immersive mode would change the viewport. */
    @Override
    protected void hideVirtualButton() {
        // Deliberately not calling super.
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        boolean networkMode = PocNetworkingLauncher.hasExclusiveLaunchMode(getIntent());
        liveArenaMode = PocNetworkingLauncher.isLiveArenaMode(getIntent());
        String requestedReplay = getIntent().getStringExtra(ARENA_REPLAY_EXTRA);
        replayMode = CocosReplayBridge.supports(requestedReplay) ? requestedReplay : null;
        if (networkMode && replayMode != null) {
            throw new IllegalArgumentException("Choose only one native Ditto smoke or replay mode");
        }
        PocNetworkingLauncher.onBeforeSuperCreate(getIntent());
        super.setEnableVirtualButton(false);
        super.onCreate(savedInstanceState);
        if (!isTaskRoot()) {
            finish();
            return;
        }
        if (replayMode == null && !liveArenaMode) nativeClearReplay();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(attributes);
        installSafeAreaListener();
        updateEffectsFromSystem(getIntent());
        if (replayMode != null) {
            CocosReplayBridge.attach(this);
            CocosReplayBridge.start(replayMode, this);
            updateReplayViewport();
        } else if (liveArenaMode) {
            CocosReplayBridge.attach(this);
            updateReplayViewport();
        }

        if (getIntent().getBooleanExtra(EGL_RECREATE_EXTRA, false)) {
            getIntent().removeExtra(EGL_RECREATE_EXTRA);
            getWindow().getDecorView().postDelayed(() -> {
                Log.i(TAG, "forcing activity and EGL recreation");
                recreate();
            }, 4000);
        }

        PocNetworkingLauncher.onCreate(this, getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        updateEffectsFromSystem(intent);
        boolean nextLive = PocNetworkingLauncher.isLiveArenaMode(intent);
        if (nextLive) {
            liveArenaMode = true;
            CocosReplayBridge.attach(this);
            updateReplayViewport();
        }
        String requestedReplay = intent.getStringExtra(ARENA_REPLAY_EXTRA);
        if (CocosReplayBridge.supports(requestedReplay) && replayMode != null) {
            // The bridge deliberately ignores a repeated start while the replay is active.
            CocosReplayBridge.start(requestedReplay, this);
        }
        PocNetworkingLauncher.onNewIntent(this, intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshGameMode();
        if (replayMode != null || liveArenaMode) {
            CocosReplayBridge.attach(this);
            updateReplayViewport();
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) refreshGameMode();
    }

    @Override
    protected void onPause() {
        if (liveArenaMode) CocosReplayBridge.endAim();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing()) PocNetworkingLauncher.onFinish(getIntent());
        if (replayMode != null || liveArenaMode) {
            if (isFinishing() && replayMode != null) CocosReplayBridge.stop();
            CocosReplayBridge.detach(this);
        }
        super.onDestroy();
    }

    private void updateEffectsFromSystem(Intent intent) {
        String choice = intent != null ? intent.getStringExtra(EFFECTS_EXTRA) : null;
        CocosReplayBridge.setEffectsChoice(choice);
        refreshGameMode();
    }

    private void refreshGameMode() {
        int mode = 0; // GameManager.GAME_MODE_UNSUPPORTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            android.app.GameManager gm = getSystemService(android.app.GameManager.class);
            if (gm != null) {
                mode = gm.getGameMode();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (replayMode != null || liveArenaMode)) {
                    try {
                        gm.setGameState(new android.app.GameState(
                                false, android.app.GameState.MODE_GAMEPLAY_INTERRUPTIBLE));
                    } catch (RuntimeException ignored) {
                        // Best-effort ADPF hint, matching GameModeMonitor.
                    }
                }
            }
        }
        CocosReplayBridge.setGameMode(mode);
    }

    private void updateReplayViewport() {
        // Use the actual GL surface, the same pixel space as Cocos Director, rather than a potentially
        // different decor-view size during inset, multi-window, or surface transitions.
        View surface = getGLSurfaceView();
        int width = surface.getWidth() - safeLeft - safeRight;
        int height = surface.getHeight() - safeTop - safeBottom;
        if (width <= 0 || height <= 0) return;
        CocosReplayBridge.setViewport(
                width,
                height,
                getResources().getDisplayMetrics().density,
                getResources().getConfiguration().fontScale);
    }

    private void installSafeAreaListener() {
        View decor = getWindow().getDecorView();
        decor.setOnApplyWindowInsetsListener((view, windowInsets) -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                android.graphics.Insets insets = windowInsets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                safeLeft = insets.left;
                safeTop = insets.top;
                safeRight = insets.right;
                safeBottom = insets.bottom;
                nativeSetSafeArea(insets.left, insets.top, insets.right, insets.bottom);
            } else {
                safeLeft = windowInsets.getSystemWindowInsetLeft();
                safeTop = windowInsets.getSystemWindowInsetTop();
                safeRight = windowInsets.getSystemWindowInsetRight();
                safeBottom = windowInsets.getSystemWindowInsetBottom();
                nativeSetSafeArea(safeLeft, safeTop, safeRight, safeBottom);
            }
            updateReplayViewport();
            return windowInsets;
        });
        decor.addOnLayoutChangeListener((view, left, top, right, bottom,
                                         oldLeft, oldTop, oldRight, oldBottom) -> updateReplayViewport());
        getGLSurfaceView().addOnLayoutChangeListener((view, left, top, right, bottom,
                                                      oldLeft, oldTop, oldRight, oldBottom) -> updateReplayViewport());
        decor.requestApplyInsets();
    }
}
