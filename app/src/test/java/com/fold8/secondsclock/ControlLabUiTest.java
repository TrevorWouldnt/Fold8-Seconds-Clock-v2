package com.fold8.secondsclock;

import static org.junit.Assert.*;

import android.content.Intent;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.util.ReflectionHelpers;

import java.util.concurrent.TimeUnit;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@LooperMode(LooperMode.Mode.PAUSED)
public class ControlLabUiTest {
    @Test public void originalClockStudioPreviewBubbleAndPresetsRemainAvailable() {
        ActivityController<ControlLabActivity> controller =
                Robolectric.buildActivity(ControlLabActivity.class).setup();
        try {
            ControlLabActivity activity = controller.get();
            View content = activity.getWindow().getDecorView();
            assertNotNull(find(content, Switch.class, "Enable clock customization"));
            assertNotNull(find(content, Switch.class, "Show bubble behind clock"));
            assertNotNull(find(content, Switch.class, "Double-tap clock to toggle bubble"));
            TextView previewLabel = ReflectionHelpers.getField(activity, "previewLabel");
            assertNotNull(previewLabel);
            assertTrue(previewLabel.getText().toString().contains("PREVIEW"));
            assertNotNull(find(content, Button.class, "Save A"));
            assertNotNull(find(content, Button.class, "Load B"));
            Button hub = find(content, Button.class,
                    "Open Control Center  •  Diagnostics / Tools / Looks");
            assertNotNull(hub);
            hub.performClick();
            Intent launched = Shadows.shadowOf(activity).getNextStartedActivityForResult().intent;
            assertEquals(LabHubActivity.class.getName(), launched.getComponent().getClassName());
        } finally { controller.pause().stop().destroy(); }
    }

    @Test public void controlCenterKeepsAllTabsAndDoesNotExecuteRootAtStartup() {
        ActivityController<LabHubActivity> controller =
                Robolectric.buildActivity(LabHubActivity.class).setup();
        try {
            LabHubActivity activity = controller.get();
            View content = activity.getWindow().getDecorView();
            assertNotNull(find(content, Button.class, "Clock"));
            assertNotNull(find(content, Button.class, "Themes"));
            assertNotNull(find(content, Button.class, "Device"));
            Button root = find(content, Button.class, "Root");
            assertNotNull(root);
            assertNotNull(find(content, Button.class, "Inspect applied clock"));
            root.performClick();
            assertEquals("Opening the toolbox must not run any root command", 0L,
                    (long) ReflectionHelpers.<Long>getField(activity, "rootTaskId"));
        } finally { controller.pause().stop().destroy(); }
    }

    @Test public void dashboardKeepsPreviewAndShortcutsUsableOnCoverAndInnerWidths() {
        RuntimeEnvironment.getApplication().getSharedPreferences("clock_seconds_ui", 0)
                .edit().putBoolean("auto_update", false).commit();
        ActivityController<ClockSecondsActivity> controller =
                Robolectric.buildActivity(ClockSecondsActivity.class).create().start().resume();
        try {
            ClockSecondsActivity activity = controller.get();
            ScrollView root = ReflectionHelpers.getField(activity, "scroll");
            TextView clock = ReflectionHelpers.getField(activity, "dashboardClock");
            for (int width : new int[] {320, 760}) {
                int widthPixels = dimension(activity, width);
                int heightPixels = dimension(activity, 800);
                root.measure(View.MeasureSpec.makeMeasureSpec(widthPixels, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(heightPixels, View.MeasureSpec.EXACTLY));
                root.layout(0, 0, widthPixels, heightPixels);
                assertEquals(dimension(activity, Math.min(width, 620)), root.getChildAt(0).getWidth());
                assertTrue(clock.getWidth() > dimension(activity, 160));
                assertTrue(clock.length() >= 4);
                assertEquals(1, clock.getLayout().getLineCount());
            }

            Switch seconds = find(root, Switch.class, activity.getString(R.string.clock_seconds_tile_label));
            assertNotNull(seconds);
            assertTrue(seconds.isChecked());
            seconds.performClick();
            assertFalse(ClockConfig.loadLocal(activity).seconds);

            ClockTitleView title = find(root, ClockTitleView.class, activity.getString(R.string.clock_seconds_title));
            assertNotNull(title);
            assertTrue(title.isClickable());
            assertNotNull(find(root, Button.class, activity.getString(R.string.clock_seconds_tasks)));
            Button studio = find(root, Button.class, activity.getString(R.string.clock_seconds_control_lab));
            assertNotNull(studio);
            studio.performClick();
            Intent launched = Shadows.shadowOf(activity).getNextStartedActivity();
            assertEquals(ControlLabActivity.class.getName(), launched.getComponent().getClassName());
        } finally { controller.pause().stop().destroy(); }
    }

    @Test public void dashboardDistinguishesNoReplyNoClockAndALiveClock() {
        RuntimeEnvironment.getApplication().getSharedPreferences("clock_seconds_ui", 0)
                .edit().putBoolean("auto_update", false).commit();
        ActivityController<ClockSecondsActivity> controller =
                Robolectric.buildActivity(ClockSecondsActivity.class).create().start().resume();
        try {
            ClockSecondsActivity activity = controller.get();
            TextView status = ReflectionHelpers.getField(activity, "detectionStatus");
            Button recheck = ReflectionHelpers.getField(activity, "recheckConnection");
            assertEquals(activity.getString(R.string.clock_seconds_connection_checking), status.getText());
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(5, TimeUnit.SECONDS);
            assertEquals(activity.getString(R.string.clock_seconds_connection_inactive), status.getText());

            recheck.performClick();
            long first = ClockExtras.loadLocal(activity).detectionRequest;
            assertTrue(ClockExtras.reportDetected(activity, "", first));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(activity.getString(R.string.clock_seconds_connection_no_clock), status.getText());

            recheck.performClick();
            long second = ClockExtras.loadLocal(activity).detectionRequest;
            assertTrue(ClockExtras.reportDetected(activity, "clock", second));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertEquals(activity.getString(R.string.clock_seconds_detected, "clock"), status.getText());

            controller.pause().stop().restart().start().resume();
            assertEquals(activity.getString(R.string.clock_seconds_connection_checking), status.getText());
        } finally { controller.pause().stop().destroy(); }
    }

    private static int dimension(ClockSecondsActivity activity, int dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }

    private static <T extends TextView> T find(View root, Class<T> type, String text) {
        if (type.isInstance(root) && text.contentEquals(((TextView) root).getText())) return type.cast(root);
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                T found = find(group.getChildAt(i), type, text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
