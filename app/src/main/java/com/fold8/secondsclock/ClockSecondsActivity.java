package com.fold8.secondsclock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.ContentObserver;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.time.ZoneId;

public final class ClockSecondsActivity extends Activity {
    private static final int BACKGROUND = 0xFF110D19;
    private static final int CARD = 0xFF251D34;
    private static final int FOREGROUND = 0xFFF7F2FF;
    private static final int MUTED = 0xFFC3B4D5;
    private static final int LAVENDER = 0xFFDCC6FF;
    private static final long SCHEDULE_RECHECK_MS = 60_000;
    private static final String AUTO_UPDATE = "auto_update";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refreshControls;
    private final Runnable previewTick = this::refreshDashboardClock;
    private final ClockText formatter = new ClockText();
    private final Runnable detectionTimeout = this::refreshControls;
    private final ContentObserver observer = new ContentObserver(handler) {
        @Override public void onChange(boolean selfChange) { refreshControls(); }
    };
    private final BroadcastReceiver timeChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refreshControls(); }
    };

    private LinearLayout page;
    private ScrollView scroll;
    private ClockFace clockFace;
    private TextView dashboardClock, dashboardTime;
    private String dashboardPalette = "";
    private ClockConfig dashboardConfig;
    private boolean dashboardSeconds;
    private Switch showSeconds, shadeSeconds, shadeFollows, shadeColor, keepColor, showPreview;
    private Switch showLauncher;
    private TextView taskOverride, resourceStatus, detectionStatus, gestureConflict;
    private Button gesture, suffix, detect, recheckConnection, checkUpdates;
    private LabUiPrefs style;
    private boolean updatingControls;
    private long detectionRequest, detectionDeadline;
    private boolean automaticDetection;
    private boolean listening;
    private boolean checkingUpdates;
    private boolean firstResume = true;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        style = LabUiPrefs.load(this);
        buildPage();
    }

    @Override protected void onStart() {
        super.onStart();
        listening = true;
        getContentResolver().registerContentObserver(ClockConfig.CONTENT_URI, false, observer);
        observeTimeChanges(this, timeChanges);
        resumeConnectionCheck();
    }

    @Override protected void onPostResume() {
        super.onPostResume();
        if (firstResume && prefs().getBoolean(AUTO_UPDATE, true)) checkForUpdates(false);
        firstResume = false;
    }

    @Override protected void onStop() {
        listening = false;
        getContentResolver().unregisterContentObserver(observer);
        unregisterReceiver(timeChanges);
        handler.removeCallbacks(refresh);
        handler.removeCallbacks(detectionTimeout);
        handler.removeCallbacks(previewTick);
        super.onStop();
    }

    static void observeTimeChanges(Context context, BroadcastReceiver receiver) {
        IntentFilter changes = new IntentFilter();
        changes.addAction(Intent.ACTION_TIME_CHANGED);
        changes.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        changes.addAction(Intent.ACTION_DATE_CHANGED);
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, changes, Context.RECEIVER_NOT_EXPORTED);
        } else {
            context.registerReceiver(receiver, changes);
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("clock_seconds_ui", MODE_PRIVATE);
    }

    private void buildPage() {
        setTitle(R.string.clock_seconds_title);
        scroll = new ScrollView(this);
        scroll.setBackgroundColor(style.oledBlack ? 0xFF000000 : BACKGROUND);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        if (Build.VERSION.SDK_INT >= 30) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                return insets;
            });
        } else {
            scroll.setFitsSystemWindows(true);
        }
        page = new LinearLayout(this) {
            @Override protected void onMeasure(int width, int height) {
                super.onMeasure(MeasureSpec.makeMeasureSpec(Math.min(MeasureSpec.getSize(width), dp(620)),
                        MeasureSpec.EXACTLY), height);
            }
        };
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(16), dp(14), dp(16), dp(24));
        scroll.addView(page, new ScrollView.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setContentView(scroll);

        buildDashboard();
        ClockPalette.addSettings(this, section(R.string.clock_seconds_colors));
        buildDisplaySection();
        buildRecognitionSection();
        NetworkClock.addSettings(this, section(R.string.clock_seconds_network), dashboardTime);
        buildAboutSection();
    }

    private void buildDashboard() {
        LinearLayout masthead = new LinearLayout(this);
        masthead.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new ClockTitleView(this);
        title.setText(R.string.clock_seconds_title);
        title.setTextSize(27 * style.textScale / 100f);
        title.setTextColor(FOREGROUND);
        title.setTypeface(null, Typeface.BOLD);
        title.setAccessibilityHeading(true);
        masthead.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        showSeconds = new Switch(this);
        showSeconds.setText(R.string.clock_seconds_tile_label);
        showSeconds.setTextSize(12 * style.textScale / 100f);
        showSeconds.setTextColor(LAVENDER);
        showSeconds.setSwitchPadding(dp(7));
        showSeconds.setMinHeight(dp(48));
        styleSwitch(showSeconds);
        showSeconds.setOnCheckedChangeListener((control, checked) -> {
            if (!updatingControls) saved(ClockConfig.setStatusSeconds(this, checked));
        });
        masthead.addView(showSeconds);
        page.addView(masthead);

        LinearLayout hero = section(0);
        GradientDrawable backdrop = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {0xFF342342, 0xFF21182C});
        backdrop.setCornerRadius(dp(28));
        backdrop.setStroke(dp(1), 0xFF4F3964);
        hero.setBackground(backdrop);
        hero.setPadding(dp(10), dp(4), dp(10), dp(14));
        FrameLayout dial = new FrameLayout(this);
        hero.addView(dial, new LinearLayout.LayoutParams(-1, dp(122)));
        clockFace = new ClockFace(this);
        dial.addView(clockFace, new FrameLayout.LayoutParams(-1, -1));
        dashboardClock = text(0, 51, FOREGROUND);
        dashboardClock.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        dashboardClock.setFontFeatureSettings("tnum");
        dashboardClock.setGravity(Gravity.CENTER);
        dashboardClock.setMaxLines(1);
        dashboardClock.setAutoSizeTextTypeUniformWithConfiguration(23, 55, 1, TypedValue.COMPLEX_UNIT_SP);
        FrameLayout.LayoutParams clockLayout = new FrameLayout.LayoutParams(-1, dp(77), Gravity.TOP);
        clockLayout.topMargin = dp(11);
        clockLayout.setMarginStart(dp(10));
        clockLayout.setMarginEnd(dp(10));
        dial.addView(dashboardClock, clockLayout);
        dashboardTime = text(0, 13, MUTED);
        dashboardTime.setGravity(Gravity.CENTER);
        hero.addView(dashboardTime, new LinearLayout.LayoutParams(-1, -2));
        taskOverride = text(R.string.clock_seconds_task_override, 13, MUTED);
        taskOverride.setGravity(Gravity.CENTER);
        hero.addView(taskOverride);

        LinearLayout connection = section(R.string.clock_seconds_connection);
        detectionStatus = text(0, 14, MUTED);
        connection.addView(detectionStatus);
        recheckConnection = button(connection, R.string.clock_seconds_connection_recheck,
                () -> requestDetection(false));

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams actionsLayout = new LinearLayout.LayoutParams(-1, -2);
        actionsLayout.topMargin = dp(10);
        page.addView(actions, actionsLayout);
        gesture = makeButton(R.string.clock_seconds_gesture, this::chooseGesture);
        LinearLayout.LayoutParams shortcut = new LinearLayout.LayoutParams(0, -1, 1);
        shortcut.setMarginEnd(dp(8));
        actions.addView(gesture, shortcut);
        Button tasks = makeButton(R.string.clock_seconds_tasks,
                () -> ClockSchedule.openSettings(this));
        actions.addView(tasks, new LinearLayout.LayoutParams(0, -1, 1));
        Button studio = button(page, R.string.clock_seconds_control_lab,
                () -> startActivity(new Intent(this, ControlLabActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)));
        studio.setTextColor(0xFF221332);
        studio.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30221332),
                background(LAVENDER), null));
    }

    private void buildDisplaySection() {
        LinearLayout controls = section(R.string.clock_seconds_general);
        gestureConflict = text(0, 13, MUTED);
        controls.addView(gestureConflict);
        showPreview = toggle(controls, R.string.clock_seconds_preview, checked -> {
            ClockExtras current = ClockExtras.loadLocal(this);
            saved(ClockExtras.saveControls(this, current.gesture, checked, current.clockName));
        });
        shadeSeconds = toggle(controls, R.string.clock_seconds_shade, checked ->
                saved(ClockConfig.setShadeSeconds(this, checked)));
        shadeFollows = toggle(controls, R.string.clock_seconds_shade_follows, checked ->
                saved(ClockExtras.saveShadeFollow(this, checked)));
        shadeColor = toggle(controls, R.string.clock_seconds_shade_color, checked ->
                saved(ClockExtras.saveRenderOptions(this, checked,
                        ClockExtras.loadLocal(this).keepColor)));
        keepColor = toggle(controls, R.string.clock_seconds_keep_color, checked ->
                saved(ClockExtras.saveRenderOptions(this,
                        ClockExtras.loadLocal(this).shadeColor, checked)));
        suffix = button(controls, R.string.clock_seconds_suffix, this::chooseSuffix);
    }

    private void buildRecognitionSection() {
        LinearLayout recognition = section(R.string.clock_seconds_resource);
        resourceStatus = text(0, 14, MUTED);
        recognition.addView(resourceStatus);
        detect = button(recognition, R.string.clock_seconds_detect, () -> requestDetection(true));
        button(recognition, R.string.clock_seconds_manual, this::editClockName);
    }

    private void buildAboutSection() {
        LinearLayout about = section(R.string.clock_seconds_about);
        PackageInfo app = installedPackage();
        TextView version = text(0, 14, MUTED);
        version.setText(getString(R.string.clock_seconds_version, app.versionName, app.getLongVersionCode()));
        about.addView(version);
        showLauncher = toggle(about, R.string.clock_seconds_launcher, this::setLauncherIcon);
        Switch autoUpdate = toggle(about, R.string.clock_seconds_automatic_updates, checked -> {
            prefs().edit().putBoolean(AUTO_UPDATE, checked).apply();
            if (checked) checkForUpdates(false);
        });
        updatingControls = true;
        autoUpdate.setChecked(prefs().getBoolean(AUTO_UPDATE, true));
        updatingControls = false;
        checkUpdates = button(about, R.string.clock_seconds_check_updates, () -> checkForUpdates(true));
        button(about, R.string.clock_seconds_builds, () -> openUrl(ClockReleaseChecker.REPO + "/actions"));
        button(about, R.string.clock_seconds_source, () -> openUrl(ClockReleaseChecker.REPO));
        button(about, R.string.clock_seconds_guide, () -> openUrl(ClockReleaseChecker.REPO + "#readme"));
        button(about, R.string.clock_seconds_credits, () -> new AlertDialog.Builder(this)
                .setTitle(R.string.clock_seconds_credits)
                .setMessage(R.string.clock_seconds_credits_body)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.clock_seconds_source, (dialog, choice) ->
                        openUrl("https://github.com/kelebao/ClockSeconds"))
                .show());
    }

    private void refreshControls() {
        if (!listening) return;
        ClockConfig clock = ClockConfig.loadLocal(this);
        ClockExtras extras = ClockExtras.loadLocal(this);
        long now = System.currentTimeMillis();
        ClockSchedule.State active = ClockSchedule.resolve(extras.tasks, now, ZoneId.systemDefault());
        dashboardConfig = clock;
        dashboardSeconds = clock.enabled && (active.seconds != null ? active.seconds : clock.seconds);
        dashboardPalette = !clock.enabled ? "" : active.palette == null ? extras.palette : active.palette;
        refreshDashboardClock();
        updatingControls = true;
        try {
            showSeconds.setChecked(dashboardSeconds);
            showSeconds.setEnabled(clock.enabled && active.seconds == null);
            taskOverride.setText(clock.enabled ? R.string.clock_seconds_task_override
                    : R.string.clock_seconds_customization_disabled);
            taskOverride.setVisibility(!clock.enabled || active.seconds != null ? View.VISIBLE : View.GONE);
            gesture.setText(getString(R.string.clock_seconds_labeled_value,
                    getString(R.string.clock_seconds_gesture), gestureChoices()[extras.gesture]));
            gestureConflict.setText(extras.gesture == 1
                    ? R.string.clock_seconds_delayed_tap : R.string.clock_seconds_bubble_priority);
            gestureConflict.setVisibility(clock.doubleTapBubble && extras.gesture != 0
                    ? View.VISIBLE : View.GONE);
            showPreview.setChecked(extras.preview);
            shadeSeconds.setChecked(clock.shadeSeconds);
            shadeSeconds.setEnabled(clock.enabled && !extras.shadeFollows);
            shadeFollows.setChecked(extras.shadeFollows);
            shadeColor.setChecked(extras.shadeColor);
            keepColor.setChecked(extras.keepColor);
            suffix.setText(getString(R.string.clock_seconds_labeled_value,
                    getString(R.string.clock_seconds_suffix), suffixChoices()[extras.suffix]));
            showLauncher.setChecked(launcherEnabled());

            resourceStatus.setText(getString(R.string.clock_seconds_resource_current,
                    extras.clockName.isEmpty() ? getString(R.string.clock_seconds_resource_builtin)
                            : extras.clockName));
            refreshConnection();
        } finally {
            updatingControls = false;
        }
        handler.removeCallbacks(refresh);
        if (active.nextChangeMillis != Long.MAX_VALUE) {
            handler.postDelayed(refresh, Math.max(1,
                    Math.min(SCHEDULE_RECHECK_MS, active.nextChangeMillis - now)));
        }
    }

    private String[] gestureChoices() {
        return new String[] {getString(R.string.clock_seconds_off),
                getString(R.string.clock_seconds_single_tap), getString(R.string.clock_seconds_double_tap)};
    }

    private String[] suffixChoices() {
        return new String[] {getString(R.string.clock_seconds_off),
                getString(R.string.clock_seconds_weekday), getString(R.string.clock_seconds_day_period)};
    }

    private void chooseGesture() {
        new AlertDialog.Builder(this).setTitle(R.string.clock_seconds_gesture)
                .setSingleChoiceItems(gestureChoices(), ClockExtras.loadLocal(this).gesture, (dialog, value) -> {
                    ClockExtras current = ClockExtras.loadLocal(this);
                    saved(ClockExtras.saveControls(this, value, current.preview, current.clockName));
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void chooseSuffix() {
        new AlertDialog.Builder(this).setTitle(R.string.clock_seconds_suffix)
                .setSingleChoiceItems(suffixChoices(), ClockExtras.loadLocal(this).suffix, (dialog, value) -> {
                    saved(ClockExtras.saveSuffix(this, value));
                    dialog.dismiss();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void resumeConnectionCheck() {
        ClockExtras extras = ClockExtras.loadLocal(this);
        long age = System.currentTimeMillis() - extras.detectionRequestedAt;
        if (extras.detectionAutomatic && extras.detectionRequest != 0 && extras.detectionRequestedAt != 0
                && age >= 0 && age < ClockExtras.DETECTION_TTL) {
            watchDetection(extras.detectionRequest, true, ClockExtras.DETECTION_TTL - age);
        } else {
            requestDetection(false);
        }
    }

    private void requestDetection(boolean automatic) {
        long request = ClockExtras.requestDetection(this, automatic);
        watchDetection(request, automatic, ClockExtras.DETECTION_TTL);
        if (request == 0 && automatic) toast(R.string.clock_seconds_save_failed);
    }

    private void watchDetection(long request, boolean automatic, long wait) {
        detectionRequest = request;
        automaticDetection = automatic;
        detectionDeadline = SystemClock.uptimeMillis() + wait;
        handler.removeCallbacks(detectionTimeout);
        if (request != 0) handler.postAtTime(detectionTimeout, detectionDeadline);
        refreshControls();
    }

    private void refreshConnection() {
        String result = ClockExtras.detectionResult(this, detectionRequest);
        boolean waiting = result == null && detectionRequest != 0
                && SystemClock.uptimeMillis() < detectionDeadline;
        if (!waiting) handler.removeCallbacks(detectionTimeout);
        detect.setEnabled(!waiting);
        recheckConnection.setEnabled(!waiting);
        if (waiting) {
            detectionStatus.setText(automaticDetection ? R.string.clock_seconds_detecting
                    : R.string.clock_seconds_connection_checking);
        } else if (result == null) {
            detectionStatus.setText(R.string.clock_seconds_connection_inactive);
        } else if (result.isEmpty()) {
            detectionStatus.setText(R.string.clock_seconds_connection_no_clock);
        } else {
            detectionStatus.setText(getString(R.string.clock_seconds_detected, result));
        }
    }

    private void editClockName() {
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(24), 0, dp(24), 0);
        EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(100)});
        input.setHint(R.string.clock_seconds_manual_hint);
        input.setText(ClockExtras.loadLocal(this).clockName);
        form.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(R.string.clock_seconds_resource)
                .setView(form)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.clock_seconds_apply, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(view -> {
                    String value = input.getText().toString().trim();
                    if (!value.isEmpty() && ClockExtras.resourceName(value).isEmpty()) {
                        input.setError(getString(R.string.clock_seconds_bad_resource));
                        return;
                    }
                    ClockExtras current = ClockExtras.loadLocal(this);
                    boolean success = ClockExtras.saveControls(this, current.gesture, current.preview, value);
                    if (success) {
                        dialog.dismiss();
                        requestDetection(false);
                    } else {
                        saved(false);
                    }
                }));
        dialog.show();
    }

    private ComponentName launcherComponent() {
        return new ComponentName(this, getPackageName() + ".Launcher");
    }

    private boolean launcherEnabled() {
        int state = getPackageManager().getComponentEnabledSetting(launcherComponent());
        return state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
                || state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
    }

    private void setLauncherIcon(boolean enabled) {
        try {
            getPackageManager().setComponentEnabledSetting(launcherComponent(),
                    enabled ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP);
            if (!enabled) toast(R.string.clock_seconds_launcher_hidden);
        } catch (IllegalArgumentException | SecurityException error) {
            saved(false);
        }
    }

    private PackageInfo installedPackage() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException error) {
            throw new IllegalStateException(error);
        }
    }

    private void checkForUpdates(boolean manual) {
        if (checkingUpdates) return;
        checkingUpdates = true;
        checkUpdates.setEnabled(false);
        if (manual) checkUpdates.setText(R.string.clock_seconds_checking);
        ClockReleaseChecker.check(result -> {
            checkingUpdates = false;
            checkUpdates.setEnabled(true);
            checkUpdates.setText(R.string.clock_seconds_check_updates);
            if (isFinishing() || isDestroyed() || !listening) return;
            String installed = installedPackage().versionName;
            if (result.version != null && ClockReleaseChecker.compareVersions(result.version, installed) > 0) {
                new AlertDialog.Builder(this).setTitle(R.string.clock_seconds_update_available)
                        .setMessage(getString(R.string.clock_seconds_update_message,
                                result.version, installed))
                        .setNegativeButton(R.string.clock_seconds_update_later, null)
                        .setPositiveButton(R.string.clock_seconds_update_open,
                                (dialog, choice) -> openUrl(ClockReleaseChecker.REPO + "/releases/latest"))
                        .show();
            } else if (manual) {
                toast(result.failed ? R.string.clock_seconds_update_failed
                        : result.version == null ? R.string.clock_seconds_no_release
                        : R.string.clock_seconds_up_to_date);
            }
        });
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException error) {
            toast(R.string.clock_seconds_no_browser);
        }
    }

    private void saved(boolean success) {
        if (!success) toast(R.string.clock_seconds_save_failed);
        refreshControls();
    }

    private void refreshDashboardClock() {
        if (!listening || dashboardConfig == null) return;
        long now = System.currentTimeMillis();
        String time = formatter.format(this, now, dashboardConfig, dashboardSeconds);
        int baseColor = dashboardConfig.enabled ? dashboardConfig.color : 0;
        dashboardClock.setTextColor(baseColor == 0 ? 0xFFF3E7FF : baseColor);
        CharSequence styled = ClockPalette.apply(dashboardClock, time, dashboardPalette);
        if (!ClockPalette.matches(dashboardClock.getText(), styled)) dashboardClock.setText(styled);
        clockFace.setSecond(dashboardSeconds ? (int) Math.floorMod(now / 1000, 60) : -1);
        handler.removeCallbacks(previewTick);
        handler.postDelayed(previewTick, dashboardSeconds ? ClockText.delayUntilNextSecond(now)
                : 60_000 - Math.floorMod(now, 60_000));
    }

    private LinearLayout section(int heading) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int spacing = dp(style.compact ? 10 : 14);
        card.setPadding(spacing, spacing, spacing, spacing);
        GradientDrawable background = background(CARD);
        background.setAlpha(Math.round(255f * style.cardOpacity / 100f));
        card.setBackground(background);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(12);
        page.addView(card, layout);
        if (heading != 0) {
            TextView title = text(heading, 18, style.accent == 0 ? LAVENDER : style.accent);
            title.setTypeface(null, Typeface.BOLD);
            title.setAccessibilityHeading(true);
            card.addView(title);
        }
        return card;
    }

    private GradientDrawable background(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(Math.max(18, style.buttonRoundness)));
        return drawable;
    }

    private TextView text(int content, int size, int color) {
        TextView view = new TextView(this);
        if (content != 0) view.setText(content);
        view.setTextSize(size * style.textScale / 100f);
        view.setTextColor(style.highContrast && color == MUTED ? FOREGROUND : color);
        return view;
    }

    private Switch toggle(LinearLayout target, int label, java.util.function.Consumer<Boolean> action) {
        Switch view = new Switch(this);
        view.setText(label);
        view.setTextSize(14 * style.textScale / 100f);
        view.setTextColor(FOREGROUND);
        view.setMinHeight(dp(48));
        view.setShowText(false);
        styleSwitch(view);
        target.addView(view, new LinearLayout.LayoutParams(-1, -2));
        view.setOnCheckedChangeListener((control, checked) -> {
            if (!updatingControls) action.accept(checked);
        });
        return view;
    }

    private void styleSwitch(Switch view) {
        int[][] states = {{android.R.attr.state_checked}, {}};
        view.setThumbTintList(new ColorStateList(states, new int[] {LAVENDER, MUTED}));
        view.setTrackTintList(new ColorStateList(states, new int[] {0xFF725598, 0xFF4B3D59}));
    }

    private Button makeButton(int label, Runnable action) {
        Button view = new Button(this);
        view.setText(label);
        view.setTextSize(14 * style.textScale / 100f);
        view.setAllCaps(false);
        view.setMinHeight(dp(48));
        view.setTextColor(FOREGROUND);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF),
                background(0xFF3A2B4D), null));
        view.setOnClickListener(clicked -> action.run());
        return view;
    }

    private Button button(LinearLayout target, int label, Runnable action) {
        Button view = makeButton(label, action);
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(6);
        target.addView(view, layout);
        return view;
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private void toast(int message) { Toast.makeText(this, message, Toast.LENGTH_SHORT).show(); }

    /** A lower set of reference marks that follows the live clock's seconds phase. */
    private static final class ClockFace extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int second = -1;

        ClockFace(Context context) {
            super(context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void setSecond(int value) {
            if (second != value) {
                second = value;
                invalidate();
            }
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float density = getResources().getDisplayMetrics().density;
            float centerX = getWidth() / 2f;
            float centerY = getHeight() * .09f;
            float radius = Math.min(getWidth() * .44f, getHeight() * .87f);
            int activeTick = second < 0 ? -1 : Math.round(second / 59f * 36);
            for (int i = 0; i <= 36; i++) {
                float progress = i / 36f;
                double angle = Math.toRadians(151 - progress * 122);
                float dx = (float) Math.cos(angle);
                float dy = (float) Math.sin(angle);
                boolean major = i % 6 == 0;
                boolean active = i == activeTick;
                paint.setColor(active ? LAVENDER : major ? 0xA9C8ACEE : 0x407F6996);
                paint.setStrokeWidth((active ? 2.5f : major ? 1.5f : 1f) * density);
                float length = (active || major ? 7 : 3) * density;
                canvas.drawLine(centerX + dx * (radius - length), centerY + dy * (radius - length),
                        centerX + dx * radius, centerY + dy * radius, paint);
            }
        }
    }
}
