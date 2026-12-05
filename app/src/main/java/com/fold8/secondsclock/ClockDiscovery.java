package com.fold8.secondsclock;

import android.content.res.Resources;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Chronometer;
import android.widget.TextClock;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;

/** Resource-based fallback for OEM clocks outside the confirmed Samsung hook classes. */
final class ClockDiscovery {
    private static final List<String> STATUS_BARS = Arrays.asList(
            "com.android.systemui.statusbar.phone.PhoneStatusBarView");
    private static final List<String> STATUS_WINDOWS = Arrays.asList(
            "com.android.systemui.statusbar.phone.StatusBarWindowView",
            "com.android.systemui.statusbar.window.StatusBarWindowView");
    private static final List<String> SHADE_HEADERS = Arrays.asList(
            "com.android.systemui.qs.QuickStatusBarHeader",
            "com.android.systemui.qs.SecQuickStatusBarHeader",
            "com.android.systemui.qs.QSContainerImpl",
            "com.android.systemui.qs.SecQSContainerImpl",
            "com.android.systemui.shade.LargeScreenShadeHeader",
            "com.android.systemui.statusbar.phone.LargeScreenShadeHeader");
    private static final List<String> SHADE_WINDOWS = Arrays.asList(
            "com.android.systemui.shade.NotificationShadeWindowView",
            "com.android.systemui.statusbar.phone.NotificationShadeWindowView");
    private static final List<String> STATUS_IDS = Arrays.asList(
            "clock", "status_bar_clock", "statusbar_clock", "status_clock",
            "clock_text", "clock_left", "clock_center", "clock_right");
    private static final List<String> SHADE_IDS = Arrays.asList(
            "header_clock", "qs_clock", "quick_qs_clock", "qs_header_clock", "qs_footer_clock",
            "oplus_qs_clock", "notification_panel_clock", "quick_settings_clock", "big_time");
    private static final String DAY_PERIOD = "[\\p{L}\\p{M}.\\p{Zs}]{1,14}";
    private static final String SEPARATOR = "\\p{Zs}*(?:[:：∶.٫h時])\\p{Zs}*";
    private static final Pattern TIME = Pattern.compile("^(?:" + DAY_PERIOD + ")?(\\p{Nd}{1,2})"
            + SEPARATOR + "(\\p{Nd}{2})(?:" + SEPARATOR + "(\\p{Nd}{2}))?(?:"
            + DAY_PERIOD + ")?$");
    private static final Pattern BIDI_CONTROL = Pattern.compile("\\p{Cf}");

    private ClockDiscovery() { }

    /** Report attached, class-specific containers and re-report them after reattachment. */
    static void install(ClassLoader loader, Consumer<View> rootFound) {
        Set<String> classes = new HashSet<>(STATUS_BARS);
        classes.addAll(STATUS_WINDOWS);
        classes.addAll(SHADE_HEADERS);
        classes.addAll(SHADE_WINDOWS);
        WeakHashMap<View, Boolean> observed = new WeakHashMap<>();
        XC_MethodHook constructors = new XC_MethodHook() {
            @Override protected void afterHookedMethod(MethodHookParam param) {
                if (!(param.thisObject instanceof ViewGroup)) return;
                View root = (View) param.thisObject;
                WeakReference<View> reference = new WeakReference<>(root);
                try {
                    MainThread.post(root, () -> observe(reference.get(), observed, rootFound));
                } catch (Throwable error) {
                    XposedBridge.log("[Fold8ControlLab] clock discovery observation unavailable: " + error);
                }
            }
        };
        for (String name : classes) {
            try {
                Class<?> type = Class.forName(name, false, loader);
                if (ViewGroup.class.isAssignableFrom(type)) XposedBridge.hookAllConstructors(type, constructors);
            } catch (ClassNotFoundException ignored) {
                // The list covers optional layouts from different SystemUI versions.
            } catch (Throwable error) {
                XposedBridge.log("[Fold8ControlLab] optional clock discovery container unavailable: " + name);
            }
        }
    }

