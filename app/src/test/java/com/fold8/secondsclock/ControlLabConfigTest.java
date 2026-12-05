package com.fold8.secondsclock;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.database.ContentObserver;
import android.database.Cursor;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ContentProviderController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;
import org.robolectric.shadows.ShadowBinder;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@LooperMode(LooperMode.Mode.PAUSED)
public class ControlLabConfigTest {
    private Context context;
    private ContentProviderController<ClockSettingsProvider> controller;
    private ClockSettingsProvider provider;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.createDeviceProtectedStorageContext()
                .getSharedPreferences("fold8_control_lab", 0).edit().clear().commit();
        context.createDeviceProtectedStorageContext()
                .getSharedPreferences("clock_seconds_features", 0).edit().clear().commit();
        controller = Robolectric.buildContentProvider(ClockSettingsProvider.class)
                .create(ClockConfig.AUTHORITY);
        provider = controller.get();
        ShadowBinder.setCallingUid(Process.myUid());
        assertTrue(ClockConfig.save(context, ClockConfig.defaults()));
    }

    @After public void tearDown() {
        ShadowBinder.reset();
        controller.shutdown();
    }

    @Test public void deviceProtectedSettingsAndProviderPreserveEveryClockOption() {
        ClockConfig c = detailedConfig();
        assertSameConfig(c, c.copy());
        assertTrue(ClockConfig.save(context, c));
        assertSameConfig(c, ClockConfig.loadLocal(context));
        assertSameConfig(c, ClockConfig.loadRemote(context));
        assertEquals(129, context.createDeviceProtectedStorageContext()
                .getSharedPreferences("fold8_control_lab", 0).getInt("scale", 0));
        try (Cursor cursor = provider.query(ClockConfig.CONTENT_URI, null, null, null, null)) {
            assertEquals(ClockConfig.CONTENT_URI, cursor.getNotificationUri());
        }
    }

    @Test public void bubbleGestureTogglesBubbleAndDisablesAutoWithoutChangingSeconds() {
        ClockConfig c = detailedConfig();
        c.bubbleEnabled = false;
        c.bubbleAuto = true;
        c.doubleTapBubble = true;
        c.seconds = false;
        c.shadeSeconds = true;
        ClockConfig.save(context, c);
        installSystemUi(12_999, true);
        ShadowBinder.setCallingUid(12_999);
        assertTrue(ClockConfig.toggleBubbleRemote(context));
        ClockConfig result = ClockConfig.loadLocal(context);
        assertTrue(result.bubbleEnabled);
        assertFalse(result.bubbleAuto);
        assertFalse(result.seconds);
        assertTrue(result.shadeSeconds);
        assertEquals(c.bubblePadding, result.bubblePadding);
        assertFalse(ClockConfig.toggleBubbleRemote(context));
    }

    @Test public void shadeGestureHasIndependentOptInAndDoesNotChangeStatusOrBubble() {
        installSystemUi(12_999, true);
        ShadowBinder.setCallingUid(12_999);
        try {
            ClockConfig.toggleShadeRemote(context);
            fail("Shade gesture requires explicit opt-in");
        } catch (SecurityException expected) { }
        ClockConfig c = detailedConfig();
        c.doubleTapShade = true;
        c.shadeSeconds = true;
        c.bubbleEnabled = true;
        ClockConfig.save(context, c);
        assertFalse(ClockConfig.toggleShadeRemote(context));
        ClockConfig result = ClockConfig.loadLocal(context);
        assertFalse(result.shadeSeconds);
        assertEquals(c.seconds, result.seconds);
        assertTrue(result.bubbleEnabled);
        assertEquals(c.doubleTapBubble, result.doubleTapBubble);
    }

    @Test public void userAppsCannotToggleAndImpersonatingPackageIsRejected() {
        ClockConfig c = detailedConfig();
        c.doubleTapBubble = true;
        ClockConfig.save(context, c);
        ShadowBinder.setCallingUid(23_456);
        try {
            provider.call(ClockConfig.METHOD_TOGGLE_BUBBLE, null, null);
            fail("Arbitrary applications must not modify SystemUI clock preferences");
        } catch (SecurityException expected) { }
        installSystemUi(12_999, false);
        ShadowBinder.setCallingUid(12_999);
        try {
            provider.call(ClockConfig.METHOD_TOGGLE_BUBBLE, null, null);
            fail("A user-installed package cannot impersonate system-installed SystemUI");
        } catch (SecurityException expected) { }
        assertSameConfig(c, ClockConfig.loadLocal(context));
    }

    @Test public void newSettingsSurviveProviderReadAndHideTaskDetailsFromOtherApps() {
        assertTrue(ClockExtras.saveControls(context, 2, false, "com.android.systemui:id/header_time"));
        assertTrue(ClockExtras.saveShadeFollow(context, true));
        assertTrue(ClockExtras.saveSuffix(context, 2));
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.name = "Private appointment";
        assertTrue(ClockExtras.saveTasks(context, ClockSchedule.encode(List.of(task))));
        installSystemUi(12_999, true);
        ShadowBinder.setCallingUid(12_999);
        ClockConfig trusted = ClockConfig.loadRemote(context);
        assertEquals(2, trusted.statusGesture);
        assertFalse(trusted.networkPreview);
        assertTrue(trusted.shadeFollows);
        assertEquals(2, trusted.timeSuffix);
        assertEquals("header_time", trusted.clockName);
        assertTrue(trusted.tasks.contains("Private appointment"));
        ShadowBinder.setCallingUid(23_456);
        ClockConfig anonymous = ClockConfig.loadRemote(context);
        assertEquals("", anonymous.tasks);
        assertEquals("", anonymous.clockName);
        assertTrue(anonymous.seconds);
    }

    @Test public void activeTaskBlocksStatusGesturesWithoutChangingSavedBase() {
        assertTrue(ClockConfig.setStatusSeconds(context, false));
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.repeat = ClockSchedule.Repeat.ONCE;
        task.action = ClockSchedule.Action.SHOW;
        task.onceAt = System.currentTimeMillis() - 10_000;
        task.duration = 2;
        assertTrue(ClockExtras.saveTasks(context, ClockSchedule.encode(List.of(task))));
        installSystemUi(12_999, true);
        ShadowBinder.setCallingUid(12_999);
        assertNull(ClockConfig.toggleStatusRemote(context));
        assertFalse(ClockConfig.loadLocal(context).seconds);
        assertTrue(ClockExtras.saveTasks(context, "[]"));
        assertEquals(Boolean.TRUE, ClockConfig.toggleStatusRemote(context));
    }

    @Test public void detectionAndPrivilegedRequestsAreBoundToTheCurrentToken() {
        long oldRequest = ClockExtras.loadLocal(context).detectionRequest;
        long newRequest = ClockExtras.requestDetection(context, true);
        assertTrue(newRequest > oldRequest);
        long sync = ClockExtras.requestAutoTime(context);
        long theme = ClockExtras.requestTheme(context, true);
        ShadowBinder.setCallingUid(23_456);
        assertThrows(SecurityException.class,
                () -> ClockExtras.reportRemote(context, "clock", newRequest));
        assertEquals(0, ClockConfig.loadRemote(context).autoTimeRequest);
        installSystemUi(12_999, true);
        ShadowBinder.setCallingUid(12_999);
        assertFalse(ClockExtras.reportRemote(context, "clock", oldRequest));
        assertTrue(ClockExtras.reportRemote(context, "clock", newRequest));
        assertEquals("clock", ClockExtras.detectionResult(context, newRequest));
        assertEquals(sync, ClockConfig.loadRemote(context).autoTimeRequest);
        assertTrue(ClockConfig.loadRemote(context).themeDark);
        ClockExtras.reportRemoteTimeSync(context, sync + 1, true);
        assertEquals(0, ClockExtras.autoTimeResult(context, sync));
        ClockExtras.reportRemoteTimeSync(context, sync, true);
        ClockExtras.reportRemoteTheme(context, theme, false);
        assertEquals(1, ClockExtras.autoTimeResult(context, sync));
        assertEquals(-1, ClockExtras.themeResult(context, theme));
    }

    @Test public void connectionChecksPreserveTheV19ManualRuleAndRequireAFreshReply() {
        assertTrue(context.createDeviceProtectedStorageContext()
                .getSharedPreferences("clock_seconds_features", 0).edit()
                .putString("clockName", "manual_clock").putString("detectedClockName", "old_clock")
                .putLong(ClockExtras.DETECTION_REQUEST, 17).commit());
        assertNull(ClockExtras.detectionResult(context, 17));
        assertFalse(ClockExtras.reportDetected(context, "new_clock", 17));
        long request = ClockExtras.requestDetection(context, false);
        assertEquals("manual_clock", ClockExtras.loadLocal(context).clockName);
        assertNull(ClockExtras.detectionResult(context, request));
        assertFalse(ClockExtras.reportDetected(context, "other_clock", request));
        assertTrue(ClockExtras.reportDetected(context, "", request));
        assertEquals("", ClockExtras.detectionResult(context, request));
        assertEquals("manual_clock", ClockExtras.loadLocal(context).clockName);
        assertEquals("old_clock", ClockExtras.loadLocal(context).detected);

        long recheck = ClockExtras.requestDetection(context, false);
        assertNull(ClockExtras.detectionResult(context, request));
        assertNull(ClockExtras.detectionResult(context, recheck));
        assertTrue(ClockExtras.reportDetected(context, "manual_clock", recheck));
        assertEquals("manual_clock", ClockExtras.detectionResult(context, recheck));
        assertEquals("manual_clock", ClockExtras.loadLocal(context).clockName);
    }

    @Test public void automaticDetectionOnlyResetsTheManualRuleForAValidCurrentClock() {
        assertTrue(ClockExtras.saveControls(context, 1, true, "manual_clock"));
        long failed = ClockExtras.requestDetection(context, true);
        assertFalse(ClockExtras.reportDetected(context, "invalid name", failed));
        assertTrue(ClockExtras.reportDetected(context, "", failed));
        assertFalse(ClockExtras.reportDetected(context, "clock", failed));
        assertEquals("manual_clock", ClockExtras.loadLocal(context).clockName);

        long cancelled = ClockExtras.requestDetection(context, true);
        assertTrue(ClockExtras.saveControls(context, 1, true, "current_manual_clock"));
        assertFalse(ClockExtras.reportDetected(context, "clock", cancelled));
        assertEquals("current_manual_clock", ClockExtras.loadLocal(context).clockName);

        long success = ClockExtras.requestDetection(context, true);
        assertEquals("current_manual_clock", ClockExtras.loadLocal(context).clockName);
        assertTrue(ClockExtras.reportDetected(context, "clock", success));
        assertEquals("clock", ClockExtras.detectionResult(context, success));
        assertEquals("", ClockExtras.loadLocal(context).clockName);
    }

    @Test public void savingAndGestureWritesNotifyObservers() {
        AtomicInteger notifications = new AtomicInteger();
        ContentObserver observer = new ContentObserver(new Handler(Looper.getMainLooper())) {
            @Override public void onChange(boolean selfChange) { notifications.incrementAndGet(); }
        };
        context.getContentResolver().registerContentObserver(ClockConfig.CONTENT_URI, false, observer);
        ClockConfig c = detailedConfig();
        c.doubleTapBubble = true;
        ClockConfig.save(context, c);
        installSystemUi(12_999, true);
        ShadowBinder.setCallingUid(12_999);
        ClockConfig.toggleBubbleRemote(context);
        Shadows.shadowOf(Looper.getMainLooper()).idle();
        assertEquals(2, notifications.get());
        context.getContentResolver().unregisterContentObserver(observer);
    }

    @Test public void clockJsonRoundTripAndV15MigrationKeepExistingStyleAndTools() throws Exception {
        ClockConfig c = detailedConfig();
        assertSameConfig(c, LabData.parseClock(LabData.clockJson(c)));
        JSONObject legacy = new JSONObject(LabData.clockJson(c));
        legacy.remove("shadeSeconds");
        legacy.remove("doubleTapShade");
        legacy.remove("gestureHaptic");
        legacy.remove("showAmPm");
        ClockConfig migrated = LabData.parseClock(legacy.toString());
        assertEquals(c.bubblePadding, migrated.bubblePadding);
        assertEquals(c.bubbleColor, migrated.bubbleColor);
        assertEquals(c.scale, migrated.scale);
        assertEquals(c.seconds, migrated.seconds);
        assertTrue(migrated.shadeSeconds);
        assertFalse(migrated.doubleTapShade);
        assertTrue(migrated.gestureHaptic);
        assertFalse(migrated.showAmPm);
    }

    @Test public void malformedClockImportFailsInsteadOfClampingAwayAnError() throws Exception {
        JSONObject malformed = new JSONObject(LabData.clockJson(detailedConfig()));
        malformed.put("bubblePadding", 99);
        try {
            LabData.parseClock(malformed.toString());
            fail("Imports must report invalid ranges");
        } catch (IllegalArgumentException expected) { }
        malformed.put("bubblePadding", 7);
        malformed.put("shadeSeconds", "yes");
        try {
            LabData.parseClock(malformed.toString());
            fail("New boolean values must be type checked");
        } catch (Exception expected) { }
    }

    @Test public void savedLooksRoundTripNewFieldsAndLoadLegacyLooks() throws Exception {
        ClockConfig c = detailedConfig();
        assertTrue(LocalPresets.save(context, 1, c));
        assertSameConfig(c, LocalPresets.load(context, 1));
        JSONObject old = new JSONObject(context.getSharedPreferences("fold8_saved_looks_v14", 0)
                .getString("look_1", ""));
        old.remove("shadeSeconds"); old.remove("doubleTapShade"); old.remove("gestureHaptic"); old.remove("showAmPm");
        context.getSharedPreferences("fold8_saved_looks_v14", 0).edit()
                .putString("look_2", old.toString()).commit();
        ClockConfig migrated = LocalPresets.load(context, 2);
        assertNotNull(migrated);
        assertEquals(c.bubbleRadius, migrated.bubbleRadius);
        assertTrue(migrated.shadeSeconds);
        assertFalse(migrated.doubleTapShade);
        assertTrue(migrated.gestureHaptic);
    }

    private void installSystemUi(int uid, boolean system) {
        PackageInfo info = new PackageInfo();
        info.packageName = "com.android.systemui";
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.packageName = info.packageName;
        info.applicationInfo.uid = uid;
        info.applicationInfo.flags = system ? ApplicationInfo.FLAG_SYSTEM : 0;
        Shadows.shadowOf(context.getPackageManager()).installPackage(info);
    }

    private static ClockConfig detailedConfig() {
        ClockConfig c = new ClockConfig(true, false, 129, 2, 2, 0xFF123ABC,
                true, 4, 83, 11, 26, 0xFF224466, true, true, 3, 5);
        c.shadeSeconds = false;
        c.doubleTapShade = true;
        c.gestureHaptic = false;
        c.showAmPm = true;
        return c;
    }

    private static void assertSameConfig(ClockConfig expected, ClockConfig actual) {
        assertEquals(LabData.clockJson(expected), LabData.clockJson(actual));
    }
}
