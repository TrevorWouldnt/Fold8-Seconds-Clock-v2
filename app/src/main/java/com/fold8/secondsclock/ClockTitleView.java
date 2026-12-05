package com.fold8.secondsclock;

import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** The title scatters under a finger and reforms when the gesture ends. */
final class ClockTitleView extends TextView {
    private static final int VIOLET = 0xFFB694FF;
    private static final int MAX_CAPTURE_WIDTH = 680;
    private static final int MAX_CAPTURE_HEIGHT = 200;
    private static final int MAX_SAMPLE_CELLS = 8500;
    private static final int NO_POINTER = -1;
    private static final long SETTLE_MS = 640;
    private static final float SPRING = 145f;
    private static final float DAMPING = 13f;

    private final Paint points = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Runnable frame = this::advanceFrame;
    private final int touchSlop;
    private final float density;
    private final float pushRadius;
    private final float maxSpeed;

    private Dust dust;
    private boolean framePosted;
    private long lastFrameAt;
    private long releasedAt;
    private float textOpacity;

    private boolean ownsTouch;
    private int pointerId = NO_POINTER;
    private boolean isTap;
    private boolean sendingTouchClick;
    private float downX, downY;
    private float fingerX, fingerY;

    ClockTitleView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        pushRadius = 60f * density;
        maxSpeed = 850f * density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        setMinHeight(Math.round(50 * density));
        setAccessibilityHeading(true);
        setFocusable(true);
        setClickable(true);
        points.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override public boolean performClick() {
        super.performClick();
        if (!sendingTouchClick && pointerId == NO_POINTER && motionAllowed() && prepareDust()) {
            // Keyboard or accessibility activation has no finger position.
            disturb(getWidth() / 2f, getHeight() / 2f, 0f, 0f, true);
            releaseDust();
        }
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            if (!motionAllowed() || !prepareDust()) return super.onTouchEvent(event);
            ownsTouch = true;
            isTap = true;
            pointerId = event.getPointerId(0);
            downX = fingerX = event.getX();
            downY = fingerY = event.getY();
            setPressed(true);
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            disturb(fingerX, fingerY, 0f, 0f, true);
            scheduleFrame();
            return true;
        }
        if (!ownsTouch) return super.onTouchEvent(event);

