package com.limelight.cwt;

import android.annotation.TargetApi;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Process;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;

import com.limelight.LimeLog;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Writes a few lines of metrics per streaming session: start, one summary per minute and end.
 *
 * Public methods are thread-safe and only enqueue: formatting and I/O happen on a single thread
 * with background priority. If that thread ever falls behind, lines are dropped instead of waiting.
 * Nothing is sent over the network until the session finishes.
 */
public final class CwtMetricsLogger {
    private static final int QUEUE_LIMIT = 32;
    // 4 hours. As JSON it stays below the 64 KB that the PC accepts.
    static final int MAX_SESSION_LINES = 240;

    /** The Android side, replaced by the unit tests. */
    interface Platform {
        void onThreadStart();
        /** May be null if the storage is unavailable. */
        File getLogDirectory();
        void export(File log) throws IOException;
        /** Does nothing if there's no linked PC. */
        void uploadToPc(String text) throws IOException;
    }

    private interface Task {
        void run() throws IOException;
    }

    private final Platform platform;
    private final String appName;
    private final int bitrateKbps;
    private final boolean hostAudio;

    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean finished = new AtomicBoolean();
    private final ThreadPoolExecutor executor;

    // Only touched on the background thread
    private final Set<File> sessionFiles = new LinkedHashSet<>();
    private final List<String> sessionLines = new ArrayList<>();
    private int targetFps;

    public CwtMetricsLogger(Context context, String appName, int bitrateKbps, boolean hostAudio) {
        this(new AndroidPlatform(context.getApplicationContext()), appName, bitrateKbps, hostAudio);
    }

    CwtMetricsLogger(Platform platform, String appName, int bitrateKbps, boolean hostAudio) {
        this.platform = platform;
        this.appName = appName;
        this.bitrateKbps = bitrateKbps;
        this.hostAudio = hostAudio;

        // The thread is not created until the first task arrives
        this.executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
                new LinkedBlockingQueue<>(QUEUE_LIMIT),
                task -> new Thread(() -> {
                    platform.onThreadStart();
                    task.run();
                }, "CwtMetrics"),
                new ThreadPoolExecutor.DiscardPolicy());
    }

    public void logStart(int videoFormat, int width, int height, int fps, String decoderName) {
        if (finished.get() || !started.compareAndSet(false, true)) {
            return;
        }
        long now = System.currentTimeMillis();
        enqueue(() -> {
            targetFps = fps;
            write(now, CwtMetricsFormat.startLine(now, appName, width, height, fps, bitrateKbps,
                    videoFormat, decoderName, hostAudio));
            prune();
        });
    }

    /** The snapshot must not be modified after this call. */
    public void logSummary(CwtMetricsSnapshot stats) {
        if (!started.get() || finished.get()) {
            return;
        }
        long now = System.currentTimeMillis();
        enqueue(() -> write(now, CwtMetricsFormat.summaryLine(now, targetFps, stats)));
    }

    /** Call once streaming is torn down. Only the first call of a started session has any effect. */
    public void finishSession(CwtMetricsSnapshot stats) {
        if (!started.get() || !finished.compareAndSet(false, true)) {
            return;
        }
        long now = System.currentTimeMillis();
        enqueue(() -> {
            write(now, CwtMetricsFormat.endLine(now, stats));
            prune();
        });
        enqueue(() -> {
            for (File file : sessionFiles) {
                platform.export(file);
            }
        });
        // A separate task, so that it and the export can't make each other fail
        enqueue(() -> {
            if (!sessionLines.isEmpty()) {
                platform.uploadToPc(String.join("\n", sessionLines));
            }
        });
        // Lets the queued tasks run and then ends the thread. Doesn't wait for it.
        executor.shutdown();
    }

    // For tests
    boolean awaitTermination(long timeoutMs) throws InterruptedException {
        return executor.awaitTermination(timeoutMs, TimeUnit.MILLISECONDS);
    }

    private void enqueue(Task task) {
        executor.execute(() -> {
            try {
                task.run();
            } catch (IOException | RuntimeException e) {
                // Metrics must never disturb the app
                LimeLog.warning("CWT metrics: " + e);
            }
        });
    }

    private void write(long wallTimeMs, String line) throws IOException {
        if (sessionLines.size() >= MAX_SESSION_LINES) {
            sessionLines.remove(1); // Keep the start line and the newest ones
        }
        sessionLines.add(line);

        File directory = platform.getLogDirectory();
        if (directory == null) {
            throw new IOException("Log directory unavailable");
        }
        File file = CwtMetricsFormat.dailyFile(directory, wallTimeMs);
        CwtMetricsFormat.append(file, line);
        sessionFiles.add(file); // Two files if the session goes past midnight
    }

    private void prune() {
        File directory = platform.getLogDirectory();
        if (directory != null) {
            CwtMetricsFormat.prune(directory);
        }
    }

    private static final class AndroidPlatform implements Platform {
        private static final String DOWNLOADS_PATH = Environment.DIRECTORY_DOWNLOADS + "/MoonlightCWT/";

        private final Context context;

        AndroidPlatform(Context context) {
            this.context = context;
        }

        @Override
        public void onThreadStart() {
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND);
        }

        @Override
        public File getLogDirectory() {
            return context.getExternalFilesDir("logs");
        }

        @Override
        public void export(File log) throws IOException {
            // Older versions would need a storage permission
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                exportToDownloads(log);
            }
        }

        @Override
        public void uploadToPc(String text) throws IOException {
            CwtLinkClient client = new CwtLinkStore(context).createClient();
            if (client == null) {
                return;
            }
            try {
                if (!client.uploadMoonlightLog(text)) {
                    throw new IOException("The PC did not accept the session log");
                }
            } finally {
                client.close();
            }
        }

        @TargetApi(Build.VERSION_CODES.Q)
        private void exportToDownloads(File log) throws IOException {
            ContentResolver resolver = context.getContentResolver();
            Uri uri = findInDownloads(resolver, log.getName());
            if (uri == null) {
                // MediaStore appends another extension if the type doesn't match the name
                String mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension("log");
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, log.getName());
                values.put(MediaStore.Downloads.MIME_TYPE,
                        mimeType != null ? mimeType : "application/octet-stream");
                values.put(MediaStore.Downloads.RELATIVE_PATH, DOWNLOADS_PATH);
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    throw new IOException("MediaStore rejected " + log.getName());
                }
            }

            try (InputStream in = new FileInputStream(log);
                 OutputStream out = resolver.openOutputStream(uri, "wt")) {
                if (out == null) {
                    throw new IOException("MediaStore could not open " + uri);
                }
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
        }

        @TargetApi(Build.VERSION_CODES.Q)
        private static Uri findInDownloads(ContentResolver resolver, String name) {
            try (Cursor cursor = resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    new String[] { MediaStore.Downloads._ID },
                    MediaStore.Downloads.DISPLAY_NAME + "=? AND " + MediaStore.Downloads.RELATIVE_PATH + "=?",
                    new String[] { name, DOWNLOADS_PATH }, null)) {
                return cursor != null && cursor.moveToFirst() ?
                        ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(0)) :
                        null;
            }
        }
    }
}
