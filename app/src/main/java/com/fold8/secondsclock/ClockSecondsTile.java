package com.fold8.secondsclock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.database.ContentObserver;
import android.os.Handler;
import android.os.Looper;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;
import android.widget.Toast;

import java.time.ZoneId;

public final class ClockSecondsTile extends TileService {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refreshTile;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) { refreshTile(); }
    };
    private final BroadcastReceiver timeChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refreshTile(); }
    };
    private boolean listening;

    @Override public void onStartListening() {
        super.onStartListening();
        if (!listening) {
            listening = true;
            getContentResolver().registerContentObserver(ClockConfig.CONTENT_URI, false, observer);
            ClockSecondsActivity.observeTimeChanges(this, timeChanges);
        }
        refreshTile();
    }

    @Override public void onStopListening() {
        if (listening) {
            listening = false;
            getContentResolver().unregisterContentObserver(observer);
            unregisterReceiver(timeChanges);
        }
        handler.removeCallbacks(refresh);
        super.onStopListening();
    }

    @Override public void onClick() {
        super.onClick();
        if (!ClockConfig.loadLocal(this).enabled) return;
        try {
            if (ClockConfig.toggleStatusSeconds(this) == null) {
                Toast.makeText(this, R.string.clock_seconds_task_override, Toast.LENGTH_SHORT).show();
            }
        } catch (IllegalStateException error) {
            Toast.makeText(this, R.string.clock_seconds_save_failed, Toast.LENGTH_SHORT).show();
        }
        refreshTile();
    }

    private void refreshTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        ClockConfig preferences = ClockConfig.loadLocal(this);
        long now = System.currentTimeMillis();
        ClockSchedule.State active = ClockSchedule.resolve(
                ClockExtras.loadLocal(this).tasks, now, ZoneId.systemDefault());
        boolean seconds = active.seconds == null ? preferences.seconds : active.seconds;
        tile.setState(!preferences.enabled ? Tile.STATE_UNAVAILABLE
                : seconds ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setSubtitle(!preferences.enabled ? getString(R.string.clock_seconds_customization_disabled)
                : active.seconds == null ? null : getString(R.string.clock_seconds_tile_scheduled));
        tile.updateTile();
        handler.removeCallbacks(refresh);
        if (listening && active.nextChangeMillis != Long.MAX_VALUE) {
            handler.postDelayed(refresh, Math.max(1, Math.min(60_000, active.nextChangeMillis - now)));
        }
    }
}
