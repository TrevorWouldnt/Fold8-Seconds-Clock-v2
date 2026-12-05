package com.fold8.secondsclock;

import static com.fold8.secondsclock.ClockPalette.DIGITS;
import static com.fold8.secondsclock.ClockPalette.GRADIENT;
import static com.fold8.secondsclock.ClockPalette.INHERIT;
import static com.fold8.secondsclock.ClockPalette.OFF;
import static com.fold8.secondsclock.ClockPalette.SYSTEM;
import static com.fold8.secondsclock.ClockPalette.USE_DIGIT;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.Typeface;
import android.icu.text.ListFormatter;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Control Lab's color editor and locally saved presets. */
final class ClockPaletteEditor {
    private static final int MAX_PRESETS_PER_THEME = 20;
    private static final int AUTO_DARK = 0xFFF5F8FF;
    private static final int AUTO_LIGHT = 0xFF172239;
    private static final int CARD_DARK = 0xFF142038;
    private static final int CARD_LIGHT = 0xFFF1F5FF;
    private static final int ACCENT = 0xFF94BAFF;
    private static final int VIOLET = 0xFFC4ADFF;
    private static final int VIOLET_SURFACE = 0xFF27213F;
    private static final int[] MODE_LABELS = { R.string.clock_palette_off,
            R.string.clock_palette_digits, R.string.clock_palette_gradient };
    private static final int[] CHANNEL_LABELS = { R.string.clock_palette_hue,
            R.string.clock_palette_saturation, R.string.clock_palette_value };
    private static final int[] QUICK_COLORS = { 0xFFA9C1FF, 0xFFBA9BF2, 0xFFF29CAE, 0xFFFFAD83, 0xFFFFD783,
            0xFF9CE9B5, 0xFF86DBD9, 0xFF90C8F1, 0xFFF3F2FF, 0xFFACB1BE };
    private static final int[] QUICK_COLOR_LABELS = { R.string.clock_palette_blue, R.string.clock_palette_purple,
            R.string.clock_palette_pink, R.string.clock_palette_orange, R.string.clock_palette_amber,
            R.string.clock_palette_green, R.string.clock_palette_cyan, R.string.clock_palette_sky,
            R.string.clock_palette_white, R.string.clock_palette_grey };
    private static final String[] SLOT_SYMBOLS = { "H₁", "H₂", "M₁", "M₂", "S₁", "S₂" };

    private ClockPaletteEditor() { }

    static void addSettings(Activity activity, LinearLayout container) {
        new QuickPalette(activity, container).render();
    }

    static void edit(Activity activity, String json, Consumer<String> apply) {
        new Editor(activity, json, apply, false).show();
    }

    static void pick(Activity activity, Consumer<String> apply) {
        browse(activity, null, preset -> {
            ClockPalette.Profile currentDark = ClockPalette.parse(ClockExtras.loadLocal(activity).palette).dark;
            ClockPalette.Profile profile = preset.profile.withFallback(currentDark);
            apply.accept(new ClockPalette.Palette(preset.mode, false, profile,
                    ClockPalette.Profile.empty(true)).toJson());
        });
    }

