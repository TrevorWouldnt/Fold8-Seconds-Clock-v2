package com.fold8.secondsclock;

import android.app.Activity;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.time.zone.ZoneOffsetTransition;
import java.time.zone.ZoneRules;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** Resolves scheduled status-bar changes against local civil time. */
final class ClockSchedule {
    static final int MAX_TASKS = 24;
    static final int MAX_PALETTES = 40;
    static final int MAX_ADVANCE = 59;
    static final int MAX_DURATION = 180;
    private static final long MINUTE = 60_000L;
    private static final long MAX_ONCE_TIME = 253402300799999L; // End of 9999 UTC.

    enum Repeat { HOURLY, DAILY, WEEKLY, ONCE }
    enum Action { SHOW, HIDE, PALETTE_WINDOW, PALETTE_CHANGE }
    enum Theme { KEEP, LIGHT, DARK }

    static final class Task {
        String id = UUID.randomUUID().toString();
        String name = "";
        Repeat repeat = Repeat.HOURLY;
        int hour;
        int minute;
        int day = 1;
        long onceAt;
        int advance;
        int duration = 5;
        Action action = Action.SHOW;
        Theme theme = Theme.KEEP;
        boolean enabled = true;
        long rotationStart;
        final List<String> palettes = new ArrayList<>();

        long advanceMillis() {
            return action == Action.PALETTE_CHANGE ? 0 : advance * MINUTE;
        }

        long durationMillis() {
            return action == Action.PALETTE_CHANGE ? MINUTE : duration * MINUTE;
        }

        boolean usesPalette() {
            return action == Action.PALETTE_WINDOW || action == Action.PALETTE_CHANGE;
        }

        boolean hasFinished(long now) {
            return repeat == Repeat.ONCE && onceAt > 0
                    && now >= onceAt - advanceMillis() + durationMillis();
        }
    }

    static final class State {
        final Boolean seconds;
        final String palette;
        final long nextChangeMillis;
        final String persistentPalette;
        final String occurrenceToken;
        final long occurrenceMillis;
        final Boolean darkTheme;
        final String occurrenceTaskId;
        final long occurrenceRotationStart;
        final List<String> occurrencePalettes;
        final int occurrencePaletteIndex;
        final boolean occurrenceOneTime;

        private State(Boolean seconds, String palette, long nextChangeMillis,
                      Task occurrenceTask, long occurrenceMillis, int occurrencePaletteIndex) {
            this.seconds = seconds;
            this.palette = palette;
            this.nextChangeMillis = nextChangeMillis;
            this.occurrenceMillis = occurrenceMillis;
            this.occurrencePaletteIndex = occurrencePaletteIndex;
            if (occurrenceTask == null) {
                persistentPalette = null;
                occurrenceToken = null;
                darkTheme = null;
                occurrenceTaskId = null;
                occurrenceRotationStart = 0;
                occurrencePalettes = Collections.emptyList();
                occurrenceOneTime = false;
            } else {
                persistentPalette = occurrenceTask.palettes.get(occurrencePaletteIndex);
                occurrenceToken = occurrenceTask.id + ':' + occurrenceMillis;
                darkTheme = occurrenceTask.theme == Theme.KEEP ? null : occurrenceTask.theme == Theme.DARK;
                occurrenceTaskId = occurrenceTask.id;
                occurrenceRotationStart = occurrenceTask.rotationStart;
                occurrencePalettes = Collections.unmodifiableList(new ArrayList<>(occurrenceTask.palettes));
                occurrenceOneTime = occurrenceTask.repeat == Repeat.ONCE;
            }
        }
    }

    private ClockSchedule() { }

    static void addSettings(Activity activity, LinearLayout container) {
        new ClockScheduleEditor(activity).showIn(container);
    }

    static void openSettings(Activity activity) {
        new ClockScheduleEditor(activity).showList();
    }

    static State resolve(String json, long nowMillis, ZoneId zone) {
        return resolve(parse(json), nowMillis, zone);
    }

