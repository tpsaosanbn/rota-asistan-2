package com.rota.assistant;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.List;
import java.util.Locale;

/** Optional AccessibilityService enabling in-app clicks, typing, scrolling, and post-confirmation WhatsApp send. */
public final class RotaAccessibilityService extends AccessibilityService {
    private static volatile RotaAccessibilityService instance;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile String currentPackage = "";

    public static RotaAccessibilityService getInstance() {
        return instance;
    }

    public static boolean isRunning() {
        return instance != null;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null && event.getPackageName() != null) {
            currentPackage = event.getPackageName().toString();
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (instance == this) instance = null;
    }

    public String getCurrentPackage() {
        return currentPackage;
    }

    public boolean clickByText(String query) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || query == null || query.trim().isEmpty()) return false;
        String q = normalize(query);
        AccessibilityNodeInfo target = findNodeByText(root, q);
        if (target == null) return false;
        AccessibilityNodeInfo clickable = findClickableAncestor(target);
        if (clickable != null) {
            return clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        return false;
    }

    public boolean typeText(String text) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || text == null) return false;
        AccessibilityNodeInfo edit = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (edit == null || !edit.isEditable()) {
            edit = findFirstEditable(root);
        }
        if (edit == null) return false;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        boolean ok = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        if (ok) {
            edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        }
        return ok;
    }

    public boolean scroll(boolean down) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            AccessibilityNodeInfo scrollable = findScrollable(root);
            if (scrollable != null) {
                boolean ok = scrollable.performAction(down
                        ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                        : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                if (ok) return true;
            }
        }
        // Fallback swipe gesture
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float x = dm.widthPixels / 2f;
        float yStart = down ? dm.heightPixels * 0.72f : dm.heightPixels * 0.28f;
        float yEnd = down ? dm.heightPixels * 0.28f : dm.heightPixels * 0.72f;
        Path path = new Path();
        path.moveTo(x, yStart);
        path.lineTo(x, yEnd);
        GestureDescription gd = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 260))
                .build();
        return dispatchGesture(gd, null, null);
    }

    public boolean goBack() {
        return performGlobalAction(GLOBAL_ACTION_BACK);
    }

    public boolean goHome() {
        return performGlobalAction(GLOBAL_ACTION_HOME);
    }

    /** Schedules clicking a search box, typing query, and tapping search inside a newly launched app. */
    public void scheduleInAppSearch(String query) {
        mainHandler.postDelayed(() -> {
            if (!clickByText("ara") && !clickByText("search")) {
                typeText(query);
            } else {
                mainHandler.postDelayed(() -> typeText(query), 450);
            }
        }, 1200);
    }

    /** Called ONLY after the user explicitly taps Confirm on Rota's WhatsApp confirmation dialog. */
    public void scheduleConfirmedWhatsAppSend() {
        tryWhatsAppSend(0);
    }

    private void tryWhatsAppSend(int attempt) {
        if (attempt > 6) return;
        mainHandler.postDelayed(() -> {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null) {
                List<AccessibilityNodeInfo> byId = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send");
                if (byId != null && !byId.isEmpty()) {
                    for (AccessibilityNodeInfo n : byId) {
                        if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                    }
                }
                if (clickByText("gonder") || clickByText("send")) return;
            }
            tryWhatsAppSend(attempt + 1);
        }, attempt == 0 ? 1100 : 600);
    }

    private AccessibilityNodeInfo findNodeByText(AccessibilityNodeInfo node, String q) {
        if (node == null) return null;
        CharSequence t = node.getText();
        CharSequence d = node.getContentDescription();
        if (t != null && normalize(t.toString()).contains(q)) return node;
        if (d != null && normalize(d.toString()).contains(q)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            AccessibilityNodeInfo res = findNodeByText(child, q);
            if (res != null) return res;
        }
        return null;
    }

    private AccessibilityNodeInfo findClickableAncestor(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo cur = node;
        while (cur != null) {
            if (cur.isClickable()) return cur;
            cur = cur.getParent();
        }
        return null;
    }

    private AccessibilityNodeInfo findFirstEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo res = findFirstEditable(node.getChild(i));
            if (res != null) return res;
        }
        return null;
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo res = findScrollable(node.getChild(i));
            if (res != null) return res;
        }
        return null;
    }

    private String normalize(String s) {
        return s.toLowerCase(new Locale("tr", "TR"))
                .replace('ı', 'i').replace('ğ', 'g').replace('ü', 'u')
                .replace('ş', 's').replace('ö', 'o').replace('ç', 'c').trim();
    }
}
