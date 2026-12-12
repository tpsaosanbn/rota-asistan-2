package com.rota.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.StorageService;
import java.util.Locale;

/**
 * Battery-friendly offline Turkish wake-word service:
 * - No 24/7 PARTIAL_WAKE_LOCK CPU hold.
 * - Uses an energy/RMS silence gate so Vosk CPU decoding runs ONLY during speech bursts.
 * - Never records or sends commands anywhere until woken; on wake phrase, opens Gemini-style AssistOverlayActivity.
 */
public final class WakeWordService extends Service {
    public static final String ACTION_START = "com.rota.assistant.WAKE_START";
    public static final String ACTION_PAUSE = "com.rota.assistant.WAKE_PAUSE";
    public static final String ACTION_RESUME = "com.rota.assistant.WAKE_RESUME";
    public static final String ACTION_STOP = "com.rota.assistant.WAKE_STOP";
    public static final String EXTRA_WAKE_TRIGGERED = "wake_triggered";

    private static final String CHANNEL_BG = "rota_wake_bg_v3";
    private static final String CHANNEL_ALERT = "rota_wake_alert_v3";
    private static final int NOTIF_BG_ID = 4001;
    private static final int NOTIF_WAKE_ID = 4002;
    private static final int SAMPLE_RATE = 16000;
    private static final double RMS_SPEECH_THRESHOLD = 220.0;

    private static volatile boolean running = false;

    private Model model;
    private volatile boolean pausedForCommand = false;
    private volatile boolean workerAlive = false;
    private Thread audioThread;
    private long lastTriggerMs = 0L;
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
            startForeground(NOTIF_BG_ID, buildForegroundNotification("Düşük güç uyandırma hazırlanıyor…"));
        } catch (SecurityException e) {
            running = false;
            stopSelf();
            return;
        }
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
            updateForegroundText("Komut dinleniyor (uyandırma beklemede)");
            return START_STICKY;
        }
        if (ACTION_RESUME.equals(action)) {
            pausedForCommand = false;
            updateForegroundText("Hazır: Yalnızca \"Hey Rota\" bekleniyor");
            return START_STICKY;
        }
        return START_STICKY;
    }

    private void initModel() {
        StorageService.unpack(this, "model-tr", "model",
                loadedModel -> {
                    this.model = loadedModel;
                    startAudioLoop();
                    updateForegroundText("Hazır: Yalnızca \"Hey Rota\" bekleniyor");
                },
                exception -> updateForegroundText("Ses modeli yüklenemedi: " + exception.getMessage()));
    }

    private void startAudioLoop() {
        if (model == null || workerAlive) return;
        workerAlive = true;
        audioThread = new Thread(() -> {
            int minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(minBuf, 6400);
            AudioRecord recorder = null;
            Recognizer recognizer = null;
            try {
                recorder = new AudioRecord(
                        MediaRecorder.AudioSource.VOICE_RECOGNITION,
                        SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufBytes);
                if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                    updateForegroundText("Mikrofon başlatılamadı (izin gerekli).");
                    return;
                }
                recognizer = new Recognizer(model, (float) SAMPLE_RATE);
                byte[] buffer = new byte[4096];
                recorder.startRecording();
                long speechHangoverUntil = 0L;

                while (workerAlive && running) {
                    if (pausedForCommand) {
                        Thread.sleep(250);
                        continue;
                    }
                    int read = recorder.read(buffer, 0, buffer.length);
                    if (read <= 0) {
                        Thread.sleep(60);
                        continue;
                    }
                    long now = System.currentTimeMillis();
                    double rms = computeRms(buffer, read);
                    if (rms >= RMS_SPEECH_THRESHOLD) {
                        speechHangoverUntil = now + 1500L;
                    }
                    // Skip Vosk decoding completely during quiet background to save battery
                    if (now > speechHangoverUntil) {
                        continue;
                    }
                    if (recognizer.acceptWaveForm(buffer, read)) {
                        checkWakePhrase(extractText(recognizer.getResult(), "text"));
                    } else {
                        checkWakePhrase(extractText(recognizer.getPartialResult(), "partial"));
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (recorder != null) {
                    try { recorder.stop(); } catch (Exception ignored) {}
                    try { recorder.release(); } catch (Exception ignored) {}
                }
                if (recognizer != null) {
                    try { recognizer.close(); } catch (Exception ignored) {}
                }
                workerAlive = false;
            }
        }, "RotaWakeLoop");
        audioThread.start();
    }

    private double computeRms(byte[] pcm, int bytes) {
        long sum = 0;
        int samples = bytes / 2;
        for (int i = 0; i + 1 < bytes; i += 2) {
            short s = (short) ((pcm[i] & 0xFF) | (pcm[i + 1] << 8));
            sum += (long) s * s;
        }
        return samples > 0 ? Math.sqrt((double) sum / samples) : 0.0;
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
            triggerWakeUp(raw);
        }
    }

    private boolean matchesWakeWord(String norm) {
        if (norm.contains("hey rota") || norm.contains("ey rota") || norm.contains("rota uyan")
                || norm.contains("uyan rota") || norm.contains("lan uyan") || norm.contains("rota dinle")
                || norm.contains("bisey dicem") || norm.contains("bir sey diyecegim")) {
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
        // Capture current screen BEFORE overlay opens
        RotaAccessibilityService acc = RotaAccessibilityService.getInstance();
        if (acc != null) {
            acc.captureScreenForAssistant(null);
        }

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm != null) {
            try {
                PowerManager.WakeLock screenLock = pm.newWakeLock(
                        PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "RotaAsistan:WakeScreen");
                screenLock.acquire(5000);
            } catch (Exception ignored) {}
        }

        Intent launch = new Intent(this, AssistOverlayActivity.class);
        launch.putExtra(EXTRA_WAKE_TRIGGERED, true);
        launch.putExtra("wake_phrase", heard);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        PendingIntent fullScreenPi = PendingIntent.getActivity(
                this, 77, launch, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            Notification.Builder b = Build.VERSION.SDK_INT >= 26
                    ? new Notification.Builder(this, CHANNEL_ALERT)
                    : new Notification.Builder(this);
            Notification alert = b
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle("Rota AI Dinliyor")
                    .setContentText("Komutunu söyleyebilirsin…")
                    .setFullScreenIntent(fullScreenPi, true)
                    .setContentIntent(fullScreenPi)
                    .setAutoCancel(true)
                    .setCategory(Notification.CATEGORY_CALL)
                    .build();
            nm.notify(NOTIF_WAKE_ID, alert);
            handler.postDelayed(() -> nm.cancel(NOTIF_WAKE_ID), 3500);
        }

        try {
            startActivity(launch);
        } catch (Exception ignored) {}
    }

    private void createChannels() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel bg = new NotificationChannel(
                CHANNEL_BG, "Hey Rota Uyandırma", NotificationManager.IMPORTANCE_LOW);
        bg.setDescription("Düşük güç modunda yalnızca uyandırma kelimesini bekler");
        nm.createNotificationChannel(bg);

        NotificationChannel alert = new NotificationChannel(
                CHANNEL_ALERT, "Rota Uyandırma Ekranı", NotificationManager.IMPORTANCE_HIGH);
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
                .setContentTitle("Rota AI · Uyandırma Beklemede")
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
        workerAlive = false;
        if (audioThread != null) {
            audioThread.interrupt();
        }
        if (model != null) {
            try { model.close(); } catch (Exception ignored) {}
            model = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
