package com.rota.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;
import org.vosk.android.StorageService;
import java.util.Locale;

/**
 * Always-listening offline Turkish wake-word service powered by Vosk.
 * Listens in background (even with screen off/locked) for phrases like "Hey Rota", "Uyan", "Lan uyan".
 */
public final class WakeWordService extends Service implements RecognitionListener {
    public static final String ACTION_START = "com.rota.assistant.WAKE_START";
    public static final String ACTION_PAUSE = "com.rota.assistant.WAKE_PAUSE";
    public static final String ACTION_RESUME = "com.rota.assistant.WAKE_RESUME";
    public static final String ACTION_STOP = "com.rota.assistant.WAKE_STOP";
    public static final String EXTRA_WAKE_TRIGGERED = "wake_triggered";

    private static final String CHANNEL_BG = "rota_wake_bg";
    private static final String CHANNEL_ALERT = "rota_wake_alert";
    private static final int NOTIF_BG_ID = 4001;
    private static final int NOTIF_WAKE_ID = 4002;

    private static volatile boolean running = false;

    private Model model;
    private SpeechService speechService;
    private PowerManager.WakeLock partialWakeLock;
    private long lastTriggerMs = 0L;
    private volatile boolean pausedForCommand = false;
    private final Handler handler = new Handler(Looper.getMainLooper());

    public static boolean isRunning() {
        return running;
    }

