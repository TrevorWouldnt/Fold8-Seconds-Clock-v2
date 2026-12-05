package com.fold8.secondsclock;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.graphics.Shader;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.text.style.MetricAffectingSpan;
import android.util.LruCache;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Clock color configuration and rendering shared by the status bar, shade, and previews. */
final class ClockPalette {
    static final int OFF = 0;
    static final int DIGITS = 1;
    static final int GRADIENT = 2;
    static final int SYSTEM = 0;
    static final int INHERIT = 1;
    static final int USE_DIGIT = 2;
    static final int SLOTS = 6;
    private static final int MAX_JSON_LENGTH = 4096;
    private static final Pattern TIME = Pattern.compile(
            "(?<!\\p{Nd})(\\p{Nd}{1,2})([^\\p{Nd}]{1,4})(\\p{Nd}{2})"
                    + "(?:([^\\p{Nd}]{1,4})(\\p{Nd}{2}))?(?!\\p{Nd})");
    private static final LruCache<String, Palette> CACHE = new LruCache<>(16);
    private static final PaletteStyle[] NO_STYLES = new PaletteStyle[0];

    private ClockPalette() { }

    static void addSettings(Activity activity, LinearLayout container) {
        ClockPaletteEditor.addSettings(activity, container);
    }

    static void edit(Activity activity, String json, Consumer<String> apply) {
        ClockPaletteEditor.edit(activity, json, apply);
    }

    static void pick(Activity activity, Consumer<String> apply) {
        ClockPaletteEditor.pick(activity, apply);
    }

    static View swatch(Context context, String json) {
        return ClockPaletteEditor.swatch(context, parse(json), isLight(context));
    }

    static CharSequence apply(TextView view, CharSequence text, String json) {
        Palette palette = parse(json);
        return palette.mode == OFF ? text : apply(view, text, palette, isLight(view.getContext()));
    }