    private static void observe(View root, WeakHashMap<View, Boolean> observed, Consumer<View> rootFound) {
        if (root == null || observed.put(root, true) != null) return;
        try {
            root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {
                    // Children finish attaching after the container does.
                    WeakReference<View> attached = new WeakReference<>(view);
                    view.post(() -> report(attached.get(), rootFound));
                }

                @Override public void onViewDetachedFromWindow(View view) { }
            });
            report(root, rootFound);
        } catch (Throwable error) {
            observed.remove(root);
            XposedBridge.log("[Fold8ControlLab] clock discovery callback unavailable: " + error);
        }
    }

    private static void report(View root, Consumer<View> rootFound) {
        if (root == null || !root.isAttachedToWindow()) return;
        try {
            rootFound.accept(root);
        } catch (Throwable error) {
            XposedBridge.log("[Fold8ControlLab] clock discovery callback failed: " + error);
        }
    }

    /** False for a status clock, true for a shade clock, null for any other text widget. */
    static Boolean kind(TextView view, String manualName) {
        if (view instanceof Chronometer) return null;
        String entry = resourceName(view);
        if (entry.isEmpty()) return null;
        String id = entry.toLowerCase(Locale.ROOT);
        if (excluded(id) || !looksLikeTime(view.getText())) return null;

        boolean namedManually = entry.equalsIgnoreCase(manualName);
        boolean statusNamed = STATUS_IDS.contains(id) || id.startsWith("status_clock_")
                || id.startsWith("status_bar_clock_");
        boolean shadeNamed = SHADE_IDS.contains(id);
        boolean clockWidget = view instanceof TextClock
                || view.getClass().getSimpleName().toLowerCase(Locale.ROOT).endsWith("clock");
        boolean statusBar = false;
        boolean statusWindow = false;
        boolean shadeHeader = false;
        boolean shadeWindow = false;
        for (View parent = view; parent != null;
                parent = parent.getParent() instanceof View ? (View) parent.getParent() : null) {
            String parentId = resourceName(parent).toLowerCase(Locale.ROOT);
            String parentClass = parent.getClass().getSimpleName().toLowerCase(Locale.ROOT);
            if (excluded(parentId) || excluded(parentClass)) return null;
            statusBar |= hasType(parent, STATUS_BARS);
            statusWindow |= hasType(parent, STATUS_WINDOWS);
            shadeHeader |= hasType(parent, SHADE_HEADERS);
            shadeWindow |= hasType(parent, SHADE_WINDOWS);
        }
        if (shadeHeader && (shadeNamed || "clock".equals(id) || clockWidget)) return true;
        if (shadeWindow && shadeNamed) return true;
        if (shadeHeader || shadeWindow || shadeNamed) return null;
        if (statusBar && (namedManually || statusNamed || clockWidget || id.contains("clock"))) return false;
        if (statusWindow && (namedManually || statusNamed) && inStatusRegion(view)) return false;
        return null;
    }

    static String resourceName(View view) {
        if (view.getId() == View.NO_ID || view.getId() == 0) return "";
        try {
            return view.getResources().getResourceEntryName(view.getId());
        } catch (Resources.NotFoundException ignored) {
            return "";
        }
    }

    private static boolean hasType(View view, List<String> names) {
        for (Class<?> type = view.getClass(); type != null; type = type.getSuperclass()) {
            if (names.contains(type.getName())) return true;
        }
        return false;
    }

    private static boolean excluded(String name) {
        return name.contains("keyguard") || name.contains("lockscreen")
                || name.contains("aod_") || name.contains("dream") || name.contains("date")
                || name.contains("chronometer") || name.contains("media")
                || name.contains("timer") || name.contains("chip")
                || name.contains("notificationrow") || name.contains("notification_stack");
    }

    private static boolean looksLikeTime(CharSequence text) {
        if (text == null || text.length() < 4 || text.length() > 40) return false;
        Matcher match = TIME.matcher(BIDI_CONTROL.matcher(text).replaceAll(""));
        if (!match.matches()) return false;
        return valueInRange(match.group(1), 24) && valueInRange(match.group(2), 59)
                && (match.group(3) == null || valueInRange(match.group(3), 59));
    }

    private static boolean valueInRange(String digits, int max) {
        int value = 0;
        for (int i = 0; i < digits.length();) {
            int codePoint = digits.codePointAt(i);
            value = value * 10 + Character.digit(codePoint, 10);
            i += Character.charCount(codePoint);
        }
        return value <= max;
    }

    private static boolean inStatusRegion(View view) {
        if (view.getHeight() <= 0) return false;
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        float density = view.getResources().getDisplayMetrics().density;
        return location[1] >= 0 && location[1] <= Math.round(64 * density);
    }
}
