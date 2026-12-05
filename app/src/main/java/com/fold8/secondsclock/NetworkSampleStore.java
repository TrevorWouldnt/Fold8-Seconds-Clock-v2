package com.fold8.secondsclock;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;

/** Keeps a recent HTTPS sample available across app and SystemUI process lifetimes. */
final class NetworkSampleStore {
    static final String GET_METHOD = "getNetworkEstimate";
    static final String PUT_METHOD = "putNetworkEstimate";
    static final long MAX_AGE = 6 * 60 * 60_000L;
    private static final String EPOCH = "epoch";
    private static final String ELAPSED = "elapsed";
    private static final String BOOT = "boot";

    private NetworkSampleStore() { }

    record Sample(long epoch, long elapsed) {
        boolean usableAt(long now) {
            return epoch > 0 && epoch <= Long.MAX_VALUE - MAX_AGE && elapsed >= 0
                    && elapsed <= now && now - elapsed < MAX_AGE;
        }

        long now() { return epoch + (SystemClock.elapsedRealtime() - elapsed); }
    }

    static Sample read(Context context, boolean remote) {
        try {
            int boot = bootCount(context);
            if (boot < 0) return null;
            if (!remote) return readLocal(context, boot);
            Bundle stored = context.getContentResolver().call(ClockConfig.CONTENT_URI, GET_METHOD, null, null);
            return fromBundle(stored, boot);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    static void save(Context context, boolean remote, Sample sample) {
        try {
            int boot = bootCount(context);
            if (boot < 0 || !sample.usableAt(SystemClock.elapsedRealtime())) return;
            if (remote) {
                context.getContentResolver().call(ClockConfig.CONTENT_URI, PUT_METHOD, null, toBundle(sample, boot));
            } else {
                saveLocal(context, boot, sample);
            }
        } catch (RuntimeException unavailable) {
            // The live reading still works if the shared app cache is unavailable.
        }
    }

    /** Called by the clock settings provider after checking the caller's SystemUI identity. */
    static Bundle handleProviderCall(Context context, String method, Bundle extras) {
        int boot = bootCount(context);
        if (boot < 0) return Bundle.EMPTY;
        if (GET_METHOD.equals(method)) {
            Sample sample = readLocal(context, boot);
            return sample == null ? Bundle.EMPTY : toBundle(sample, boot);
        }
        if (PUT_METHOD.equals(method)) {
            Sample sample = fromBundle(extras, boot);
            if (sample != null) saveLocal(context, boot, sample);
        }
        return Bundle.EMPTY;
    }

    private static int bootCount(Context context) {
        return Settings.Global.getInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, -1);
    }

    private static SharedPreferences prefs(Context context) {
        return context.createDeviceProtectedStorageContext().getSharedPreferences("network_clock_sample", 0);
    }

    private static synchronized Sample readLocal(Context context, int boot) {
        SharedPreferences prefs = prefs(context);
        if (prefs.getInt(BOOT, -1) != boot) return null;
        Sample sample = new Sample(prefs.getLong(EPOCH, 0), prefs.getLong(ELAPSED, -1));
        return sample.usableAt(SystemClock.elapsedRealtime()) ? sample : null;
    }

    private static synchronized void saveLocal(Context context, int boot, Sample sample) {
        Sample previous = readLocal(context, boot);
        if (previous != null && previous.elapsed >= sample.elapsed) return;
        prefs(context).edit().putInt(BOOT, boot).putLong(EPOCH, sample.epoch)
                .putLong(ELAPSED, sample.elapsed).commit();
    }

    private static Sample fromBundle(Bundle data, int boot) {
        if (data == null || data.getInt(BOOT, -1) != boot) return null;
        Sample sample = new Sample(data.getLong(EPOCH, 0), data.getLong(ELAPSED, -1));
        return sample.usableAt(SystemClock.elapsedRealtime()) ? sample : null;
    }

    private static Bundle toBundle(Sample sample, int boot) {
        Bundle data = new Bundle();
        data.putInt(BOOT, boot);
        data.putLong(EPOCH, sample.epoch);
        data.putLong(ELAPSED, sample.elapsed);
        return data;
    }
}
