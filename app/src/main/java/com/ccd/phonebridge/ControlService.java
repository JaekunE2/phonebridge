package com.ccd.phonebridge;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The on-device control engine. Uses Android's AccessibilityService to read the
 * screen node tree and perform taps / swipes / text input — no ADB, no root.
 * A static instance lets the local HTTP server call into it.
 */
public class ControlService extends AccessibilityService {

    private static volatile ControlService sInstance;
    public static ControlService get() { return sInstance; }
    public static boolean isReady() { return sInstance != null; }

    private volatile String lastPkg = "";
    private volatile String lastClass = "";

    @Override
    public void onServiceConnected() {
        super.onServiceConnected();
        sInstance = this;
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) sInstance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null) return;
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            CharSequence p = e.getPackageName();
            CharSequence c = e.getClassName();
            if (p != null) lastPkg = p.toString();
            if (c != null) lastClass = c.toString();
        }
    }

    @Override
    public void onInterrupt() {}

    // ---- info ----------------------------------------------------------------

    public JSONObject info() throws Exception {
        JSONObject o = new JSONObject();
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        o.put("w", dm.widthPixels);
        o.put("h", dm.heightPixels);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        String pkg = root != null && root.getPackageName() != null ? root.getPackageName().toString() : lastPkg;
        o.put("pkg", pkg == null ? "" : pkg);
        o.put("activity", lastClass);
        o.put("version", BuildInfo.VERSION);
        if (root != null) root.recycle();
        return o;
    }

    // ---- UI dump -------------------------------------------------------------

    public JSONArray uiDump() {
        JSONArray arr = new JSONArray();
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return arr;
        int[] idx = {0};
        try {
            walk(root, arr, idx);
        } finally {
            root.recycle();
        }
        return arr;
    }

    private void walk(AccessibilityNodeInfo node, JSONArray out, int[] idx) {
        if (node == null) return;
        try {
            CharSequence text = node.getText();
            CharSequence desc = node.getContentDescription();
            boolean clickable = node.isClickable();
            boolean editable = node.isEditable();
            boolean has = (text != null && text.length() > 0)
                    || (desc != null && desc.length() > 0)
                    || clickable || editable;
            if (has && node.isVisibleToUser()) {
                Rect r = new Rect();
                node.getBoundsInScreen(r);
                if (r.width() > 0 && r.height() > 0) {
                    JSONObject o = new JSONObject();
                    o.put("i", idx[0]++);
                    o.put("text", text == null ? "" : text.toString());
                    o.put("desc", desc == null ? "" : desc.toString());
                    String vid = node.getViewIdResourceName();
                    o.put("id", vid == null ? "" : vid);
                    o.put("clickable", clickable);
                    o.put("editable", editable);
                    o.put("x", r.centerX());
                    o.put("y", r.centerY());
                    o.put("x1", r.left); o.put("y1", r.top);
                    o.put("x2", r.right); o.put("y2", r.bottom);
                    out.put(o);
                }
            }
            for (int i = 0; i < node.getChildCount(); i++) {
                AccessibilityNodeInfo ch = node.getChild(i);
                if (ch != null) { walk(ch, out, idx); ch.recycle(); }
            }
        } catch (Exception ignored) {}
    }

    /** Resolve a node center for a tap-by-index or tap-by-text request. Returns null if not found. */
    public int[] resolve(int index, String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return null;
        JSONArray arr = new JSONArray();
        int[] idx = {0};
        try {
            walk(root, arr, idx);
            for (int k = 0; k < arr.length(); k++) {
                JSONObject o = arr.optJSONObject(k);
                if (o == null) continue;
                if (index >= 0 && o.optInt("i", -1) == index) return new int[]{o.optInt("x"), o.optInt("y")};
                if (text != null && !text.isEmpty()) {
                    String t = o.optString("text", "") + " " + o.optString("desc", "");
                    if (t.contains(text)) return new int[]{o.optInt("x"), o.optInt("y")};
                }
            }
        } catch (Exception ignored) {
        } finally {
            root.recycle();
        }
        return null;
    }

    // ---- gestures ------------------------------------------------------------

    public boolean tap(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        return gesture(p, 0, 60);
    }

    public boolean longPress(int x, int y, int ms) {
        Path p = new Path();
        p.moveTo(x, y);
        return gesture(p, 0, Math.max(400, ms));
    }

    public boolean swipe(int x1, int y1, int x2, int y2, int ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        return gesture(p, 0, Math.max(50, ms));
    }

    private boolean gesture(Path path, long startMs, long durMs) {
        try {
            GestureDescription.StrokeDescription stroke =
                    new GestureDescription.StrokeDescription(path, startMs, durMs);
            GestureDescription gd = new GestureDescription.Builder().addStroke(stroke).build();
            final CountDownLatch latch = new CountDownLatch(1);
            final boolean[] ok = {false};
            boolean dispatched = dispatchGesture(gd, new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription g) { ok[0] = true; latch.countDown(); }
                @Override public void onCancelled(GestureDescription g) { latch.countDown(); }
            }, null);
            if (!dispatched) return false;
            latch.await(durMs + 2000, TimeUnit.MILLISECONDS);
            return ok[0];
        } catch (Exception e) {
            return false;
        }
    }

    // ---- text & keys ---------------------------------------------------------

    public boolean setText(String text) {
        AccessibilityNodeInfo focus = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (focus == null) {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) { focus = findEditable(root); root.recycle(); }
        }
        if (focus == null) return false;
        try {
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            boolean r = focus.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            focus.recycle();
            return r;
        } catch (Exception e) {
            return false;
        }
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isVisibleToUser()) return AccessibilityNodeInfo.obtain(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo ch = node.getChild(i);
            if (ch != null) {
                AccessibilityNodeInfo r = findEditable(ch);
                ch.recycle();
                if (r != null) return r;
            }
        }
        return null;
    }

    public boolean key(String name) {
        int action;
        switch (name == null ? "" : name) {
            case "back": action = GLOBAL_ACTION_BACK; break;
            case "home": action = GLOBAL_ACTION_HOME; break;
            case "recents": action = GLOBAL_ACTION_RECENTS; break;
            case "notifications": action = GLOBAL_ACTION_NOTIFICATIONS; break;
            case "enter":
                if (Build.VERSION.SDK_INT >= 30) {
                    AccessibilityNodeInfo f = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                    if (f != null) {
                        boolean r = f.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                        f.recycle();
                        return r;
                    }
                }
                return false;
            default:
                return false;
        }
        return performGlobalAction(action);
    }
}
