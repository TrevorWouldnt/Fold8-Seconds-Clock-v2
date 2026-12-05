package com.fold8.secondsclock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ClockScheduleTest {
    private static final ZoneId UTC = ZoneId.of("UTC");

    @Test public void hourlyWindowStartsBeforeTheHourAndEndsExclusively() {
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.advance = 2;
        task.duration = 4;
        long start = time("2026-12-03T23:58:00Z");
        long end = time("2026-12-04T00:02:00Z");
        assertNull(at(task, start - 1, UTC).seconds);
        assertEquals(start, at(task, start - 1, UTC).nextChangeMillis);
        assertEquals(Boolean.TRUE, at(task, start, UTC).seconds);
        assertEquals(Boolean.TRUE, at(task, end - 1, UTC).seconds);
        assertNull(at(task, end, UTC).seconds);
    }

    @Test public void dailyScheduleFollowsLocalTimeAcrossDaylightSaving() {
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.repeat = ClockSchedule.Repeat.DAILY;
        task.hour = 10;
        ZoneId zone = ZoneId.of("America/New_York");
        long saturday = time("2026-03-07T15:00:00Z");
        long sunday = time("2026-03-08T14:00:00Z");
        assertEquals(Boolean.TRUE, at(task, saturday, zone).seconds);
        assertEquals(Boolean.TRUE, at(task, sunday, zone).seconds);
        assertNull(at(task, sunday - 1, zone).seconds);
        assertNull(at(task, sunday + 3_600_000, zone).seconds);
    }

    @Test public void hourlyTaskCoversBothRepeatedHoursOnAutumnTransition() {
        ClockSchedule.Task task = new ClockSchedule.Task();
        ZoneId zone = ZoneId.of("America/New_York");
        assertEquals(Boolean.TRUE, at(task, time("2026-11-01T05:02:00Z"), zone).seconds);
        assertEquals(Boolean.TRUE, at(task, time("2026-11-01T06:02:00Z"), zone).seconds);
    }

    @Test public void laterSecondOverrideAndIndependentColorResolveTogether() {
        ClockSchedule.Task show = new ClockSchedule.Task();
        show.duration = 20;
        ClockSchedule.Task hide = new ClockSchedule.Task();
        hide.repeat = ClockSchedule.Repeat.WEEKLY;
        hide.day = 1;
        hide.minute = 5;
        hide.action = ClockSchedule.Action.HIDE;
        ClockSchedule.Task palette = new ClockSchedule.Task();
        palette.action = ClockSchedule.Action.PALETTE_WINDOW;
        palette.duration = 20;
        palette.palettes.add("blue");
        long now = time("2026-12-07T00:06:00Z");
        ClockSchedule.State state = ClockSchedule.resolve(List.of(show, hide, palette), now, UTC);
        assertEquals(Boolean.FALSE, state.seconds);
        assertEquals("blue", state.palette);
        assertEquals(time("2026-12-07T00:10:00Z"), state.nextChangeMillis);
        assertEquals(Boolean.TRUE, ClockSchedule.resolve(List.of(show, hide, palette),
                state.nextChangeMillis, UTC).seconds);
    }

    @Test public void rotationIsStableThroughSerializationAndAdvancesPerOccurrence() {
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.action = ClockSchedule.Action.PALETTE_CHANGE;
        task.rotationStart = time("2026-12-07T12:45:00Z");
        task.palettes.addAll(List.of("blue", "green"));
        task.theme = ClockSchedule.Theme.DARK;
        String stored = ClockSchedule.encode(List.of(task));
        long first = time("2026-12-07T13:00:00Z");
        long second = time("2026-12-07T14:00:00Z");
        assertEquals("blue", ClockSchedule.resolve(stored, first, UTC).persistentPalette);
        ClockSchedule.State state = ClockSchedule.resolve(stored, second, UTC);
        assertEquals("green", state.persistentPalette);
        assertEquals(Boolean.TRUE, state.darkTheme);
        assertEquals(second, state.occurrenceMillis);
        assertEquals(task.id, state.occurrenceTaskId);
        assertEquals(task.rotationStart, state.occurrenceRotationStart);
        assertEquals(List.of("blue", "green"), state.occurrencePalettes);
        assertEquals(1, state.occurrencePaletteIndex);
        assertFalse(state.occurrenceOneTime);
        assertEquals(state.occurrenceToken, ClockSchedule.resolve(stored, second + 59_999, UTC).occurrenceToken);
        assertNull(ClockSchedule.resolve(stored, second + 60_000, UTC).persistentPalette);
        assertNull(ClockSchedule.resolve(stored, second + 60_000, UTC).darkTheme);
    }

    @Test public void halfHourDaylightSavingChangeDoesNotSkipAColor() {
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.action = ClockSchedule.Action.PALETTE_CHANGE;
        task.rotationStart = time("2026-10-03T14:00:00Z");
        task.palettes.addAll(List.of("blue", "green", "black"));
        ZoneId zone = ZoneId.of("Australia/Lord_Howe");
        assertEquals("blue", at(task, time("2026-10-03T14:30:00Z"), zone).persistentPalette);
        assertEquals("green", at(task, time("2026-10-03T16:00:00Z"), zone).persistentPalette);
    }

    @Test public void oneTimeTaskExpiresWithoutAnotherTransition() {
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.repeat = ClockSchedule.Repeat.ONCE;
        task.onceAt = time("2026-12-07T13:00:00Z");
        task.duration = 1;
        assertFalse(task.hasFinished(task.onceAt));
        assertTrue(task.hasFinished(task.onceAt + 60_000));
        ClockSchedule.State state = at(task, task.onceAt + 60_000, UTC);
        assertNull(state.seconds);
        assertEquals(Long.MAX_VALUE, state.nextChangeMillis);
        assertTrue(ClockSchedule.parse("{bad").isEmpty());
    }

    @Test public void newPaletteTaskStartsWithItsFirstFutureOccurrence() {
        ClockSchedule.Task task = new ClockSchedule.Task();
        task.action = ClockSchedule.Action.PALETTE_CHANGE;
        task.rotationStart = time("2026-12-07T13:00:30Z");
        task.palettes.addAll(List.of("blue", "green"));
        ClockSchedule.State created = at(task, task.rotationStart, UTC);
        assertNull(created.persistentPalette);
        long first = time("2026-12-07T14:00:00Z");
        assertEquals(first, created.nextChangeMillis);
        assertEquals("blue", at(task, first, UTC).persistentPalette);
        assertEquals("green", at(task, time("2026-12-07T15:00:00Z"), UTC).persistentPalette);
    }

    @Test public void oneTimeDefaultUsesUpcomingLocalDayAndRecurringTime() {
        ZoneId zone = ZoneId.of("America/Los_Angeles");
        ZonedDateTime morning = Instant.parse("2026-12-05T16:00:00Z").atZone(zone);
        assertEquals(time("2026-12-05T17:00:00Z"), ClockScheduleEditor.nextOneTime(morning, 9, 0));
        assertEquals(time("2026-12-06T17:00:00Z"), ClockScheduleEditor.nextOneTime(morning.plusHours(2), 9, 0));
    }

    private static long time(String value) {
        return Instant.parse(value).toEpochMilli();
    }

    private static ClockSchedule.State at(ClockSchedule.Task task, long now, ZoneId zone) {
        return ClockSchedule.resolve(List.of(task), now, zone);
    }
}
