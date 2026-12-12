package com.rota.assistant;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.annotation.NonNull;
import java.io.ByteArrayOutputStream;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * AccessibilityService providing:
 * - Screen text/UI hierarchy extraction ("ekrandaki yazıyı çevir", "ekrandaki videoyu bul")
 * - API 30+ real screenshot capture for Vision AI & Wallpaper setting
 * - In-app clicking, typing, scrolling, VPN connect, Bluetooth connect, and post-confirmation WhatsApp send
 */
public final class RotaAccessibilityService extends AccessibilityService {
    public interface ScreenshotCallback {
        void onCaptured(String base64Jpeg, Bitmap rawBitmap);
    }

    private static volatile RotaAccessibilityService instance;
    private static volatile String lastScreenContextText = "";
    private static volatile String lastCapturedPackage = "";
    private static volatile String lastScreenshotBase64 = "";
    private static volatile Bitmap lastScreenshotBitmap = null;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile String currentPackage = "";

    public static RotaAccessibilityService getInstance() {
        return instance;
    }

    public static boolean isRunning() {
        return instance != null;
    }

    public static String getLastScreenContextText() {
        return lastScreenContextText;
    }

    public static String getLastCapturedPackage() {
        return lastCapturedPackage;
    }

    public static String getLastScreenshotBase64() {
        return lastScreenshotBase64;
    }

