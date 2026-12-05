package com.fold8.secondsclock;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.text.InputFilter;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

final class ClockScheduleEditor {
    private final Activity activity;
    private final ZoneId zone = ZoneId.systemDefault();

    ClockScheduleEditor(Activity activity) {
        this.activity = activity;
    }

    void showIn(LinearLayout container) {
        Button open = button(R.string.lab_task_title);
        open.setOnClickListener(view -> showList());
        container.addView(open);
    }

    void showList() {
        LinearLayout list = column();
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle(R.string.lab_task_title)
                .setView(scroll(list))
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(R.string.lab_task_add, null)
                .create();
        refreshList(list);
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
            if (load().size() >= ClockSchedule.MAX_TASKS) {
                Toast.makeText(activity, activity.getString(R.string.lab_task_limit, ClockSchedule.MAX_TASKS),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            showEditor(new ClockSchedule.Task(), true, () -> refreshList(list));
        });
    }

    private void refreshList(LinearLayout list) {
        list.removeAllViews();
        List<ClockSchedule.Task> tasks = load();
        if (tasks.isEmpty()) {
            list.addView(label(activity.getText(R.string.lab_task_empty)));
            return;
        }
        long now = System.currentTimeMillis();
        for (int index = 0; index < tasks.size(); index++) {
            ClockSchedule.Task task = tasks.get(index);
            String name = task.name.trim().isEmpty() ? activity.getString(R.string.lab_task_unnamed, index + 1)
                    : task.name;
            boolean finished = task.hasFinished(now);
            Switch toggle = new Switch(activity);
            toggle.setText(name);
            toggle.setChecked(task.enabled && !finished);
            toggle.setEnabled(!finished);
            toggle.setOnCheckedChangeListener((view, checked) -> {
                List<ClockSchedule.Task> latest = load();
                int position = indexOf(latest, task.id);
                if (position >= 0) {
                    latest.get(position).enabled = checked;
                    if (!persist(latest)) refreshList(list);
                }
            });
            list.addView(toggle);
            String summary = summary(task);
            if (finished) summary += "\n" + activity.getString(R.string.lab_task_finished);
            list.addView(label(summary));
            if (task.usesPalette()) {
                LinearLayout row = new LinearLayout(activity);
                for (String palette : task.palettes) {
                    row.addView(ClockPalette.swatch(activity, palette),
                            new LinearLayout.LayoutParams(0, dp(22), 1));
                }
                list.addView(row);
            }
            Button edit = button(R.string.lab_task_edit);
            edit.setContentDescription(activity.getString(R.string.lab_task_edit_named, name));
            edit.setOnClickListener(view -> {
                List<ClockSchedule.Task> latest = load();
                int position = indexOf(latest, task.id);
                if (position >= 0) showEditor(latest.get(position), false, () -> refreshList(list));
            });
            list.addView(edit);
        }
    }

    private String summary(ClockSchedule.Task task) {
        String trigger = switch (task.repeat) {
            case HOURLY -> activity.getString(R.string.lab_task_hourly);
            case DAILY -> activity.getString(R.string.lab_task_summary_daily, formattedTime(task));
            case WEEKLY -> activity.getString(R.string.lab_task_summary_weekly,
                    dayName(task.day), formattedTime(task));
            case ONCE -> activity.getString(R.string.lab_task_summary_once, formattedDate(task.onceAt),
                    formattedTime(task));
        };
        String description = trigger + " · " + actions()[task.action.ordinal()];
        if (task.action == ClockSchedule.Action.PALETTE_CHANGE) {
            return task.theme == ClockSchedule.Theme.KEEP ? description
                    : description + '\n' + themes()[task.theme.ordinal()];
        }
        String duration = activity.getString(R.string.lab_task_duration_value, task.duration);
        if (task.advance == 0) return description + '\n' + duration;
        String advance = activity.getString(R.string.lab_task_advance_value, task.advance);
        return description + '\n' + advance + " · " + duration;
    }

