package com.rota.assistant;

import android.app.WallpaperManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.service.wallpaper.WallpaperService;
import android.view.SurfaceHolder;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Random;

/**
 * Built-in Live Wallpaper Service rendering either the captured/chosen image with live aurora particles
 * or a soothing animated Midnight Slate gradient.
 */
public final class RotaLiveWallpaperService extends WallpaperService {
    private static final String BACKDROP_FILE = "live_wallpaper_bg.jpg";

    public static void saveBackdropBitmap(Context ctx, Bitmap bmp) {
        if (bmp == null) return;
        File f = new File(ctx.getFilesDir(), BACKDROP_FILE);
        try (FileOutputStream out = new FileOutputStream(f)) {
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out);
        } catch (Exception ignored) {}
    }

    public static boolean openLiveWallpaperPicker(Context ctx) {
        try {
            Intent i = new Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER);
            i.putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                    new ComponentName(ctx, RotaLiveWallpaperService.class));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
            return true;
        } catch (Exception e) {
            try {
                Intent fallback = new Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(fallback);
                return true;
            } catch (Exception ignored) {
                return false;
            }
        }
    }

    @Override
    public Engine onCreateEngine() {
        return new RotaEngine();
    }

    private final class RotaEngine extends Engine {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint particlePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[][] particles = new float[28][4]; // xNorm, yNorm, radius, speed
        private Bitmap backdrop;
        private boolean visible = false;
        private float phase = 0f;

        private final Runnable drawRunner = this::drawFrame;

        RotaEngine() {
            Random r = new Random();
            for (int i = 0; i < particles.length; i++) {
                particles[i][0] = r.nextFloat();
                particles[i][1] = r.nextFloat();
                particles[i][2] = 3f + r.nextFloat() * 7f;
                particles[i][3] = 0.0015f + r.nextFloat() * 0.003f;
            }
        }

        private void loadBackdrop() {
            File f = new File(getFilesDir(), BACKDROP_FILE);
            if (f.exists()) {
                try {
                    backdrop = BitmapFactory.decodeFile(f.getAbsolutePath());
                } catch (Exception ignored) {}
            }
        }

        @Override
        public void onVisibilityChanged(boolean visible) {
            this.visible = visible;
            if (visible) {
                loadBackdrop();
                handler.post(drawRunner);
            } else {
                handler.removeCallbacks(drawRunner);
            }
        }

        @Override
        public void onSurfaceDestroyed(SurfaceHolder holder) {
            super.onSurfaceDestroyed(holder);
            visible = false;
            handler.removeCallbacks(drawRunner);
        }

        private void drawFrame() {
            SurfaceHolder holder = getSurfaceHolder();
            Canvas c = null;
            try {
                c = holder.lockCanvas();
                if (c != null) {
                    int w = c.getWidth(), h = c.getHeight();
                    if (backdrop != null && !backdrop.isRecycled()) {
                        Rect src = new Rect(0, 0, backdrop.getWidth(), backdrop.getHeight());
                        Rect dst = new Rect(0, 0, w, h);
                        c.drawBitmap(backdrop, src, dst, null);
                        paint.setShader(null);
                        paint.setColor(0x2811151C);
                        c.drawRect(0, 0, w, h, paint);
                    } else {
                        paint.setShader(new LinearGradient(
                                0, 0, w, h,
                                new int[]{0xFF11151C, 0xFF1A2538, 0xFF1D353C, 0xFF11151C},
                                new float[]{0f, 0.35f, 0.72f, 1f},
                                Shader.TileMode.CLAMP));
                        c.drawRect(0, 0, w, h, paint);
                    }

                    phase += 0.03f;
                    for (int i = 0; i < particles.length; i++) {
                        particles[i][1] -= particles[i][3];
                        if (particles[i][1] < -0.05f) particles[i][1] = 1.05f;
                        float px = particles[i][0] * w + (float) Math.sin(phase + i) * 14f;
                        float py = particles[i][1] * h;
                        particlePaint.setColor(i % 2 == 0 ? 0xFF4FD1C5 : 0xFF818CF8);
                        particlePaint.setAlpha(75);
                        c.drawCircle(px, py, particles[i][2], particlePaint);
                    }
                }
            } catch (Exception ignored) {
            } finally {
                if (c != null) {
                    try { holder.unlockCanvasAndPost(c); } catch (Exception ignored) {}
                }
            }
            handler.removeCallbacks(drawRunner);
            if (visible) handler.postDelayed(drawRunner, 33);
        }
    }
}