    static View swatch(Context context, ClockPalette.Palette palette, boolean light) {
        Swatch view = new Swatch(context, palette, light);
        view.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(context, 18)));
        return view;
    }

    private static final class QuickPalette {
        private final Activity activity;
        private final LinearLayout panel;

        QuickPalette(Activity activity, LinearLayout container) {
            this.activity = activity;
            panel = column(activity);
            container.addView(panel);
        }

        void render() {
            ClockPalette.Palette palette = ClockPalette.parse(ClockExtras.loadLocal(activity).palette);
            boolean light = ClockPalette.isLight(activity);
            ClockPalette.Profile profile = palette.resolve(light);
            panel.removeAllViews();

            LinearLayout tabs = new LinearLayout(activity);
            addTab(tabs, palette, DIGITS);
            addTab(tabs, palette, GRADIENT);
            addTab(tabs, palette, OFF);
            panel.addView(tabs);

            if (palette.mode == GRADIENT) {
                addGradientChoices(palette, profile, light);
            } else {
                String[] descriptions = slotDescriptions(activity);
                for (int first = 0; first < ClockPalette.SLOTS; first += 3) {
                    LinearLayout row = new LinearLayout(activity);
                    for (int i = first; i < first + 3; i++) {
                        String label = i < descriptions.length ? descriptions[i] : SLOT_SYMBOLS[i];
                        addQuickSwatch(row, DIGITS, i, label, profile.digits[i]);
                    }
                    panel.addView(row);
                }
            }

            Button advanced = button(activity, R.string.clock_palette_advanced);
            quickButton(advanced, VIOLET_SURFACE, false);
            advanced.setOnClickListener(v -> openEditor(OFF, -1));
            panel.addView(advanced, new LinearLayout.LayoutParams(-1, -2));
        }

        private void addTab(LinearLayout row, ClockPalette.Palette palette, int mode) {
            int title = mode == DIGITS ? R.string.clock_palette_digit_tab : MODE_LABELS[mode];
            Button tab = button(activity, title);
            boolean selected = palette.mode == mode;
            tab.setSelected(selected);
            quickButton(tab, selected ? VIOLET : VIOLET_SURFACE, selected);
            addQuick(row, tab);
            tab.setOnClickListener(v -> {
                if (selected) return;
                apply(new ClockPalette.Palette(mode, palette.adaptive, palette.dark, palette.light).toJson());
            });
        }

        private void addGradientChoices(ClockPalette.Palette palette, ClockPalette.Profile profile, boolean light) {
            boolean editLight = palette.adaptive && light;
            ThemeColors colors = ThemeColors.forTheme(editLight);
            GradientChoice[] choices = {
                    new GradientChoice(colors.blue, colors.pink, R.string.clock_palette_blue, R.string.clock_palette_pink),
                    new GradientChoice(colors.mint, colors.blue, R.string.clock_palette_cyan, R.string.clock_palette_blue),
                    new GradientChoice(colors.amber, colors.pink, R.string.clock_palette_amber, R.string.clock_palette_pink),
                    new GradientChoice(colors.purple, colors.blue, R.string.clock_palette_purple, R.string.clock_palette_blue),
                    new GradientChoice(colors.mint, colors.amber, R.string.clock_palette_cyan, R.string.clock_palette_amber),
                    new GradientChoice(colors.pink, colors.purple, R.string.clock_palette_pink, R.string.clock_palette_purple)
            };
            ListFormatter names = ListFormatter.getInstance(activity.getResources().getConfiguration().getLocales().get(0));
            for (int first = 0; first < choices.length; first += 3) {
                LinearLayout row = new LinearLayout(activity);
                for (int i = first; i < first + 3; i++) {
                    addGradientChoice(row, palette, profile, editLight, choices[i], names);
                }
                panel.addView(row);
            }
        }

        private void addGradientChoice(LinearLayout row, ClockPalette.Palette palette, ClockPalette.Profile profile,
                                       boolean light, GradientChoice choice, ListFormatter names) {
            int effect = ClockShaders.Effect.HORIZONTAL.ordinal();
            boolean selected = profile.start == choice.start && profile.end == choice.end && profile.effect == effect;
            Button chip = new Button(activity);
            chip.setContentDescription(names.format(activity.getString(choice.startLabel), activity.getString(choice.endLabel)));
            chip.setSelected(selected);
            chip.setMinimumWidth(0);
            chip.setPadding(0, 0, 0, 0);
            if (selected) chip.setText("✓");
            chip.setTextColor(light ? Color.WHITE : Color.BLACK);
            GradientDrawable background = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[] {choice.start, choice.end});
            background.setCornerRadius(dp(activity, 14));
            if (selected) background.setStroke(dp(activity, 2), Color.WHITE);
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf(0x66FFFFFF), background, null));
            addQuick(row, chip);
            chip.setOnClickListener(v -> {
                if (selected) return;
                ClockPalette.Profile original = light ? palette.light : palette.dark;
                ClockPalette.Profile next = new ClockPalette.Profile(original.digits, choice.start, choice.end, effect);
                apply(new ClockPalette.Palette(GRADIENT, palette.adaptive, light ? palette.dark : next,
                        light ? next : palette.light).toJson());
            });
        }

        private void addQuickSwatch(LinearLayout row, int mode, int slot, String label, int color) {
            Button swatch = new Button(activity);
            swatch.setText(label);
            swatch.setAllCaps(false);
            swatch.setTextSize(12);
            quickButton(swatch, color == SYSTEM ? VIOLET_SURFACE : color, false);
            swatch.setOnClickListener(v -> openEditor(mode, slot));
            addQuick(row, swatch);
        }

        private void addQuick(LinearLayout row, Button button) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(activity, 44), 1f);
            p.setMarginEnd(dp(activity, 5));
            p.bottomMargin = dp(activity, 6);
            row.addView(button, p);
        }

        private void quickButton(Button button, int color, boolean selected) {
            button.setMinimumWidth(0);
            button.setPadding(dp(activity, 3), 0, dp(activity, 3), 0);
            GradientDrawable shape = new GradientDrawable();
            shape.setColor(color);
            shape.setCornerRadius(dp(activity, 14));
            if (!selected) shape.setStroke(dp(activity, 1), 0x44C4ADFF);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x66C4ADFF), shape, null));
            button.setTextColor(contrastingLabel(color));
        }

        private void openEditor(int mode, int slot) {
            Editor editor = new Editor(activity, ClockExtras.loadLocal(activity).palette, this::apply, true);
            if (slot >= 0) editor.focus(mode, slot);
            editor.show();
        }

        private void apply(String json) {
            if (ClockExtras.savePalette(activity, json)) render();
            else Toast.makeText(activity, R.string.clock_palette_save_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private static final class Editor {
        private final Activity activity;
        private final Consumer<String> apply;
        private final boolean live;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final ClockText formatter = new ClockText();
        private final ClockConfig clock;
        private final LinearLayout root;
        private final TextView preview;
        private final Spinner modes;
        private final LinearLayout themeButtons;
        private final Button dark;
        private final Button light;
        private final LinearLayout options;
        private final LinearLayout effects;
        private final LinearLayout fields;
        private final TextView selection;
        private final EditText hex;
        private final SeekBar[] sliders = new SeekBar[3];
        private final Button inherit;
        private final Button systemColor;
        private final Button digitColor;
        private final Button applyTheme;
        private final float[] hsv = {210f, 0.35f, 1f};
        private final Runnable previewTick = this::tick;
        private final Runnable persist = this::persist;
        private final Runnable checkTheme = this::checkTheme;
        private boolean useLight;
        private boolean editingControls;
        private boolean active;
        private int mode;
        private boolean adaptive;
        private ClockPalette.Profile darkProfile;
        private ClockPalette.Profile lightProfile;
        private int slot;
        private long themeToken;
        private long themeDeadline;
        private String lastApplied;

        Editor(Activity activity, String json, Consumer<String> apply, boolean live) {
            this.activity = activity;
            this.apply = apply;
            this.live = live;
            clock = ClockConfig.loadLocal(activity);
            ClockPalette.Palette palette = ClockPalette.parse(json);
            mode = palette.mode;
            adaptive = palette.adaptive;
            darkProfile = palette.dark;
            lightProfile = palette.light;
            lastApplied = palette().toJson();
            useLight = adaptive && ClockPalette.isLight(activity);

            root = column(activity);
            int pad = dp(activity, 16);
            root.setPadding(pad, dp(activity, 10), pad, pad);
            preview = new TextView(activity);
            preview.setTextSize(34);
            preview.setGravity(Gravity.CENTER);
            preview.setTypeface(Typeface.MONOSPACE);
            preview.setSingleLine(true);
            preview.setFontFeatureSettings("'tnum'");
            preview.setPadding(0, pad, 0, pad);
            root.addView(preview, new LinearLayout.LayoutParams(-1, -2));

            modes = new Spinner(activity);
            modes.setContentDescription(activity.getString(R.string.clock_palette_title));
            List<String> modeLabels = new ArrayList<>();
            for (int label : MODE_LABELS) modeLabels.add(activity.getString(label));
            ArrayAdapter<String> adapter = new ArrayAdapter<>(activity,
                    android.R.layout.simple_spinner_item, modeLabels);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            modes.setAdapter(adapter);
            modes.setSelection(mode);
            root.addView(modes, new LinearLayout.LayoutParams(-1, dp(activity, 48)));
            modes.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                    if (position == mode) return;
                    mode = position;
                    slot = 0;
                    updateControls();
                    changed();
                }
                @Override public void onNothingSelected(AdapterView<?> parent) { }
            });

            LinearLayout adaptiveRow = new LinearLayout(activity);
            Switch adaptiveSwitch = new Switch(activity);
            adaptiveSwitch.setText(R.string.clock_palette_adaptive);
            adaptiveSwitch.setChecked(adaptive);
            adaptiveRow.addView(adaptiveSwitch, new LinearLayout.LayoutParams(0, dp(activity, 48), 1f));
            Button help = button(activity, android.R.string.dialog_alert_title);
            help.setText("?");
            help.setContentDescription(activity.getString(R.string.clock_palette_adaptive));
            adaptiveRow.addView(help, new LinearLayout.LayoutParams(dp(activity, 48), dp(activity, 48)));
            help.setOnClickListener(v -> new AlertDialog.Builder(activity)
                    .setTitle(R.string.clock_palette_adaptive).setMessage(R.string.clock_palette_adaptive_help)
                    .setPositiveButton(android.R.string.ok, null).show());
            root.addView(adaptiveRow);

            themeButtons = new LinearLayout(activity);
            dark = weightedButton(themeButtons, R.string.clock_palette_dark);
            light = weightedButton(themeButtons, R.string.clock_palette_light);
            dark.setOnClickListener(v -> changeTheme(false));
            light.setOnClickListener(v -> changeTheme(true));
            root.addView(themeButtons);
            applyTheme = button(activity, R.string.clock_palette_apply_theme);
            applyTheme.setOnClickListener(v -> requestTheme());
            root.addView(applyTheme);
            adaptiveSwitch.setOnCheckedChangeListener((button, checked) -> {
                adaptive = checked;
                useLight = checked && ClockPalette.isLight(activity);
                updateControls();
                changed();
            });

            options = column(activity);
            root.addView(options);
            effects = column(activity);
            options.addView(effects);
            fields = new LinearLayout(activity);
            options.addView(fields);

            LinearLayout inline = new LinearLayout(activity);
            inline.setGravity(Gravity.CENTER_VERTICAL);
            selection = new TextView(activity);
            inline.addView(selection, new LinearLayout.LayoutParams(0, -2, 1f));
            hex = new EditText(activity);
            hex.setSingleLine(true);
            hex.setHint("#RRGGBB");
            hex.setContentDescription(activity.getString(R.string.clock_palette_hex));
            hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            hex.setFilters(new InputFilter[] { new InputFilter.LengthFilter(7) });
            inline.addView(hex, new LinearLayout.LayoutParams(dp(activity, 118), -2));
            options.addView(inline);
            hex.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override public void afterTextChanged(Editable value) {
                    if (editingControls || value.length() != 7) return;
                    try {
                        int color = ClockConfig.parseColor(value.toString());
                        writeColor(color);
                        syncValues(false);
                    } catch (IllegalArgumentException ignored) {
                        hex.setError(activity.getString(R.string.clock_palette_hex));
                    }
                }
            });

            addQuickColors();
            for (int i = 0; i < sliders.length; i++) addSlider(i);
            LinearLayout automatic = new LinearLayout(activity);
            systemColor = weightedButton(automatic, R.string.clock_palette_system);
            systemColor.setOnClickListener(v -> { writeColor(SYSTEM); syncValues(true); });
            digitColor = weightedButton(automatic, R.string.clock_palette_use_digit);
            digitColor.setOnClickListener(v -> { writeColor(USE_DIGIT); syncValues(true); });
            inherit = weightedButton(automatic, R.string.clock_palette_dark_fallback);
            inherit.setOnClickListener(v -> { writeColor(INHERIT); syncValues(true); });
            options.addView(automatic);

            LinearLayout presets = new LinearLayout(activity);
            Button browse = weightedButton(presets, R.string.clock_palette_presets);
            browse.setOnClickListener(v -> browse(activity, useLight, this::usePreset));
            Button save = weightedButton(presets, R.string.clock_palette_save_preset);
            save.setOnClickListener(v -> savePreset());
            options.addView(presets);
            updateControls();
        }

        private void show() {
            ScrollView scroll = new ScrollView(activity);
            scroll.addView(root);
            AlertDialog.Builder builder = new AlertDialog.Builder(activity)
                    .setTitle(R.string.clock_palette_title).setView(scroll)
                    .setPositiveButton(R.string.clock_palette_done, (dialog, which) -> persist());
            if (!live) builder.setNegativeButton(android.R.string.cancel, null);
            AlertDialog dialog = builder.create();
            dialog.setOnDismissListener(d -> {
                active = false;
                handler.removeCallbacks(previewTick);
                handler.removeCallbacks(persist);
                handler.removeCallbacks(checkTheme);
                if (live) persist();
            });
            dialog.show();
            active = true;
            tick();
        }

        private void focus(int mode, int slot) {
            this.mode = mode;
            this.slot = slot;
            modes.setSelection(mode);
            lastApplied = palette().toJson();
            updateControls();
        }

        private void requestTheme() {
            themeToken = ClockExtras.requestTheme(activity, !useLight);
            if (themeToken == 0) {
                Toast.makeText(activity, R.string.clock_palette_theme_failed, Toast.LENGTH_SHORT).show();
                return;
            }
            applyTheme.setEnabled(false);
            applyTheme.setText(R.string.clock_palette_theme_requested);
            themeDeadline = SystemClock.uptimeMillis() + 5000;
            handler.post(checkTheme);
        }

        private void checkTheme() {
            int result = ClockExtras.themeResult(activity, themeToken);
            if (result == 0 && SystemClock.uptimeMillis() < themeDeadline) {
                handler.postDelayed(checkTheme, 250);
                return;
            }
            applyTheme.setEnabled(true);
            applyTheme.setText(R.string.clock_palette_apply_theme);
            int message = result == 1 ? R.string.clock_palette_theme_applied : R.string.clock_palette_theme_failed;
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
        }

        private void addSlider(int channel) {
            TextView title = new TextView(activity);
            title.setText(CHANNEL_LABELS[channel]);
            options.addView(title);
            SeekBar slider = new SeekBar(activity);
            sliders[channel] = slider;
            slider.setMax(channel == 0 ? 359 : 100);
            slider.setContentDescription(activity.getString(CHANNEL_LABELS[channel]));
            slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                    if (!fromUser || editingControls) return;
                    hsv[channel] = channel == 0 ? value : value / 100f;
                    writeColor(Color.HSVToColor(hsv));
                    syncHex();
                }
                @Override public void onStartTrackingTouch(SeekBar bar) { }
                @Override public void onStopTrackingTouch(SeekBar bar) { }
            });
            options.addView(slider, new LinearLayout.LayoutParams(-1, -2));
        }

        private void addQuickColors() {
            for (int first = 0; first < QUICK_COLORS.length; first += 5) {
                LinearLayout row = new LinearLayout(activity);
                for (int i = first; i < first + 5; i++) addQuickColor(row, i);
                options.addView(row);
            }
        }

        private void addQuickColor(LinearLayout row, int index) {
            int color = QUICK_COLORS[index];
            Button swatch = new Button(activity);
            swatch.setMinimumWidth(0);
            swatch.setContentDescription(activity.getString(QUICK_COLOR_LABELS[index]));
            swatch.setTooltipText(swatch.getContentDescription());
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(color);
            LayerDrawable icon = new LayerDrawable(new GradientDrawable[] {circle});
            icon.setLayerSize(0, dp(activity, 24), dp(activity, 24));
            icon.setLayerGravity(0, Gravity.CENTER);
            swatch.setBackground(new RippleDrawable(ColorStateList.valueOf(0x66FFFFFF), icon, null));
            row.addView(swatch, new LinearLayout.LayoutParams(0, dp(activity, 48), 1f));
            swatch.setOnClickListener(v -> { writeColor(color); syncValues(true); });
        }

        private void changeTheme(boolean value) {
            if (value == useLight) return;
            useLight = value;
            updateControls();
        }

        private void updateControls() {
            preview.setTextColor(useLight ? AUTO_LIGHT : AUTO_DARK);
            preview.setBackgroundColor(useLight ? CARD_LIGHT : CARD_DARK);
            options.setVisibility(mode == OFF ? View.GONE : View.VISIBLE);
            themeButtons.setVisibility(adaptive ? View.VISIBLE : View.GONE);
            applyTheme.setVisibility(live && adaptive ? View.VISIBLE : View.GONE);
            dark.setEnabled(useLight);
            light.setEnabled(!useLight);
            inherit.setVisibility(useLight ? View.VISIBLE : View.GONE);
            digitColor.setVisibility(mode == GRADIENT ? View.VISIBLE : View.GONE);
            updateFields();
            updateEffects();
            syncValues(true);
            updatePreview();
        }

        private void updateFields() {
            fields.removeAllViews();
            if (mode == OFF) return;
            if (mode == GRADIENT) {
                addField(0, null, activity.getString(R.string.clock_palette_start));
                addField(1, null, activity.getString(R.string.clock_palette_end));
            } else {
                String[] descriptions = slotDescriptions(activity);
                for (int i = 0; i < ClockPalette.SLOTS; i++) {
                    String description = i < descriptions.length ? descriptions[i] : SLOT_SYMBOLS[i];
                    addField(i, SLOT_SYMBOLS[i], description);
                }
            }
        }

        private void addField(int position, String symbol, String description) {
            Button button = new Button(activity);
            button.setText(symbol == null ? description : symbol);
            button.setAllCaps(false);
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setTextSize(symbol == null ? 14 : 12);
            button.setPadding(0, 0, 0, 0);
            button.setContentDescription(description);
            button.setSelected(position == slot);
            int color = displayColorAt(position);
            styleField(button, color, position == slot);
            LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(0, dp(activity, 48), 1f);
            layout.setMarginEnd(dp(activity, 3));
            fields.addView(button, layout);
            button.setOnClickListener(v -> {
                slot = position;
                selection.setText(activity.getString(R.string.clock_palette_editing, description));
                syncValues(true);
                updateFieldColors();
            });
            if (position == slot) selection.setText(activity.getString(R.string.clock_palette_editing, description));
        }

        private void updateFieldColors() {
            for (int i = 0; i < fields.getChildCount(); i++) {
                Button button = (Button) fields.getChildAt(i);
                button.setSelected(i == slot);
                styleField(button, displayColorAt(i), i == slot);
            }
        }

        private void styleField(Button button, int color, boolean selected) {
            GradientDrawable backing = new GradientDrawable();
            backing.setCornerRadius(dp(activity, 8));
            int background = color == SYSTEM ? CARD_DARK : color;
            backing.setColor(background);
            backing.setStroke(dp(activity, selected ? 2 : 1), selected ? ACCENT : CARD_DARK);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x448CBFFF), backing, null));
            button.setTextColor(contrastingLabel(background));
        }

        private void updateEffects() {
            effects.removeAllViews();
            if (mode != GRADIENT) return;
            TextView title = new TextView(activity);
            title.setText(R.string.clock_palette_effects);
            effects.addView(title);
            HorizontalScrollView scroll = new HorizontalScrollView(activity);
            LinearLayout choices = new LinearLayout(activity);
            scroll.addView(choices);
            effects.addView(scroll);
            if (useLight) addEffect(choices, -1, R.string.clock_palette_dark_fallback);
            ClockShaders.Effect[] values = ClockShaders.Effect.values();
            for (int i = 0; i < values.length; i++) addEffect(choices, i, values[i].label);
        }

        private void addEffect(LinearLayout parent, int effect, int label) {
            Button choice = button(activity, label);
            choice.setEnabled(profile().effect != effect);
            parent.addView(choice, new LinearLayout.LayoutParams(-2, dp(activity, 48)));
            choice.setOnClickListener(v -> {
                ClockPalette.Profile old = profile();
                setProfile(new ClockPalette.Profile(old.digits, old.start, old.end, effect));
                for (int i = 0; i < parent.getChildCount(); i++) {
                    View child = parent.getChildAt(i);
                    child.setEnabled(child != choice);
                }
                changed();
            });
        }

        private int colorAt(int position) {
            ClockPalette.Profile profile = profile();
            if (mode == GRADIENT) return position == 0 ? profile.start : profile.end;
            return profile.digits[position];
        }

        private int displayColorAt(int position) {
            ClockPalette.Profile resolved = useLight ? lightProfile.withFallback(darkProfile) : darkProfile;
            if (mode == GRADIENT) {
                return position == 0 ? resolved.gradientColor(false, 0)
                        : resolved.gradientColor(true, ClockPalette.SLOTS - 1);
            }
            return resolved.digits[position];
        }

        private ClockPalette.Profile profile() { return useLight ? lightProfile : darkProfile; }

        private void setProfile(ClockPalette.Profile profile) {
            if (useLight) lightProfile = profile;
            else darkProfile = profile;
        }

        private void writeColor(int value) {
            ClockPalette.Profile old = profile();
            if (colorAt(slot) == value) return;
            int[] digits = old.digits;
            int start = old.start;
            int end = old.end;
            if (mode == GRADIENT) {
                if (slot == 0) start = value;
                else end = value;
            } else {
                digits = digits.clone();
                digits[slot] = value;
            }
            setProfile(new ClockPalette.Profile(digits, start, end, old.effect));
            updateFieldColors();
            changed();
        }

        private void syncValues(boolean includeHex) {
            editingControls = true;
            int raw = colorAt(slot);
            int display = displayColorAt(slot);
            if (display == SYSTEM) display = useLight ? AUTO_LIGHT : AUTO_DARK;
            Color.colorToHSV(display, hsv);
            sliders[0].setProgress((int) hsv[0]);
            sliders[1].setProgress(Math.round(hsv[1] * 100));
            sliders[2].setProgress(Math.round(hsv[2] * 100));
            if (includeHex) setHexText(raw);
            updateSourceSelection(raw);
            editingControls = false;
        }

        private void syncHex() {
            editingControls = true;
            int raw = colorAt(slot);
            setHexText(raw);
            updateSourceSelection(raw);
            editingControls = false;
        }

        private void updateSourceSelection(int color) {
            systemColor.setSelected(color == SYSTEM);
            digitColor.setSelected(color == USE_DIGIT);
            inherit.setSelected(color == INHERIT);
        }

        private void setHexText(int raw) {
            hex.setError(null);
            hex.setText((raw >>> 24) == 255 ? ClockConfig.printColor(raw) : "");
            hex.setSelection(hex.length());
        }

        private ClockPalette.Palette palette() {
            return new ClockPalette.Palette(mode, adaptive, darkProfile, lightProfile);
        }

        private void changed() {
            updatePreview();
            if (active && live) {
                handler.removeCallbacks(persist);
                handler.postDelayed(persist, 150);
            }
        }

        private void updatePreview() {
            CharSequence now = formatter.format(activity, System.currentTimeMillis(), clock, true);
            CharSequence styled = ClockPalette.apply(preview, now, palette(), useLight);
            if (!ClockPalette.matches(preview.getText(), styled)) preview.setText(styled);
        }

        private void tick() {
            if (!active) return;
            updatePreview();
            handler.postDelayed(previewTick, ClockText.delayUntilNextSecond(System.currentTimeMillis()));
        }

        private void persist() {
            String next = palette().toJson();
            if (live && next.equals(lastApplied)) return;
            lastApplied = next;
            apply.accept(next);
        }

        private void usePreset(Preset preset) {
            mode = preset.mode;
            modes.setSelection(mode);
            ClockPalette.Profile previous = profile();
            ClockPalette.Profile next = preset.profile;
            if (mode == DIGITS) {
                setProfile(new ClockPalette.Profile(next.digits, previous.start, previous.end, previous.effect));
            } else {
                setProfile(new ClockPalette.Profile(previous.digits, next.start, next.end, next.effect));
            }
            slot = 0;
            updateControls();
            changed();
        }

        private void savePreset() {
            List<Preset> presets = loadPresets(activity, useLight);
            if (presets.size() >= MAX_PRESETS_PER_THEME) {
                Toast.makeText(activity, R.string.clock_palette_preset_limit, Toast.LENGTH_SHORT).show();
                return;
            }
            askName(activity, R.string.clock_palette_save_preset, "", name -> {
                String value = name.isEmpty() ? defaultName(activity, presets.size()) : name;
                presets.add(new Preset(value, mode, profile()));
                writePresets(activity, useLight, presets);
            });
        }

        private Button weightedButton(LinearLayout row, int label) {
            Button control = button(activity, label);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 1f);
            p.setMarginEnd(dp(activity, 3));
            row.addView(control, p);
            return control;
        }
    }

    private static void browse(Activity activity, Boolean theme, Consumer<Preset> choose) {
        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = column(activity);
        int padding = dp(activity, 14);
        list.setPadding(padding, 0, padding, padding);
        scroll.addView(list);
        if (theme != null) {
            TextView help = new TextView(activity);
            help.setText(R.string.clock_palette_preset_help);
            list.addView(help);
        }
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.clock_palette_presets)
                .setView(scroll).setNegativeButton(android.R.string.cancel, null).create();
        if (theme == null || !theme) addPresetGroup(activity, list, dialog, theme, false, choose);
        if (theme == null || theme) addPresetGroup(activity, list, dialog, theme, true, choose);
        dialog.show();
    }

    private static void addPresetGroup(Activity activity, LinearLayout list, AlertDialog dialog,
                                       Boolean selectedTheme, boolean light, Consumer<Preset> choose) {
        TextView group = new TextView(activity);
        group.setText(light ? R.string.clock_palette_light : R.string.clock_palette_dark);
        group.setTextAppearance(android.R.style.TextAppearance_Material_Subhead);
        list.addView(group);
        List<Preset> presets = loadPresets(activity, light);
        ClockPalette.Profile dark = ClockPalette.parse(ClockExtras.loadLocal(activity).palette).dark;
        for (int mode = DIGITS; mode <= GRADIENT; mode++) {
            TextView style = new TextView(activity);
            style.setText(MODE_LABELS[mode]);
            style.setPadding(0, dp(activity, 10), 0, 0);
            list.addView(style);
            for (int index = 0; index < presets.size(); index++) {
                Preset preset = presets.get(index);
                if (preset.mode != mode) continue;
                String name = preset.name.isEmpty() ? defaultName(activity, index) : preset.name;
                LinearLayout row = new LinearLayout(activity);
                row.setGravity(Gravity.CENTER_VERTICAL);
                Button apply = new Button(activity);
                apply.setText(name);
                apply.setAllCaps(false);
                row.addView(apply, new LinearLayout.LayoutParams(0, -2, 1f));
                ClockPalette.Profile profile = preset.profile.withFallback(dark);
                ClockPalette.Palette palette = new ClockPalette.Palette(preset.mode, false, profile, profile);
                row.addView(new Swatch(activity, palette, light), new LinearLayout.LayoutParams(dp(activity, 94), dp(activity, 20)));
                list.addView(row);
                apply.setOnClickListener(v -> { dialog.dismiss(); choose.accept(preset); });
                if (selectedTheme != null) {
                    int position = index;
                    apply.setOnLongClickListener(v -> {
                        managePreset(activity, dialog, selectedTheme, choose, light, presets, position, name);
                        return true;
                    });
                }
            }
        }
    }

    private static void managePreset(Activity activity, AlertDialog dialog, Boolean selectedTheme,
                                     Consumer<Preset> choose, boolean light, List<Preset> presets,
                                     int position, String name) {
        String[] choices = { activity.getString(R.string.clock_palette_rename),
                activity.getString(R.string.clock_palette_delete) };
        new AlertDialog.Builder(activity).setTitle(name).setItems(choices, (actions, action) -> {
            if (action == 0) {
                askName(activity, R.string.clock_palette_rename, name, next -> {
                    Preset old = presets.get(position);
                    presets.set(position, new Preset(next, old.mode, old.profile));
                    finishPresetEdit(activity, dialog, selectedTheme, choose, light, presets);
                });
            } else {
                new AlertDialog.Builder(activity).setTitle(R.string.clock_palette_delete_confirm)
                        .setNegativeButton(android.R.string.cancel, null)
                        .setPositiveButton(R.string.clock_palette_delete, (confirm, which) -> {
                            presets.remove(position);
                            finishPresetEdit(activity, dialog, selectedTheme, choose, light, presets);
                        }).show();
            }
        }).show();
    }

    private static void finishPresetEdit(Activity activity, AlertDialog dialog, Boolean selectedTheme,
                                         Consumer<Preset> choose, boolean light, List<Preset> presets) {
        writePresets(activity, light, presets);
        dialog.dismiss();
        browse(activity, selectedTheme, choose);
    }

    private static void askName(Activity activity, int title, String previous, Consumer<String> choose) {
        EditText field = new EditText(activity);
        field.setSingleLine(true);
        field.setText(previous);
        field.setFilters(new InputFilter[] { new InputFilter.LengthFilter(42) });
        new AlertDialog.Builder(activity).setTitle(title).setView(field)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> choose.accept(field.getText().toString().trim()))
                .show();
    }

    private static List<Preset> loadPresets(Context context, boolean light) {
        String json = storedPresets(context).getString(light ? "light" : "dark", "");
        if (json.isEmpty()) return defaults(light);
        List<Preset> results = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < Math.min(array.length(), MAX_PRESETS_PER_THEME); i++) {
                JSONObject item = array.getJSONObject(i);
                int mode = item.optInt("mode", DIGITS);
                if (mode != DIGITS && mode != GRADIENT) continue;
                results.add(new Preset(item.optString("name"), mode,
                        ClockPalette.Profile.parse(item.optJSONObject("profile"), light)));
            }
        } catch (JSONException ignored) {
            return defaults(light);
        }
        return results;
    }

    private static void writePresets(Context context, boolean light, List<Preset> presets) {
        JSONArray array = new JSONArray();
        try {
            for (Preset preset : presets) {
                array.put(new JSONObject().put("name", preset.name).put("mode", preset.mode)
                        .put("profile", preset.profile.toJson()));
            }
            storedPresets(context).edit().putString(light ? "light" : "dark", array.toString()).apply();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static SharedPreferences storedPresets(Context context) {
        return context.getSharedPreferences("fold8_clock_palette_presets", Context.MODE_PRIVATE);
    }

    private static List<Preset> defaults(boolean light) {
        ThemeColors colors = ThemeColors.forTheme(light);
        int blue = colors.blue;
        int mint = colors.mint;
        int pink = colors.pink;
        int amber = colors.amber;
        int[] automatic = new int[ClockPalette.SLOTS];
        List<Preset> presets = new ArrayList<>();
        presets.add(new Preset("", DIGITS, new ClockPalette.Profile(
                new int[] {blue, blue, mint, mint, pink, pink}, 0, 0, 0)));
        presets.add(new Preset("", DIGITS, new ClockPalette.Profile(
                new int[] {0, 0, 0, 0, amber, amber}, 0, 0, 0)));
        presets.add(new Preset("", GRADIENT, new ClockPalette.Profile(automatic, blue, pink, 0)));
        presets.add(new Preset("", GRADIENT, new ClockPalette.Profile(automatic, mint, blue,
                ClockShaders.Effect.LOW_POLY.ordinal())));
        return presets;
    }

    private static String defaultName(Context context, int index) {
        return context.getString(R.string.clock_palette_named_preset, index + 1);
    }

    private static final class Swatch extends View {
        private final ClockPalette.Palette palette;
        private final boolean light;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        Swatch(Context context, ClockPalette.Palette palette, boolean light) {
            super(context);
            this.palette = palette;
            this.light = light;
            setContentDescription(context.getString(MODE_LABELS[palette.mode]));
        }

        @Override protected void onDraw(Canvas canvas) {
            int width = getWidth();
            int height = getHeight();
            if (width <= 0 || height <= 0) return;
            ClockPalette.Profile profile = palette.resolve(light);
            int automatic = light ? AUTO_LIGHT : AUTO_DARK;
            if (palette.mode == GRADIENT) {
                int start = profile.gradientColor(false, 0);
                int end = profile.gradientColor(true, ClockPalette.SLOTS - 1);
                paint.setShader(ClockShaders.create(profile.effect, start == SYSTEM ? automatic : start,
                        end == SYSTEM ? automatic : end, 0, 0, width, height));
                canvas.drawRoundRect(0, 0, width, height, 5, 5, paint);
                paint.setShader(null);
            } else {
                for (int i = 0; i < ClockPalette.SLOTS; i++) {
                    int digit = palette.mode == DIGITS ? profile.digits[i] : SYSTEM;
                    paint.setColor(digit == SYSTEM ? automatic : digit);
                    float step = width / (float) ClockPalette.SLOTS;
                    canvas.drawRect(i * step, 0, (i + 1) * step, height, paint);
                }
            }
        }

    }

    static int contrastingLabel(int background) {
        double luminance = Color.luminance(background);
        return (luminance + 0.05) / 0.05 >= 1.05 / (luminance + 0.05) ? Color.BLACK : Color.WHITE;
    }

    private static Button button(Context context, int label) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        return button;
    }

    private static String[] slotDescriptions(Context context) {
        return context.getString(R.string.clock_palette_slots).split("\\s*[,，]\\s*");
    }

    private static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private record Preset(String name, int mode, ClockPalette.Profile profile) { }

    private record GradientChoice(int start, int end, int startLabel, int endLabel) { }

    private record ThemeColors(int blue, int mint, int pink, int amber, int purple) {
        private static ThemeColors forTheme(boolean light) {
            return light ? new ThemeColors(0xFF2347A8, 0xFF00645B, 0xFF9F2D63, 0xFF704A00, 0xFF693795)
                    : new ThemeColors(0xFF92B7FF, 0xFF7FE3CC, 0xFFFF9DC3, 0xFFFFD386, 0xFFC4A0FF);
        }
    }
}
