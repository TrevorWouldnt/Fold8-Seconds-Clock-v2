package com.fold8.secondsclock;

import android.content.Context;
import android.content.res.Configuration;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.widget.TextView;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.util.Locale;

final class ClockSuffix {
    private static final String DEFAULT_PERIODS = "Night,Early morning,Morning,Noon,Afternoon,Evening,Late night";
    private static Locale periodLocale;
    private static String[] periods;

    private ClockSuffix() { }

    static CharSequence append(TextView clock, CharSequence time, long now, int mode) {
        if (mode == 0) return time;
        Context context = clock.getContext();
        Locale locale = context.getResources().getConfiguration().getLocales().get(0);
        ZonedDateTime date = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault());
        String label = mode == 1 ? date.getDayOfWeek().getDisplayName(TextStyle.SHORT, locale)
                : period(context, locale, date.getHour());
        SpannableStringBuilder text = new SpannableStringBuilder(time).append(' ').append(label);
        int start = time.length() + 1;
        text.setSpan(new RelativeSizeSpan(0.62f), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        int dim = 0xB3000000 | (clock.getCurrentTextColor() & 0x00FFFFFF);
        text.setSpan(new ForegroundColorSpan(dim), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return text;
    }

    private static String period(Context context, Locale locale, int hour) {
        if (!locale.equals(periodLocale) || periods == null) {
            String[] localized = moduleString(context, R.string.clock_seconds_periods, DEFAULT_PERIODS).split(",");
            periods = localized.length == 7 ? localized : DEFAULT_PERIODS.split(",");
            periodLocale = locale;
        }
        int[] boundaries = {5, 8, 11, 13, 18, 23};
        int index = 0;
        while (index < boundaries.length && hour >= boundaries[index]) index++;
        return periods[index].trim();
    }

    static String moduleString(Context host, int id, String fallback) {
        try {
            Context module = host.createPackageContext("com.fold8.secondsclock", 0);
            Configuration config = new Configuration(module.getResources().getConfiguration());
            config.setLocales(host.getResources().getConfiguration().getLocales());
            return module.createConfigurationContext(config).getString(id);
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
