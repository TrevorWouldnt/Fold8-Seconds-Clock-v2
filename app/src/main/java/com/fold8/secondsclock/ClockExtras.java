package com.fold8.secondsclock;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;

import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;

/** Clock Seconds preferences shared through the existing Control Lab provider. */
final class ClockExtras {
    static final String APPLY_TASK_PALETTE = "applyTaskPalette";
    static final String PALETTE_THEME_DARK = "appliedPaletteThemeDark";
    static final String REPORT_CLOCK = "reportClock";
    static final String REPORT_AUTO_TIME = "reportAutoTime";
    static final String REPORT_THEME = "reportTheme";
    static final String DETECTION_REQUEST = "detectionRequest";
    static final long DETECTION_TTL = 5_000;
    static final long REQUEST_TTL = 8_000;
    private static final String FILE = "clock_seconds_features";
    private static final String TRACKED_PALETTE_TASK = "paletteTask:";
    private static final String DETECTED = "detectedClockName";
    private static final String DETECT_REQUESTED_AT = "detectRequestedAt";
    private static final String DETECT_AUTOMATIC = "detectAutomatic";
    private static final String DETECT_RESPONSE = "detectResponse";
    private static final String DETECT_RESULT = "detectResult";

    int gesture = 1;
    boolean preview = true;
    boolean shadeColor = true;
    boolean keepColor = true;
    boolean shadeFollows;
    int suffix;
    String clockName = "";
    String palette = "";
    String tasks = "";
    long detectionRequest, detectionRequestedAt;
    boolean detectionAutomatic;
    String detected = "";
    long autoTimeRequest, autoTimeRequestedAt;
    long themeRequest, themeRequestedAt;
    boolean themeDark;

