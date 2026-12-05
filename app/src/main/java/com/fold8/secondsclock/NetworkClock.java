package com.fold8.secondsclock;

import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.net.URL;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;

import com.fold8.secondsclock.NetworkSampleStore.Sample;

/** Network time in the settings screen and the temporary status-bar clock preview. */
final class NetworkClock {
    private static final String MODULE_PACKAGE = "com.fold8.secondsclock";
    private static final long REFRESH_INTERVAL = 15 * 60_000L;
    private static final Executor NETWORK = Executors.newSingleThreadExecutor(task -> {
        Thread worker = new Thread(task, "Fold8-NetworkClock");
        worker.setDaemon(true);
        return worker;
    });

    private static WeakReference<Preview> preview = new WeakReference<>(null);

    private NetworkClock() {}

    static void addSettings(Activity activity, LinearLayout container) {
        addSettings(activity, container, null);
    }

    static void addSettings(Activity activity, LinearLayout container, TextView dashboardTime) {
        container.addView(new Comparison(activity, dashboardTime));
    }

    static void showPreview(TextView anchor, ClockConfig config) {
        showPreview(anchor, config, null);
    }

    static void showPreview(TextView anchor, ClockConfig config, Runnable statusToggle) {
        if (!anchor.isAttachedToWindow()) return;
        if (preview.get() != null) {
            dismissPreview();
            return;
        }
        Preview next = null;
        try {
            next = new Preview(anchor, config, statusToggle);
            next.open();
            preview = new WeakReference<>(next);
        } catch (RuntimeException unavailable) {
            if (next != null) next.close();
            // Window policies differ between SystemUI builds. Leave the native clock alone.
        }
    }

    static void dismissPreview() {
        Preview current = preview.get();
        preview.clear();
        if (current != null) current.close();
    }

    static void updatePreview(ClockConfig config) {
        Preview current = preview.get();
        if (current == null) return;
        current.config = config;
        current.render();
    }

