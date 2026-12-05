package com.fold8.secondsclock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.content.Context;
import android.os.Bundle;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;

import java.util.concurrent.TimeUnit;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.LooperMode;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
@LooperMode(LooperMode.Mode.PAUSED)
public class NetworkSampleStoreTest {
    private static final long NETWORK_EPOCH = 1_800_000_000_000L;
    private Context context;

    @Before public void setUp() {
        context = RuntimeEnvironment.getApplication();
        Settings.Global.putInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 10);
    }

    @Test public void savedEstimateAdvancesMonotonicallyAndExpires() {
        long elapsed = SystemClock.elapsedRealtime();
        NetworkSampleStore.Sample sample = new NetworkSampleStore.Sample(NETWORK_EPOCH, elapsed);
        NetworkSampleStore.save(context, false, sample);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(1234, TimeUnit.MILLISECONDS);
        assertEquals(sample, NetworkSampleStore.read(context, false));
        assertEquals(NETWORK_EPOCH + 1234, sample.now());
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(NetworkSampleStore.MAX_AGE, TimeUnit.MILLISECONDS);
        assertNull(NetworkSampleStore.read(context, false));
        assertEquals(Bundle.EMPTY, NetworkSampleStore.handleProviderCall(context, NetworkSampleStore.GET_METHOD, null));
    }

    @Test public void providerRejectsDifferentBootAndOlderSamples() {
        long elapsed = SystemClock.elapsedRealtime();
        NetworkSampleStore.Sample old = new NetworkSampleStore.Sample(NETWORK_EPOCH, elapsed);
        NetworkSampleStore.save(context, false, old);
        Bundle previous = NetworkSampleStore.handleProviderCall(context, NetworkSampleStore.GET_METHOD, null);
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS);
        NetworkSampleStore.Sample latest = new NetworkSampleStore.Sample(NETWORK_EPOCH + 100,
                SystemClock.elapsedRealtime());
        NetworkSampleStore.save(context, false, latest);
        NetworkSampleStore.handleProviderCall(context, NetworkSampleStore.PUT_METHOD, previous);
        assertEquals(latest, NetworkSampleStore.read(context, false));

        Settings.Global.putInt(context.getContentResolver(), Settings.Global.BOOT_COUNT, 11);
        assertNull(NetworkSampleStore.read(context, false));
        NetworkSampleStore.handleProviderCall(context, NetworkSampleStore.PUT_METHOD, previous);
        assertNull(NetworkSampleStore.read(context, false));
    }
}