    public static void startService(Context ctx) {
        Intent i = new Intent(ctx, WakeWordService.class).setAction(ACTION_START);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public static void pauseListening(Context ctx) {
        if (!running) return;
        ctx.startService(new Intent(ctx, WakeWordService.class).setAction(ACTION_PAUSE));
    }

    public static void resumeListening(Context ctx) {
        if (!SecureKeyStore.isWakeEnabled(ctx)) return;
        if (!running) {
            startService(ctx);
        } else {
            ctx.startService(new Intent(ctx, WakeWordService.class).setAction(ACTION_RESUME));
        }
    }

    public static void stopService(Context ctx) {
        ctx.stopService(new Intent(ctx, WakeWordService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        createChannels();
        try {
            startForeground(NOTIF_BG_ID, buildForegroundNotification("Çevrimdışı Türkçe model hazırlanıyor…"));
        } catch (SecurityException e) {
            running = false;
            stopSelf();
            return;
        }
        acquirePartialWakeLock();
        initModel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE.equals(action)) {
            pausedForCommand = true;
            if (speechService != null) speechService.setPause(true);
            updateForegroundText("Komut dinleniyor (uyandırma duraklatıldı)");
            return START_STICKY;
        }
        if (ACTION_RESUME.equals(action)) {
            pausedForCommand = false;
            if (speechService != null) {
                speechService.setPause(false);
                updateForegroundText("\"Hey Rota\" veya \"Uyan\" bekleniyor…");
            } else if (model != null) {
                startListeningLoop();
            }
            return START_STICKY;
        }
        return START_STICKY;
    }

    private void initModel() {
        StorageService.unpack(this, "model-tr", "model",
                loadedModel -> {
                    this.model = loadedModel;
                    if (!pausedForCommand) {
                        startListeningLoop();
                    }
                    updateForegroundText("\"Hey Rota\" veya \"Uyan\" bekleniyor…");
                },
                exception -> updateForegroundText("Ses modeli yüklenemedi: " + exception.getMessage()));
    }

    private void startListeningLoop() {
        if (model == null) return;
        try {
            if (speechService != null) {
                speechService.stop();
                speechService.shutdown();
                speechService = null;
            }
            Recognizer rec = new Recognizer(model, 16000.0f);
            speechService = new SpeechService(rec, 16000.0f);
            speechService.startListening(this);
        } catch (Exception e) {
            updateForegroundText("Mikrofon başlatılamadı (izin gerekli).");
        }
    }

    @Override
    public void onPartialResult(String hypothesis) {
        checkWakePhrase(extractText(hypothesis, "partial"));
    }

    @Override
    public void onResult(String hypothesis) {
        checkWakePhrase(extractText(hypothesis, "text"));
    }

    @Override
    public void onFinalResult(String hypothesis) {
        checkWakePhrase(extractText(hypothesis, "text"));
    }

    @Override
    public void onError(Exception exception) {
        handler.postDelayed(() -> {
            if (running && !pausedForCommand && model != null) {
                startListeningLoop();
            }
        }, 1200);
    }

    @Override
    public void onTimeout() {
        if (running && !pausedForCommand && model != null) {
            startListeningLoop();
        }
    }

    private String extractText(String json, String field) {
        if (json == null || json.isEmpty()) return "";
        try {
            return new JSONObject(json).optString(field, "");
        } catch (Exception ignored) {
            return "";
        }
    }

    private void checkWakePhrase(String raw) {
        if (pausedForCommand || raw == null || raw.trim().isEmpty()) return;
        long now = System.currentTimeMillis();
        if (now - lastTriggerMs < 4000) return;

        String norm = normalize(raw);
        if (matchesWakeWord(norm)) {
            lastTriggerMs = now;
            pausedForCommand = true;
            if (speechService != null) {
                speechService.setPause(true);
            }
            triggerWakeUp(raw);
        }
    }

    private boolean matchesWakeWord(String norm) {
        if (norm.contains("hey rota") || norm.contains("ey rota") || norm.contains("rota uyan")
                || norm.contains("uyan rota") || norm.contains("lan uyan") || norm.contains("rota dinle")
                || norm.contains("bisey dicem") || norm.contains("bir sey diyecegim")
                || norm.contains("bir sey dicem")) {
            return true;
        }
        String custom = SecureKeyStore.getCustomWakePhrases(this);
        for (String token : custom.split(",")) {
            String t = normalize(token);
            if (t.length() >= 3 && norm.contains(t)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private void triggerWakeUp(String heard) {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            try {
                PowerManager.WakeLock screenLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "RotaAsistan:WakeScreen");
                screenLock.acquire(6000);
            } catch (Exception ignored) {}
        }

        Intent launch = new Intent(this, MainActivity.class);
        launch.putExtra(EXTRA_WAKE_TRIGGERED, true);
        launch.putExtra("wake_phrase", heard);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP
                | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        PendingIntent fullScreenPi = PendingIntent.getActivity(
                this,
                77,
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL_ALERT)
                    : new Notification.Builder(this);
            Notification alert = b
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("Rota Uyandı")
                    .setContentText("Seni dinliyorum…")
                    .setFullScreenIntent(fullScreenPi, true)
                    .setContentIntent(fullScreenPi)
                    .setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_CALL)
                    .build();
            nm.notify(NOTIF_WAKE_ID, alert);
            handler.postDelayed(() -> nm.cancel(NOTIF_WAKE_ID), 4000);
        }

        try {
            startActivity(launch);
        } catch (Exception ignored) {}
    }

    private void acquirePartialWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            partialWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RotaAsistan:BgListen");
            partialWakeLock.acquire();
        }
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel bg = new NotificationChannel(
                CHANNEL_BG,
                "Hey Rota Arka Plan Dinleme",
                NotificationManager.IMPORTANCE_LOW);
        bg.setDescription("\"Hey Rota\" uyandırma kelimesini dinler");
        nm.createNotificationChannel(bg);

        NotificationChannel alert = new NotificationChannel(
                CHANNEL_ALERT,
                "Rota Uyandırma Ekranı",
                NotificationManager.IMPORTANCE_HIGH);
        alert.setDescription("Kilit ekranında Rota'yı uyandırır");
        alert.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        nm.createNotificationChannel(alert);
    }

    private Notification buildForegroundNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_BG)
                : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Rota AI · Sesli Uyandırma Aktif")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private void updateForegroundText(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_BG_ID, buildForegroundNotification(text));
    }

    private String normalize(String s) {
        return s.toLowerCase(new Locale("tr", "TR"))
                .replace('ı', 'i').replace('ğ', 'g').replace('ü', 'u')
                .replace('ş', 's').replace('ö', 'o').replace('ç', 'c')
                .replaceAll("[^a-z0-9 ]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        running = false;
        if (speechService != null) {
            try {
                speechService.stop();
                speechService.shutdown();
            } catch (Exception ignored) {}
            speechService = null;
        }
        if (model != null) {
            try { model.close(); } catch (Exception ignored) {}
            model = null;
        }
        if (partialWakeLock != null && partialWakeLock.isHeld()) {
            try { partialWakeLock.release(); } catch (Exception ignored) {}
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
