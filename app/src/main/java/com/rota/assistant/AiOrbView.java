package com.rota.assistant;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.SweepGradient;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

/** Custom glowing neural orb with animated wave rings reacting to listening/thinking/speaking states. */
public final class AiOrbView extends View {
    public static final int MODE_IDLE = 0;
    public static final int MODE_LISTENING = 1;
    public static final int MODE_THINKING = 2;
    public static final int MODE_SPEAKING = 3;

    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint outerGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int mode = MODE_IDLE;
    private float phase = 0f;
    private float voiceEnergy = 0f;
    private ValueAnimator animator;

    public AiOrbView(Context context) {
        super(context);
        init();
    }

    public AiOrbView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(4f);
        animator = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2));
        animator.setDuration(2400);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(a -> {
            phase = (float) a.getAnimatedValue();
            invalidate();
        });
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (animator != null && !animator.isRunning()) animator.start();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        if (animator != null && animator.isRunning()) animator.cancel();
    }

    public void setMode(int newMode) {
        this.mode = newMode;
        if (newMode == MODE_IDLE) this.voiceEnergy = 0f;
        invalidate();
    }

    public void setVoiceEnergy(float rmsDb) {
        float norm = Math.max(0f, Math.min(1f, (rmsDb + 2f) / 12f));
        this.voiceEnergy = norm;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float maxR = Math.min(cx, cy) - 4f;
        if (maxR <= 4f) return;

        float pulse = (float) Math.sin(phase) * (mode == MODE_IDLE ? 0.04f : 0.10f) + voiceEnergy * 0.14f;
        float coreR = maxR * (0.58f + pulse);

        int cStart = mode == MODE_THINKING ? 0xFF8B5CF6 : (mode == MODE_LISTENING ? 0xFF38BDF8 : 0xFF10B981);
        int cMid = mode == MODE_SPEAKING ? 0xFF34D399 : 0xFF38BDF8;
        int cEnd = mode == MODE_THINKING ? 0xFFEC4899 : 0xFF10B981;

        // Outer ambient halo
        outerGlowPaint.setColor(cStart);
        outerGlowPaint.setAlpha(mode == MODE_IDLE ? 38 : 72);
        canvas.drawCircle(cx, cy, maxR * (0.88f + pulse * 0.6f), outerGlowPaint);

        // Rotating gradient ring
        SweepGradient sweep = new SweepGradient(cx, cy, new int[]{cStart, cMid, cEnd, cStart}, null);
        ringPaint.setShader(sweep);
        ringPaint.setAlpha(mode == MODE_IDLE ? 150 : 235);
        canvas.save();
        canvas.rotate((float) Math.toDegrees(phase), cx, cy);
        canvas.drawCircle(cx, cy, coreR + 5f, ringPaint);
        canvas.restore();

        // Inner core
        corePaint.setShader(sweep);
        canvas.drawCircle(cx, cy, coreR, corePaint);
    }
}
