package com.fold8.secondsclock;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Looper;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.ForegroundColorSpan;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class ClockPaletteTest {
    private final Context context = RuntimeEnvironment.getApplication();

    @Test public void oneDigitHourUsesItsUnitsColorInLocalizedTime() {
        int[] digits = {Color.RED, Color.BLUE, Color.CYAN, Color.GREEN, Color.YELLOW, Color.MAGENTA};
        ClockPalette.Palette palette = new ClockPalette.Palette(ClockPalette.DIGITS, false,
                new ClockPalette.Profile(digits, 0, 0, 0), ClockPalette.Profile.empty(true));
        TextView view = new TextView(context);
        String time = "م ٣:٠٤:٠٥";
        Spanned styled = (Spanned) ClockPalette.apply(view, time, palette.toJson());
        assertEquals(time, styled.toString());
        assertEquals(Color.BLUE, digitColor(styled, time.indexOf('٣')));
        assertEquals(Color.CYAN, digitColor(styled, time.indexOf('٠')));
        assertEquals(Color.MAGENTA, digitColor(styled, time.indexOf('٥')));
        assertFalse(ClockPalette.matches(time, styled));
        assertTrue(ClockPalette.matches(styled, ClockPalette.apply(view, time, palette.toJson())));
    }

    @Test public void lightProfileDistinguishesSystemTintFromInheritedDarkTint() {
        int[] dark = {Color.RED, Color.RED, Color.RED, Color.RED, Color.RED, Color.RED};
        int[] light = {ClockPalette.INHERIT, 0, ClockPalette.INHERIT, ClockPalette.INHERIT, 0, 0};
        ClockPalette.Palette palette = new ClockPalette.Palette(ClockPalette.DIGITS, true,
                new ClockPalette.Profile(dark, 0, 0, 0), new ClockPalette.Profile(light, 1, 1, -1));
        ClockPalette.Palette decoded = ClockPalette.parse(palette.toJson());
        TextView view = new TextView(context);
        Spanned styled = (Spanned) ClockPalette.apply(view, "12:34", decoded, true);
        assertEquals(Color.RED, digitColor(styled, 0));
        assertEquals(0, styled.getSpans(1, 2, ForegroundColorSpan.class).length);
        assertEquals(Color.RED, digitColor(styled, 3));
    }

    @Test public void unsetOrInvalidPaletteLeavesOriginalTextIntact() {
        TextView view = new TextView(context);
        String time = "10:34";
        assertSame(time, ClockPalette.apply(view, time, ""));
        assertSame(time, ClockPalette.apply(view, time, "invalid"));
    }

    @Test public void buildsEveryGradientForTextAndSwatches() {
        assertEquals(11, ClockShaders.Effect.values().length);
        for (ClockShaders.Effect effect : ClockShaders.Effect.values()) {
            assertNotNull(ClockShaders.create(effect.ordinal(), Color.RED, Color.BLUE, 0, 0, 76, 13));
            assertNotNull(ClockShaders.create(effect.ordinal(), Color.BLUE, Color.GREEN, 0, 0, 144, 24));
        }
    }

    @Test public void middleLuminanceColorUsesTheMoreReadableBlackLabel() {
        assertEquals(Color.BLACK, ClockPaletteEditor.contrastingLabel(0xFF888888));
        assertEquals(Color.WHITE, ClockPaletteEditor.contrastingLabel(0xFF20152C));
    }

    @Test public void legacyAutomaticEndpointsAndExplicitSystemColorsStayDistinct() {
        int effect = ClockShaders.Effect.HORIZONTAL.ordinal();
        String legacy = """
                {"mode":2,"dark":{"digits":[-65536,0,0,0,0,0],"start":0,"end":-16776961,"effect":0}}
                """;
        ClockPalette.Profile original = ClockPalette.parse(legacy).dark;
        assertEquals(ClockPalette.USE_DIGIT, original.start);
        assertEquals(Color.RED, original.gradientColor(false, 0));
        assertEquals(Color.BLUE, original.end);

        ClockPalette.Palette explicit = new ClockPalette.Palette(ClockPalette.GRADIENT, false,
                new ClockPalette.Profile(original.digits, ClockPalette.SYSTEM, Color.BLUE, effect),
                ClockPalette.Profile.empty(true));
        String time = "10:34:58";
        TextView view = new TextView(context);
        view.setGravity(Gravity.TOP | Gravity.START);
        Spanned styled = (Spanned) ClockPalette.apply(view, time, explicit.toJson());
        assertFalse(ClockPalette.matches(styled, ClockPalette.apply(view, time, legacy)));

        TextPaint paint = new TextPaint();
        paint.setColor(Color.GREEN);
        styled.getSpans(0, styled.length(), CharacterStyle.class)[0].updateDrawState(paint);
        assertSame(ClockShaders.create(effect, Color.GREEN, Color.BLUE, 0, 0,
                paint.measureText(time), paint.descent() - paint.ascent()), paint.getShader());
    }

    @Test public void patternedEffectsRenderWithTwoSystemEndpoints() {
        ClockPalette.Palette palette = new ClockPalette.Palette(ClockPalette.GRADIENT, false,
                new ClockPalette.Profile(new int[ClockPalette.SLOTS], ClockPalette.SYSTEM, ClockPalette.SYSTEM,
                        ClockShaders.Effect.CHROME.ordinal()), ClockPalette.Profile.empty(true));
        String time = "10:34:58";
        assertTrue(ClockPalette.apply(new TextView(context), time, palette.toJson()) instanceof Spanned);
    }

    @Test public void quickControlsPersistModeAndOpenTheDetailedEditor() {
        try (var controller = Robolectric.buildActivity(Activity.class).setup()) {
            Activity activity = controller.get();
            LinearLayout container = new LinearLayout(activity);
            activity.setContentView(container);
            ClockPalette.addSettings(activity, container);

            LinearLayout palette = (LinearLayout) container.getChildAt(0);
            LinearLayout tabs = (LinearLayout) palette.getChildAt(0);
            assertEquals(3, ((LinearLayout) palette.getChildAt(1)).getChildCount());
            assertEquals(3, ((LinearLayout) palette.getChildAt(2)).getChildCount());
            ((Button) tabs.getChildAt(1)).performClick();
            assertEquals(ClockPalette.GRADIENT, ClockPalette.parse(ClockExtras.loadLocal(activity).palette).mode);

            LinearLayout firstGradients = (LinearLayout) palette.getChildAt(1);
            LinearLayout secondGradients = (LinearLayout) palette.getChildAt(2);
            assertEquals(3, firstGradients.getChildCount());
            assertEquals(3, secondGradients.getChildCount());
            Button gradient = (Button) firstGradients.getChildAt(0);
            assertNotNull(gradient.getContentDescription());
            RippleDrawable ripple = (RippleDrawable) gradient.getBackground();
            int[] endpoints = ((GradientDrawable) ripple.getDrawable(0)).getColors();
            assertEquals(2, endpoints.length);
            assertFalse(endpoints[0] == endpoints[1]);
            gradient.performClick();
            ClockPalette.Profile selected = ClockPalette.parse(ClockExtras.loadLocal(activity).palette).dark;
            assertEquals(endpoints[0], selected.start);
            assertEquals(endpoints[1], selected.end);
            assertTrue(((LinearLayout) palette.getChildAt(1)).getChildAt(0).isSelected());

            ((Button) palette.getChildAt(palette.getChildCount() - 1)).performClick();
            shadowOf(Looper.getMainLooper()).idle();
            org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().dismiss();
        }
    }

    private static int digitColor(Spanned text, int index) {
        ForegroundColorSpan[] spans = text.getSpans(index, index + 1, ForegroundColorSpan.class);
        assertEquals(1, spans.length);
        return spans[0].getForegroundColor();
    }
}