    static CharSequence apply(TextView view, CharSequence text, Palette palette, boolean light) {
        if (text == null || palette.mode == OFF) return text;
        Matcher time = TIME.matcher(text);
        if (!time.find()) return text;
        Profile profile = palette.resolve(light);
        if (palette.mode == GRADIENT) {
            int start = time.start();
            int end = time.end();
            int first = profile.gradientColor(false, 0);
            int lastSlot = time.group(5) == null ? 3 : 5;
            int last = profile.gradientColor(true, lastSlot);
            boolean plainGradient = profile.effect == ClockShaders.Effect.HORIZONTAL.ordinal()
                    || profile.effect == ClockShaders.Effect.VERTICAL.ordinal();
            if (first == SYSTEM && last == SYSTEM && plainGradient) return text;
            SpannableString result = new SpannableString(text);
            // Asking Layout for the text width from updateDrawState can recurse in TextView.
            result.setSpan(new GradientSpan(view, text.toString(), start, end, first, last, profile.effect),
                    start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return result;
        }
        if (!profile.hasCustomDigits) return text;
        SpannableString result = new SpannableString(text);
        boolean colored = false;
        for (int field = 0; field < 3; field++) {
            int group = field * 2 + 1;
            if (time.start(group) < 0) break;
            int end = time.end(group);
            int slot = field * 2 + 2;
            // Right-align each field so a one-digit hour uses the hour units color.
            while (end > time.start(group)) {
                int codePoint = Character.codePointBefore(text, end);
                int start = end - Character.charCount(codePoint);
                int color = profile.digits[--slot];
                if (color != SYSTEM) {
                    result.setSpan(new DigitSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    colored = true;
                }
                end = start;
            }
        }
        if (!colored) return text;
        String digit = new String(Character.toChars(Character.codePointAt(text, time.start(1))));
        for (int i = time.start(); i < time.end(); i++) {
            char separator = text.charAt(i);
            if (separator == ':' || separator == '：' || separator == '∶') {
                result.setSpan(new ColonSpan(digit, String.valueOf(separator)), i, i + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return result;
    }

    /** A plain-text comparison misses OEM code that silently removes the color spans. */
    static boolean matches(CharSequence existing, CharSequence expected) {
        if (!TextUtils.equals(existing, expected)) return false;
        PaletteStyle[] current = colors(existing);
        PaletteStyle[] next = colors(expected);
        if (current.length != next.length) return false;
        for (int i = 0; i < current.length; i++) {
            Spanned currentText = (Spanned) existing;
            Spanned nextText = (Spanned) expected;
            if (!current[i].equals(next[i])
                    || currentText.getSpanStart(current[i]) != nextText.getSpanStart(next[i])
                    || currentText.getSpanEnd(current[i]) != nextText.getSpanEnd(next[i])) return false;
        }
        return true;
    }

    private static PaletteStyle[] colors(CharSequence text) {
        return text instanceof Spanned spanned ? spanned.getSpans(0, text.length(), PaletteStyle.class)
                : NO_STYLES;
    }

    static String normalize(String json) {
        return parse(json).toJson();
    }

    static Palette parse(String json) {
        if (json == null || json.isEmpty() || json.length() > MAX_JSON_LENGTH) return Palette.EMPTY;
        Palette result = CACHE.get(json);
        if (result != null) return result;
        try {
            JSONObject object = new JSONObject(json);
            int mode = ClockConfig.clamp(object.optInt("mode"), OFF, GRADIENT);
            result = new Palette(mode, object.optBoolean("adaptive"),
                    Profile.parse(object.optJSONObject("dark"), false),
                    Profile.parse(object.optJSONObject("light"), true));
        } catch (JSONException ignored) {
            result = Palette.EMPTY;
        }
        CACHE.put(json, result);
        return result;
    }

    static boolean isLight(Context context) {
        int mode = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_NO;
    }

    static final class Palette {
        static final Palette EMPTY = new Palette(OFF, false, Profile.empty(false), Profile.empty(true));
        final int mode;
        final boolean adaptive;
        final Profile dark;
        final Profile light;
        private final Profile lightWithFallback;

        Palette(int mode, boolean adaptive, Profile dark, Profile light) {
            this.mode = mode;
            this.adaptive = adaptive;
            this.dark = dark;
            this.light = light;
            lightWithFallback = adaptive ? light.withFallback(dark) : dark;
        }

        Profile resolve(boolean useLight) {
            return useLight ? lightWithFallback : dark;
        }

        String toJson() {
            if (this == EMPTY) return "";
            try {
                return new JSONObject().put("mode", mode).put("adaptive", adaptive)
                        .put("dark", dark.toJson()).put("light", light.toJson()).toString();
            } catch (JSONException impossible) {
                throw new IllegalStateException(impossible);
            }
        }
    }

    static final class Profile {
        final int[] digits;
        final int start;
        final int end;
        final int effect;
        private final boolean hasCustomDigits;

        Profile(int[] digits, int start, int end, int effect) {
            this.digits = digits.clone();
            this.start = start;
            this.end = end;
            this.effect = effect;
            hasCustomDigits = Arrays.stream(digits).anyMatch(color -> color != SYSTEM && color != INHERIT);
        }

        static Profile empty(boolean inherit) {
            int[] digits = new int[SLOTS];
            int color = inherit ? INHERIT : SYSTEM;
            Arrays.fill(digits, color);
            int endpoint = inherit ? INHERIT : USE_DIGIT;
            return new Profile(digits, endpoint, endpoint, inherit ? -1 : 0);
        }

        static Profile parse(JSONObject object, boolean inherit) {
            if (object == null) return empty(inherit);
            int[] digits = new int[SLOTS];
            int fallback = inherit ? INHERIT : SYSTEM;
            JSONArray array = object.optJSONArray("digits");
            for (int i = 0; i < SLOTS; i++) {
                digits[i] = array == null ? fallback : ofColor(array.optInt(i, fallback), fallback);
            }
            return new Profile(digits, readEndpoint(object, "start", inherit),
                    readEndpoint(object, "end", inherit),
                    ClockConfig.clamp(object.optInt("effect", inherit ? -1 : 0), inherit ? -1 : 0,
                            ClockShaders.Effect.values().length - 1));
        }

        private static int ofColor(int color, int fallback) {
            if (color == SYSTEM || (color == INHERIT && fallback == INHERIT)) return color;
            return (color >>> 24) == 255 ? color : fallback;
        }

        private static int readEndpoint(JSONObject object, String key, boolean inherit) {
            int fallback = inherit ? INHERIT : USE_DIGIT;
            int color = object.optInt(key, fallback);
            // v19 used zero as automatic for gradient endpoints. Keep the rendered
            // choice for saved settings, presets, and task snapshots from that version.
            if (color == SYSTEM && !object.optBoolean("explicitEndpoints")) return USE_DIGIT;
            return color == USE_DIGIT ? color : ofColor(color, fallback);
        }

        int gradientColor(boolean endPoint, int slot) {
            int color = endPoint ? end : start;
            return color == USE_DIGIT ? digits[slot] : color;
        }

        Profile withFallback(Profile base) {
            int[] filled = digits.clone();
            for (int i = 0; i < SLOTS; i++) filled[i] = use(filled[i], base.digits[i]);
            return new Profile(filled, use(start, base.start), use(end, base.end),
                    effect < 0 ? base.effect : effect);
        }

        private static int use(int color, int fallback) {
            return color == INHERIT ? fallback : color;
        }

        JSONObject toJson() throws JSONException {
            JSONArray encoded = new JSONArray();
            for (int color : digits) encoded.put(color);
            return new JSONObject().put("digits", encoded).put("start", start)
                    .put("end", end).put("effect", effect).put("explicitEndpoints", true);
        }
    }

    private interface PaletteStyle { }

    private static final class DigitSpan extends ForegroundColorSpan implements PaletteStyle {
        DigitSpan(int color) { super(color); }

        @Override public boolean equals(Object other) {
            return other instanceof DigitSpan span && getForegroundColor() == span.getForegroundColor();
        }

        @Override public int hashCode() { return getForegroundColor(); }
    }

    private static final class ColonSpan extends MetricAffectingSpan implements PaletteStyle {
        private final String digit;
        private final String separator;

        ColonSpan(String digit, String separator) {
            this.digit = digit;
            this.separator = separator;
        }

        @Override public void updateDrawState(TextPaint paint) { align(paint); }
        @Override public void updateMeasureState(TextPaint paint) { align(paint); }

        private void align(TextPaint paint) {
            Rect numeral = new Rect();
            Rect colon = new Rect();
            paint.getTextBounds(digit, 0, digit.length(), numeral);
            paint.getTextBounds(separator, 0, separator.length(), colon);
            if (numeral.isEmpty() || colon.isEmpty()) return;
            int adjustments = Math.round(paint.getTextSize() * 0.15f);
            paint.baselineShift -= ClockConfig.clamp(colon.centerY() - numeral.centerY(),
                    -adjustments, adjustments);
        }

        @Override public boolean equals(Object other) {
            return other instanceof ColonSpan span && digit.equals(span.digit) && separator.equals(span.separator);
        }

        @Override public int hashCode() { return Objects.hash(digit, separator); }
    }

    private static final class GradientSpan extends CharacterStyle implements PaletteStyle {
        private final WeakReference<TextView> view;
        private final String line;
        private final int from;
        private final int to;
        private final int first;
        private final int last;
        private final int effect;
        private Shader shader;
        private float previousLeft;
        private float previousWidth;
        private float previousHeight;
        private int previousFirst;
        private int previousLast;

        GradientSpan(TextView view, String line, int from, int to, int first, int last, int effect) {
            this.view = new WeakReference<>(view);
            this.line = line;
            this.from = from;
            this.to = to;
            this.first = first;
            this.last = last;
            this.effect = effect;
        }

        @Override public void updateDrawState(TextPaint paint) {
            try {
                TextView host = view.get();
                float width = Math.max(1, paint.measureText(line, from, to));
                float height = Math.max(1, paint.descent() - paint.ascent());
                float left = from == 0 ? 0 : paint.measureText(line, 0, from);
                if (host != null) {
                    int gravity = Gravity.getAbsoluteGravity(host.getGravity(), host.getLayoutDirection());
                    int content = host.getWidth() - host.getCompoundPaddingLeft() - host.getCompoundPaddingRight();
                    float lineWidth = from == 0 && to == line.length() ? width : paint.measureText(line);
                    float freeSpace = Math.max(0, content - lineWidth);
                    int horizontal = gravity & Gravity.HORIZONTAL_GRAVITY_MASK;
                    if (horizontal == Gravity.CENTER_HORIZONTAL) left += freeSpace / 2;
                    else if (horizontal == Gravity.RIGHT) left += freeSpace;
                }
                int start = first == SYSTEM ? paint.getColor() : first;
                int end = last == SYSTEM ? paint.getColor() : last;
                if (shader == null || left != previousLeft || width != previousWidth
                        || height != previousHeight || start != previousFirst || end != previousLast) {
                    shader = ClockShaders.create(effect, start, end, left, 0, width, height);
                    previousLeft = left;
                    previousWidth = width;
                    previousHeight = height;
                    previousFirst = start;
                    previousLast = end;
                }
                paint.setShader(shader);
            } catch (RuntimeException | LinkageError ignored) {
                // A graphics failure leaves the underlying SystemUI clock readable.
                paint.setShader(null);
            }
        }

        @Override public boolean equals(Object other) {
            return other instanceof GradientSpan span && first == span.first && last == span.last
                    && effect == span.effect && from == span.from && to == span.to;
        }

        @Override public int hashCode() { return Objects.hash(first, last, effect, from, to); }
    }
}
