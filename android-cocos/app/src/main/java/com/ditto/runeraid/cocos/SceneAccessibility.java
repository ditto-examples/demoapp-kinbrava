package com.ditto.runeraid.cocos;

import android.content.Context;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.os.Bundle;
import android.widget.FrameLayout;

import org.cocos2dx.lib.Cocos2dxGLSurfaceView;
import org.json.JSONArray;
import org.json.JSONException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Android focus targets for the GL scene. Cocos continues to receive ordinary touch gestures. */
final class SceneAccessibility extends FrameLayout implements AccessibilityManager.AccessibilityStateChangeListener {
    private static final int CLICK = 1, HOLD = 2, FORWARD = 4, BACKWARD = 8;
    private static final int ENABLED = 16, SELECTED = 32, BUTTON = 64;
    private final AccessibilityManager manager;
    private final Cocos2dxGLSurfaceView surface;
    private final Map<String, Target> targets = new HashMap<>();
    private boolean resumed;
    private int generation;
    private byte[] previous;

    private native byte[] nativeSnapshot();
    private native void nativeAct(byte[] id, int action);

    SceneAccessibility(Context context, Cocos2dxGLSurfaceView surface) {
        super(context);
        this.surface = surface;
        manager = context.getSystemService(AccessibilityManager.class);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setVisibility(GONE);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        manager.addAccessibilityStateChangeListener(this);
        refreshState();
    }

    @Override protected void onDetachedFromWindow() {
        manager.removeAccessibilityStateChangeListener(this);
        stop();
        super.onDetachedFromWindow();
    }

    void setResumed(boolean value) {
        resumed = value;
        refreshState();
    }

    @Override public void onAccessibilityStateChanged(boolean enabled) { refreshState(); }

    private void refreshState() {
        if (resumed && isAttachedToWindow() && manager.isEnabled()) {
            if (getVisibility() != VISIBLE) {
                setVisibility(VISIBLE);
                post(refresh);
            }
        } else {
            stop();
        }
    }

    private void stop() {
        generation++;
        removeCallbacks(refresh);
        setVisibility(GONE);
        removeAllViews();
        targets.clear();
        previous = null;
    }

    private final Runnable refresh = this::readScene;

    private void readScene() {
        int requested = generation;
        surface.queueEvent(() -> {
            byte[] bytes = nativeSnapshot();
            post(() -> {
                if (requested != generation) return;
                if (bytes != null && !Arrays.equals(bytes, previous)) {
                    apply(bytes);
                    previous = bytes;
                }
                postDelayed(refresh, 180);
            });
        });
    }

    private void apply(byte[] bytes) {
        try {
            JSONArray rows = new JSONArray(new String(bytes, StandardCharsets.UTF_8));
            Set<String> visible = new HashSet<>();
            for (int i = 0; i < rows.length(); i++) {
                JSONArray row = rows.getJSONArray(i);
                String key = row.getString(0);
                if (!visible.add(key)) continue;
                Target target = targets.get(key);
                if (target == null) {
                    target = new Target(key);
                    targets.put(key, target);
                    addView(target);
                }
                target.bind(row);
            }
            targets.entrySet().removeIf(entry -> {
                if (visible.contains(entry.getKey())) return false;
                removeView(entry.getValue());
                return true;
            });
        } catch (JSONException malformed) {
            throw new IllegalStateException("Invalid Cocos accessibility snapshot", malformed);
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) { return false; }

    private final class Target extends View {
        private final byte[] key;
        private int flags = -1;
        private final Rect bounds = new Rect();

        Target(String id) {
            super(SceneAccessibility.this.getContext());
            key = id.getBytes(StandardCharsets.UTF_8);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            setFocusable(true);
        }

        void bind(JSONArray row) throws JSONException {
            String label = row.getString(1);
            if (!label.contentEquals(getContentDescription() == null ? "" : getContentDescription()))
                setContentDescription(label);
            int next = row.getInt(6);
            if (next != flags) {
                flags = next;
                setClickable((flags & CLICK) != 0);
                setLongClickable((flags & HOLD) != 0);
                setEnabled((flags & ENABLED) != 0);
                setSelected((flags & SELECTED) != 0);
            }
            int l = row.getInt(2), t = row.getInt(3), r = row.getInt(4), b = row.getInt(5);
            if (l != bounds.left || t != bounds.top || r != bounds.right || b != bounds.bottom) {
                bounds.set(l, t, r, b);
                LayoutParams layout = new LayoutParams(r - l, b - t, Gravity.LEFT | Gravity.TOP);
                layout.leftMargin = l;
                layout.topMargin = t;
                setLayoutParams(layout);
            }
        }

        @Override public CharSequence getAccessibilityClassName() {
            if ((flags & (FORWARD | BACKWARD)) != 0) return "android.widget.ScrollView";
            return (flags & BUTTON) != 0 ? "android.widget.Button" : "android.widget.TextView";
        }

        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setScrollable((flags & (FORWARD | BACKWARD)) != 0);
            if ((flags & FORWARD) != 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            if ((flags & BACKWARD) != 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }

        private boolean act(int action) {
            if (!isEnabled() || (flags & action) == 0 || !isAttachedToWindow()) return false;
            surface.queueEvent(() -> nativeAct(key, action));
            return true;
        }

        @Override public boolean performClick() {
            if (!act(CLICK)) return false;
            super.performClick();
            return true;
        }

        @Override public boolean performLongClick() { return act(HOLD); }

        @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return act(FORWARD);
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return act(BACKWARD);
            return super.performAccessibilityAction(action, arguments);
        }
    }
}
