package com.rota.assistant;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * Optional floating translucent mini orb over any app/game.
 * Zero microphone battery drain: captures current screen and opens AssistOverlayActivity on tap.
 */
public final class FloatingOrbService extends Service {
    private static final String CHANNEL = "rota_floating_orb";
    private static final int NOTIF_ID = 4101;
    private static volatile boolean running = false;

    private WindowManager wm;
    private View orbView;

    public static boolean isRunning() {
        return running;
    }

    public static void startService(Context ctx) {
        if (!Settings.canDrawOverlays(ctx)) return;
        Intent i = new Intent(ctx, FloatingOrbService.class);
        if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i);
        else ctx.startService(i);
    }

    public static void stopService(Context ctx) {
        ctx.stopService(new Intent(ctx, FloatingOrbService.class));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (!Settings.canDrawOverlays(this)) {
            stopSelf();
            return;
        }
        running = true;
        createChannel();
        startForeground(NOTIF_ID, buildNotif());
        showOrb();
    }

    private void showOrb() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        if (wm == null) return;

        float d = getResources().getDisplayMetrics().density;
        int size = Math.round(52 * d);

        TextView btn = new TextView(this);
        btn.setText("✦");
        btn.setTextSize(22);
        btn.setTextColor(0xFF070B12);
        btn.setGravity(Gravity.CENTER);
        btn.setBackgroundResource(R.drawable.bg_orb_glow);
        btn.setAlpha(0.88f);

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                size, size, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        params.x = Math.round(12 * d);
        params.y = Math.round(240 * d);

        btn.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float touchX, touchY;
            boolean moved;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = params.x;
                        initY = params.y;
                        touchX = e.getRawX();
                        touchY = e.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(touchX - e.getRawX());
                        int dy = Math.round(e.getRawY() - touchY);
                        if (Math.abs(dx) > 10 || Math.abs(dy) > 10) moved = true;
                        params.x = initX + dx;
                        params.y = initY + dy;
                        wm.updateViewLayout(btn, params);
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            summonAssistant();
                        }
                        return true;
                }
                return false;
            }
        });

        orbView = btn;
        wm.addView(orbView, params);
    }

    private void summonAssistant() {
        RotaAccessibilityService acc = RotaAccessibilityService.getInstance();
        if (acc != null) {
            acc.captureScreenForAssistant((b64, bmp) -> launchOverlay());
        } else {
            launchOverlay();
        }
    }

    private void launchOverlay() {
        Intent i = new Intent(this, AssistOverlayActivity.class)
                .putExtra(WakeWordService.EXTRA_WAKE_TRIGGERED, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try { startActivity(i); } catch (Exception ignored) {}
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.createNotificationChannel(new NotificationChannel(
                    CHANNEL, "Rota Yüzen Küre", NotificationManager.IMPORTANCE_MIN));
        }
    }

    private Notification buildNotif() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Rota Yüzen Küre Aktif")
                .setContentText("Herhangi bir ekranda tek dokunuşla Rota'yı çağır")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        running = false;
        if (wm != null && orbView != null) {
            try { wm.removeView(orbView); } catch (Exception ignored) {}
            orbView = null;
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
