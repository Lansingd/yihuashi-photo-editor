package com.yihuashi.pic;

import android.app.DownloadManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;

final class UpdateDownload {
    static final String APK_TYPE = "application/vnd.android.package-archive";

    static final class State {
        final int status, percent;

        State(int status, int percent) {
            this.status = status;
            this.percent = percent;
        }
    }

    private final Context context;
    private final DownloadManager manager;
    private final SharedPreferences preferences;
    final long id;
    final String tag;
    private final String digest;
    private final long size;

    private UpdateDownload(Context context, long id, String tag, String digest, long size) {
        this.context = context.getApplicationContext();
        manager = this.context.getSystemService(DownloadManager.class);
        preferences = this.context.getSharedPreferences("update_download", Context.MODE_PRIVATE);
        this.id = id;
        this.tag = tag;
        this.digest = digest;
        this.size = size;
    }

    static UpdateDownload restore(Context context) {
        SharedPreferences preferences = context.getSharedPreferences("update_download", Context.MODE_PRIVATE);
        long id = preferences.getLong("id", -1);
        return id < 0 ? null : new UpdateDownload(context, id, preferences.getString("tag", ""),
                preferences.getString("digest", ""), preferences.getLong("size", 0));
    }

    static UpdateDownload start(Context context, ReleaseUpdate release) {
        DownloadManager manager = context.getSystemService(DownloadManager.class);
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(release.downloadUrl))
                .setTitle("一画室修图 " + release.tag)
                .setDescription("正在下载应用更新")
                .setMimeType(APK_TYPE)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalFilesDir(context, Environment.DIRECTORY_DOWNLOADS, fileName(release.tag));
        long id = manager.enqueue(request);
        UpdateDownload download = new UpdateDownload(context, id, release.tag, release.sha256, release.size);
        download.preferences.edit().putLong("id", id).putString("tag", release.tag)
                .putString("digest", release.sha256).putLong("size", release.size).putBoolean("auto", true).apply();
        return download;
    }

    boolean installAutomatically() { return preferences.getBoolean("auto", false); }

    void enableAutomaticInstall() { preferences.edit().putBoolean("auto", true).apply(); }

    void pauseAutomaticInstall() { preferences.edit().putBoolean("auto", false).apply(); }

    State state() {
        try (Cursor cursor = manager.query(new DownloadManager.Query().setFilterById(id))) {
            if (cursor != null && cursor.moveToFirst()) {
                int status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                long bytes = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR));
                return new State(status, (int) Math.max(0, Math.min(100, bytes * 100.0 / size)));
            }
        }
        return new State(DownloadManager.STATUS_FAILED, 0);
    }

    void remove() {
        manager.remove(id);
        preferences.edit().clear().apply();
    }

    Uri verifiedApk(PackageInfo installed) {
        try {
            File folder = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (folder == null) return null;
            File apk = new File(folder, fileName(tag));
            if (apk.length() != size || !digest.isEmpty() && !digest.equals(sha256(apk))) return null;
            PackageInfo candidate = context.getPackageManager().getPackageArchiveInfo(apk.getPath(),
                    PackageManager.GET_SIGNING_CERTIFICATES);
            if (candidate == null || !installed.packageName.equals(candidate.packageName)
                    || candidate.getLongVersionCode() <= installed.getLongVersionCode()
                    || !tag.replaceFirst("^v", "").equals(candidate.versionName)
                    || candidate.signingInfo == null || installed.signingInfo == null
                    || !Arrays.equals(candidate.signingInfo.getApkContentsSigners(),
                            installed.signingInfo.getApkContentsSigners())) return null;
            return manager.getUriForDownloadedFile(id);
        } catch (IOException | NoSuchAlgorithmException | RuntimeException failure) {
            return null;
        }
    }

    private static String fileName(String tag) { return "studio-update-" + tag + ".apk"; }

    private static String sha256(File file) throws IOException, NoSuchAlgorithmException {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        try (FileInputStream input = new FileInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) hash.update(buffer, 0, count);
        }
        StringBuilder hex = new StringBuilder(64);
        for (byte value : hash.digest()) {
            hex.append(Character.forDigit((value & 0xff) >>> 4, 16));
            hex.append(Character.forDigit(value & 0x0f, 16));
        }
        return hex.toString();
    }
}
