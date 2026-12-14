package com.yihuashi.pic;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Process;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;

final class StudioDiagnostics {
    private static final int FILE_LIMIT = 64 * 1024;
    private static final int ENTRY_LIMIT = 8 * 1024;
    private static final Object LOCK = new Object();
    private static File current, previous;
    private static volatile String stage = "app-start";

    private StudioDiagnostics() {}

    static void start(Context context) {
        try {
            File directory = context.getNoBackupFilesDir();
            current = new File(directory, "studio-diagnostics.log");
            previous = new File(directory, "studio-diagnostics.previous.log");
            Thread.UncaughtExceptionHandler androidHandler = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
                try {
                    failure("uncaught (" + (thread == android.os.Looper.getMainLooper().getThread()
                            ? "main" : "background") + ")", error);
                } finally {
                    if (androidHandler != null) androidHandler.uncaughtException(thread, error);
                    else Process.killProcess(Process.myPid());
                }
            });
        } catch (RuntimeException ignored) {
            // Diagnostics are optional if private storage is unavailable.
        }
    }

    // Callers use fixed action labels and numeric measurements only.
    static void step(String action) {
        stage = action;
        append(action);
    }

    static void failure(String operation, Throwable error) {
        try {
            Runtime memory = Runtime.getRuntime();
            StringBuilder entry = new StringBuilder(operation).append(" stage=").append(stage)
                    .append(" heapMiB=").append((memory.totalMemory() - memory.freeMemory()) / (1024 * 1024))
                    .append('/').append(memory.maxMemory() / (1024 * 1024));
            // Exception messages can include filenames or content-provider URIs.
            for (int cause = 0; cause < 3 && error != null; cause++, error = error.getCause()) {
                entry.append("\n  ").append(error.getClass().getName());
                StackTraceElement[] frames = error.getStackTrace();
                for (int i = 0; i < Math.min(16, frames.length) && entry.length() < ENTRY_LIMIT - 256; i++) {
                    entry.append("\n    at ").append(frames[i]);
                }
            }
            append(entry.toString());
        } catch (RuntimeException | OutOfMemoryError ignored) {
            // Preserve the original exception and Android's handling.
        }
    }

    static void recordSystemExits(Context context) {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            ActivityManager manager = context.getSystemService(ActivityManager.class);
            if (manager == null) return;
            SharedPreferences state = context.getSharedPreferences("studio_diagnostics", Context.MODE_PRIVATE);
            long seen = state.getLong("last_exit", 0);
            long latest = seen;
            List<ApplicationExitInfo> exits = manager.getHistoricalProcessExitReasons(context.getPackageName(), 0, 12);
            // Android returns the latest exits first. Append in chronological order.
            for (int i = exits.size() - 1; i >= 0; i--) {
                ApplicationExitInfo exit = exits.get(i);
                long time = exit.getTimestamp();
                if (time <= seen) continue;
                latest = Math.max(time, latest);
                String reason;
                switch (exit.getReason()) {
                    case ApplicationExitInfo.REASON_CRASH: reason = "java-crash"; break;
                    case ApplicationExitInfo.REASON_CRASH_NATIVE: reason = "native-crash"; break;
                    case ApplicationExitInfo.REASON_ANR: reason = "app-not-responding"; break;
                    case ApplicationExitInfo.REASON_LOW_MEMORY: reason = "low-memory"; break;
                    default: continue;
                }
                // System descriptions and trace files may include sensitive text.
                append("android-exit " + reason + " at=" + Instant.ofEpochMilli(time)
                        + " status=" + exit.getStatus() + " rssKiB=" + exit.getRss());
            }
            if (latest > seen) state.edit().putLong("last_exit", latest).apply();
        } catch (RuntimeException | OutOfMemoryError ignored) {
            // Some devices cannot provide exit history.
        }
    }

    static String report() throws IOException {
        synchronized (LOCK) {
            if (current == null) return "";
            StringBuilder text = new StringBuilder();
            for (File file : new File[]{previous, current}) {
                if (file.isFile() && file.length() <= FILE_LIMIT) {
                    text.append(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                }
            }
            return text.toString();
        }
    }

    private static void append(String entry) {
        try {
            if (current == null) return;
            byte[] bytes = (Instant.now() + " " + entry + "\n").getBytes(StandardCharsets.UTF_8);
            if (bytes.length > ENTRY_LIMIT) return;
            synchronized (LOCK) {
                if (current.length() + bytes.length > FILE_LIMIT) {
                    Files.move(current.toPath(), previous.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                try (FileOutputStream stream = new FileOutputStream(current, true)) {
                    stream.write(bytes);
                }
            }
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            // A full or unavailable disk must not interrupt editing.
        }
    }
}
