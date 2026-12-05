package com.fold8.secondsclock;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import java.time.Duration;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ClockTitleViewTest {
    @Test public void clickScattersShapedHeadingAndReformsIt() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            ClockTitleView title = heading(controller.get());
            Bitmap resting = draw(title);

            assertTrue(title.isAccessibilityHeading());
            assertTrue(title.performClick());
            ValueAnimator animation = ReflectionHelpers.getField(title, "animator");
            assertNotNull("Tap must activate the burst on a visible heading", animation);
            animation.setCurrentFraction(.34f);
            assertFalse(resting.sameAs(draw(title)));

            animation.end();
            assertTrue(resting.sameAs(draw(title)));
        }
    }

    @Test public void dragAcrossHeadingDoesNotPlayBurst() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            ClockTitleView title = heading(controller.get());
            Bitmap resting = draw(title);

            touch(title, MotionEvent.ACTION_DOWN, 40, 100);
            touch(title, MotionEvent.ACTION_MOVE, 100, 120);
            touch(title, MotionEvent.ACTION_UP, 100, 140);
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(315));

            assertTrue(resting.sameAs(draw(title)));
        }
    }

    private static ClockTitleView heading(Activity activity) {
        ClockTitleView title = new ClockTitleView(activity);
        title.setText("الساعة بالثواني · Clock Seconds");
        title.setTextColor(Color.WHITE);
        title.setTextSize(25);
        FrameLayout root = new FrameLayout(activity);
        root.addView(title, new FrameLayout.LayoutParams(300, 105));
        activity.setContentView(root);
        shadowOf(Looper.getMainLooper()).idle();
        int width = View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(105, View.MeasureSpec.EXACTLY);
        title.measure(width, height);
        title.layout(0, 0, 300, 105);
        assertTrue(title.isAttachedToWindow());
        return title;
    }

    private static Bitmap draw(ClockTitleView title) {
        Bitmap bitmap = Bitmap.createBitmap(title.getWidth(), title.getHeight(), Bitmap.Config.ARGB_8888);
        title.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static void touch(ClockTitleView title, int action, float x, long time) {
        MotionEvent event = MotionEvent.obtain(100, time, action, x, 40, 0);
        try {
            title.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }
}
