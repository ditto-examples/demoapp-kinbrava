package com.ditto.runeraid.cocos;

import android.content.Context;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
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
    /** Decision 7: a polite live region (announced when it appears or its words change), and a custom-action list. */
    private static final int LIVE = 128, ACTIONS = 256;
    /**
     * The custom-action id pool (TalkBack's Actions menu). An action keeps its id for as long as its words stay on the node,
     * and the press sends those words, not a position: TalkBack may still show a list read before the hand changed.
     */
    private static final int[] ACTION_IDS = {
        R.id.scene_action_0, R.id.scene_action_1, R.id.scene_action_2, R.id.scene_action_3,
        R.id.scene_action_4, R.id.scene_action_5, R.id.scene_action_6, R.id.scene_action_7,
        R.id.scene_action_8, R.id.scene_action_9, R.id.scene_action_10, R.id.scene_action_11,
        R.id.scene_action_12, R.id.scene_action_13, R.id.scene_action_14, R.id.scene_action_15,
        R.id.scene_action_16, R.id.scene_action_17, R.id.scene_action_18, R.id.scene_action_19,
        R.id.scene_action_20, R.id.scene_action_21, R.id.scene_action_22, R.id.scene_action_23,
        R.id.scene_action_24, R.id.scene_action_25, R.id.scene_action_26, R.id.scene_action_27,
        R.id.scene_action_28, R.id.scene_action_29, R.id.scene_action_30, R.id.scene_action_31,
    };
    /** At most this many actions on one node (a hand is 4 or 5 cards). */
    private static final int MAX_ACTIONS = 8;
    private final AccessibilityManager manager;
    private final Cocos2dxGLSurfaceView surface;
    private final Map<String, Target> targets = new HashMap<>();
    private boolean resumed;
    private int generation;
    private byte[] previous;

    private native byte[] nativeSnapshot();
    private native void nativeAct(byte[] id, int action);
    /** The custom action named [label] on the item [id], matched by its words on the GL thread; no match does nothing. */
    private native void nativeCustomAction(byte[] id, byte[] label);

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
        /** The node's actions in order, each with the id it keeps while it stays. */
        private final java.util.LinkedHashMap<String, Integer> actions = new java.util.LinkedHashMap<>();
        /** Ids not in use, least recently freed first. */
        private final java.util.ArrayDeque<Integer> freeIds = new java.util.ArrayDeque<>();
        {
            for (int id : ACTION_IDS) freeIds.add(id);
        }

        Target(String id) {
            super(SceneAccessibility.this.getContext());
            key = id.getBytes(StandardCharsets.UTF_8);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            setFocusable(true);
        }

        void bind(JSONArray row) throws JSONException {
            // Place, flags and actions first, the words last: a live region announces the words it gets.
            int l = row.getInt(2), t = row.getInt(3), r = row.getInt(4), b = row.getInt(5);
            if (l != bounds.left || t != bounds.top || r != bounds.right || b != bounds.bottom) {
                bounds.set(l, t, r, b);
                LayoutParams layout = new LayoutParams(r - l, b - t, Gravity.LEFT | Gravity.TOP);
                layout.leftMargin = l;
                layout.topMargin = t;
                setLayoutParams(layout);
            }
            int next = row.getInt(6);
            if (next != flags) {
                flags = next;
                setClickable((flags & CLICK) != 0);
                setLongClickable((flags & HOLD) != 0);
                setEnabled((flags & ENABLED) != 0);
                setSelected((flags & SELECTED) != 0);
                setAccessibilityLiveRegion((flags & LIVE) != 0 ? ACCESSIBILITY_LIVE_REGION_POLITE : ACCESSIBILITY_LIVE_REGION_NONE);
            }
            JSONArray list = (flags & ACTIONS) != 0 && row.length() > 7 ? row.getJSONArray(7) : null;
            java.util.List<String> spoken = new java.util.ArrayList<>();
            for (int i = 0; list != null && i < list.length() && spoken.size() < MAX_ACTIONS; i++) {
                if (!spoken.contains(list.getString(i))) spoken.add(list.getString(i));
            }
            String label = row.getString(1);
            boolean described = label.contentEquals(getContentDescription() == null ? "" : getContentDescription());
            if (!spoken.equals(new java.util.ArrayList<>(actions.keySet()))) {
                java.util.LinkedHashMap<String, Integer> kept = new java.util.LinkedHashMap<>();
                for (String words : spoken) {
                    Integer id = actions.remove(words);
                    kept.put(words, id != null ? id : freeIds.pollFirst());
                }
                freeIds.addAll(actions.values()); // gone: to the back of the pool
                actions.clear();
                actions.putAll(kept);
                // The words tell TalkBack to read the node again; with the same words, say what changed.
                if (described && isAttachedToWindow()) {
                    AccessibilityEvent event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
                    event.setContentChangeTypes(AccessibilityEvent.CONTENT_CHANGE_TYPE_UNDEFINED);
                    sendAccessibilityEventUnchecked(event);
                }
            }
            if (!described) setContentDescription(label);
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
            for (java.util.Map.Entry<String, Integer> action : actions.entrySet())
                info.addAction(new AccessibilityNodeInfo.AccessibilityAction(action.getValue(), action.getKey()));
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
            for (java.util.Map.Entry<String, Integer> entry : actions.entrySet()) {
                if (action != entry.getValue()) continue;
                if (!isEnabled() || !isAttachedToWindow()) return false;
                final byte[] words = entry.getKey().getBytes(StandardCharsets.UTF_8);
                surface.queueEvent(() -> nativeCustomAction(key, words));
                return true;
            }
            return super.performAccessibilityAction(action, arguments);
        }
    }
}
