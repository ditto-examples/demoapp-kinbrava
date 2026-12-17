package com.ditto.runeraid.cocos;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;

import com.ditto.runeraid.net.GameModeKind;
import com.ditto.runeraid.sound.OtherAudioGate;
import org.cocos2dx.lib.Cocos2dxActivity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Cocos2d-x host activity for Rune Raid (Kinbrava Mesh). */
public final class MainActivity extends Cocos2dxActivity {
    private static final String TAG = "RuneRaid";
    private static final int REQUEST_SYNC_PERMISSIONS = 4101;
    private static final String KEY_REPLAY_STARTED = "cocosReplayStarted";

    private SceneAccessibility accessibility;
    private boolean replayStarted;
    private int safeLeft;
    private int safeTop;
    private int safeRight;
    private int safeBottom;
    private AlertDialog activeInputDialog;

    private native void nativeSetSafeArea(int left, int top, int right, int bottom, int gestureTop);

    /** Called by the Kotlin bridge on the main thread; C++ consumes it at a frame boundary. */
    public native void nativeRenderReplay(String json, boolean behindSettings);

    /** Clears only renderer state after an explicit leave. */
    public native void nativeClearReplay();

    // Game sound (SoundPlayer.cpp): what happened, queued for the Cocos thread's player. Fed by CocosSound.
    public static native void nativeSoundSettings(int master, int music, int effects, boolean on);
    public static native void nativeSoundMusic(int context, String wing);
    public static native void nativeSoundCue(String id);
    public static native void nativeSoundOtherAudio(boolean playing);
    public static native void nativeSoundLog(boolean on);
    public static native int nativeSoundLiveVoices();

