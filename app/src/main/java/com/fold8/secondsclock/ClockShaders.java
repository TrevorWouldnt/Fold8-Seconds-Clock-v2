package com.fold8.secondsclock;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.LruCache;

/** Bounded, deterministic shaders for clock text and swatches. */
final class ClockShaders {
    enum Effect {
        HORIZONTAL(R.string.clock_palette_horizontal),
        VERTICAL(R.string.clock_palette_vertical),
        GLOW(R.string.clock_palette_glow),
        GRAIN(R.string.clock_palette_grain),
        CHROME(R.string.clock_palette_chrome),
        STRIPES(R.string.clock_palette_stripes),
        WAVE(R.string.clock_palette_wave),
        LOW_POLY(R.string.clock_palette_low_poly),
        TERRAZZO(R.string.clock_palette_terrazzo),
        QR(R.string.clock_palette_qr),
        MERCURY(R.string.clock_palette_mercury);

        final int label;
        Effect(int label) { this.label = label; }
    }

    // Bitmap effects use up to 256 × 64 pixels and are reusable across ticks,
    // font sizes, and views. An LRU caps graphics memory inside SystemUI.
    private static final int BITMAP_HEIGHT = 64;
    private static final Effect[] EFFECTS = Effect.values();
    private static final LruCache<Key, Bitmap> TEXTURES = new LruCache<>(12);
    private static final LruCache<Geometry, Shader> SHADERS = new LruCache<>(24);
    private static final float[] METAL_STOPS = {0f, 0.34f, 0.48f, 0.52f, 0.68f, 1f};
    private static final float TAU = (float) (Math.PI * 2);

    private ClockShaders() { }

    static Shader create(int effect, int first, int last, float x, float y, float width, float height) {
        width = Math.max(1f, width);
        height = Math.max(1f, height);
        Effect selected = EFFECTS[ClockConfig.clamp(effect, 0, EFFECTS.length - 1)];
        Geometry geometry = new Geometry(selected, first, last, x, y, width, height);
        Shader existing = SHADERS.get(geometry);
        if (existing != null) return existing;
        Shader shader = switch (selected) {
            case HORIZONTAL -> new LinearGradient(x, y, x + width, y, first, last, Shader.TileMode.CLAMP);
            case VERTICAL -> new LinearGradient(x, y, x, y + height, first, last, Shader.TileMode.CLAMP);
            case CHROME -> new LinearGradient(x, y, x, y + height, metalColors(first, last),
                    METAL_STOPS, Shader.TileMode.CLAMP);
            case STRIPES -> {
                float pitch = Math.max(3f, height * 0.5f);
                int highlight = mix(first, last, 0.5f);
                yield new LinearGradient(x, y + pitch, x + pitch, y,
                        new int[] {first, first, highlight, highlight, last, last},
                        new float[] {0f, 0.43f, 0.43f, 0.55f, 0.55f, 1f}, Shader.TileMode.MIRROR);
            }
            default -> texture(selected, first, last, x, y, width, height);
        };
        SHADERS.put(geometry, shader);
        return shader;
    }

    private static Shader texture(Effect effect, int first, int last, float x, float y,
                                  float width, float height) {
        int textureWidth = ClockConfig.clamp(Math.round(width / height * 4), 2, 8) * 32;
        Key key = new Key(effect, first, last, textureWidth);
        Bitmap bitmap = TEXTURES.get(key);
        if (bitmap == null) {
            bitmap = drawTexture(key);
            TEXTURES.put(key, bitmap);
        }
        BitmapShader shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        Matrix transform = new Matrix();
        transform.setScale(width / bitmap.getWidth(), height / bitmap.getHeight());
        transform.postTranslate(x, y);
        shader.setLocalMatrix(transform);
        return shader;
    }

    private static Bitmap drawTexture(Key key) {
        if (key.effect == Effect.LOW_POLY) return polygonTexture(key);
        int[] pixels = new int[key.width * BITMAP_HEIGHT];
        for (int y = 0; y < BITMAP_HEIGHT; y++) {
            for (int x = 0; x < key.width; x++) {
                float u = (float) x / (key.width - 1);
                float v = (float) y / (BITMAP_HEIGHT - 1);
                pixels[y * key.width + x] = colorAt(key, x, y, u, v);
            }
        }
        return Bitmap.createBitmap(pixels, key.width, BITMAP_HEIGHT, Bitmap.Config.ARGB_8888);
    }

    private static int colorAt(Key key, int x, int y, float u, float v) {
        int base = mix(key.first, key.last, u);
        return switch (key.effect) {
            case GLOW -> {
                float top = spot(u, v, 0.12f, 0.05f);
                float bottom = spot(u, v, 0.88f, 0.95f);
                yield shade(base, 0.44f * Math.max(top, bottom) - 0.10f);
            }
            case GRAIN -> shade(base, (noise(x, y) - 0.5f) * 0.46f);
            case WAVE -> {
                float contour = 0.5f + 0.19f * (float) Math.sin(u * TAU * 1.4f);
                yield v < contour ? shade(base, v * 0.4f)
                        : shade(mix(key.last, key.first, u), -0.15f * v);
            }
            case TERRAZZO -> terrazzo(base, x, y);
            case QR -> matrixPattern(base, x, y, key.width);
            case MERCURY -> {
                float ripple = 0.19f * (float) Math.sin(u * TAU * 1.25f + v * 4.3f)
                        + 0.08f * (float) Math.sin(u * TAU * 3.4f - v * 8f);
                float metal = 1f - Math.abs(2f * triangle(v * 1.45f + ripple) - 1f);
                yield shade(base, (float) Math.pow(metal, 5) * 0.7f - 0.28f);
            }
            default -> base;
        };
    }