    private static SharedPreferences prefs(Context context) {
        return context.createDeviceProtectedStorageContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static synchronized ClockExtras loadLocal(Context context) {
        SharedPreferences prefs = prefs(context);
        ClockExtras extras = new ClockExtras();
        extras.gesture = prefs.getInt("gesture", extras.gesture);
        extras.preview = prefs.getBoolean("preview", extras.preview);
        extras.shadeColor = prefs.getBoolean("shadeColor", extras.shadeColor);
        extras.keepColor = prefs.getBoolean("keepColor", extras.keepColor);
        extras.shadeFollows = prefs.getBoolean("shadeFollows", extras.shadeFollows);
        extras.suffix = prefs.getInt("suffix", extras.suffix);
        extras.clockName = prefs.getString("clockName", "");
        extras.palette = prefs.getString("palette", "");
        extras.tasks = prefs.getString("tasks", "");
        extras.detectionRequest = prefs.getLong(DETECTION_REQUEST, 0);
        extras.detected = prefs.getString(DETECTED, "");
        if (prefs.getLong(DETECT_RESPONSE, 0) != extras.detectionRequest) {
            extras.detectionRequestedAt = prefs.getLong(DETECT_REQUESTED_AT, 0);
            extras.detectionAutomatic = prefs.getBoolean(DETECT_AUTOMATIC, false);
        }
        if (prefs.getInt("autoTimeResult", 0) == 0) {
            extras.autoTimeRequest = prefs.getLong("autoTimeRequest", 0);
            extras.autoTimeRequestedAt = prefs.getLong("autoTimeRequestedAt", 0);
        }
        if (prefs.getInt("themeResult", 0) == 0) {
            extras.themeRequest = prefs.getLong("themeRequest", 0);
            extras.themeRequestedAt = prefs.getLong("themeRequestedAt", 0);
            extras.themeDark = prefs.getBoolean("themeDark", false);
        }
        return extras;
    }

    static synchronized boolean saveControls(Context context, int gesture, boolean preview, String name) {
        SharedPreferences prefs = prefs(context);
        String normalized = resourceName(name);
        SharedPreferences.Editor edit = prefs.edit().putInt("gesture", ClockConfig.clamp(gesture, 0, 2))
                .putBoolean("preview", preview).putString("clockName", normalized);
        if (!normalized.equals(prefs.getString("clockName", ""))) {
            edit.remove(DETECTED).remove(DETECT_REQUESTED_AT)
                    .putLong(DETECTION_REQUEST, prefs.getLong(DETECTION_REQUEST, 0) + 1);
        }
        return commit(context, edit);
    }

    static boolean saveRenderOptions(Context context, boolean shadeColor, boolean keepColor) {
        return commit(context, prefs(context).edit().putBoolean("shadeColor", shadeColor)
                .putBoolean("keepColor", keepColor));
    }

    static boolean saveShadeFollow(Context context, boolean follows) {
        return commit(context, prefs(context).edit().putBoolean("shadeFollows", follows));
    }

    static boolean saveSuffix(Context context, int suffix) {
        return commit(context, prefs(context).edit().putInt("suffix", ClockConfig.clamp(suffix, 0, 2)));
    }

    static synchronized boolean savePalette(Context context, String json) {
        return commit(context, prefs(context).edit().putString("palette", ClockPalette.normalize(json))
                .putLong("manualPaletteChange", System.currentTimeMillis()));
    }

    static synchronized boolean saveTasks(Context context, String json) {
        SharedPreferences prefs = prefs(context);
        var tasks = ClockSchedule.parse(json);
        SharedPreferences.Editor edit = prefs.edit().putString("tasks", ClockSchedule.encode(tasks));
        Set<String> expectedCursors = new HashSet<>();
        for (ClockSchedule.Task task : tasks) expectedCursors.add(TRACKED_PALETTE_TASK + task.id);
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(TRACKED_PALETTE_TASK) && !expectedCursors.contains(key)) edit.remove(key);
        }
        return commit(context, edit);
    }

    static synchronized long requestDetection(Context context, boolean automatic) {
        SharedPreferences prefs = prefs(context);
        long request = prefs.getLong(DETECTION_REQUEST, 0) + 1;
        boolean saved = commit(context, prefs.edit().putLong(DETECTION_REQUEST, request)
                .putLong(DETECT_REQUESTED_AT, System.currentTimeMillis())
                .putBoolean(DETECT_AUTOMATIC, automatic));
        return saved ? request : 0;
    }

    /** Null means no reply, an empty reply means the hook found no clock. */
    static synchronized String detectionResult(Context context, long request) {
        SharedPreferences prefs = prefs(context);
        if (request == 0 || request != prefs.getLong(DETECTION_REQUEST, 0)
                || request != prefs.getLong(DETECT_RESPONSE, 0)) return null;
        return prefs.getString(DETECT_RESULT, "");
    }

    static synchronized boolean reportDetected(Context context, String name, long request) {
        SharedPreferences prefs = prefs(context);
        long requestedAt = prefs.getLong(DETECT_REQUESTED_AT, 0);
        long age = System.currentTimeMillis() - requestedAt;
        if (request == 0 || request != prefs.getLong(DETECTION_REQUEST, 0)
                || request == prefs.getLong(DETECT_RESPONSE, 0)
                || requestedAt == 0 || age < 0 || age >= DETECTION_TTL || name == null) return false;
        String normalized = resourceName(name);
        if (!name.isEmpty() && normalized.isEmpty()) return false;
        SharedPreferences.Editor edit = prefs.edit().putLong(DETECT_RESPONSE, request)
                .putString(DETECT_RESULT, normalized);
        if (!normalized.isEmpty()) {
            boolean automatic = prefs.getBoolean(DETECT_AUTOMATIC, false);
            String manual = prefs.getString("clockName", "");
            if (!automatic && !manual.isEmpty() && !manual.equalsIgnoreCase(normalized)) return false;
            if (automatic) edit.remove("clockName");
            edit.putString(DETECTED, normalized);
        }
        return commit(context, edit);
    }

    static ClockSchedule.State currentTask(Context context) {
        return ClockSchedule.resolve(prefs(context).getString("tasks", ""),
                System.currentTimeMillis(), ZoneId.systemDefault());
    }

    static synchronized Bundle applyScheduledPalette(Context context, String token, long start,
                                                     long now, ZoneId zone) {
        if (token == null || !ClockConfig.loadLocal(context).enabled) return null;
        SharedPreferences prefs = prefs(context);
        String previousToken = prefs.getString("lastPaletteTask", "");
        if (token.equals(previousToken)) return null;
        long manual = prefs.getLong("manualPaletteChange", 0);
        long previous = prefs.getLong("previousPaletteTaskStart", 0);
        if ((manual <= now && manual > start) || (previous <= now && previous >= start)) return null;
        ClockSchedule.State current = ClockSchedule.resolve(prefs.getString("tasks", ""), now, zone);
        if (!token.equals(current.occurrenceToken) || start != current.occurrenceMillis
                || current.occurrencePalettes.isEmpty()) return null;
        String cursorKey = TRACKED_PALETTE_TASK + current.occurrenceTaskId;
        PaletteCursor cursor = PaletteCursor.read(prefs.getString(cursorKey, ""));
        int paletteIndex = previousToken.startsWith(current.occurrenceTaskId + ":")
                ? current.occurrencePaletteIndex : 0;
        if (cursor != null && cursor.generation == current.occurrenceRotationStart) {
            if (current.occurrenceOneTime || start <= cursor.lastStart) return null;
            paletteIndex = cursor.nextIndex;
        }
        int count = current.occurrencePalettes.size();
        paletteIndex = Math.floorMod(paletteIndex, count);
        String palette = current.occurrencePalettes.get(paletteIndex);
        String nextCursor = current.occurrenceRotationStart + ":" + start + ":" + ((paletteIndex + 1) % count);
        if (!commit(context, prefs.edit().putString("palette", ClockPalette.normalize(palette))
                .putString(cursorKey, nextCursor).putString("lastPaletteTask", token)
                .putLong("previousPaletteTaskStart", start))) return null;
        Bundle applied = new Bundle();
        applied.putBoolean("applied", true);
        if (current.darkTheme != null) applied.putBoolean(PALETTE_THEME_DARK, current.darkTheme);
        return applied;
    }

    private record PaletteCursor(long generation, long lastStart, int nextIndex) {
        static PaletteCursor read(String raw) {
            String[] fields = raw.split(":", -1);
            if (fields.length != 3) return null;
            try {
                return new PaletteCursor(Long.parseLong(fields[0]), Long.parseLong(fields[1]),
                        Integer.parseInt(fields[2]));
            } catch (NumberFormatException invalid) {
                return null;
            }
        }
    }

    static Bundle applyRemotePalette(Context context, String token, long start) {
        Bundle extras = new Bundle();
        extras.putLong("start", start);
        return context.getContentResolver().call(ClockConfig.CONTENT_URI, APPLY_TASK_PALETTE, token, extras);
    }

    static boolean reportRemote(Context context, String name, long request) {
        Bundle extras = new Bundle();
        extras.putLong(DETECTION_REQUEST, request);
        Bundle result = context.getContentResolver().call(ClockConfig.CONTENT_URI, REPORT_CLOCK, name, extras);
        return result != null && result.getBoolean("reported");
    }

    static synchronized long requestAutoTime(Context context) {
        SharedPreferences prefs = prefs(context);
        long token = prefs.getLong("autoTimeRequest", 0) + 1;
        boolean saved = commit(context, prefs.edit().putLong("autoTimeRequest", token)
                .putLong("autoTimeRequestedAt", System.currentTimeMillis()).putInt("autoTimeResult", 0));
        return saved ? token : 0;
    }

    static int autoTimeResult(Context context, long request) {
        SharedPreferences prefs = prefs(context);
        return prefs.getLong("autoTimeRequest", 0) == request ? prefs.getInt("autoTimeResult", 0) : -1;
    }

    static synchronized void reportAutoTime(Context context, long token, boolean success) {
        SharedPreferences prefs = prefs(context);
        if (token != 0 && prefs.getLong("autoTimeRequest", 0) == token && prefs.getInt("autoTimeResult", 0) == 0) {
            commit(context, prefs.edit().putInt("autoTimeResult", success ? 1 : -1));
        }
    }

    static void reportRemoteTimeSync(Context context, long token, boolean success) {
        Bundle extra = new Bundle();
        extra.putLong("token", token);
        extra.putBoolean("success", success);
        context.getContentResolver().call(ClockConfig.CONTENT_URI, REPORT_AUTO_TIME, null, extra);
    }

    static synchronized long requestTheme(Context context, boolean dark) {
        SharedPreferences prefs = prefs(context);
        long token = prefs.getLong("themeRequest", 0) + 1;
        boolean saved = commit(context, prefs.edit().putLong("themeRequest", token)
                .putLong("themeRequestedAt", System.currentTimeMillis()).putBoolean("themeDark", dark)
                .putInt("themeResult", 0));
        return saved ? token : 0;
    }

    static int themeResult(Context context, long token) {
        SharedPreferences prefs = prefs(context);
        return prefs.getLong("themeRequest", 0) == token ? prefs.getInt("themeResult", 0) : -1;
    }

    static synchronized void reportTheme(Context context, long token, boolean success) {
        SharedPreferences prefs = prefs(context);
        if (token != 0 && prefs.getLong("themeRequest", 0) == token && prefs.getInt("themeResult", 0) == 0) {
            commit(context, prefs.edit().putInt("themeResult", success ? 1 : -1));
        }
    }

    static void reportRemoteTheme(Context context, long token, boolean success) {
        Bundle extra = new Bundle();
        extra.putLong("token", token);
        extra.putBoolean("success", success);
        context.getContentResolver().call(ClockConfig.CONTENT_URI, REPORT_THEME, null, extra);
    }

    static String resourceName(String input) {
        if (input == null) return "";
        String name = input.trim();
        int separator = name.lastIndexOf('/');
        if (separator >= 0) name = name.substring(separator + 1);
        return name.matches("[a-zA-Z_][a-zA-Z_0-9]{0,79}") ? name : "";
    }

    private static boolean commit(Context context, SharedPreferences.Editor editor) {
        if (!editor.commit()) return false;
        ClockConfig.notifyChanged(context);
        return true;
    }
}
