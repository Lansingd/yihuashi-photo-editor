package com.yihuashi.pic;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

final class ReleaseUpdate {
    private static final String PROJECT = "Lansingd/yihuashi-photo-editor";
    private static final String API = "https://api.github.com/repos/" + PROJECT + "/releases/latest";
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    final String tag;

    private ReleaseUpdate(String tag) {
        this.tag = tag;
    }

    String releaseUrl() {
        return "https://github.com/" + PROJECT + "/releases/tag/" + tag;
    }

    static ReleaseUpdate check(String current) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(API).openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(4000);
            connection.setReadTimeout(4000);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            connection.setRequestProperty("User-Agent", "YihuashiPhotoEditor");
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) return null;
            try (InputStream stream = connection.getInputStream();
                    ByteArrayOutputStream body = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int count;
                while ((count = stream.read(buffer)) != -1) {
                    if (body.size() + count > MAX_RESPONSE_BYTES) return null;
                    body.write(buffer, 0, count);
                }
                return fromResponse(new String(body.toByteArray(), StandardCharsets.UTF_8), current);
            }
        } catch (IOException | JSONException failure) {
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    static ReleaseUpdate fromResponse(String json, String current) throws JSONException {
        JSONObject release = new JSONObject(json);
        String tag = release.optString("tag_name");
        if (release.optBoolean("draft") || release.optBoolean("prerelease") || !newer(tag, current)) return null;
        JSONArray assets = release.optJSONArray("assets");
        if (assets == null) return null;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset != null && "uploaded".equals(asset.optString("state"))
                    && asset.optString("name").toLowerCase(Locale.ROOT).endsWith(".apk")) {
                return new ReleaseUpdate(tag);
            }
        }
        return null;
    }

    private static boolean newer(String tag, String current) {
        String format = "v?[0-9]{1,9}\\.[0-9]{1,9}\\.[0-9]{1,9}";
        if (!tag.matches(format) || !current.matches(format)) return false;
        String[] published = tag.replaceFirst("^v", "").split("\\.");
        String[] installed = current.replaceFirst("^v", "").split("\\.");
        for (int i = 0; i < installed.length; i++) {
            int order = Integer.compare(Integer.parseInt(published[i]), Integer.parseInt(installed[i]));
            if (order != 0) return order > 0;
        }
        return false;
    }
}
