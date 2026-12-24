package com.limelight.cwt;

import com.limelight.nvstream.jni.MoonBridge;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.Locale;

/**
 * Text and daily files of the session metrics log. Free of Android APIs so it runs on the JVM.
 * Everything here is meant to be called from the {@link CwtMetricsLogger} background thread.
 */
final class CwtMetricsFormat {
    static final int MAX_DAILY_FILES = 7;

    private static final String DAILY_FILE_REGEX = "moonlight-\\d{8}\\.log";

    private CwtMetricsFormat() {}

    static String startLine(long wallTimeMs, String appName, int width, int height, int fps,
                            int bitrateKbps, int videoFormat, String decoderName, boolean hostAudio) {
        return prefix(wallTimeMs) + String.format(Locale.ROOT,
                "inicio: app=%s %dx%d@%d bitrate_obj=%dkbps codec=%s decoder=%s audio_pc=%b",
                singleLine(appName), width, height, fps, bitrateKbps, codecName(videoFormat),
                singleLine(decoderName), hostAudio);
    }

    static String summaryLine(long wallTimeMs, int targetFps, CwtMetricsSnapshot s) {
        return prefix(wallTimeMs) + String.format(Locale.ROOT,
                "resumen: fps_rx=%.1f fps_ren=%.1f fps_obj=%d perdidos=%d/%d (%.2f%%, ev=%d) ",
                perSecond(s.framesReceived, s.elapsedMs), perSecond(s.framesRendered, s.elapsedMs),
                targetFps, s.framesLost, s.totalFrames, lossPercent(s), s.lossEvents) + latencies(s);
    }

    static String endLine(long wallTimeMs, CwtMetricsSnapshot s) {
        return prefix(wallTimeMs) + String.format(Locale.ROOT,
                "fin: dur=%ds fps_rx=%.1f fps_ren=%.1f frames=%d perdidos=%d (%.2f%%, ev=%d) ",
                Math.max(0, s.elapsedMs) / 1000,
                perSecond(s.framesReceived, s.elapsedMs), perSecond(s.framesRendered, s.elapsedMs),
                s.framesReceived, s.framesLost, lossPercent(s), s.lossEvents) + latencies(s);
    }

    private static String prefix(long wallTimeMs) {
        return new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT).format(new Date(wallTimeMs)) +
                " INF Moonlight ";
    }

    private static String latencies(CwtMetricsSnapshot s) {
        // The native side returns -1 when there is no estimate (yet, or the peer is already gone)
        String rtt = s.rttInfo == -1 ? "rtt=n/a jitter=n/a" :
                "rtt=" + (int) (s.rttInfo >> 32) + "ms jitter=" + (int) s.rttInfo + "ms";

        // Host latencies are in tenths of a millisecond
        String host = s.hostLatencyFrames <= 0 ? "n/a" :
                String.format(Locale.ROOT, "%.1f/%.1f/%.1f",
                        s.minHostLatency / 10.0,
                        s.totalHostLatency / 10.0 / s.hostLatencyFrames,
                        s.maxHostLatency / 10.0);

        return String.format(Locale.ROOT, "%s host_ms=%s dec_ms=%.1f total_ms=%.1f",
                rtt, host, ratio(s.decoderTimeMs, s.framesReceived), ratio(s.totalTimeMs, s.framesReceived));
    }

    private static double ratio(double value, long count) {
        return count > 0 ? value / count : 0;
    }

    private static double perSecond(int frames, long elapsedMs) {
        return ratio(frames * 1000.0, elapsedMs);
    }

    private static double lossPercent(CwtMetricsSnapshot s) {
        return ratio(s.framesLost * 100.0, s.totalFrames);
    }

    private static String codecName(int videoFormat) {
        if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H264) != 0) {
            return "h264";
        }
        if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H265) != 0) {
            return "hevc";
        }
        if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_AV1) != 0) {
            return "av1";
        }
        return "n/a";
    }

    private static String singleLine(String text) {
        return text == null || text.isEmpty() ? "n/a" : text.replaceAll("\\p{Cntrl}", " ");
    }

    static File dailyFile(File directory, long wallTimeMs) {
        return new File(directory, "moonlight-" +
                new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date(wallTimeMs)) + ".log");
    }

    static void append(File file, String line) throws IOException {
        try (OutputStream out = new FileOutputStream(file, true)) {
            out.write((line + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    /** Deletes all but the newest {@link #MAX_DAILY_FILES} daily logs. Other files are left alone. */
    static void prune(File directory) {
        File[] logs = directory.listFiles((dir, name) -> name.matches(DAILY_FILE_REGEX));
        if (logs == null) {
            return;
        }
        Arrays.sort(logs); // The date in the name makes this chronological
        for (int i = 0; i < logs.length - MAX_DAILY_FILES; i++) {
            logs[i].delete();
        }
    }
}
