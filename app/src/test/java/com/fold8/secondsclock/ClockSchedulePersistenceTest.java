package com.fold8.secondsclock;

import static org.junit.Assert.*;

import android.content.Context;
import android.os.Bundle;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ClockSchedulePersistenceTest {
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final long SUNDAY = epoch("2026-02-01T09:00:00Z");
    private static final long MONDAY = epoch("2026-02-02T09:00:00Z");
    private static final String RED = "{\"mode\":1,\"dark\":{\"digits\":[-65536]}}";
    private static final String BLUE = "{\"mode\":1,\"dark\":{\"digits\":[-16776961]}}";
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        context.createDeviceProtectedStorageContext().getSharedPreferences("clock_seconds_features", 0)
                .edit().clear().commit();
        assertTrue(ClockConfig.save(context, ClockConfig.defaults()));
    }

    @Test public void paletteRotationFollowsAppliedOccurrencesAcrossTimeZoneChange() {
        ClockSchedule.Task task = recurring();
        List<ClockSchedule.Task> tasks = List.of(task);
        assertTrue(ClockExtras.saveTasks(context, ClockSchedule.encode(tasks)));

        assertNotNull(apply(tasks, SUNDAY + 1000, UTC));
        assertEquals(ClockPalette.normalize(RED), ClockExtras.loadLocal(context).palette);
        ZoneId west = ZoneId.of("America/Los_Angeles");
        long localMorning = epoch("2026-02-02T17:00:01Z");
        assertNotNull(apply(tasks, localMorning, west));
        assertEquals(ClockPalette.normalize(BLUE), ClockExtras.loadLocal(context).palette);
        assertNull(apply(tasks, localMorning + 500, west));
    }

    @Test public void oneTimePaletteIsNotReplayedAfterAnotherTaskAndClockRewind() {
        ClockSchedule.Task first = recurring();
        first.repeat = ClockSchedule.Repeat.ONCE;
        first.onceAt = SUNDAY;
        ClockSchedule.Task later = recurring();
        later.repeat = ClockSchedule.Repeat.ONCE;
        later.onceAt = MONDAY;
        later.palettes.clear();
        later.palettes.add(BLUE);
        List<ClockSchedule.Task> tasks = List.of(first, later);
        assertTrue(ClockExtras.saveTasks(context, ClockSchedule.encode(tasks)));

        assertNotNull(apply(tasks, SUNDAY + 1000, UTC));
        assertNotNull(apply(tasks, MONDAY + 1000, UTC));
        assertNull(apply(tasks, SUNDAY + 5000, UTC));
        assertEquals(ClockPalette.normalize(BLUE), ClockExtras.loadLocal(context).palette);
    }

    @Test public void paletteApplicationUsesCurrentThemeAndRespectsMasterSwitch() {
        ClockSchedule.Task task = recurring();
        task.theme = ClockSchedule.Theme.DARK;
        List<ClockSchedule.Task> tasks = List.of(task);
        long now = SUNDAY + 1000;
        ClockSchedule.State stale = ClockSchedule.resolve(tasks, now, UTC);
        assertEquals(Boolean.TRUE, stale.darkTheme);
        task.theme = ClockSchedule.Theme.LIGHT;
        assertTrue(ClockExtras.saveTasks(context, ClockSchedule.encode(tasks)));
        ClockConfig config = ClockConfig.loadLocal(context);
        config.enabled = false;
        assertTrue(ClockConfig.save(context, config));
        assertNull(ClockExtras.applyScheduledPalette(context, stale.occurrenceToken, stale.occurrenceMillis, now, UTC));
        assertTrue(ClockExtras.loadLocal(context).palette.isEmpty());

        config.enabled = true;
        assertTrue(ClockConfig.save(context, config));
        Bundle applied = ClockExtras.applyScheduledPalette(context, stale.occurrenceToken, stale.occurrenceMillis, now, UTC);
        assertNotNull(applied);
        assertTrue(applied.containsKey(ClockExtras.PALETTE_THEME_DARK));
        assertFalse(applied.getBoolean(ClockExtras.PALETTE_THEME_DARK));
    }

    private Bundle apply(List<ClockSchedule.Task> tasks, long now, ZoneId zone) {
        ClockSchedule.State state = ClockSchedule.resolve(tasks, now, zone);
        assertNotNull(state.occurrenceToken);
        return ClockExtras.applyScheduledPalette(context, state.occurrenceToken, state.occurrenceMillis, now, zone);
    }

    private static ClockSchedule.Task recurring() {
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.repeat = ClockSchedule.Repeat.DAILY;
        task.hour = 9;
        task.action = ClockSchedule.Action.PALETTE_CHANGE;
        task.rotationStart = SUNDAY - 86400000L;
        task.palettes.add(RED);
        task.palettes.add(BLUE);
        return task;
    }

    private static long epoch(String instant) {
        return Instant.parse(instant).toEpochMilli();
    }
}