        switch (action) {
            case MotionEvent.ACTION_MOVE:
                if (pointerId != NO_POINTER) {
                    int index = event.findPointerIndex(pointerId);
                    if (index >= 0) moveFinger(event.getX(index), event.getY(index));
                }
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                isTap = false;
                break;
            case MotionEvent.ACTION_POINTER_UP:
                if (event.getPointerId(event.getActionIndex()) == pointerId) endTouch();
                break;
            case MotionEvent.ACTION_UP:
                boolean click = pointerId != NO_POINTER && isTap && stayedNearDown(event.getX(), event.getY());
                endTouch();
                ownsTouch = false;
                if (click) {
                    sendingTouchClick = true;
                    try {
                        performClick();
                    } finally {
                        sendingTouchClick = false;
                    }
                }
                break;
            case MotionEvent.ACTION_CANCEL:
                endTouch();
                ownsTouch = false;
                break;
            default:
                break;
        }
        return true;
    }

    private void moveFinger(float x, float y) {
        // Let the page take over a vertical swipe after it leaves the title.
        if (y < -touchSlop || y > getHeight() + touchSlop) {
            endTouch();
            return;
        }
        if (x == fingerX && y == fingerY) return;
        isTap &= stayedNearDown(x, y);
        disturb(x, y, x - fingerX, y - fingerY, false);
        fingerX = x;
        fingerY = y;
        scheduleFrame();
    }

    private boolean stayedNearDown(float x, float y) {
        float dx = x - downX;
        float dy = y - downY;
        return dx * dx + dy * dy <= touchSlop * touchSlop;
    }

    private void endTouch() {
        if (pointerId == NO_POINTER) return;
        pointerId = NO_POINTER;
        isTap = false;
        setPressed(false);
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        releaseDust();
    }

    private boolean motionAllowed() {
        return isEnabled() && isAttachedToWindow() && isShown() && ValueAnimator.areAnimatorsEnabled();
    }

    private boolean prepareDust() {
        if (dust == null) dust = capture();
        if (dust == null) return false;
        textOpacity = 0f;
        lastFrameAt = SystemClock.uptimeMillis();
        return true;
    }

    private void releaseDust() {
        releasedAt = SystemClock.uptimeMillis();
        scheduleFrame();
    }

    private void disturb(float x, float y, float moveX, float moveY, boolean firstTouch) {
        float carryX = limit(moveX, 22f * density);
        float carryY = limit(moveY, 22f * density);
        float reachSquared = pushRadius * pushRadius;
        float kick = (firstTouch ? 9f : 2.8f) * density;
        float momentum = (firstTouch ? 320f : 75f) * density;
        for (Particle dot : dust.particles) {
            float dx = dot.x - x;
            float dy = dot.y - y;
            float distanceSquared = dx * dx + dy * dy;
            if (distanceSquared >= reachSquared) continue;
            float distance = (float) Math.sqrt(distanceSquared);
            float influence = 1f - distance / pushRadius;
            influence *= influence;
            float outwardX = distance > .01f ? dx / distance : (dot.violet ? 1f : -1f);
            float outwardY = distance > .01f ? dy / distance : -.6f;
            dot.x += influence * (outwardX * kick + carryX * .27f);
            dot.y += influence * (outwardY * kick + carryY * .27f);
            dot.vx = limit(dot.vx + influence * (outwardX * momentum + carryX * 9f), maxSpeed);
            dot.vy = limit(dot.vy + influence * (outwardY * momentum + carryY * 9f), maxSpeed);
        }
        invalidate();
    }

    private void scheduleFrame() {
        if (!framePosted) {
            framePosted = true;
            postOnAnimation(frame);
        }
    }

    private void advanceFrame() {
        framePosted = false;
        if (dust == null) return;
        long now = SystemClock.uptimeMillis();
        boolean held = pointerId != NO_POINTER;
        long releasedFor = held ? 0 : now - releasedAt;
        if (!motionAllowed() || releasedFor >= SETTLE_MS) {
            clearDust();
            return;
        }

        // Short integration steps keep the spring stable on both 60Hz and 120Hz displays.
        float seconds = Math.max(0, Math.min(40, now - lastFrameAt)) / 1000f;
        int steps = Math.max(1, (int) Math.ceil(seconds * 120f));
        for (int step = 0; step < steps; step++) integrate(seconds / steps, held);
        lastFrameAt = now;
        textOpacity = smooth((releasedFor - 320f) / (SETTLE_MS - 320f));
        invalidate();
        scheduleFrame();
    }

    private void integrate(float step, boolean held) {
        float reachSquared = pushRadius * pushRadius;
        float damping = 1f - DAMPING * step;
        float repulsion = 10500f * density;
        for (Particle dot : dust.particles) {
            float ax = (dot.homeX - dot.x) * SPRING;
            float ay = (dot.homeY - dot.y) * SPRING;
            if (held) {
                float dx = dot.x - fingerX;
                float dy = dot.y - fingerY;
                float distanceSquared = dx * dx + dy * dy;
                if (distanceSquared > .0001f && distanceSquared < reachSquared) {
                    float distance = (float) Math.sqrt(distanceSquared);
                    float influence = 1f - distance / pushRadius;
                    float force = repulsion * influence * influence / distance;
                    ax += dx * force;
                    ay += dy * force;
                }
            }
            dot.vx = limit((dot.vx + ax * step) * damping, maxSpeed);
            dot.vy = limit((dot.vy + ay * step) * damping, maxSpeed);
            dot.x += dot.vx * step;
            dot.y += dot.vy * step;
        }
    }

    @SuppressLint("WrongCall") // Rasterize the shaped title without its background or click highlight.
    private Dust capture() {
        int width = getWidth();
        int height = getHeight();
        if (getLayout() == null || length() == 0 || width <= 0 || height <= 0) return null;
        float scale = Math.min(1f, Math.min((float) MAX_CAPTURE_WIDTH / width,
                (float) MAX_CAPTURE_HEIGHT / height));
        int bitmapWidth = Math.max(1, Math.round(width * scale));
        int bitmapHeight = Math.max(1, Math.round(height * scale));
        int[] pixels = new int[bitmapWidth * bitmapHeight];
        Bitmap snapshot = Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(snapshot);
            canvas.scale(scale, scale);
            // The native TextView shapes ligatures, mixed directions, and fallback fonts.
            super.onDraw(canvas);
            snapshot.getPixels(pixels, 0, bitmapWidth, 0, 0, bitmapWidth, bitmapHeight);
        } finally {
            snapshot.recycle();
        }

        int boundedStep = (int) Math.ceil(Math.sqrt((float) pixels.length / MAX_SAMPLE_CELLS));
        int step = Math.max(2, Math.max(Math.round(1.7f * density * scale), boundedStep));
        List<Particle> particles = new ArrayList<>();
        for (int y = step / 2; y < bitmapHeight; y += step) {
            for (int x = step / 2; x < bitmapWidth; x += step) {
                if ((pixels[y * bitmapWidth + x] >>> 24) < 90) continue;
                boolean accent = (particles.size() * 13) % 7 < 3;
                particles.add(new Particle((x + .5f) / scale, (y + .5f) / scale, accent));
            }
        }
        return particles.isEmpty() ? null : new Dust(particles.toArray(new Particle[0]));
    }

    @Override protected void onDraw(Canvas canvas) {
        Dust current = dust;
        if (current == null) {
            super.onDraw(canvas);
            return;
        }
        if (textOpacity > 0f) {
            int layer = canvas.saveLayerAlpha(0, 0, getWidth(), getHeight(), Math.round(255f * textOpacity));
            super.onDraw(canvas);
            canvas.restoreToCount(layer);
        }
        int paleCount = 0;
        int violetCount = 0;
        for (Particle dot : current.particles) {
            if (dot.violet) {
                current.violet[violetCount++] = dot.x;
                current.violet[violetCount++] = dot.y;
            } else {
                current.pale[paleCount++] = dot.x;
                current.pale[paleCount++] = dot.y;
            }
        }
        float visible = 1f - textOpacity;
        points.setColor(getCurrentTextColor());
        points.setAlpha(Math.round(points.getAlpha() * visible));
        points.setStrokeWidth(1.25f * density);
        canvas.drawPoints(current.pale, 0, paleCount, points);
        points.setColor(VIOLET);
        points.setAlpha(Math.round(245f * visible));
        points.setStrokeWidth(1.85f * density);
        canvas.drawPoints(current.violet, 0, violetCount, points);
    }

    private static float limit(float value, float maximum) {
        return Math.max(-maximum, Math.min(maximum, value));
    }

    private static float smooth(float fraction) {
        float bounded = Math.max(0f, Math.min(1f, fraction));
        return bounded * bounded * (3f - 2f * bounded);
    }

    private void clearDust() {
        endTouch();
        ownsTouch = false;
        removeCallbacks(frame);
        framePosted = false;
        dust = null;
        invalidate();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible && dust != null) clearDust();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (dust != null) clearDust();
    }

    @Override protected void onTextChanged(CharSequence text, int start, int before, int after) {
        super.onTextChanged(text, start, before, after);
        if (dust != null) clearDust();
    }

    @Override protected void onDetachedFromWindow() {
        clearDust();
        super.onDetachedFromWindow();
    }

    private static final class Particle {
        final float homeX, homeY;
        final boolean violet;
        float x, y, vx, vy;

        Particle(float x, float y, boolean violet) {
            homeX = this.x = x;
            homeY = this.y = y;
            this.violet = violet;
        }
    }

    private static final class Dust {
        final Particle[] particles;
        final float[] pale, violet;

        Dust(Particle[] particles) {
            this.particles = particles;
            pale = new float[particles.length * 2];
            violet = new float[particles.length * 2];
        }
    }
}