    private void showEditor(ClockSchedule.Task draft, boolean newTask, Runnable onChange) {
        LinearLayout form = column();
        EditText name = new EditText(activity);
        name.setSingleLine(true);
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(80)});
        name.setHint(R.string.lab_task_name);
        name.setText(draft.name);
        form.addView(name);

        Spinner repeat = spinner(form, R.string.lab_task_repeat, new String[]{
                activity.getString(R.string.lab_task_hourly), activity.getString(R.string.lab_task_daily),
                activity.getString(R.string.lab_task_weekly), activity.getString(R.string.lab_task_once)
        }, draft.repeat.ordinal());
        LinearLayout dateBlock = section(form);
        Button date = button(R.string.lab_task_date);
        dateBlock.addView(date);
        LinearLayout weekBlock = section(form);
        String[] weekdays = new String[7];
        for (int day = 1; day <= 7; day++) weekdays[day - 1] = dayName(day);
        Spinner weekday = spinner(weekBlock, R.string.lab_task_weekday, weekdays, draft.day - 1);
        LinearLayout timeBlock = section(form);
        Button time = button(R.string.lab_task_time);
        timeBlock.addView(time);
        ZonedDateTime proposed = ZonedDateTime.now(zone).plusHours(1).withSecond(0).withNano(0);
        if (newTask) {
            draft.hour = proposed.getHour();
            draft.minute = proposed.getMinute();
        }
        boolean[] onceInitialized = {draft.repeat == ClockSchedule.Repeat.ONCE && draft.onceAt > 0};
        Runnable displayTime = () -> {
            if (draft.repeat == ClockSchedule.Repeat.ONCE) {
                date.setText(activity.getString(R.string.lab_task_date) + " · " + formattedDate(draft.onceAt));
            }
            time.setText(activity.getString(R.string.lab_task_time) + " · " + formattedTime(draft));
        };
        IntConsumer updateRepeat = position -> {
            draft.repeat = ClockSchedule.Repeat.values()[position];
            boolean runsOnce = draft.repeat == ClockSchedule.Repeat.ONCE;
            if (runsOnce && !onceInitialized[0]) {
                draft.onceAt = nextOneTime(ZonedDateTime.now(zone), draft.hour, draft.minute);
                onceInitialized[0] = true;
            }
            dateBlock.setVisibility(runsOnce ? View.VISIBLE : View.GONE);
            weekBlock.setVisibility(draft.repeat == ClockSchedule.Repeat.WEEKLY ? View.VISIBLE : View.GONE);
            timeBlock.setVisibility(draft.repeat != ClockSchedule.Repeat.HOURLY ? View.VISIBLE : View.GONE);
            displayTime.run();
        };
        onPick(repeat, updateRepeat);
        updateRepeat.accept(draft.repeat.ordinal());
        onPick(weekday, position -> draft.day = position + 1);

        date.setOnClickListener(v -> {
            LocalDate current = Instant.ofEpochMilli(draft.onceAt).atZone(zone).toLocalDate();
            new DatePickerDialog(activity, (picker, year, month, day) -> {
                LocalTime existing = Instant.ofEpochMilli(draft.onceAt).atZone(zone).toLocalTime();
                draft.onceAt = resolved(LocalDate.of(year, month + 1, day), existing);
                displayTime.run();
            }, current.getYear(), current.getMonthValue() - 1, current.getDayOfMonth()).show();
        });
        time.setOnClickListener(v -> {
            LocalTime current = timeOf(draft);
            new TimePickerDialog(activity, (picker, hour, minute) -> {
                draft.hour = hour;
                draft.minute = minute;
                if (draft.repeat == ClockSchedule.Repeat.ONCE) {
                    LocalDate existing = Instant.ofEpochMilli(draft.onceAt).atZone(zone).toLocalDate();
                    draft.onceAt = resolved(existing, LocalTime.of(hour, minute));
                }
                displayTime.run();
            }, current.getHour(), current.getMinute(), DateFormat.is24HourFormat(activity)).show();
        });

        Spinner action = spinner(form, R.string.lab_task_action, actions(), draft.action.ordinal());
        LinearLayout window = section(form);
        EditText advance = number(window, R.string.lab_task_advance, draft.advance);
        EditText duration = number(window, R.string.lab_task_duration, draft.duration);
        LinearLayout themeBlock = section(form);
        Spinner theme = spinner(themeBlock, R.string.lab_task_system_theme, themes(), draft.theme.ordinal());
        onPick(theme, position -> draft.theme = ClockSchedule.Theme.values()[position]);
        LinearLayout paletteBlock = section(form);
        IntConsumer updateAction = position -> {
            draft.action = ClockSchedule.Action.values()[position];
            boolean changesPalette = draft.action == ClockSchedule.Action.PALETTE_CHANGE;
            window.setVisibility(changesPalette ? View.GONE : View.VISIBLE);
            themeBlock.setVisibility(changesPalette ? View.VISIBLE : View.GONE);
            paletteBlock.setVisibility(draft.usesPalette() ? View.VISIBLE : View.GONE);
        };
        onPick(action, updateAction);
        updateAction.accept(draft.action.ordinal());
        updatePaletteRows(paletteBlock, draft);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(newTask ? R.string.lab_task_add : R.string.lab_task_edit)
                .setView(scroll(form))
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lab_task_save, null)
                .create();
        if (!newTask) dialog.setButton(AlertDialog.BUTTON_NEUTRAL, activity.getText(R.string.lab_task_delete),
                (ignored, button) -> confirmDelete(draft, onChange));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (draft.action != ClockSchedule.Action.PALETTE_CHANGE) {
                int early = readNumber(advance, 0, ClockSchedule.MAX_ADVANCE);
                int length = readNumber(duration, 1, ClockSchedule.MAX_DURATION);
                if (early < 0 || length < 0) return;
                draft.advance = early;
                draft.duration = length;
            }
            if (draft.usesPalette() && draft.palettes.isEmpty()) {
                message(R.string.lab_task_palette_required);
                return;
            }
            long now = System.currentTimeMillis();
            boolean runsOnce = draft.repeat == ClockSchedule.Repeat.ONCE;
            if (runsOnce && (draft.hasFinished(now)
                    || (draft.action == ClockSchedule.Action.PALETTE_CHANGE && draft.onceAt <= now))) {
                message(R.string.lab_task_future_required);
                return;
            }
            draft.name = name.getText().toString().trim();
            List<ClockSchedule.Task> latest = load();
            int position = indexOf(latest, draft.id);
            if (position >= 0) {
                ClockSchedule.Task previous = latest.get(position);
                if (!previous.palettes.equals(draft.palettes) || previous.repeat != draft.repeat
                        || previous.hour != draft.hour || previous.minute != draft.minute
                        || previous.day != draft.day || previous.action != draft.action
                        || (runsOnce && previous.onceAt != draft.onceAt)) {
                    draft.rotationStart = now;
                }
                if (previous.hasFinished(now)) draft.enabled = true;
                latest.set(position, draft);
            } else if (latest.size() < ClockSchedule.MAX_TASKS) {
                draft.rotationStart = now;
                latest.add(draft);
            } else {
                Toast.makeText(activity, activity.getString(R.string.lab_task_limit, ClockSchedule.MAX_TASKS),
                        Toast.LENGTH_SHORT).show();
                return;
            }
            if (persist(latest)) {
                dialog.dismiss();
                onChange.run();
            }
        });
    }

    private void updatePaletteRows(LinearLayout block, ClockSchedule.Task task) {
        block.removeAllViews();
        block.addView(label(activity.getText(R.string.lab_task_palette_description)));
        for (int position = 0; position < task.palettes.size(); position++) {
            int index = position;
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            buttonIn(row, R.string.lab_task_edit).setOnClickListener(view ->
                    ClockPalette.edit(activity, task.palettes.get(index), palette -> {
                        task.palettes.set(index, palette);
                        updatePaletteRows(block, task);
                    }));
            Button up = buttonIn(row, R.string.lab_task_up);
            up.setEnabled(index > 0);
            up.setOnClickListener(view -> {
                task.palettes.add(index - 1, task.palettes.remove(index));
                updatePaletteRows(block, task);
            });
            buttonIn(row, R.string.lab_task_remove).setOnClickListener(view -> {
                task.palettes.remove(index);
                updatePaletteRows(block, task);
            });
            block.addView(ClockPalette.swatch(activity, task.palettes.get(position)),
                    new LinearLayout.LayoutParams(-1, dp(24)));
            block.addView(row);
        }
        Button pick = button(R.string.lab_task_choose_palette);
        pick.setEnabled(task.palettes.size() < ClockSchedule.MAX_PALETTES);
        pick.setOnClickListener(view -> ClockPalette.pick(activity, palette -> {
            task.palettes.add(palette);
            updatePaletteRows(block, task);
        }));
        block.addView(pick);
        Button custom = button(R.string.lab_task_create_palette);
        custom.setEnabled(task.palettes.size() < ClockSchedule.MAX_PALETTES);
        custom.setOnClickListener(view -> ClockPalette.edit(activity, ClockExtras.loadLocal(activity).palette,
                palette -> {
                    task.palettes.add(palette);
                    updatePaletteRows(block, task);
                }));
        block.addView(custom);
    }

    private void confirmDelete(ClockSchedule.Task task, Runnable onChange) {
        new AlertDialog.Builder(activity).setMessage(R.string.lab_task_confirm_delete)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.lab_task_delete, (dialog, which) -> {
                    List<ClockSchedule.Task> latest = load();
                    int position = indexOf(latest, task.id);
                    if (position < 0) return;
                    latest.remove(position);
                    if (persist(latest)) onChange.run();
                }).show();
    }

    private List<ClockSchedule.Task> load() {
        return ClockSchedule.parse(ClockExtras.loadLocal(activity).tasks);
    }

    private boolean persist(List<ClockSchedule.Task> tasks) {
        boolean saved = ClockExtras.saveTasks(activity, ClockSchedule.encode(tasks));
        if (!saved) message(R.string.lab_task_save_failed);
        return saved;
    }

    private static int indexOf(List<ClockSchedule.Task> tasks, String id) {
        for (int index = 0; index < tasks.size(); index++) {
            if (tasks.get(index).id.equals(id)) return index;
        }
        return -1;
    }

    private long resolved(LocalDate date, LocalTime time) {
        return date.atTime(time).atZone(zone).toInstant().toEpochMilli();
    }

    static long nextOneTime(ZonedDateTime now, int hour, int minute) {
        LocalTime time = LocalTime.of(hour, minute);
        LocalDate date = now.toLocalDate();
        ZoneId zone = now.getZone();
        ZonedDateTime target = date.atTime(time).atZone(zone);
        if (!target.isAfter(now)) target = date.plusDays(1).atTime(time).atZone(zone);
        return target.toInstant().toEpochMilli();
    }

    private Locale locale() {
        return activity.getResources().getConfiguration().getLocales().get(0);
    }

    private String dayName(int day) {
        return DayOfWeek.of(day).getDisplayName(TextStyle.FULL, locale());
    }

    private String formattedDate(long millis) {
        return DateFormat.getMediumDateFormat(activity).format(new java.util.Date(millis));
    }

    private LocalTime timeOf(ClockSchedule.Task task) {
        return task.repeat == ClockSchedule.Repeat.ONCE
                ? Instant.ofEpochMilli(task.onceAt).atZone(zone).toLocalTime()
                : LocalTime.of(task.hour, task.minute);
    }

    private String formattedTime(ClockSchedule.Task task) {
        long millis = task.repeat == ClockSchedule.Repeat.ONCE ? task.onceAt
                : resolved(LocalDate.of(2000, 1, 1), timeOf(task));
        return DateFormat.getTimeFormat(activity).format(new java.util.Date(millis));
    }

    private String[] actions() {
        return new String[]{activity.getString(R.string.lab_task_show), activity.getString(R.string.lab_task_hide),
                activity.getString(R.string.lab_task_temporary_palette), activity.getString(R.string.lab_task_change_palette)};
    }

    private String[] themes() {
        return new String[]{activity.getString(R.string.lab_task_theme_keep),
                activity.getString(R.string.lab_task_theme_light), activity.getString(R.string.lab_task_theme_dark)};
    }

    private void message(int resource) {
        Toast.makeText(activity, resource, Toast.LENGTH_SHORT).show();
    }

    private Spinner spinner(LinearLayout parent, int title, String[] values, int selected) {
        TextView label = label(activity.getText(title));
        Spinner spinner = new Spinner(activity);
        spinner.setId(View.generateViewId());
        label.setLabelFor(spinner.getId());
        parent.addView(label);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        parent.addView(spinner);
        return spinner;
    }

    private static void onPick(Spinner spinner, IntConsumer picked) {
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                picked.accept(position);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    private EditText number(LinearLayout parent, int title, int value) {
        TextView label = label(activity.getText(title));
        EditText edit = new EditText(activity);
        edit.setId(View.generateViewId());
        label.setLabelFor(edit.getId());
        edit.setInputType(InputType.TYPE_CLASS_NUMBER);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(3)});
        edit.setText(String.valueOf(value));
        parent.addView(label);
        parent.addView(edit);
        return edit;
    }

    private int readNumber(EditText edit, int min, int max) {
        try {
            int value = Integer.parseInt(edit.getText().toString());
            if (value >= min && value <= max) return value;
        } catch (NumberFormatException ignored) {
            // The same range message covers empty, invalid and out-of-range input.
        }
        edit.setError(activity.getString(R.string.lab_task_range, min, max));
        return -1;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout section(LinearLayout parent) {
        LinearLayout layout = column();
        parent.addView(layout);
        return layout;
    }

    private ScrollView scroll(LinearLayout content) {
        ScrollView scroll = new ScrollView(activity);
        int inset = dp(20);
        content.setPadding(inset, dp(12), inset, dp(12));
        scroll.addView(content);
        return scroll;
    }

    private TextView label(CharSequence text) {
        TextView label = new TextView(activity);
        label.setText(text);
        return label;
    }

    private Button button(int text) {
        Button button = new Button(activity);
        button.setText(text);
        return button;
    }

    private Button buttonIn(LinearLayout parent, int text) {
        Button button = button(text);
        parent.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    private int dp(int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