    public static Bitmap getLastScreenshotBitmap() {
        return lastScreenshotBitmap;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event != null && event.getPackageName() != null) {
            String pkg = event.getPackageName().toString();
            if (!pkg.equals(getPackageName())) {
                currentPackage = pkg;
            }
        }
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (instance == this) instance = null;
    }

    /** Captures a spatially zoned snapshot (Üst/Orta/Alt) filtering out tiny system-bar noise. */
    public String captureScreenContextNow() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return lastScreenContextText;
        String pkg = root.getPackageName() != null ? root.getPackageName().toString() : currentPackage;
        if (pkg.equals(getPackageName())) return lastScreenContextText;

        lastCapturedPackage = pkg;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        Set<String> texts = new LinkedHashSet<>();
        Set<String> clickables = new LinkedHashSet<>();
        collectScreenNodes(root, screenH, texts, clickables);

        StringBuilder sb = new StringBuilder();
        sb.append("Aktif Uygulama: ").append(pkg).append("\n");
        if (!texts.isEmpty()) {
            sb.append("Ekrandaki İçerik (Bölgelere Göre):\n");
            int count = 0;
            for (String t : texts) {
                if (count++ >= 48) break;
                sb.append("- ").append(t).append("\n");
            }
        }
        if (!clickables.isEmpty()) {
            sb.append("Tıklanabilir Buton/Öğe:\n");
            int count = 0;
            for (String c : clickables) {
                if (count++ >= 28) break;
                sb.append("• ").append(c).append("\n");
            }
        }
        lastScreenContextText = sb.toString().trim();
        return lastScreenContextText;
    }

    /** Captures both UI tree text and (on Android 11+/API 30+) an actual screenshot for Vision AI. */
    public void captureScreenForAssistant(ScreenshotCallback callback) {
        captureScreenContextNow();
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                    @Override
                    public void onSuccess(@NonNull ScreenshotResult screenshot) {
                        try {
                            Bitmap hw = Bitmap.wrapHardwareBuffer(
                                    screenshot.getHardwareBuffer(),
                                    screenshot.getColorSpace());
                            if (hw != null) {
                                Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
                                lastScreenshotBitmap = sw;
                                Bitmap scaled = scaleDown(sw, 960);
                                ByteArrayOutputStream out = new ByteArrayOutputStream();
                                scaled.compress(Bitmap.CompressFormat.JPEG, 76, out);
                                lastScreenshotBase64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
                                screenshot.getHardwareBuffer().close();
                                if (callback != null) callback.onCaptured(lastScreenshotBase64, sw);
                                return;
                            }
                            screenshot.getHardwareBuffer().close();
                        } catch (Exception ignored) {}
                        if (callback != null) callback.onCaptured("", null);
                    }

                    @Override
                    public void onFailure(int errorCode) {
                        if (callback != null) callback.onCaptured("", null);
                    }
                });
                return;
            } catch (Exception ignored) {}
        }
        if (callback != null) callback.onCaptured("", null);
    }

    private Bitmap scaleDown(Bitmap src, int maxDim) {
        int w = src.getWidth(), h = src.getHeight();
        if (w <= maxDim && h <= maxDim) return src;
        float ratio = Math.min((float) maxDim / w, (float) maxDim / h);
        return Bitmap.createScaledBitmap(src, Math.round(w * ratio), Math.round(h * ratio), true);
    }

    private void collectScreenNodes(AccessibilityNodeInfo node, int screenH, Set<String> texts, Set<String> clickables) {
        if (node == null || !node.isVisibleToUser()) return;
        Rect rect = new Rect();
        node.getBoundsInScreen(rect);
        // Ignore status bar top noise (< 4% height)
        if (rect.bottom < screenH * 0.04f) return;

        CharSequence t = node.getText();
        CharSequence d = node.getContentDescription();
        String label = t != null && !t.toString().trim().isEmpty()
                ? t.toString().trim()
                : (d != null ? d.toString().trim() : "");

        if (!label.isEmpty() && label.length() <= 260 && !isUiNoise(label)) {
            String zone = rect.centerY() < screenH * 0.28f ? "[Üst] "
                    : (rect.centerY() > screenH * 0.74f ? "[Alt] " : "[Orta] ");
            if (node.isClickable()) {
                clickables.add(zone + label);
            } else {
                texts.add(zone + label);
            }
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            collectScreenNodes(node.getChild(i), screenH, texts, clickables);
        }
    }

    private boolean isUiNoise(String label) {
        if (label.length() <= 1) return true;
        return label.matches("^\\d{1,2}:\\d{2}$") || label.matches("^%\\d{1,3}|\\d{1,3}%$");
    }

    public boolean clickByText(String query) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null || query == null || query.trim().isEmpty()) return false;
        String q = normalize(query);
        AccessibilityNodeInfo target = findNodeByText(root, q);
        if (target == null) return false;
        AccessibilityNodeInfo clickable = findClickableAncestor(target);
        return clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK);
    }

    public boolean skipAd() {
        return clickByText("reklami atla") || clickByText("reklamı atla")
                || clickByText("skip ad") || clickByText("skip");
    }

    /** Finds a video, post, or item on screen (scrolling down up to 3 times if needed) and clicks it. */
    public void findAndOpenOnScreen(String query, java.util.function.Consumer<Boolean> done) {
        if (clickByText(query)) {
            if (done != null) done.accept(true);
            return;
        }
        scrollFindAttempt(query, 0, done);
    }

    private void scrollFindAttempt(String query, int step, java.util.function.Consumer<Boolean> done) {
        if (step >= 3) {
            if (done != null) done.accept(false);
            return;
        }
        scroll(true);
        mainHandler.postDelayed(() -> {
            if (clickByText(query)) {
                if (done != null) done.accept(true);
            } else {
                scrollFindAttempt(query, step + 1, done);
            }
        }, 650);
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
        if (ok) edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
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

    public void scheduleInAppSearch(String query) {
        mainHandler.postDelayed(() -> {
            if (!clickByText("ara") && !clickByText("search")) {
                typeText(query);
            } else {
                mainHandler.postDelayed(() -> typeText(query), 450);
            }
        }, 1200);
    }

    public void scheduleVpnAutoConnect() {
        tryVpnConnect(0);
    }

    private void tryVpnConnect(int attempt) {
        if (attempt > 4) return;
        mainHandler.postDelayed(() -> {
            String[] candidates = {"baglan", "connect", "baslat", "start", "hizli baglan", "quick connect", "koruma"};
            for (String c : candidates) {
                if (clickByText(c)) return;
            }
            // Also try clicking central switch if present
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && clickFirstSwitch(root)) return;
            tryVpnConnect(attempt + 1);
        }, attempt == 0 ? 1200 : 750);
    }

    public void scheduleBluetoothAutoConnect(String deviceHint) {
        mainHandler.postDelayed(() -> {
            if (deviceHint != null && !deviceHint.trim().isEmpty()) {
                if (clickByText(deviceHint.trim())) return;
            }
            clickByText("bluetooth");
        }, 1100);
    }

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

    private boolean clickFirstSwitch(AccessibilityNodeInfo node) {
        if (node == null) return false;
        CharSequence cls = node.getClassName();
        if (cls != null && (cls.toString().contains("Switch") || cls.toString().contains("ToggleButton"))
                && node.isClickable()) {
            return node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            if (clickFirstSwitch(node.getChild(i))) return true;
        }
        return false;
    }

    private AccessibilityNodeInfo findNodeByText(AccessibilityNodeInfo node, String q) {
        if (node == null) return null;
        CharSequence t = node.getText();
        CharSequence d = node.getContentDescription();
        if (t != null && normalize(t.toString()).contains(q)) return node;
        if (d != null && normalize(d.toString()).contains(q)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo res = findNodeByText(node.getChild(i), q);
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