    private static int dp(Context context, int value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    private static Sample sampleTime() {
        Sample google = sampleHttps("https://www.google.com/generate_204", 204);
        return google != null ? google : sampleHttps("https://api.github.com/", 200);
    }

    private static Sample platformEstimate(Context context) {
        if (Build.VERSION.SDK_INT < 33) return null;
        try {
            ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
            Network network = connectivity == null ? null : connectivity.getActiveNetwork();
            NetworkCapabilities capabilities = network == null ? null : connectivity.getNetworkCapabilities(network);
            if (capabilities == null || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                return null;
            }
            long estimate = SystemClock.currentNetworkTimeClock().millis();
            return new Sample(estimate, SystemClock.elapsedRealtime());
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static Sample sampleHttps(String address, int expectedStatus) {
        HttpsURLConnection connection = null;
        try {
            long started = SystemClock.elapsedRealtime();
            URL endpoint = new URL(address);
            connection = (HttpsURLConnection) endpoint.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(3_000);
            connection.setReadTimeout(3_000);
            connection.setUseCaches(false);
            connection.setRequestMethod("HEAD");
            connection.setRequestProperty("Cache-Control", "no-cache");
            if (connection.getResponseCode() != expectedStatus) return null;
            long ended = SystemClock.elapsedRealtime();
            long date = connection.getHeaderFieldDate("Date", 0);
            if (date == 0 || connection.getHeaderFieldInt("Age", 0) > 1) return null;
            Sample sample = new Sample(date, started + (ended - started) / 2);
            return sample.usableAt(ended) ? sample : null;
        } catch (Exception unavailable) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static final class TimeFeed {
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Context context;
        private final boolean remote;
        private final Runnable display;
        private final Runnable tick = this::tick;
        private Sample sample;
        private long nextRefresh;
        private boolean active;
        private boolean fetching;
        private boolean estimated;

        TimeFeed(Context context, boolean remote, Runnable display) {
            Context app = context.getApplicationContext();
            this.context = app == null ? context : app;
            this.remote = remote;
            this.display = display;
        }

        void start() {
            if (active) return;
            active = true;
            tick();
        }

        void stop() {
            active = false;
            handler.removeCallbacks(tick);
        }

        void refresh() {
            if (!active || fetching) return;
            fetching = true;
            estimated = true;
            nextRefresh = SystemClock.elapsedRealtime() + REFRESH_INTERVAL;
            display.run();
            NETWORK.execute(() -> {
                Sample stored = NetworkSampleStore.read(context, remote);
                if (stored != null) handler.post(() -> showStoredEstimate(stored));
                Sample measured = sampleTime();
                if (measured != null) NetworkSampleStore.save(context, remote, measured);
                Sample platform = measured == null && stored == null ? platformEstimate(context) : null;
                handler.post(() -> {
                    if (measured != null) {
                        sample = measured;
                        estimated = false;
                    } else if (currentSample() == null) {
                        sample = platform;
                    }
                    fetching = false;
                    if (active) tick();
                });
            });
        }

        private void showStoredEstimate(Sample stored) {
            Sample current = currentSample();
            if (current != null && current.elapsed() >= stored.elapsed()) return;
            sample = stored;
            estimated = true;
            if (active) tick();
        }

        private Sample currentSample() {
            return sample != null && sample.usableAt(SystemClock.elapsedRealtime()) ? sample : null;
        }

        private void tick() {
            if (!active) return;
            if (!fetching && SystemClock.elapsedRealtime() >= nextRefresh) refresh();
            else display.run();
            if (!active) return;
            Sample current = currentSample();
            long now = current == null ? System.currentTimeMillis() : current.now();
            handler.removeCallbacks(tick);
            handler.postDelayed(tick, ClockText.delayUntilNextSecond(now));
        }
    }

    private static final class Comparison extends LinearLayout {
        private final ClockText formatter = new ClockText();
        private final ClockConfig config = ClockConfig.safeFallback();
        private final TimeFeed feed;
        private final TextView localTime;
        private final TextView networkTime;
        private final TextView dashboardTime;
        private final TextView drift;
        private final Button refresh;
        private final Button sync;
        private final Activity activity;
        private final Runnable syncCheck = this::checkSync;
        private long syncRequest;
        private long syncDeadline;

        Comparison(Activity activity, TextView dashboardTime) {
            super(activity);
            this.activity = activity;
            this.dashboardTime = dashboardTime;
            feed = new TimeFeed(activity, false, this::render);
            setOrientation(VERTICAL);
            config.showAmPm = true;

            localTime = line(14);
            networkTime = line(14);
            drift = line(13);
            addView(localTime);
            addView(networkTime);
            addView(drift);

            refresh = new Button(activity);
            refresh.setText(R.string.network_clock_refresh);
            refresh.setAllCaps(false);
            refresh.setOnClickListener(view -> feed.refresh());
            addView(refresh);
            sync = new Button(activity);
            sync.setText(R.string.network_clock_sync);
            sync.setAllCaps(false);
            sync.setOnClickListener(view -> syncTime());
            addView(sync);

            TextView hint = line(12);
            hint.setText(R.string.network_clock_hint);
            addView(hint);
        }

        private TextView line(int size) {
            TextView line = new TextView(getContext());
            line.setTextSize(size);
            line.setTextColor(size < 14 ? 0xFFBECDE4 : 0xFFF7F9FF);
            line.setFontFeatureSettings("tnum");
            line.setPadding(0, dp(getContext(), 3), 0, dp(getContext(), 3));
            return line;
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            if (getWindowVisibility() == VISIBLE) feed.start();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (feed == null) return;
            if (visibility == VISIBLE && isAttachedToWindow()) feed.start();
            else {
                feed.stop();
                finishSync();
            }
        }

        @Override protected void onDetachedFromWindow() {
            feed.stop();
            finishSync();
            super.onDetachedFromWindow();
        }

        private void syncTime() {
            try {
                syncRequest = ClockExtras.requestAutoTime(activity);
            } catch (RuntimeException unavailable) {
                syncRequest = 0;
            }
            if (syncRequest == 0) {
                openDateSettings();
                return;
            }
            syncDeadline = SystemClock.uptimeMillis() + 2_000;
            sync.setEnabled(false);
            postDelayed(syncCheck, 100);
        }

        private void checkSync() {
            if (!isAttachedToWindow() || activity.isFinishing() || activity.isDestroyed()) {
                finishSync();
                return;
            }
            int result;
            try {
                result = ClockExtras.autoTimeResult(activity, syncRequest);
            } catch (RuntimeException unavailable) {
                result = -1;
            }
            if (result == 0 && SystemClock.uptimeMillis() < syncDeadline) {
                postDelayed(syncCheck, 100);
                return;
            }
            finishSync();
            if (result == 1) {
                Toast.makeText(activity, R.string.network_clock_sync_enabled, Toast.LENGTH_SHORT).show();
                feed.refresh();
            } else {
                openDateSettings();
            }
        }

        private void finishSync() {
            removeCallbacks(syncCheck);
            syncRequest = 0;
            sync.setEnabled(true);
        }

        private void openDateSettings() {
            try {
                activity.startActivity(new Intent(Settings.ACTION_DATE_SETTINGS));
            } catch (ActivityNotFoundException | SecurityException unavailable) {
                Toast.makeText(activity, R.string.network_clock_sync_unavailable, Toast.LENGTH_SHORT).show();
            }
        }

        private void render() {
            Context context = getContext();
            long now = System.currentTimeMillis();
            localTime.setText(context.getString(R.string.network_clock_local,
                    formatter.format(context, now, config, true)));
            refresh.setEnabled(!feed.fetching);
            Sample sample = feed.currentSample();
            if (sample == null) {
                setNetworkText(context.getText(feed.fetching
                        ? R.string.network_clock_checking : R.string.network_clock_unavailable));
                drift.setVisibility(GONE);
                return;
            }
            long network = sample.now();
            int label = feed.estimated ? R.string.network_clock_cached : R.string.network_clock_network;
            setNetworkText(context.getString(label,
                    formatter.format(context, network, config, true)));
            long difference = Math.round((now - network) / 1000.0);
            drift.setText(context.getString(R.string.network_clock_difference, difference));
            drift.setVisibility(VISIBLE);
        }

        private void setNetworkText(CharSequence text) {
            if (!TextUtils.equals(networkTime.getText(), text)) networkTime.setText(text);
            if (dashboardTime != null && !TextUtils.equals(dashboardTime.getText(), text)) {
                dashboardTime.setText(text);
            }
        }
    }

    private static final class Preview implements View.OnAttachStateChangeListener {
        private static final String SETTINGS = "fold8_network_clock_preview";

        private final TextView anchor;
        private final Context context;
        private final Context labels;
        private final WindowManager manager;
        private final FrameLayout window;
        private final TextView clock;
        private final TextView caption;
        private final TextView close;
        private final TextView resize;
        private final GradientDrawable backdrop;
        private final ClockText formatter = new ClockText();
        private final TimeFeed feed;
        private final WindowManager.LayoutParams params;
        private final SharedPreferences preferences;
        private final GestureDetector taps;
        private Dialog dialog;
        private Rect bounds;
        private ClockConfig config;

        Preview(TextView anchor, ClockConfig config, Runnable statusToggle) {
            this.anchor = anchor;
            this.config = config;
            context = anchor.getContext();
            feed = new TimeFeed(context, true, this::render);
            manager = context.getSystemService(WindowManager.class);
            if (manager == null) throw new IllegalStateException("Window manager unavailable");
            labels = ownResources(context);
            Context storage = context.getApplicationContext();
            if (storage == null) storage = context;
            preferences = storage.createDeviceProtectedStorageContext()
                    .getSharedPreferences(SETTINGS, Context.MODE_PRIVATE);
            params = new WindowManager.LayoutParams(dp(context, 208), dp(context, 88),
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                    PixelFormat.TRANSLUCENT);
            params.gravity = Gravity.TOP | Gravity.LEFT;
            params.setTitle("Fold8 network clock preview");
            if (Build.VERSION.SDK_INT >= 30) params.setFitInsetsTypes(0);
            window = new FrameLayout(context) {
                @Override protected void onConfigurationChanged(Configuration configuration) {
                    super.onConfigurationChanged(configuration);
                    post(() -> {
                        if (preview.get() == Preview.this) {
                            applyTheme();
                            bounds = usableBounds();
                            move(params.x, params.y, params.width, params.height);
                            render();
                        }
                    });
                }
            };
            backdrop = new GradientDrawable();
            backdrop.setCornerRadius(dp(context, 18));

            LinearLayout content = new LinearLayout(context);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setGravity(Gravity.CENTER);
            content.setPadding(dp(context, 32), dp(context, 5), dp(context, 32), dp(context, 5));
            window.addView(content, new FrameLayout.LayoutParams(-1, -1));
            clock = new TextView(context);
            clock.setGravity(Gravity.CENTER);
            clock.setSingleLine();
            clock.setFontFeatureSettings("tnum");
            clock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            clock.setAutoSizeTextTypeUniformWithConfiguration(10, 88, 1,
                    android.util.TypedValue.COMPLEX_UNIT_SP);
            clock.setIncludeFontPadding(false);
            content.addView(clock, new LinearLayout.LayoutParams(-1, 0, 1f));
            caption = new TextView(context);
            caption.setGravity(Gravity.CENTER);
            caption.setSingleLine(true);
            caption.setEllipsize(TextUtils.TruncateAt.END);
            caption.setTextSize(11);
            content.addView(caption, new LinearLayout.LayoutParams(-1, -2));
            close = control("×", R.string.network_clock_close, "Close time preview", Gravity.TOP | Gravity.RIGHT);
            close.setOnClickListener(view -> dismissPreview());
            resize = control("◣", R.string.network_clock_resize, "Resize time preview", Gravity.BOTTOM | Gravity.LEFT);
            resize.setOnTouchListener(new GeometryGesture(true));
            window.setOnClickListener(view -> toggleControls());
            applyTheme();

            taps = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent event) { return true; }

                @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                    return window.performClick();
                }

                @Override public boolean onDoubleTap(MotionEvent event) {
                    if (statusToggle == null) return window.performClick();
                    try {
                        statusToggle.run();
                    } catch (RuntimeException unavailable) {
                        // The status-bar view can disappear during a display change.
                    }
                    return true;
                }
            });
            taps.setIsLongpressEnabled(false);
            window.setOnTouchListener(new GeometryGesture(false));
        }

        private TextView control(String symbol, int label, String fallback, int gravity) {
            TextView control = new TextView(context);
            control.setText(symbol);
            control.setGravity(Gravity.CENTER);
            control.setTextSize(15);
            control.setContentDescription(label(label, fallback));
            FrameLayout.LayoutParams layout = new FrameLayout.LayoutParams(dp(context, 44), dp(context, 44), gravity);
            window.addView(control, layout);
            return control;
        }

        private void applyTheme() {
            boolean light = ClockPalette.isLight(context);
            int ink = light ? 0xFF162236 : Color.WHITE;
            backdrop.setColor(light ? 0xDCEBF2FC : 0xD3172133);
            backdrop.setStroke(dp(context, 1), light ? 0x8091A4BD : 0x668AAFD9);
            clock.setTextColor(ink);
            caption.setTextColor(light ? 0xFF354762 : 0xFFCBD7EA);
            close.setTextColor(ink);
            resize.setTextColor(ink);
        }

        private void toggleControls() {
            int visibility = close.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE;
            close.setVisibility(visibility);
            resize.setVisibility(visibility);
        }

        private void open() {
            bounds = usableBounds();
            restorePlacement();
            try {
                showDialog();
            } catch (RuntimeException denied) {
                closeDialog();
                if (anchor.getWindowToken() == null) throw denied;
                if (window.getParent() instanceof ViewGroup parent) parent.removeView(window);
                params.type = WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG;
                params.token = anchor.getWindowToken();
                showDialog();
            }
            anchor.addOnAttachStateChangeListener(this);
            window.addOnAttachStateChangeListener(this);
            feed.start();
        }

        private void showDialog() {
            Context windowContext = context;
            if (params.type == WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY) {
                if (Build.VERSION.SDK_INT >= 31 && anchor.getDisplay() != null) {
                    windowContext = context.createWindowContext(anchor.getDisplay(), params.type, null);
                } else if (Build.VERSION.SDK_INT >= 30) {
                    windowContext = context.createWindowContext(params.type, null);
                }
            }
            Dialog next = new Dialog(windowContext, android.R.style.Theme_Material_Dialog_NoActionBar);
            next.setCancelable(false);
            Window decor = next.getWindow();
            if (decor == null) throw new IllegalStateException("Dialog window unavailable");
            decor.requestFeature(Window.FEATURE_NO_TITLE);
            decor.setBackgroundDrawable(backdrop);
            if (Build.VERSION.SDK_INT >= 30) decor.setDecorFitsSystemWindows(false);
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    decor.setBackgroundBlurRadius(dp(context, 18));
                } catch (RuntimeException unavailable) {
                    // The tinted translucent background is still available.
                }
            }
            next.setContentView(window);
            decor.setAttributes(params);
            dialog = next;
            next.show();
        }

        private void close() {
            anchor.removeOnAttachStateChangeListener(this);
            window.removeOnAttachStateChangeListener(this);
            feed.stop();
            closeDialog();
        }

        private void closeDialog() {
            Dialog current = dialog;
            dialog = null;
            try {
                if (current != null) current.dismiss();
            } catch (RuntimeException alreadyRemoved) {
                // SystemUI may have removed the window during a display change.
            }
        }

        @Override public void onViewAttachedToWindow(View view) {}

        @Override public void onViewDetachedFromWindow(View view) {
            if (preview.get() == this) dismissPreview();
        }

        private void render() {
            try {
                Sample sample = feed.currentSample();
                long now = sample == null ? System.currentTimeMillis() : sample.now();
                String time = formatter.format(context, now, config, true);
                CharSequence styled = ClockPalette.apply(clock, time, config.palette);
                if (!ClockPalette.matches(clock.getText(), styled)) clock.setText(styled);
                String title = sample != null ? feed.estimated
                        ? label(R.string.network_clock_cached_title, "Estimated time")
                        : label(R.string.network_clock_title, "Network time")
                        : feed.fetching ? label(R.string.network_clock_checking, "Checking network time…")
                        : label(R.string.network_clock_preview_local, "Local time");
                if (!TextUtils.equals(caption.getText(), title)) caption.setText(title);
            } catch (RuntimeException unavailable) {
                if (preview.get() == this) dismissPreview();
                else throw unavailable;
            }
        }

        private static Context ownResources(Context system) {
            try {
                return system.createPackageContext(MODULE_PACKAGE, 0);
            } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
                return null;
            }
        }

        private String label(int resource, String fallback) {
            return labels == null ? fallback : labels.getString(resource);
        }

        private Rect usableBounds() {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowMetrics metrics = manager.getMaximumWindowMetrics();
                Rect bounds = metrics.getBounds();
                Insets insets = metrics.getWindowInsets().getInsetsIgnoringVisibility(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                Rect usable = new Rect(insets.left, insets.top,
                        bounds.width() - insets.right, bounds.height() - insets.bottom);
                if (!usable.isEmpty()) return usable;
            }
            DisplayMetrics metrics = context.getResources().getDisplayMetrics();
            return new Rect(0, dp(context, 36), metrics.widthPixels, metrics.heightPixels);
        }

        private void restorePlacement() {
            int width = dp(context, preferences.getInt("width", 208));
            int height = dp(context, preferences.getInt("height", 88));
            int x = preferences.contains("x") ? dp(context, preferences.getInt("x", 0))
                    : bounds.right - width - dp(context, 12);
            int y = preferences.contains("y") ? dp(context, preferences.getInt("y", 0))
                    : bounds.top + dp(context, 8);
            setGeometry(x, y, width, height);
        }

        private void setGeometry(int x, int y, int width, int height) {
            params.width = clamp(width, dp(context, 144), bounds.width());
            params.height = clamp(height, dp(context, 70), bounds.height());
            params.x = clamp(x, bounds.left, bounds.right - params.width);
            params.y = clamp(y, bounds.top, bounds.bottom - params.height);
        }

        private void move(int x, int y, int width, int height) {
            try {
                setGeometry(x, y, width, height);
                Window decor = dialog == null ? null : dialog.getWindow();
                if (decor != null) decor.setAttributes(params);
            } catch (RuntimeException unavailable) {
                dismissPreview();
            }
        }

        private void rememberPlacement() {
            float density = context.getResources().getDisplayMetrics().density;
            preferences.edit().putInt("x", Math.round(params.x / density))
                    .putInt("y", Math.round(params.y / density))
                    .putInt("width", Math.round(params.width / density))
                    .putInt("height", Math.round(params.height / density)).apply();
        }

        private static int clamp(int value, int minimum, int maximum) {
            return Math.min(maximum, Math.max(minimum, value));
        }

        private final class GeometryGesture implements View.OnTouchListener {
            private final boolean resizing;
            private final int slop = ViewConfiguration.get(context).getScaledTouchSlop();
            private float downX;
            private float downY;
            private int left;
            private int top;
            private int width;
            private int height;
            private boolean dragging;

            GeometryGesture(boolean resizing) { this.resizing = resizing; }

            @Override public boolean onTouch(View view, MotionEvent event) {
                if (!resizing) taps.onTouchEvent(event);
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = event.getRawX();
                        downY = event.getRawY();
                        left = params.x;
                        top = params.y;
                        width = params.width;
                        height = params.height;
                        dragging = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        int dx = Math.round(event.getRawX() - downX);
                        int dy = Math.round(event.getRawY() - downY);
                        if (!dragging && Math.abs(dx) <= slop && Math.abs(dy) <= slop) break;
                        dragging = true;
                        if (resizing) {
                            int right = left + width;
                            int nextLeft = clamp(left + dx, bounds.left, right - dp(context, 144));
                            move(nextLeft, top, right - nextLeft,
                                    clamp(height + dy, dp(context, 70), bounds.bottom - top));
                        } else {
                            move(left + dx, top + dy, width, height);
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        if (dragging) rememberPlacement();
                        break;
                    default:
                        break;
                }
                return true;
            }
        }
    }
}