    private static Bitmap polygonTexture(Key key) {
        Bitmap result = Bitmap.createBitmap(key.width, BITMAP_HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(result);
        Paint paint = new Paint();
        paint.setShader(new LinearGradient(0, 0, key.width, 0, key.first, key.last, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, key.width, BITMAP_HEIGHT, paint);
        paint.setShader(null);
        int columns = Math.max(4, key.width / 20);
        final int rows = 4;
        float[][] px = new float[rows + 1][columns + 1];
        float[][] py = new float[rows + 1][columns + 1];
        for (int row = 0; row <= rows; row++) {
            for (int col = 0; col <= columns; col++) {
                float jitterX = col == 0 || col == columns ? 0f : (noise(col, row) - 0.5f) * 0.54f;
                float jitterY = row == 0 || row == rows ? 0f : (noise(row + 131, col) - 0.5f) * 0.6f;
                px[row][col] = (col + jitterX) * key.width / columns;
                py[row][col] = (row + jitterY) * BITMAP_HEIGHT / rows;
            }
        }
        Path path = new Path();
        for (int row = 0; row < rows; row++) {
            for (int col = 0; col < columns; col++) {
                int base = mix(key.first, key.last, (col + 0.5f) / columns);
                paint.setColor(shade(base, (noise(row, col + 21) - 0.5f) * 0.62f));
                triangle(canvas, path, paint, px[row][col], py[row][col], px[row][col + 1], py[row][col + 1],
                        px[row + 1][col], py[row + 1][col]);
                paint.setColor(shade(base, (noise(row, col + 53) - 0.5f) * 0.65f));
                triangle(canvas, path, paint, px[row][col + 1], py[row][col + 1], px[row + 1][col + 1],
                        py[row + 1][col + 1], px[row + 1][col], py[row + 1][col]);
            }
        }
        return result;
    }

    private static void triangle(Canvas canvas, Path path, Paint paint,
                                 float ax, float ay, float bx, float by, float cx, float cy) {
        path.rewind();
        path.moveTo(ax, ay);
        path.lineTo(bx, by);
        path.lineTo(cx, cy);
        path.close();
        canvas.drawPath(path, paint);
    }

    private static int terrazzo(int base, int x, int y) {
        int tile = 9;
        int column = x / tile;
        int row = y / tile;
        float ox = x % tile - (2f + noise(column, row) * 4f);
        float oy = y % tile - (2f + noise(row + 19, column) * 4f);
        float shape = Math.abs(ox) + Math.abs(oy + ox * 0.34f) * 0.73f;
        float radius = 1.2f + noise(row, column + 91) * 2.8f;
        return shape < radius ? shade(base, (noise(column + 39, row) - 0.5f) * 1.2f) : base;
    }

    private static int matrixPattern(int base, int x, int y, int width) {
        int column = x / 4;
        int row = y / 4;
        int right = (width - 1) / 4 - column;
        int bottom = (BITMAP_HEIGHT - 1) / 4 - row;
        boolean finder = column < 6 && row < 6 || right < 6 && row < 6 || column < 6 && bottom < 6;
        if (finder) {
            int edge = Math.min(Math.min(column, right), Math.min(row, bottom));
            return shade(base, edge == 0 || edge >= 2 && edge <= 3 ? -0.3f : 0.18f);
        }
        return shade(base, noise(column, row) < 0.46f ? -0.26f : 0.14f);
    }

    private static float spot(float x, float y, float centerX, float centerY) {
        float dx = x - centerX;
        float dy = (y - centerY) * 0.63f;
        return Math.max(0f, 1f - (dx * dx + dy * dy) * 5f);
    }

    private static float triangle(float x) {
        return 1f - Math.abs(2f * (x - (float) Math.floor(x)) - 1f);
    }

    private static float noise(int x, int y) {
        int hash = x * 0x9e3779b9 ^ y * 0x85ebca6b;
        hash ^= hash >>> 16;
        hash *= 0x7feb352d;
        hash ^= hash >>> 15;
        return (hash & 0xFFFF) / 65535f;
    }

    private static int[] metalColors(int first, int last) {
        return new int[] {shade(first, -0.56f), first, shade(first, 0.63f),
                shade(last, -0.38f), shade(last, 0.38f), shade(last, -0.56f)};
    }

    private static int shade(int color, float amount) {
        int neutral = amount < 0f ? Color.BLACK : Color.WHITE;
        neutral = (neutral & 0x00FFFFFF) | (color & 0xFF000000);
        return mix(color, neutral, Math.min(1f, Math.abs(amount)));
    }

    private static int mix(int first, int last, float t) {
        return Color.argb(blend(Color.alpha(first), Color.alpha(last), t),
                blend(Color.red(first), Color.red(last), t),
                blend(Color.green(first), Color.green(last), t),
                blend(Color.blue(first), Color.blue(last), t));
    }

    private static int blend(int first, int last, float t) {
        return first + Math.round((last - first) * t);
    }

    private record Key(Effect effect, int first, int last, int width) { }
    private record Geometry(Effect effect, int first, int last, float x, float y, float width, float height) { }
}
