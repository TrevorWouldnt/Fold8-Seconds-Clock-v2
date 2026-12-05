package com.fold8.secondsclock;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.content.pm.ApplicationInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

import java.time.ZoneId;

/** Legacy clock reads are public. Advanced settings and SystemUI writes require a trusted UID. */
public final class ClockSettingsProvider extends ContentProvider {
    @Override public boolean onCreate() {return true;}

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        if (!ClockConfig.CONTENT_URI.equals(uri)) throw new IllegalArgumentException("Unknown URI");
        ClockConfig c = ClockConfig.loadLocal(getContext());
        int caller = Binder.getCallingUid();
        boolean privateAccess = caller == Process.myUid() || isSystemUi(caller);
        MatrixCursor out = new MatrixCursor(new String[] {
                "enabled", "seconds", "scale", "weight", "format", "color",
                "bubbleEnabled", "bubbleStyle", "bubbleOpacity", "bubblePadding",
                "bubbleRadius", "bubbleColor", "doubleTapBubble",
                "bubbleAuto", "bubbleBorder", "bubbleInset",
                "shadeSeconds", "doubleTapShade", "gestureHaptic", "showAmPm",
                "statusGesture", "networkPreview", "shadeColor", "keepColor", "shadeFollows",
                "timeSuffix", "palette", "tasks", "clockName", "detectedName", "detectionRequest",
                "detectionRequestedAt", "detectionAutomatic",
                "autoTimeRequest", "autoTimeRequestedAt", "themeRequest", "themeRequestedAt", "themeDark"});
        out.addRow(new Object[] {c.enabled?1:0,c.seconds?1:0,c.scale,c.weight,c.format,c.color,
                c.bubbleEnabled?1:0,c.bubbleStyle,c.bubbleOpacity,c.bubblePadding,
                c.bubbleRadius,c.bubbleColor,c.doubleTapBubble?1:0,
                c.bubbleAuto?1:0,c.bubbleBorder,c.bubbleInset,
                c.shadeSeconds?1:0,c.doubleTapShade?1:0,c.gestureHaptic?1:0,c.showAmPm?1:0,
                privateAccess ? c.statusGesture : null, privateAccess ? (c.networkPreview ? 1 : 0) : null,
                privateAccess ? (c.shadeColor ? 1 : 0) : null, privateAccess ? (c.keepColor ? 1 : 0) : null,
                privateAccess ? (c.shadeFollows ? 1 : 0) : null, privateAccess ? c.timeSuffix : null,
                privateAccess ? c.palette : null, privateAccess ? c.tasks : null,
                privateAccess ? c.clockName : null, privateAccess ? c.detectedName : null,
                privateAccess ? c.detectionRequest : null,
                privateAccess ? c.detectionRequestedAt : null,
                privateAccess ? (c.detectionAutomatic ? 1 : 0) : null,
                privateAccess ? c.autoTimeRequest : null, privateAccess ? c.autoTimeRequestedAt : null,
                privateAccess ? c.themeRequest : null, privateAccess ? c.themeRequestedAt : null,
                privateAccess ? (c.themeDark ? 1 : 0) : null});
        out.setNotificationUri(getContext().getContentResolver(), ClockConfig.CONTENT_URI);
        return out;
    }

    @Override public synchronized Bundle call(String method, String arg, Bundle extras) {
        if (!ClockConfig.METHOD_TOGGLE_BUBBLE.equals(method)
                && !ClockConfig.METHOD_TOGGLE_SHADE.equals(method)
                && !ClockConfig.METHOD_TOGGLE_STATUS.equals(method)
                && !ClockExtras.APPLY_TASK_PALETTE.equals(method)
                && !NetworkSampleStore.GET_METHOD.equals(method)
                && !NetworkSampleStore.PUT_METHOD.equals(method)
                && !ClockExtras.REPORT_AUTO_TIME.equals(method)
                && !ClockExtras.REPORT_THEME.equals(method)
                && !ClockExtras.REPORT_CLOCK.equals(method))
            throw new IllegalArgumentException("Unknown provider method");
        final int uid = Binder.getCallingUid();
        if (!isSystemUi(uid)) throw new SecurityException("Only the installed SystemUI can use this clock operation");
        if (NetworkSampleStore.GET_METHOD.equals(method) || NetworkSampleStore.PUT_METHOD.equals(method)) {
            return NetworkSampleStore.handleProviderCall(getContext(), method, extras);
        }
        Bundle result = new Bundle();
        if (ClockConfig.METHOD_TOGGLE_BUBBLE.equals(method)) {
            result.putBoolean(ClockConfig.RESULT_BUBBLE, ClockConfig.toggleBubbleFromSystemUi(getContext()));
        } else if (ClockConfig.METHOD_TOGGLE_SHADE.equals(method)) {
            result.putBoolean(ClockConfig.RESULT_SHADE, ClockConfig.toggleShadeFromSystemUi(getContext()));
        } else if (ClockConfig.METHOD_TOGGLE_STATUS.equals(method)) {
            Boolean state = ClockConfig.toggleStatusFromSystemUi(getContext());
            if (state != null) result.putBoolean(ClockConfig.RESULT_STATUS, state);
        } else if (ClockExtras.APPLY_TASK_PALETTE.equals(method) && extras != null) {
            Bundle applied = ClockExtras.applyScheduledPalette(getContext(), arg, extras.getLong("start"),
                    System.currentTimeMillis(), ZoneId.systemDefault());
            if (applied != null) result.putAll(applied);
        } else if (ClockExtras.REPORT_CLOCK.equals(method) && extras != null) {
            result.putBoolean("reported", ClockExtras.reportDetected(getContext(), arg,
                    extras.getLong(ClockExtras.DETECTION_REQUEST)));
        } else if (ClockExtras.REPORT_AUTO_TIME.equals(method) && extras != null) {
            ClockExtras.reportAutoTime(getContext(), extras.getLong("token"), extras.getBoolean("success"));
        } else if (ClockExtras.REPORT_THEME.equals(method) && extras != null) {
            ClockExtras.reportTheme(getContext(), extras.getLong("token"), extras.getBoolean("success"));
        }
        return result;
    }

    private boolean isSystemUi(int uid) {
        PackageManager manager = getContext().getPackageManager();
        String[] packages = manager.getPackagesForUid(uid);
        if (packages == null) return false;
        for (String name : packages) {
            if (!"com.android.systemui".equals(name)) continue;
            try {
                ApplicationInfo info = manager.getApplicationInfo(name, 0);
                return info.uid == uid && (info.flags
                        & (ApplicationInfo.FLAG_SYSTEM | ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0;
            } catch (PackageManager.NameNotFoundException | SecurityException ignored) { return false; }
        }
        return false;
    }

    @Override public String getType(Uri uri) {
        return ClockConfig.CONTENT_URI.equals(uri)?
                "vnd.android.cursor.item/vnd.fold8.control.lab.config":null;
    }
    @Override public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Read-only provider");
    }
    @Override public int delete(Uri uri,String selection,String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }
    @Override public int update(Uri uri,ContentValues values,String selection,String[] selectionArgs) {
        throw new UnsupportedOperationException("Read-only provider");
    }
}
