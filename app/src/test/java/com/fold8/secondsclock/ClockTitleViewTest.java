package com.fold8.secondsclock;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35, qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class ClockTitleViewTest {
    private static final float CENTER_X = 150;
    private static final float CENTER_Y = 48;
    private static final Duration SETTLE_TIME = Duration.ofMillis(900);

    @Test public void pointerDownAndBothWiggleAxesMoveTheHeadingBeforeRelease() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            ClockTitleView title = heading(controller.get());
            Bitmap resting = draw(title);
            long downTime = SystemClock.uptimeMillis();

            touch(title, MotionEvent.ACTION_DOWN, downTime, 0, CENTER_X, CENTER_Y);
            Bitmap pressed = draw(title);
            assertFalse("The down event already changes the rendered title", resting.sameAs(pressed));

            touch(title, MotionEvent.ACTION_MOVE, downTime, 16, CENTER_X + 28, CENTER_Y);
            Bitmap horizontal = draw(title);
            assertFalse("A horizontal wiggle changes the held pixels", pressed.sameAs(horizontal));

            touch(title, MotionEvent.ACTION_MOVE, downTime, 32, CENTER_X, CENTER_Y + 28);
            Bitmap vertical = draw(title);
            assertFalse("A vertical wiggle produces a different held frame", horizontal.sameAs(vertical));
            assertFalse("The title stays scattered while the pointer is held", resting.sameAs(vertical));

            touch(title, MotionEvent.ACTION_UP, downTime, 48, CENTER_X, CENTER_Y + 28);
            settle();
            assertResting(title, resting);

            downTime = SystemClock.uptimeMillis();
            touch(title, MotionEvent.ACTION_DOWN, downTime, 0, CENTER_X - 75, CENTER_Y);
            Bitmap offsetPress = draw(title);
            assertFalse("The initial displacement responds to where the finger lands",
                    pressed.sameAs(offsetPress));
            touch(title, MotionEvent.ACTION_UP, downTime, 16, CENTER_X - 75, CENTER_Y);
            settle();
            assertResting(title, resting);

            pressed.recycle();
            horizontal.recycle();
            vertical.recycle();
            offsetPress.recycle();
            resting.recycle();
        }
    }

    @Test public void leavingVerticallyOrCancelingReleasesParentAndSettles() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            ClockTitleView title = heading(controller.get());
            TrackingParent parent = (TrackingParent) title.getParent();
            Bitmap resting = draw(title);

            long downTime = SystemClock.uptimeMillis();
            touch(title, MotionEvent.ACTION_DOWN, downTime, 0, CENTER_X, CENTER_Y);
            touch(title, MotionEvent.ACTION_MOVE, downTime, 16, CENTER_X, CENTER_Y + 25);
            assertTrue("The heading handles movement inside its bounds", parent.interceptionDisallowed);
            touch(title, MotionEvent.ACTION_MOVE, downTime, 32, CENTER_X, title.getHeight() + 30);
            assertFalse("A vertical drag beyond the heading returns control to the parent",
                    parent.interceptionDisallowed);
            touch(title, MotionEvent.ACTION_CANCEL, downTime, 48, CENTER_X, title.getHeight() + 30);
            settle();
            assertResting(title, resting);

            downTime = SystemClock.uptimeMillis();
            touch(title, MotionEvent.ACTION_DOWN, downTime, 0, CENTER_X, CENTER_Y);
            touch(title, MotionEvent.ACTION_MOVE, downTime, 16, CENTER_X + 28, CENTER_Y);
            assertTrue(parent.interceptionDisallowed);
            touch(title, MotionEvent.ACTION_CANCEL, downTime, 32, CENTER_X + 28, CENTER_Y);
            assertFalse("Cancel clears the interception request", parent.interceptionDisallowed);
            settle();
            assertResting(title, resting);
            resting.recycle();
        }
    }

    @Test public void accessibilityClickStillAnimatesAndRestoresShapedText() {
        try (ActivityController<Activity> controller = Robolectric.buildActivity(Activity.class).setup()) {
            ClockTitleView title = heading(controller.get());
            Bitmap resting = draw(title);

            assertTrue(title.isAccessibilityHeading());
            assertTrue(title.isFocusable());
            assertTrue(title.performClick());
            Bitmap activated = draw(title);
            assertFalse("A click without a pointer animates the heading", resting.sameAs(activated));

            settle();
            assertResting(title, resting);
            activated.recycle();
            resting.recycle();
        }
    }

    private static ClockTitleView heading(Activity activity) {
        ClockTitleView title = new ClockTitleView(activity);
        title.setText("الساعة بالثواني · Clock Seconds");
        title.setTextColor(Color.WHITE);
        title.setTextSize(25);
        TrackingParent root = new TrackingParent(activity);
        root.addView(title, new FrameLayout.LayoutParams(300, 105));
        activity.setContentView(root);
        shadowOf(Looper.getMainLooper()).idle();
        int width = View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY);
        int height = View.MeasureSpec.makeMeasureSpec(105, View.MeasureSpec.EXACTLY);
        title.measure(width, height);
        title.layout(0, 0, 300, 105);
        assertTrue(title.isAttachedToWindow());
        assertTrue(title.isShown());
        return title;
    }

    private static void settle() {
        shadowOf(Looper.getMainLooper()).idleFor(SETTLE_TIME);
    }

    private static void assertResting(ClockTitleView title, Bitmap resting) {
        Bitmap actual = draw(title);
        assertTrue("The shaped title has returned to the exact original pixels", resting.sameAs(actual));
        actual.recycle();
    }

    private static Bitmap draw(ClockTitleView title) {
        Bitmap bitmap = Bitmap.createBitmap(title.getWidth(), title.getHeight(), Bitmap.Config.ARGB_8888);
        title.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static void touch(ClockTitleView title, int action, long downTime,
                              long elapsedMillis, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, downTime + elapsedMillis, action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            title.dispatchTouchEvent(event);
        } finally {
            event.recycle();
        }
    }

    private static final class TrackingParent extends FrameLayout {
        boolean interceptionDisallowed;

        TrackingParent(Context context) {
            super(context);
        }

        @Override public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
            interceptionDisallowed = disallowIntercept;
            super.requestDisallowInterceptTouchEvent(disallowIntercept);
        }
    }
}
