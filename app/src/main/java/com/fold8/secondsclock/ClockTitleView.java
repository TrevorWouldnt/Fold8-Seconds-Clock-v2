package com.fold8.secondsclock;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.icu.text.BreakIterator;
import android.text.Layout;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** A heading whose text briefly scatters and settles back into place when tapped. */
final class ClockTitleView extends TextView {
    private static final int VIOLET = 0xFFB694FF;
    private static final int MAX_CAPTURE_WIDTH = 680;
    private static final int MAX_CAPTURE_HEIGHT = 200;
    private static final long BURST_DURATION_MS = 920;

    private final Paint points = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int touchSlop;
    private final float density;
    private ValueAnimator animator;
    private Burst burst;
    private float progress;
    private float downX;
    private float downY;
    private boolean validTap;
    private float tapX = Float.NaN;
    private float tapY = Float.NaN;

    ClockTitleView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        setMinHeight(Math.round(50 * density));
        setAccessibilityHeading(true);
        setFocusable(true);
        setClickable(true);
        points.setStrokeCap(Paint.Cap.ROUND);
        ring.setColor(VIOLET);
        ring.setStrokeWidth(1.2f * density);
        ring.setStyle(Paint.Style.STROKE);
    }

    @Override public boolean performClick() {
        super.performClick();
        float x = Float.isNaN(tapX) ? getWidth() / 2f : tapX;
        float y = Float.isNaN(tapY) ? getHeight() / 2f : tapY;
        tapX = tapY = Float.NaN;
        animateLetters(x, y);
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                validTap = true;
                downX = event.getX();
                downY = event.getY();
                tapX = tapY = Float.NaN;
                break;
            case MotionEvent.ACTION_MOVE:
                validTap &= stayedNearDown(event);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                validTap = false;
                break;
            case MotionEvent.ACTION_UP:
                if (!validTap || !stayedNearDown(event)) {
                    MotionEvent cancel = MotionEvent.obtain(event);
                    cancel.setAction(MotionEvent.ACTION_CANCEL);
                    try {
                        return super.onTouchEvent(cancel);
                    } finally {
                        cancel.recycle();
                    }
                }
                tapX = event.getX();
                tapY = event.getY();
                validTap = false;
                break;
            default:
                break;
        }
        return super.onTouchEvent(event);
    }

    private boolean stayedNearDown(MotionEvent event) {
        float dx = event.getX() - downX;
        float dy = event.getY() - downY;
        return dx * dx + dy * dy <= touchSlop * touchSlop;
    }

    private void animateLetters(float x, float y) {
        clearBurst();
        if (!isAttachedToWindow() || !isShown() || !ValueAnimator.areAnimatorsEnabled()) return;
        Burst captured = capture(x, y);
        if (captured == null) return;
        burst = captured;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(BURST_DURATION_MS);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(value -> {
            progress = (float) value.getAnimatedValue();
            invalidate();
        });
        animator.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator ended) {
                if (animator == ended) clearBurst();
            }
        });
        animator.start();
    }

    @SuppressLint("WrongCall") // Capture just the native text, excluding the view background and overlays.
    private Burst capture(float originX, float originY) {
        Layout layout = getLayout();
        int width = getWidth();
        int height = getHeight();
        if (layout == null || layout.getText().length() == 0 || width <= 0 || height <= 0) return null;
        float scale = Math.min(1f, Math.min((float) MAX_CAPTURE_WIDTH / width,
                (float) MAX_CAPTURE_HEIGHT / height));
        int bitmapWidth = Math.max(1, Math.round(width * scale));
        int bitmapHeight = Math.max(1, Math.round(height * scale));
        int[] pixels = new int[bitmapWidth * bitmapHeight];
        Bitmap snapshot = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(snapshot);
            canvas.scale(scale, scale);
            // Draw the native TextView so ligatures, mixed-direction runs and fallback fonts stay shaped.
            super.onDraw(canvas);
            snapshot.getPixels(pixels, 0, bitmapWidth, 0, 0, bitmapWidth, bitmapHeight);
        } finally {
            snapshot.recycle();
        }

        BreakIterator clusters = BreakIterator.getCharacterInstance(getTextLocale());
        clusters.setText(layout.getText().toString());
        int[] clusterStarts = new int[layout.getText().length() + 1];
        int start = clusters.first();
        for (int end = clusters.next(); end != BreakIterator.DONE; end = clusters.next()) {
            for (int offset = start; offset < end; offset++) clusterStarts[offset] = start;
            start = end;
        }
        clusterStarts[start] = start;
        float left = getTotalPaddingLeft() - getScrollX();
        float top = getTotalPaddingTop() - getScrollY();
        int step = Math.max(2, Math.round(1.7f * density * scale));
        List<Particle> particles = new ArrayList<>();
        for (int sy = step / 2; sy < bitmapHeight; sy += step) {
            float y = (sy + 0.5f) / scale;
            int line = layout.getLineForVertical(Math.round(y - top));
            for (int sx = step / 2; sx < bitmapWidth; sx += step) {
                if ((pixels[sy * bitmapWidth + sx] >>> 24) < 90) continue;
                float x = (sx + 0.5f) / scale;
                int offset = layout.getOffsetForHorizontal(line, x - left);
                int cluster = clusterStarts[Math.min(offset, clusterStarts.length - 1)];
                float glyphX = left + layout.getPrimaryHorizontal(cluster);
                particles.add(new Particle(x, y, glyphX, originX, width, density, cluster, particles.size()));
            }
        }
        return particles.isEmpty() ? null : new Burst(particles, originX, originY);
    }

    @Override protected void onDraw(Canvas canvas) {
        Burst current = burst;
        if (current == null) {
            super.onDraw(canvas);
            return;
        }

        float opacity = Math.max(1f - smooth(0f, .16f, progress), smooth(.64f, 1f, progress));
        int layer = canvas.saveLayerAlpha(0, 0, getWidth(), getHeight(), Math.round(255f * opacity));
        super.onDraw(canvas);
        canvas.restoreToCount(layer);

        int paleCount = 0;
        int violetCount = 0;
        for (Particle dot : current.particles) {
            float phase = clamp((progress - dot.delay) / (1f - dot.delay));
            float travel = travel(phase);
            float x = dot.x + dot.dx * travel;
            float y = dot.y + dot.dy * travel - 7f * density * travel * travel;
            if (dot.violet) {
                current.violet[violetCount++] = x;
                current.violet[violetCount++] = y;
            } else {
                current.pale[paleCount++] = x;
                current.pale[paleCount++] = y;
            }
        }
        float visibility = smooth(0f, .1f, progress) * (1f - smooth(.66f, 1f, progress));
        points.setColor(getCurrentTextColor());
        points.setAlpha(Math.round(points.getAlpha() * visibility));
        points.setStrokeWidth(1.25f * density);
        canvas.drawPoints(current.pale, 0, paleCount, points);
        points.setColor(VIOLET);
        points.setAlpha(Math.round(245f * visibility));
        points.setStrokeWidth(1.85f * density);
        canvas.drawPoints(current.violet, 0, violetCount, points);

        if (progress < .38f) {
            float wave = progress / .38f;
            ring.setAlpha(Math.round(125f * (1f - wave) * smooth(0f, .22f, wave)));
            canvas.drawCircle(current.originX, current.originY, (4f + 38f * wave) * density, ring);
        }
    }

    private static float travel(float phase) {
        if (phase <= .23f) return 1f - (float) Math.pow(1f - phase / .23f, 3);
        float recovery = (phase - .23f) / .77f;
        float remaining = 1f - recovery;
        return remaining * remaining * (float) Math.cos(recovery * 6.6f);
    }

    private static float smooth(float start, float end, float value) {
        float fraction = clamp((value - start) / (end - start));
        return fraction * fraction * (3f - 2f * fraction);
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    private void clearBurst() {
        if (animator != null) {
            ValueAnimator previous = animator;
            animator = null;
            previous.removeAllUpdateListeners();
            previous.removeAllListeners();
            previous.cancel();
        }
        burst = null;
        progress = 0f;
        invalidate();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible && animator != null) clearBurst();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (animator != null) clearBurst();
    }

    @Override protected void onTextChanged(CharSequence text, int start, int before, int after) {
        super.onTextChanged(text, start, before, after);
        if (animator != null) clearBurst();
    }

    @Override protected void onDetachedFromWindow() {
        clearBurst();
        super.onDetachedFromWindow();
    }

    private static final class Particle {
        final float x, y, dx, dy, delay;
        final boolean violet;

        Particle(float x, float y, float glyphX, float originX, int width, float density,
                int cluster, int index) {
            this.x = x;
            this.y = y;
            float fromTap = glyphX - originX;
            float wing = fromTap == 0 ? (cluster % 2 == 0 ? -1 : 1) : Math.signum(fromTap);
            float drift = (index * 37 % 29) / 28f;
            dx = density * (wing * (5f + (cluster * 7 % 13)) + (drift - .5f) * 17f);
            dy = density * ((cluster % 2 == 0 ? -6f : 6f) + (drift - .5f) * 20f);
            delay = Math.min(.19f, Math.abs(fromTap) / Math.max(1, width) * .23f);
            violet = (index * 13 + cluster) % 7 < 3;
        }
    }

    private static final class Burst {
        final List<Particle> particles;
        final float[] pale, violet;
        final float originX, originY;

        Burst(List<Particle> particles, float originX, float originY) {
            this.particles = particles;
            pale = new float[particles.size() * 2];
            violet = new float[particles.size() * 2];
            this.originX = originX;
            this.originY = originY;
        }
    }
}
