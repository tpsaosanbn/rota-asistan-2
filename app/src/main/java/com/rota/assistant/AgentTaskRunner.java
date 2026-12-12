package com.rota.assistant;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * Autonomous multi-step UI agent that navigates across apps using Accessibility + Vision/UI tree
 * to complete novel user goals (e.g., "TikTok'a gir ve en son kim mesaj atmış bak ve söyle").
 */
public final class AgentTaskRunner {
    public interface Callback {
        void onProgress(String statusText);
        void onFinished(String finalAnswer);
    }

    private static final int MAX_STEPS = 6;
    private final Context context;
    private final OnlineAiClient aiClient;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled = false;

    public AgentTaskRunner(Context context, OnlineAiClient aiClient) {
        this.context = context.getApplicationContext();
        this.aiClient = aiClient;
    }

    public void cancel() {
        cancelled = true;
        handler.removeCallbacksAndMessages(null);
    }

    public void runGoal(String goal, Callback callback) {
        cancelled = false;
        if (!RotaAccessibilityService.isRunning()) {
            callback.onFinished("Uygulamalar arası çok adımlı görevler için 3 çizgili menüden (☰) \"Ekran & Uygulama Kontrolü (Erişilebilirlik)\" iznini açmalısın.");
            return;
        }
        if (!SecureKeyStore.hasAiConfigured(context)) {
            callback.onFinished("Çok adımlı akıllı görevler için Ayarlar (⚙) bölümünden Gemini veya OpenAI API anahtarı eklemelisin.");
            return;
        }
        List<String> stepLog = new ArrayList<>();
        executeStep(goal, 1, stepLog, callback);
    }

    private void executeStep(String goal, int step, List<String> stepLog, Callback callback) {
        if (cancelled) return;
        if (step > MAX_STEPS) {
            finishWithOverlay("Görev 6 adımda tamamlanamadı. Son gördüğüm ekran bilgisi:\n"
                    + RotaAccessibilityService.getLastScreenContextText(), callback);
            return;
        }

        RotaAccessibilityService acc = RotaAccessibilityService.getInstance();
        if (acc == null) {
            callback.onFinished("Erişilebilirlik servisi kapandı.");
            return;
        }

        callback.onProgress("Adım " + step + "/" + MAX_STEPS + ": Ekran inceleniyor…");
        acc.captureScreenForAssistant((b64, bmp) -> {
            if (cancelled) return;
            String screenCtx = RotaAccessibilityService.getLastScreenContextText();
            aiClient.planNextAgentStep(goal, stepLog, screenCtx, b64, res -> {
                if (cancelled) return;
                if (res.isError) {
                    finishWithOverlay(res.text, callback);
                    return;
                }
                if (res.action.isEmpty() || "finish".equals(res.action) || "respond_to_user".equals(res.action)) {
                    String msg = res.text;
                    if (!res.action.isEmpty()) {
                        try {
                            JSONObject a = new JSONObject(res.arguments);
                            msg = a.optString("answer", a.optString("message", res.text));
                        } catch (Exception ignored) {}
                    }
                    finishWithOverlay(msg.isEmpty() ? "Görev tamamlandı." : msg, callback);
                    return;
                }

                try {
                    JSONObject args = new JSONObject(res.arguments);
                    int delayMs = 1500;
                    if ("open_app".equals(res.action)) {
                        String app = args.optString("app_name");
                        String opened = AppLauncherHelper.openApp(context, app);
                        stepLog.add("Adım " + step + ": Uygulama açıldı -> " + (opened != null ? opened : app));
                        callback.onProgress(app + " açılıyor…");
                        delayMs = 2300;
                    } else if ("click_text".equals(res.action)) {
                        String txt = args.optString("text");
                        boolean ok = acc.clickByText(txt);
                        stepLog.add("Adım " + step + ": Tıklandı '" + txt + "' (" + (ok ? "başarılı" : "bulunamadı") + ")");
                        callback.onProgress("\"" + txt + "\" öğesine dokunuluyor…");
                        delayMs = 1700;
                    } else if ("type_text".equals(res.action)) {
                        String txt = args.optString("text");
                        boolean ok = acc.typeText(txt);
                        stepLog.add("Adım " + step + ": Yazıldı '" + txt + "' (" + (ok ? "başarılı" : "alan yok") + ")");
                        delayMs = 1300;
                    } else if ("scroll".equals(res.action)) {
                        boolean down = !"up".equalsIgnoreCase(args.optString("direction", "down"));
                        acc.scroll(down);
                        stepLog.add("Adım " + step + ": Kaydırıldı (" + (down ? "aşağı" : "yukarı") + ")");
                        delayMs = 1200;
                    } else if ("back".equals(res.action)) {
                        acc.goBack();
                        stepLog.add("Adım " + step + ": Geri gidildi");
                        delayMs = 1100;
                    } else {
                        finishWithOverlay("Adım uygulanamadı: " + res.action, callback);
                        return;
                    }

                    handler.postDelayed(() -> executeStep(goal, step + 1, stepLog, callback), delayMs);
                } catch (Exception e) {
                    finishWithOverlay("Adım hatası: " + e.getMessage(), callback);
                }
            });
        });
    }

    private void finishWithOverlay(String answer, Callback callback) {
        handler.post(() -> {
            callback.onFinished(answer);
            try {
                Intent i = new Intent(context, AssistOverlayActivity.class)
                        .putExtra("agent_result", answer)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                context.startActivity(i);
            } catch (Exception ignored) {}
        });
    }
}
