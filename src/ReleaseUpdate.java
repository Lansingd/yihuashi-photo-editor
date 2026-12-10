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

final class ReleaseUpdate {
    private static final String PROJECT = "Lansingd/yihuashi-photo-editor";
    private static final String API = "https://api.github.com/repos/" + PROJECT + "/releases/latest";
    private static final int MAX_RESPONSE_BYTES = 512 * 1024;
    final String tag;
    final String downloadUrl, sha256;
    final long size;

    private ReleaseUpdate(String tag, String downloadUrl, String sha256, long size) {
        this.tag = tag;
        this.downloadUrl = downloadUrl;
        this.sha256 = sha256;
        this.size = size;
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
            if (asset == null || !"uploaded".equals(asset.optString("state"))) continue;
            String name = asset.optString("name");
            String url = "https://github.com/" + PROJECT + "/releases/download/" + tag + "/" + name;
            long size = asset.optLong("size");
            String digest = asset.optString("digest", "");
            if (!name.matches("(?i)[a-z0-9][a-z0-9._-]*\\.apk")
                    || !url.equals(asset.optString("browser_download_url")) || size <= 0
                    || !digest.isEmpty() && !digest.matches("sha256:[a-f0-9]{64}")) continue;
            return new ReleaseUpdate(tag, url, digest.isEmpty() ? "" : digest.substring(7), size);
        }
        return null;
    }

    static boolean newer(String tag, String current) {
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
