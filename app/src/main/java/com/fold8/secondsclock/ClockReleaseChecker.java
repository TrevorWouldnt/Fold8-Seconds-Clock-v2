package com.fold8.secondsclock;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigInteger;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Public GitHub Release metadata for the Control Lab package. */
final class ClockReleaseChecker {
    static final String REPO = "https://github.com/TrevorWouldnt/Fold8-Seconds-Clock-v2";
    private static final String API =
            "https://api.github.com/repos/TrevorWouldnt/Fold8-Seconds-Clock-v2/releases/latest";
    private static final String RELEASES = REPO + "/releases";
    private static final String RELEASE_TAG = RELEASES + "/tag/";
    private static final Pattern TAG_LINK = Pattern.compile(
            Pattern.quote(RELEASE_TAG) + "([^\"'<>\\s]+)");
    private static final Pattern VERSION_PREFIX = Pattern.compile(
            "^([0-9]+-)?[vV]?([0-9]+(?:\\.[0-9]+)+)(?:[-+][a-zA-Z0-9.+_-]+)?$");
    private static final int TIMEOUT_MS = 4000;
    private static final int MAX_RESPONSE_BYTES = 192 * 1024;
    private static final Result NONE = new Result(null, false);
    private static final Result FAILED = new Result(null, true);

    static final class Result {
        final String version;
        final boolean failed;

        Result(String version, boolean failed) {
            this.version = version;
            this.failed = failed;
        }
    }

    private ClockReleaseChecker() { }

    static void check(Consumer<Result> callback) {
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            Result result = findRelease();
            main.post(() -> callback.accept(result));
        }, "fold8-release-check").start();
    }

    private static Result findRelease() {
        Result result = fromApi();
        if (result != null) return result;
        result = fromRedirect();
        if (result != null) return result;
        result = fromFeed();
        return result != null ? result : FAILED;
    }

    private static Result fromApi() {
        HttpURLConnection request = null;
        try {
            request = connection(API, "GET");
            request.setRequestProperty("Accept", "application/vnd.github+json");
            if (request.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            return resultFromTag(new JSONObject(readBody(request)).optString("tag_name"));
        } catch (Exception error) {
            Log.d("Fold8Clock", "GitHub release API unavailable", error);
            return null;
        } finally {
            if (request != null) request.disconnect();
        }
    }

    private static Result fromRedirect() {
        HttpURLConnection request = null;
        try {
            request = connection(RELEASES + "/latest", "HEAD");
            int status = request.getResponseCode();
            if (status < 300 || status >= 400) return null;
            String location = request.getHeaderField("Location");
            if (location == null) return null;
            if (RELEASES.equals(location)) return NONE;
            return resultFromLink(location);
        } catch (Exception error) {
            Log.d("Fold8Clock", "GitHub release redirect unavailable", error);
            return null;
        } finally {
            if (request != null) request.disconnect();
        }
    }

    private static Result fromFeed() {
        HttpURLConnection request = null;
        try {
            request = connection(RELEASES + ".atom", "GET");
            if (request.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            String feed = readBody(request);
            Result result = resultFromLink(feed);
            if (result != null) return result;
            return feed.contains("<feed") && !feed.contains("<entry>") ? NONE : null;
        } catch (Exception error) {
            Log.d("Fold8Clock", "GitHub release feed unavailable", error);
            return null;
        } finally {
            if (request != null) request.disconnect();
        }
    }

    private static Result resultFromLink(String text) {
        Matcher match = TAG_LINK.matcher(text);
        if (!match.find()) return null;
        return resultFromTag(Uri.decode(match.group(1)));
    }

    private static Result resultFromTag(String tag) {
        String version = versionFromTag(tag);
        return version == null ? null : new Result(version, false);
    }

    private static HttpURLConnection connection(String address, String method) throws IOException {
        HttpURLConnection request = (HttpURLConnection) new URL(address).openConnection();
        request.setConnectTimeout(TIMEOUT_MS);
        request.setReadTimeout(TIMEOUT_MS);
        request.setInstanceFollowRedirects(false);
        request.setRequestProperty("User-Agent", "Fold8-Control-Lab");
        request.setRequestMethod(method);
        return request;
    }

    private static String readBody(HttpURLConnection request) throws IOException {
        try (InputStream body = request.getInputStream();
             ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[4096];
            int size;
            while ((size = body.read(chunk)) != -1) {
                if (buffer.size() + size > MAX_RESPONSE_BYTES) throw new IOException("Release response too large");
                buffer.write(chunk, 0, size);
            }
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static String versionFromTag(String input) {
        if (input == null || input.length() > 160) return null;
        Matcher match = VERSION_PREFIX.matcher(input.trim());
        return match.matches() ? match.group(2) : null;
    }

    static int compareVersions(String left, String right) {
        String a = versionFromTag(left);
        String b = versionFromTag(right);
        if (a == null) return b == null ? 0 : -1;
        if (b == null) return 1;
        String[] leftParts = a.split("\\.");
        String[] rightParts = b.split("\\.");
        for (int i = 0; i < Math.max(leftParts.length, rightParts.length); i++) {
            BigInteger first = i < leftParts.length ? new BigInteger(leftParts[i]) : BigInteger.ZERO;
            BigInteger second = i < rightParts.length ? new BigInteger(rightParts[i]) : BigInteger.ZERO;
            int comparison = first.compareTo(second);
            if (comparison != 0) return comparison;
        }
        return 0;
    }
}