    static State resolve(List<Task> tasks, long nowMillis, ZoneId zone) {
        ZonedDateTime localNow = Instant.ofEpochMilli(nowMillis).atZone(zone);
        Boolean seconds = null;
        String palette = null;
        Task occurrenceTask = null;
        long occurrenceMillis = Long.MIN_VALUE;
        ZonedDateTime occurrenceTrigger = null;
        long nextChange = Long.MAX_VALUE;
        long latestSeconds = Long.MIN_VALUE;
        long latestPalette = Long.MIN_VALUE;
        for (Task task : tasks) {
            if (!task.enabled || (task.usesPalette() && task.palettes.isEmpty())) continue;
            for (ZonedDateTime trigger : triggers(task, localNow)) {
                long triggerMillis = trigger.toInstant().toEpochMilli();
                if (task.action == Action.PALETTE_CHANGE && triggerMillis < task.rotationStart) continue;
                long start = triggerMillis - task.advanceMillis();
                long end = start + task.durationMillis();
                if (start > nowMillis) nextChange = Math.min(nextChange, start);
                if (end > nowMillis) nextChange = Math.min(nextChange, end);
                if (nowMillis < start || nowMillis >= end) continue;
                // The latest start wins, with list order breaking ties. Time and color
                // resolve independently so schedules can intentionally overlap.
                switch (task.action) {
                    case SHOW, HIDE -> {
                        if (start >= latestSeconds) {
                            latestSeconds = start;
                            seconds = task.action == Action.SHOW;
                        }
                    }
                    case PALETTE_WINDOW -> {
                        if (start >= latestPalette) {
                            latestPalette = start;
                            palette = task.palettes.get(schemeIndex(task, trigger));
                        }
                    }
                    case PALETTE_CHANGE -> {
                        if (start >= occurrenceMillis) {
                            occurrenceMillis = start;
                            occurrenceTask = task;
                            occurrenceTrigger = trigger;
                        }
                    }
                }
            }
        }
        int index = occurrenceTask == null ? -1 : schemeIndex(occurrenceTask, occurrenceTrigger);
        return new State(seconds, palette, nextChange, occurrenceTask, occurrenceMillis, index);
    }