    /** Let Android's Activity handle KEYCODE_BACK so back-unwind works across all screens and overlays. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) {
                onBackPressed();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** The production shell keeps Android's bars; the Cocos base activity's immersive mode would change the viewport. */
    @Override
    protected void hideVirtualButton() {
        // Deliberately not calling super.
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        LaunchExtras extras = LaunchExtras.fromIntent(getIntent());
        boolean networkMode = PocNetworkingLauncher.hasExclusiveLaunchMode(getIntent());
        String requestedReplay = extras.getArenaReplay();
        String validReplay = CocosReplayBridge.supports(requestedReplay) ? requestedReplay : null;
        if (savedInstanceState != null) {
            replayStarted = savedInstanceState.getBoolean(KEY_REPLAY_STARTED, false);
        }
        if (networkMode && validReplay != null) {
            throw new IllegalArgumentException("Choose only one native Ditto smoke or replay mode");
        }
        PocNetworkingLauncher.onBeforeSuperCreate(getIntent());
        if (!extras.getShowSplash()) {
            RuneRaidApp app = RuneRaidApp.from(this);
            if (app != null) {
                app.setSplashShown(true);
            }
        }
        super.setEnableVirtualButton(false);
        super.onCreate(savedInstanceState);
        if (!isTaskRoot()) {
            finish();
            return;
        }
        // The Cocos GL surface paints every pixel; dropping the window background avoids an extra GPU overdraw pass.
        getWindow().setBackgroundDrawable(null);
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        getWindow().setAttributes(attributes);
        accessibility = new SceneAccessibility(this, getGLSurfaceView());
        mFrameLayout.addView(accessibility);
        // The legacy IME proxy sits behind the surface. Our dialogs and mesh editor have their own inputs.
        getGLSurfaceView().getCocos2dxEditText().setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        getGLSurfaceView().setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        installWindowBack();
        installSafeAreaListener();

        CocosSound.INSTANCE.nativeReady(); // the native library is loaded now (super.onCreate)
        CocosReplayBridge.attach(this);
        boolean ordinaryPlayer = !networkMode || PocNetworkingLauncher.isLiveArenaMode(getIntent());
        if (savedInstanceState == null || (ordinaryPlayer && !CocosReplayBridge.hasPlayerNavigation())) {
            applyLaunchExtras(extras);
            PocNetworkingLauncher.onCreate(this, getIntent());
            if (validReplay != null) {
                replayStarted = true;
                CocosReplayBridge.start(validReplay, this);
            }
        } else {
            refreshGameMode();
        }
        updateReplayViewport();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(KEY_REPLAY_STARTED, replayStarted);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent == null || intent.getExtras() == null || intent.getExtras().isEmpty()) {
            return;
        }
        setIntent(intent);
        List<String> keys = new ArrayList<>(intent.getExtras().keySet());
        Collections.sort(keys);
        Log.i(TAG, "launch switches from a new intent: " + keys);
        LaunchExtras extras = LaunchExtras.fromIntent(intent);
        applyLaunchExtras(extras);
        PocNetworkingLauncher.onNewIntent(this, intent);
        String requestedReplay = extras.getArenaReplay();
        if (CocosReplayBridge.supports(requestedReplay) && !replayStarted) {
            replayStarted = true;
            CocosReplayBridge.start(requestedReplay, this);
        }
        CocosReplayBridge.attach(this);
        updateReplayViewport();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (accessibility != null) accessibility.setResumed(true);
        CocosReplayBridge.setPlayerVisible(true);
        refreshGameMode();
        CocosReplayBridge.attach(this);
        updateReplayViewport();
        reportOtherAudio();
        startPlaybackWatch();
    }

    /**
     * Game sound: is another app's music playing? Then the game's music stays silent (its effects still play). Asked at
     * launch and on every resume; Cocos pauses this app's own audio in the background, so it isn't counted. Never takes
     * audio focus (Cocos2dxActivity's gainAudioFocus stays false).
     */
    private void reportOtherAudio() {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        boolean playing = audio != null && audio.isMusicActive();
        // The live gate starts from the same reading, so a later change is judged against what the Director was told.
        otherAudioGate.reset(playing);
        CocosSound.INSTANCE.otherAudio(playing);
    }

    private boolean soundLogOn = false; // --ez soundLog true

    // Live follow of other apps' audio: count active media/game playbacks, minus the game's own voices, held 1 s by the
    // gate. Callbacks and the re-check run on the main thread. Only listens; never requests audio focus.
    private final OtherAudioGate otherAudioGate = new OtherAudioGate(1000);
    private final Handler playbackHandler = new Handler(Looper.getMainLooper());
    private AudioManager.AudioPlaybackCallback playbackCallback;
    private final Runnable playbackRecheck = () -> observePlayback(false);

    private void startPlaybackWatch() {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio == null || playbackCallback != null) return;
        playbackCallback = new AudioManager.AudioPlaybackCallback() {
            @Override
            public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configs) {
                observePlayback(true);
            }
        };
        audio.registerAudioPlaybackCallback(playbackCallback, playbackHandler);
        // One reading from the real counts now: the isMusicActive() seed counts the game's own players too, so without
        // this a wrong seed would hold until the next playback change. The gate's 1 s hold still applies.
        observePlayback(false);
    }

    private void stopPlaybackWatch() {
        playbackHandler.removeCallbacks(playbackRecheck);
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio != null && playbackCallback != null) audio.unregisterAudioPlaybackCallback(playbackCallback);
        playbackCallback = null;
    }

    private void observePlayback(boolean fromCallback) {
        AudioManager audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        if (audio == null || playbackCallback == null) return;
        int media = 0;
        for (AudioPlaybackConfiguration c : audio.getActivePlaybackConfigurations()) {
            int usage = c.getAudioAttributes().getUsage();
            if (usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME) media++;
        }
        int own = nativeSoundLiveVoices();
        if (fromCallback && soundLogOn) Log.i("RRSound", "other audio: media=" + media + " own=" + own);
        Boolean change = otherAudioGate.observe(media, own, SystemClock.elapsedRealtime());
        if (change != null) {
            if (soundLogOn) Log.i("RRSound", "other audio -> " + change);
            CocosSound.INSTANCE.otherAudio(change);
        }
        // A steady reading needs one more look after the hold, or it would never commit.
        playbackHandler.removeCallbacks(playbackRecheck);
        if (otherAudioGate.isPending()) playbackHandler.postDelayed(playbackRecheck, 1050);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            refreshGameMode();
        }
    }

    @Override
    protected void onPause() {
        if (accessibility != null) accessibility.setResumed(false);
        CocosReplayBridge.setPlayerVisible(false);
        CocosReplayBridge.endAim();
        stopPlaybackWatch();
        super.onPause();
    }

    // Android 13+ dispatches gesture navigation directly to the window. The GL
    // view's key listener alone only sees legacy back buttons on older releases.
    private android.window.OnBackInvokedCallback windowBack;

    private void installWindowBack() {
        if (Build.VERSION.SDK_INT >= 33) {
            windowBack = this::onBackPressed;
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, windowBack);
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (CocosReplayBridge.handleBackPressed()) {
            CocosSound.INSTANCE.cue("ui.back");
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        if (Build.VERSION.SDK_INT >= 33 && windowBack != null) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(windowBack);
            windowBack = null;
        }
        if (activeInputDialog != null) {
            activeInputDialog.dismiss();
            activeInputDialog = null;
        }
        if (isFinishing()) {
            PocNetworkingLauncher.onFinish(getIntent());
            CocosReplayBridge.closeNavigation();
        }
        CocosReplayBridge.detach(this);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_SYNC_PERMISSIONS) {
            PocNetworkingLauncher.onPermissionsResult(this);
        }
    }

    public void requestSyncPermissions() {
        List<String> missing = PocNetworkingLauncher.missingPermissions(this);
        if (missing.isEmpty()) {
            PocNetworkingLauncher.onPermissionsResult(this);
            return;
        }
        requestPermissions(missing.toArray(new String[0]), REQUEST_SYNC_PERMISSIONS);
    }

    public void setPortraitLock(boolean holdPortrait) {
        int want = holdPortrait
                ? ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        if (getRequestedOrientation() != want) {
            setRequestedOrientation(want);
            Log.i(TAG, "orientation: " + (holdPortrait ? "portrait held" : "free"));
        }
    }

    public void setKeepScreenOn(boolean keepOn) {
        View surface = getGLSurfaceView();
        if (surface != null) {
            surface.setKeepScreenOn(keepOn);
        }
        if (keepOn) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    public void showTextInputDialog(
            final String fieldId,
            final String title,
            final String initialText,
            final String hint,
            final int maxLength,
            final boolean allCaps,
            final boolean codeKeyboard,
            final String submitAction) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (activeInputDialog != null) {
            activeInputDialog.dismiss();
            activeInputDialog = null;
        }

        final EditText input = new EditText(this);
        input.setText(initialText != null ? initialText : "");
        input.setHint(hint != null ? hint : "");
        input.setSingleLine(true);
        // The code keyboard's action key is Go: it presses the field's button (JOIN A TEAM), as Compose's ImeAction.Go.
        input.setImeOptions(codeKeyboard ? EditorInfo.IME_ACTION_GO : EditorInfo.IME_ACTION_DONE);
        input.setTextColor(Color.parseColor("#F2EAD8"));
        input.setHintTextColor(Color.parseColor("#B9AED0"));
        input.setBackgroundColor(Color.parseColor("#14101C"));
        int pad = Math.round(14f * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);

        List<InputFilter> filters = new ArrayList<>();
        if (maxLength > 0) {
            filters.add(new InputFilter.LengthFilter(maxLength));
        }
        if (codeKeyboard) {
            // Visible password: the letters stay visible and the keyboard shows no suggestion strip (Gboard offered
            // "MA EH"-style splits of a code otherwise; Compose's KeyboardType.PasswordVisible).
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
            input.setTypeface(android.graphics.Typeface.MONOSPACE);
        } else if (allCaps) {
            filters.add(new InputFilter.AllCaps());
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        } else {
            input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        }
        if (codeKeyboard) {
            // Each key goes through the page's rule (the shared Registration.typedCode for TEAM CODE): "kh!a t" reads
            // KHAT. The filter caps the length itself, so no LengthFilter drops a key before it is filtered.
            filters.clear();
            input.addTextChangedListener(new TextWatcher() {
                private boolean busy;
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override public void afterTextChanged(Editable s) {
                    if (busy) return;
                    String raw = s.toString();
                    String filtered = CocosReplayBridge.filterTextInput(fieldId, raw);
                    if (!filtered.equals(raw)) {
                        busy = true;
                        s.replace(0, s.length(), filtered);
                        busy = false;
                    }
                    input.setSelection(s.length());
                }
            });
        }
        input.setFilters(filters.toArray(new InputFilter[0]));
        input.setSelection(input.getText().length());

        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, pad / 2);
        container.addView(input);

        final boolean[] committed = {false};
        AlertDialog dialog = new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(title != null && !title.isEmpty() ? title : "Enter text")
                .setView(container)
                .setPositiveButton("OK", (d, which) -> {
                    committed[0] = true;
                    CocosReplayBridge.onTextInputResult(fieldId, input.getText().toString(), true);
                })
                .setNegativeButton("Cancel", (d, which) -> d.cancel())
                .create();

        dialog.setOnCancelListener(d -> {
            if (!committed[0]) {
                CocosReplayBridge.onTextInputResult(fieldId, initialText != null ? initialText : "", false);
            }
        });
        dialog.setOnDismissListener(d -> {
            if (activeInputDialog == dialog) {
                activeInputDialog = null;
            }
        });
        input.setOnEditorActionListener((v, actionId, event) -> {
            boolean enter = event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER;
            if (actionId == EditorInfo.IME_ACTION_DONE || actionId == EditorInfo.IME_ACTION_GO || enter) {
                // A hardware Enter arrives as a down and an up: act once, on the first.
                if (committed[0]) return true;
                committed[0] = true;
                CocosReplayBridge.onTextInputResult(fieldId, input.getText().toString(), true);
                if (submitAction != null && !submitAction.isEmpty()) CocosReplayBridge.pick(submitAction);
                dialog.dismiss();
                return true;
            }
            return false;
        });

        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.parseColor("#21192E")));
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        activeInputDialog = dialog;
        dialog.show();
        input.requestFocus();
    }

    private void applyLaunchExtras(LaunchExtras extras) {
        if (extras.getSoundLog()) soundLogOn = true;
        CocosReplayBridge.setEffectsChoice(extras.getEffects());
        CocosReplayBridge.applyLaunchExtras(extras);
        refreshGameMode();

        if (extras.getEglRecreate()) {
            if (getIntent() != null) {
                getIntent().removeExtra("cocosEglRecreate");
            }
            getWindow().getDecorView().postDelayed(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    Log.i(TAG, "forcing activity and EGL recreation");
                    recreate();
                }
            }, 4000);
        }
    }

    private void refreshGameMode() {
        CocosReplayBridge.refreshAnimationsOff();
        RuneRaidApp app = RuneRaidApp.from(this);
        if (app != null) {
            GameModeKind mode = app.getGameMode().refresh();
            CocosReplayBridge.setGameMode(mode);
            app.getGameMode().setGameplayState(false);
            return;
        }
        int mode = 0; // GameManager.GAME_MODE_UNSUPPORTED
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            android.app.GameManager gm = getSystemService(android.app.GameManager.class);
            if (gm != null) {
                mode = gm.getGameMode();
            }
        }
        CocosReplayBridge.setGameMode(mode);
    }

    private void updateReplayViewport() {
        // Use the actual GL surface, the same pixel space as Cocos Director, rather than a potentially
        // different decor-view size during inset, multi-window, or surface transitions.
        View surface = getGLSurfaceView();
        if (surface == null) return;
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
                nativeSetSafeArea(safeLeft, safeTop, safeRight, safeBottom,
                        windowInsets.getInsets(WindowInsets.Type.mandatorySystemGestures()).top);
            } else {
                safeLeft = windowInsets.getSystemWindowInsetLeft();
                safeTop = windowInsets.getSystemWindowInsetTop();
                safeRight = windowInsets.getSystemWindowInsetRight();
                safeBottom = windowInsets.getSystemWindowInsetBottom();
                int gestureTop = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? windowInsets.getMandatorySystemGestureInsets().top : safeTop;
                nativeSetSafeArea(safeLeft, safeTop, safeRight, safeBottom, gestureTop);
            }
            updateReplayViewport();
            return windowInsets;
        });
        decor.addOnLayoutChangeListener((view, left, top, right, bottom,
                                         oldLeft, oldTop, oldRight, oldBottom) -> updateReplayViewport());
        View surface = getGLSurfaceView();
        if (surface != null) {
            surface.addOnLayoutChangeListener((view, left, top, right, bottom,
                                               oldLeft, oldTop, oldRight, oldBottom) -> updateReplayViewport());
        }
        decor.requestApplyInsets();
    }
}
