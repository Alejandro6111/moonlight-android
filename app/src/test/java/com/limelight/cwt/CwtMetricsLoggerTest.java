package com.limelight.cwt;

import com.limelight.cwt.CwtPairUriAndClientTest.FakePc;
import com.limelight.nvstream.jni.MoonBridge;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class CwtMetricsLoggerTest {
    // 2026-12-24 09:05:07.042 in the local time zone, as the log uses local time
    private static final long TIME = new GregorianCalendar(2026, 11, 24, 9, 5, 7).getTimeInMillis() + 42;

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final List<File> exported = new CopyOnWriteArrayList<>();
    private final List<String> threads = new CopyOnWriteArrayList<>();
    private final List<String> uploaded = new CopyOnWriteArrayList<>();
    private IOException exportError;
    private IOException uploadError;
    private File directory;

    @Before
    public void setUp() throws IOException {
        directory = folder.newFolder("logs");
    }

    private CwtMetricsLogger newLogger(CountDownLatch gate) {
        return new CwtMetricsLogger(new CwtMetricsLogger.Platform() {
            @Override
            public void onThreadStart() {
                threads.add(Thread.currentThread().getName());
                try {
                    gate.await();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }

            @Override
            public File getLogDirectory() {
                return directory;
            }

            @Override
            public void export(File log) throws IOException {
                exported.add(log);
                if (exportError != null) {
                    throw exportError;
                }
            }

            @Override
            public void uploadToPc(String text) throws IOException {
                uploaded.add(text);
                if (uploadError != null) {
                    throw uploadError;
                }
            }
        }, "Desktop", 60000, false);
    }

    private static CwtMetricsSnapshot stats() {
        CwtMetricsSnapshot s = new CwtMetricsSnapshot();
        s.elapsedMs = 60000;
        s.totalFrames = 7200;
        s.framesReceived = 7182;
        s.framesRendered = 7170;
        s.framesLost = 18;
        s.lossEvents = 3;
        s.decoderTimeMs = 7182 * 4;
        s.totalTimeMs = 7182 * 9;
        s.minHostLatency = 12;
        s.maxHostLatency = 105;
        s.totalHostLatency = 7182 * 34;
        s.hostLatencyFrames = 7182;
        s.rttInfo = (5L << 32) | 2;
        return s;
    }

    private static List<String> read(File file) throws IOException {
        return Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
    }

    @Test
    public void startLine() {
        assertEquals("09:05:07.042 INF Moonlight inicio: app=Desktop 2400x1080@120 bitrate_obj=60000kbps " +
                        "codec=hevc decoder=c2.mtk.hevc.decoder audio_pc=false",
                CwtMetricsFormat.startLine(TIME, "Desktop", 2400, 1080, 120, 60000,
                        MoonBridge.VIDEO_FORMAT_H265, "c2.mtk.hevc.decoder", false));
        assertTrue(CwtMetricsFormat.startLine(TIME, "a\r\nb", 1, 1, 1, 1,
                MoonBridge.VIDEO_FORMAT_H264, "d", true).endsWith("app=a  b 1x1@1 bitrate_obj=1kbps codec=h264 decoder=d audio_pc=true"));
        assertTrue(CwtMetricsFormat.startLine(TIME, null, 1, 1, 1, 1,
                MoonBridge.VIDEO_FORMAT_AV1_MAIN8, "d", true).contains("app=n/a 1x1@1 bitrate_obj=1kbps codec=av1 "));
    }

    @Test
    public void summaryAndEndLinesWithLoss() {
        // A decimal comma in the device's language must not reach the log
        Locale previous = Locale.getDefault();
        Locale.setDefault(new Locale("es", "ES"));
        try {
            assertEquals("09:05:07.042 INF Moonlight resumen: fps_rx=119.7 fps_ren=119.5 fps_obj=120 " +
                            "perdidos=18/7200 (0.25%, ev=3) rtt=5ms jitter=2ms host_ms=1.2/3.4/10.5 dec_ms=4.0 total_ms=9.0",
                    CwtMetricsFormat.summaryLine(TIME, 120, stats()));
            assertEquals("09:05:07.042 INF Moonlight fin: dur=60s fps_rx=119.7 fps_ren=119.5 frames=7182 " +
                            "perdidos=18 (0.25%, ev=3) rtt=5ms jitter=2ms host_ms=1.2/3.4/10.5 dec_ms=4.0 total_ms=9.0",
                    CwtMetricsFormat.endLine(TIME, stats()));
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    public void emptyStatsHaveNoNanOrInfinity() {
        CwtMetricsSnapshot s = new CwtMetricsSnapshot();
        s.rttInfo = -1;
        assertEquals("09:05:07.042 INF Moonlight resumen: fps_rx=0.0 fps_ren=0.0 fps_obj=60 " +
                        "perdidos=0/0 (0.00%, ev=0) rtt=n/a jitter=n/a host_ms=n/a dec_ms=0.0 total_ms=0.0",
                CwtMetricsFormat.summaryLine(TIME, 60, s));
        assertEquals("09:05:07.042 INF Moonlight fin: dur=0s fps_rx=0.0 fps_ren=0.0 frames=0 " +
                        "perdidos=0 (0.00%, ev=0) rtt=n/a jitter=n/a host_ms=n/a dec_ms=0.0 total_ms=0.0",
                CwtMetricsFormat.endLine(TIME, s));
    }

    @Test
    public void appendsToDailyFileAndKeepsNewestSeven() throws IOException {
        for (int day = 1; day <= 9; day++) {
            CwtMetricsFormat.append(CwtMetricsFormat.dailyFile(directory,
                    new GregorianCalendar(2026, 11, day).getTimeInMillis()), "x");
        }
        File other = new File(directory, "notes.log");
        assertTrue(other.createNewFile());
        File last = new File(directory, "moonlight-20261209.log");
        CwtMetricsFormat.append(last, "ñ");

        CwtMetricsFormat.prune(directory);

        String[] names = directory.list();
        Arrays.sort(names);
        assertEquals(Arrays.asList("moonlight-20261203.log", "moonlight-20261204.log", "moonlight-20261205.log",
                "moonlight-20261206.log", "moonlight-20261207.log", "moonlight-20261208.log",
                "moonlight-20261209.log", "notes.log"), Arrays.asList(names));
        assertEquals(Arrays.asList("x", "ñ"), read(last));
    }

    @Test(timeout = 10000)
    public void sessionIsWrittenOnceInBackgroundWithoutBlockingCallers() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        CwtMetricsLogger logger = newLogger(gate);

        // The background thread is stuck until the gate opens, so these would hang if they waited
        logger.logStart(MoonBridge.VIDEO_FORMAT_H264, 1920, 1080, 60, "decoder");
        logger.logSummary(stats());
        logger.finishSession(stats());
        logger.finishSession(stats());
        logger.logSummary(stats());
        logger.logStart(MoonBridge.VIDEO_FORMAT_H264, 1920, 1080, 60, "decoder");
        assertEquals(0, directory.list().length);

        gate.countDown();
        assertTrue(logger.awaitTermination(5000));

        File[] files = directory.listFiles();
        Arrays.sort(files); // Two if the test runs at midnight
        StringBuilder text = new StringBuilder();
        for (File file : files) {
            for (String line : read(file)) {
                text.append(line.replaceAll("^\\S+ INF Moonlight (\\w+):.*", "$1")).append(' ');
            }
        }
        assertEquals("inicio resumen fin ", text.toString());
        assertEquals(Arrays.asList(files), exported);
        assertEquals(Collections.singletonList("CwtMetrics"), threads);
    }

    @Test(timeout = 10000)
    public void aFullQueueDropsLinesInsteadOfBlocking() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        CwtMetricsLogger logger = newLogger(gate);
        logger.logStart(MoonBridge.VIDEO_FORMAT_H264, 1920, 1080, 60, "decoder");
        for (int i = 0; i < 1000; i++) {
            logger.logSummary(stats());
        }
        gate.countDown();
        logger.finishSession(stats());
        assertTrue(logger.awaitTermination(5000));
    }

    @Test(timeout = 10000)
    public void unavailableStorageIsHarmless() throws Exception {
        directory = null;
        CwtMetricsLogger logger = newLogger(new CountDownLatch(0));
        logger.logStart(MoonBridge.VIDEO_FORMAT_H264, 1920, 1080, 60, "decoder");
        logger.finishSession(stats());
        assertTrue(logger.awaitTermination(5000));
        assertTrue(exported.isEmpty());
    }

    // ---- Upload to the PC ----

    private static String kinds(String text) {
        return text.replaceAll("(?m)^\\S+ INF Moonlight (\\w+):.*$", "$1");
    }

    private void waitForLines(int count) throws Exception {
        while (true) {
            int lines = 0;
            for (File file : directory.listFiles()) {
                lines += read(file).size();
            }
            if (lines >= count) {
                return;
            }
            Thread.sleep(5);
        }
    }

    @Test(timeout = 10000)
    public void uploadsTheWholeSessionOnceAndOnlyWhenFinished() throws Exception {
        CwtMetricsLogger logger = newLogger(new CountDownLatch(0));
        logger.logStart(MoonBridge.VIDEO_FORMAT_H264, 1920, 1080, 60, "decoder");
        logger.logSummary(stats());
        logger.logSummary(stats());
        waitForLines(3);
        // Nothing may be queued behind the last line either
        assertFalse(logger.awaitTermination(200));
        assertTrue(uploaded.isEmpty());

        logger.finishSession(stats());
        logger.finishSession(stats());
        assertTrue(logger.awaitTermination(5000));
        assertEquals(1, uploaded.size());
        assertEquals("inicio\nresumen\nresumen\nfin", kinds(uploaded.get(0)));

        // The PC gets exactly what was written locally
        File[] files = directory.listFiles();
        Arrays.sort(files);
        List<String> local = new ArrayList<>();
        for (File file : files) {
            local.addAll(read(file));
        }
        assertEquals(String.join("\n", local), uploaded.get(0));
    }

    @Test(timeout = 10000)
    public void uploadAndExportFailIndependently() throws Exception {
        uploadError = new IOException("PC unreachable");
        CwtMetricsLogger logger = newLogger(new CountDownLatch(0));
        logger.logStart(MoonBridge.VIDEO_FORMAT_H264, 1920, 1080, 60, "decoder");
        logger.finishSession(stats());
        assertTrue(logger.awaitTermination(5000));
        assertEquals(1, uploaded.size()); // No retries
        assertEquals(new HashSet<>(Arrays.asList(directory.listFiles())), new HashSet<>(exported));
        assertFalse(exported.isEmpty());

        uploaded.clear();
        uploadError = null;
        exportError = new IOException("MediaStore rejected it");
        logger = newLogger(new CountDownLatch(0));
        logger.logStart(MoonBridge.VIDEO_FORMAT_H264, 1920, 1080, 60, "decoder");
        logger.finishSession(stats());
        assertTrue(logger.awaitTermination(5000));
        assertEquals(1, uploaded.size());
        assertEquals("inicio\nfin", kinds(uploaded.get(0)));
    }

    @Test(timeout = 60000)
    public void longSessionsKeepTheStartAndTheNewestLines() throws Exception {
        CwtMetricsLogger logger = newLogger(new CountDownLatch(0));
        logger.logStart(MoonBridge.VIDEO_FORMAT_H264, 1920, 1080, 60, "decoder");
        int summaries = CwtMetricsLogger.MAX_SESSION_LINES + 10;
        for (int i = 1; i <= summaries; i++) {
            CwtMetricsSnapshot s = stats();
            s.lossEvents = i;
            logger.logSummary(s);
            if (i % 20 == 0) {
                waitForLines(i + 1); // Don't overflow the queue
            }
        }
        waitForLines(summaries + 1);
        logger.finishSession(stats());
        assertTrue(logger.awaitTermination(5000));

        String[] lines = uploaded.get(0).split("\n");
        assertEquals(CwtMetricsLogger.MAX_SESSION_LINES, lines.length);
        assertEquals("inicio", kinds(lines[0]));
        assertTrue(lines[1], lines[1].contains("ev=13)"));
        assertTrue(lines[lines.length - 2].contains("ev=" + summaries + ")"));
        assertEquals("fin", kinds(lines[lines.length - 1]));
        assertTrue(CwtLinkClient.moonlightLogJson(uploaded.get(0)).getBytes(StandardCharsets.UTF_8).length < 64 * 1024);
    }

    @Test
    public void logJsonEscapesNewlinesAndQuotes() {
        String text = "app=\"Pokémon\" C:\\x\nfin";
        String json = CwtLinkClient.moonlightLogJson(text);
        assertEquals("{\"text\":\"app=\\\"Pokémon\\\" C:\\\\x\\u000afin\"}", json);
        assertEquals(text, CwtJson.getString(CwtJson.parseObject(json), "text"));
    }

    @Test(timeout = 20000)
    public void uploadsTheLogOverTls() throws Exception {
        CwtLinkClient client;
        try (FakePc pc = new FakePc()) {
            client = pc.createClient(pc.fingerprint);

            pc.respond(200, "{\"ok\":true}");
            assertTrue(client.uploadMoonlightLog("inicio \"ñ\"\nfin"));
            String request = pc.requests.get(0);
            assertTrue(request, request.startsWith("POST /v1/moonlight/log HTTP/1.1\r\n"));
            CwtPairUriAndClientTest.assertHeader(request, "X-CWT-Contract: 1");
            CwtPairUriAndClientTest.assertHeader(request, "Authorization: Bearer device.cred");
            CwtPairUriAndClientTest.assertHeader(request, "Content-Type: application/json; charset=utf-8");
            assertEquals("{\"text\":\"inicio \\\"ñ\\\"\\u000afin\"}",
                    request.substring(request.indexOf("\r\n\r\n") + 4));

            // A PC without this route, and one that doesn't even answer with JSON
            pc.respond(404, "{\"error\":{\"code\":\"not_found\",\"message\":\"\"}}");
            assertFalse(client.uploadMoonlightLog("x"));
            pc.respond(500, "<html>");
            assertFalse(client.uploadMoonlightLog("x"));
            assertEquals(3, pc.requests.size());
        }
        // The PC is off
        assertThrows(IOException.class, () -> client.uploadMoonlightLog("x"));
        client.close();
    }

    @Test
    public void finishingASessionThatNeverStartedDoesNothing() {
        newLogger(new CountDownLatch(0)).finishSession(stats());
        assertTrue(uploaded.isEmpty());
        assertEquals(0, directory.list().length);
        assertFalse(threads.contains("CwtMetrics"));
    }
}