    private static List<ZonedDateTime> triggers(Task task, ZonedDateTime now) {
        List<ZonedDateTime> result = new ArrayList<>();
        ZoneId zone = now.getZone();
        LocalDate today = now.toLocalDate();
        switch (task.repeat) {
            case HOURLY -> {
                LocalDateTime currentHour = now.toLocalDateTime().truncatedTo(ChronoUnit.HOURS);
                // Include the full three-hour duration and next top of the hour; plus
                // adjacent hours to handle a DST transition close to the edges.
                for (int offset = -5; offset <= 4; offset++) {
                    LocalDateTime hour = currentHour.plusHours(offset);
                    for (ZoneOffset validOffset : zone.getRules().getValidOffsets(hour)) {
                        result.add(ZonedDateTime.ofStrict(hour, validOffset, zone));
                    }
                }
            }
            case DAILY -> {
                for (int offset = -1; offset <= 1; offset++) {
                    result.add(today.plusDays(offset).atTime(task.hour, task.minute).atZone(zone));
                }
            }
            case WEEKLY -> {
                LocalDate anchor = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.of(task.day)));
                for (int offset = -1; offset <= 1; offset++) {
                    result.add(anchor.plusWeeks(offset).atTime(task.hour, task.minute).atZone(zone));
                }
            }
            case ONCE -> {
                if (task.onceAt > 0) result.add(Instant.ofEpochMilli(task.onceAt).atZone(zone));
            }
        }
        return result;
    }

    private static int schemeIndex(Task task, ZonedDateTime occurrence) {
        if (task.palettes.size() == 1 || task.repeat == Repeat.ONCE) return 0;
        ZonedDateTime created = Instant.ofEpochMilli(task.rotationStart).atZone(occurrence.getZone());
        // A deterministic rotation survives restarts and avoids one extra step on
        // re-evaluation. The first occurrence at or after creation has index zero.
        ZonedDateTime first = firstOccurrence(task, created);
        long index = switch (task.repeat) {
            case HOURLY -> countHours(first, occurrence);
            case DAILY -> ChronoUnit.DAYS.between(first.toLocalDate(), occurrence.toLocalDate());
            case WEEKLY -> ChronoUnit.WEEKS.between(first.toLocalDate(), occurrence.toLocalDate());
            case ONCE -> 0;
        };
        return (int) (Math.max(0, index) % task.palettes.size());
    }

    private static long countHours(ZonedDateTime first, ZonedDateTime until) {
        long start = first.toEpochSecond();
        long end = until.toEpochSecond();
        long count = 0;
        ZoneRules rules = first.getZone().getRules();
        // In each constant-offset segment, local :00 falls on an exact epoch
        // congruence. This counts real occurrences through gaps, repeated hours,
        // and half-hour DST changes without scanning every intervening hour.
        while (start < end) {
            Instant cursor = Instant.ofEpochSecond(start);
            ZoneOffsetTransition transition = rules.nextTransition(cursor);
            long segmentEnd = transition == null ? end : Math.min(end, transition.toEpochSecond());
            long nextHour = start + Math.floorMod(-start - rules.getOffset(cursor).getTotalSeconds(), 3600L);
            if (nextHour < segmentEnd) count += 1 + (segmentEnd - nextHour - 1) / 3600;
            start = segmentEnd;
        }
        return count;
    }

    private static ZonedDateTime firstOccurrence(Task task, ZonedDateTime created) {
        ZonedDateTime first = null;
        for (ZonedDateTime trigger : triggers(task, created)) {
            if (!trigger.isBefore(created) && (first == null || trigger.isBefore(first))) first = trigger;
        }
        return first == null ? created : first;
    }

    static List<Task> parse(String json) {
        List<Task> tasks = new ArrayList<>();
        if (json == null || json.isEmpty()) return tasks;
        try {
            JSONArray rows = new JSONArray(json);
            for (int i = 0; i < rows.length() && tasks.size() < MAX_TASKS; i++) {
                JSONObject row = rows.optJSONObject(i);
                if (row == null) continue;
                Task task = new Task();
                task.id = bounded(row.optString("id", "task-" + i), 80);
                task.name = bounded(row.optString("name", ""), 80);
                task.repeat = Repeat.values()[clamp(row.optInt("repeat"), 0, Repeat.values().length - 1)];
                task.hour = clamp(row.optInt("hour"), 0, 23);
                task.minute = clamp(row.optInt("minute"), 0, 59);
                task.day = clamp(row.optInt("day", 1), 1, 7);
                task.onceAt = Math.max(0, Math.min(MAX_ONCE_TIME, row.optLong("onceAt")));
                task.advance = clamp(row.optInt("advance"), 0, MAX_ADVANCE);
                task.duration = clamp(row.optInt("duration", 5), 1, MAX_DURATION);
                task.action = Action.values()[clamp(row.optInt("action"), 0, Action.values().length - 1)];
                task.theme = Theme.values()[clamp(row.optInt("theme"), 0, Theme.values().length - 1)];
                task.enabled = row.optBoolean("enabled", true);
                task.rotationStart = Math.max(0, Math.min(MAX_ONCE_TIME, row.optLong("rotationStart")));
                JSONArray storedPalettes = row.optJSONArray("palettes");
                if (storedPalettes != null) {
                    for (int index = 0; index < storedPalettes.length() && index < MAX_PALETTES; index++) {
                        String value = storedPalettes.optString(index);
                        if (value.length() <= 768) task.palettes.add(value);
                    }
                }
                tasks.add(task);
            }
        } catch (JSONException ignored) {
            // A malformed value is equivalent to an empty schedule.
        }
        return tasks;
    }

    static String encode(List<Task> tasks) {
        JSONArray rows = new JSONArray();
        for (Task task : tasks) {
            try {
                rows.put(new JSONObject().put("id", task.id).put("name", task.name)
                        .put("repeat", task.repeat.ordinal()).put("hour", task.hour)
                        .put("minute", task.minute).put("day", task.day)
                        .put("onceAt", task.repeat == Repeat.ONCE ? task.onceAt : 0)
                        .put("advance", task.advance).put("duration", task.duration)
                        .put("action", task.action.ordinal()).put("theme", task.theme.ordinal())
                        .put("enabled", task.enabled)
                        .put("rotationStart", task.rotationStart)
                        .put("palettes", new JSONArray(task.palettes)));
            } catch (JSONException impossible) {
                throw new IllegalStateException("Unable to encode a clock task", impossible);
            }
        }
        return rows.toString();
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String bounded(String value, int max) {
        return value.substring(0, Math.min(max, value.length()));
    }
}
