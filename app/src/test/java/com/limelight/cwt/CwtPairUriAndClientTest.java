package com.limelight.cwt;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.ArrayList;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class CwtPairUriAndClientTest {
    // Golden vector from docs/contrato-android/vectores/huella.json
    private static final String VECTOR_SPKI =
            "3059301306072a8648ce3d020106082a8648ce3d03010703420004167abdc5bd9b5e96287fc17aae68dab1b799899b9fa3316539148a9b2a3a26ba9b2f14b7d25d145b2db11c73925956c4ee02fcfd363e1b9d030bb5d2d3eacb6b";
    private static final String VECTOR_FINGERPRINT = "e5c17c665c3ea551cb392bea7af83824df2d3bc6e8de469e8d18a6aca4616dff";

    private static final String PC_ID = "6f1c2a34-0b1d-4c5e-8f90-123456789abc";
    private static final String SECRET = "AbCdEfGhIjKlMnOpQrStUv";
    private static final long NOW = 1764036000000L;
    private static final String VALID = "cwtlink://pair?v=1&pc=" + PC_ID +
            "&name=PC%20de%20Jos%C3%A9%20%26%20Ana&addr=192.168.0.10:47913&fp=" + VECTOR_FINGERPRINT +
            "&s=" + SECRET + "&exp=" + (NOW + 120000);

    // ---- Pairing code ----

    @Test
    public void parsesValidCode() throws Exception {
        CwtPairUri uri = CwtPairUri.parse("  " + VALID + "\n", NOW);
        assertEquals(PC_ID, uri.pcId);
        assertEquals("PC de José & Ana", uri.pcName);
        assertEquals("192.168.0.10", uri.host);
        assertEquals(47913, uri.port);
        assertEquals(VECTOR_FINGERPRINT, uri.spkiFingerprint);
        assertEquals(SECRET, uri.secret);
        assertEquals(NOW + 120000, uri.expiresMs);
    }

    @Test
    public void normalizesFingerprintCase() throws Exception {
        String code = VALID.replace(VECTOR_FINGERPRINT, VECTOR_FINGERPRINT.toUpperCase());
        assertEquals(VECTOR_FINGERPRINT, CwtPairUri.parse(code, NOW).spkiFingerprint);
    }

    @Test
    public void rejectsInvalidCodes() {
        assertInvalid(CwtPairUri.Error.NOT_A_PAIR_CODE, "");
        assertInvalid(CwtPairUri.Error.NOT_A_PAIR_CODE, "https://example.com/?v=1");
        assertInvalid(CwtPairUri.Error.NOT_A_PAIR_CODE, VALID.replace("PC%20", "PC%zz"));
        assertInvalid(CwtPairUri.Error.UNSUPPORTED_VERSION, VALID.replace("v=1", "v=2"));
        assertInvalid(CwtPairUri.Error.UNSUPPORTED_VERSION, "cwtlink://pair?");
        assertInvalid(CwtPairUri.Error.INVALID_PC, VALID.replace(PC_ID, "pc"));
        assertInvalid(CwtPairUri.Error.INVALID_FINGERPRINT, VALID.replace(VECTOR_FINGERPRINT, "abcd"));
        assertInvalid(CwtPairUri.Error.INVALID_SECRET, VALID.replace(SECRET, "short"));
        assertInvalid(CwtPairUri.Error.EXPIRED, VALID.replace("exp=" + (NOW + 120000), "exp=" + (NOW - 1)));

        for (String address : new String[] { "192.168.0.10", "192.168.0.10:0", "192.168.0.10:65536",
                "8.8.8.8:47913", "172.32.0.1:47913", "192.168.0.256:47913", "example.com:47913", ":47913", "" }) {
            assertInvalid(CwtPairUri.Error.INVALID_ADDRESS, VALID.replace("192.168.0.10:47913", address));
        }
    }

    private static void assertInvalid(CwtPairUri.Error error, String code) {
        assertEquals(error, assertThrows(CwtPairUri.InvalidCodeException.class,
                () -> CwtPairUri.parse(code, NOW)).error);
    }

    // ---- Wire format ----

    @Test
    public void fingerprintMatchesGoldenVector() {
        byte[] spki = new byte[VECTOR_SPKI.length() / 2];
        for (int i = 0; i < spki.length; i++) {
            spki[i] = (byte)Integer.parseInt(VECTOR_SPKI.substring(i * 2, i * 2 + 2), 16);
        }
        assertEquals(VECTOR_FINGERPRINT, CwtLinkClient.spkiFingerprint(spki));
    }

    @Test
    public void formatsCommands() {
        for (String kind : new String[] { "capture_game", "start_clip", "stop_clip", "close_game" }) {
            assertEquals("{\"id\":\"" + PC_ID + "\",\"kind\":\"" + kind + "\",\"game_id\":42,\"expires_ms\":" +
                    (NOW + 30000) + "}", CwtLinkClient.commandJson(PC_ID, kind, 42, NOW));
        }
    }

    @Test
    public void escapesPairRequest() {
        String json = CwtLinkClient.pairRequestJson(SECRET, PC_ID, "Mi \"móvil\"\\\n");
        assertTrue(json, json.contains("\"device_name\":\"Mi \\\"móvil\\\"\\\\\\u000a\""));
        assertEquals("Mi \"móvil\"\\\n", CwtJson.getString(CwtJson.parseObject(json), "device_name"));
        assertTrue(json, json.contains("\"platform\":\"android\",\"app_version\":\"moonlight-cwt\""));
    }

    @Test
    public void parsesLiveState() {
        CwtLinkClient.LiveState live = CwtLinkClient.parseLive(CwtJson.parseObject(
                "{\"state\":\"available\",\"app\":\"Hades\",\"game\":{\"id\":42,\"name\":\"Hades \\u00e9\"," +
                "\"started_ms\":1795575818825},\"recording_clip\":true,\"cpu_pct\":11.5,\"list\":[1,[],{}]}"));
        assertEquals(42, live.gameId);
        assertEquals("Hades é", live.gameName);
        assertTrue(live.recordingClip);

        live = CwtLinkClient.parseLive(CwtJson.parseObject("{ \"game\" : null, \"recording_clip\" : false }"));
        assertEquals(0, live.gameId);
        assertEquals("", live.gameName);
        assertFalse(live.recordingClip);
    }

    @Test
    public void parsesCommandResults() {
        CwtLinkClient.CommandResult result = CwtLinkClient.parseCommandResult(CwtJson.parseObject(
                "{\"id\":\"x\",\"kind\":\"start_clip\",\"state\":\"completed\",\"code\":\"already_recording\",\"message\":\"Ya graba\"}"));
        assertTrue(result.isCompleted());
        assertFalse(result.isError());
        assertEquals("already_recording", result.code);
        assertEquals("Ya graba", result.message);

        result = CwtLinkClient.parseCommandResult(CwtJson.parseObject(
                "{\"state\":\"rejected\",\"code\":\"game_mismatch\",\"message\":\"\"}"));
        assertTrue(result.isError());
        assertFalse(result.isCompleted());
    }

    @Test
    public void parsesErrors() {
        CwtLinkClient.CwtException error = CwtLinkClient.parseError(403,
                "{\"error\":{\"code\":\"forbidden\",\"message\":\"Sin permiso\"}}");
        assertEquals("forbidden", error.code);
        assertEquals("Sin permiso", error.getMessage());
        assertEquals("http_502", CwtLinkClient.parseError(502, "<html>").code);
    }

    @Test
    public void rejectsMalformedJson() {
        for (String json : new String[] { "", "[]", "{", "{\"a\"}", "{\"a\":}", "{\"a\":1,}", "{\"a\":1}x",
                "{\"a\":tru}", "{\"a\":1-2}", "{\"a\":\"\\q\"}", "{\"a\":\"\\u12g4\"}",
                "{\"a\":" + String.join("", Collections.nCopies(5000, "[")) }) {
            assertThrows(json, IllegalArgumentException.class, () -> CwtJson.parseObject(json));
        }
    }

    // ---- Requests over TLS ----

    @Test
    public void pairsAfterApproval() throws Exception {
        try (FakePc pc = new FakePc()) {
            pc.respond(202, "{\"request_id\":\"req-1\",\"pc_id\":\"" + PC_ID + "\",\"pc_name\":\"PC\"}");
            pc.respond(200, "{\"state\":\"pending\"}");
            pc.respond(200, "{\"state\":\"approved\",\"credential\":\"cred\",\"permissions\":[\"capture\"]}");

            assertEquals("cred", CwtLinkClient.pair(pc.pairUri(), PC_ID, "Redmi", new AtomicBoolean()));

            assertTrue(pc.requests.get(0).startsWith("POST /v1/pair HTTP/1.1\r\n"));
            assertHeader(pc.requests.get(0), "X-CWT-Contract: 1");
            assertFalse(pc.requests.get(0).contains("Authorization"));
            Map<String, Object> body = CwtJson.parseObject(
                    pc.requests.get(0).substring(pc.requests.get(0).indexOf("\r\n\r\n") + 4));
            assertEquals(SECRET, CwtJson.getString(body, "secret"));
            assertEquals(PC_ID, CwtJson.getString(body, "device_id"));

            assertEquals(3, pc.requests.size());
            assertTrue(pc.requests.get(1).startsWith("GET /v1/pair/req-1 HTTP/1.1\r\n"));
            assertHeader(pc.requests.get(1), "X-CWT-Pair-Secret: " + SECRET);
        }
    }

    @Test
    public void reportsRejectedAndExpiredPairing() throws Exception {
        try (FakePc pc = new FakePc()) {
            pc.respond(202, "{\"request_id\":\"req-1\"}");
            pc.respond(200, "{\"state\":\"rejected\"}");
            assertEquals(CwtLinkClient.ERROR_REJECTED, assertThrows(CwtLinkClient.CwtException.class,
                    () -> CwtLinkClient.pair(pc.pairUri(), PC_ID, "Redmi", new AtomicBoolean())).code);

            pc.respond(410, "{\"error\":{\"code\":\"pairing_expired\",\"message\":\"\"}}");
            assertEquals(CwtLinkClient.ERROR_EXPIRED, assertThrows(CwtLinkClient.CwtException.class,
                    () -> CwtLinkClient.pair(pc.pairUri(), PC_ID, "Redmi", new AtomicBoolean())).code);
        }
    }

    @Test
    public void cancelledPairingReturnsNothing() throws Exception {
        try (FakePc pc = new FakePc()) {
            pc.respond(202, "{\"request_id\":\"req-1\"}");
            assertNull(CwtLinkClient.pair(pc.pairUri(), PC_ID, "Redmi", new AtomicBoolean(true)));
        }
    }

    @Test
    public void sendsAuthenticatedRequests() throws Exception {
        try (FakePc pc = new FakePc()) {
            CwtLinkClient client = pc.createClient(pc.fingerprint);

            pc.respond(200, "{\"game\":{\"id\":7,\"name\":\"Celeste\"},\"recording_clip\":false}");
            assertEquals(7, client.fetchLive().gameId);
            assertTrue(pc.requests.get(0).startsWith("GET /v1/live HTTP/1.1\r\n"));
            assertHeader(pc.requests.get(0), "Authorization: Bearer device.cred");
            assertHeader(pc.requests.get(0), "X-CWT-Contract: 1");

            pc.respond(202, "{\"state\":\"completed\",\"code\":\"ok\",\"message\":\"Guardada\"}");
            assertTrue(client.sendCommand("capture_game", 7).isCompleted());
            assertTrue(pc.requests.get(1).startsWith("POST /v1/commands HTTP/1.1\r\n"));
            assertTrue(pc.requests.get(1).contains("\"kind\":\"capture_game\",\"game_id\":7"));

            pc.respond(401, "{\"error\":{\"code\":\"revoked\",\"message\":\"\"}}");
            CwtLinkClient.CommandResult result = client.sendCommand("close_game", 7);
            assertTrue(result.isError());
            assertEquals("revoked", result.code);
        }
    }

    @Test
    public void rejectsOtherKeysBeforeSendingAnything() throws Exception {
        try (FakePc pc = new FakePc()) {
            pc.respond(200, "{}");
            CwtLinkClient client = pc.createClient(VECTOR_FINGERPRINT);
            assertEquals(CwtLinkClient.ERROR_FINGERPRINT_MISMATCH,
                    assertThrows(CwtLinkClient.CwtException.class, client::fetchLive).code);
            assertEquals(CwtLinkClient.ERROR_FINGERPRINT_MISMATCH, client.sendCommand("close_game", 0).code);
            assertTrue(pc.requests.isEmpty());
        }
    }

    @Test
    public void unansweredCommandIsUnconfirmed() throws Exception {
        CwtLinkClient client;
        try (FakePc pc = new FakePc()) {
            client = pc.createClient(pc.fingerprint);
        }
        CwtLinkClient.CommandResult result = client.sendCommand("capture_game", 0);
        assertEquals("unconfirmed", result.state);
        assertEquals(CwtLinkClient.ERROR_NO_RESPONSE, result.code);
        assertFalse(result.isCompleted());
    }

    static void assertHeader(String request, String header) {
        assertTrue(request, request.contains("\r\n" + header + "\r\n"));
    }

    /** HTTPS server with a self-signed EC P-256 certificate, like the one in cwt-link.exe. */
    static final class FakePc implements AutoCloseable {
        final List<String> requests = Collections.synchronizedList(new ArrayList<>());
        final String fingerprint;
        private final Queue<byte[]> responses = new ArrayDeque<>();
        private final SSLServerSocket server;

        FakePc() throws Exception {
            char[] password = "cwt-test".toCharArray();
            KeyStore keyStore = KeyStore.getInstance("PKCS12");
            try (InputStream in = CwtPairUriAndClientTest.class.getResourceAsStream("/cwt_test_server.p12")) {
                keyStore.load(in, password);
            }
            fingerprint = CwtLinkClient.spkiFingerprint(keyStore.getCertificate("cwt").getPublicKey().getEncoded());

            KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagers.init(keyStore, password);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keyManagers.getKeyManagers(), null, null);
            server = (SSLServerSocket)context.getServerSocketFactory()
                    .createServerSocket(0, 10, InetAddress.getByName("127.0.0.1"));

            Thread thread = new Thread(this::serve);
            thread.setDaemon(true);
            thread.start();
        }

        CwtLinkClient createClient(String expectedFingerprint) {
            return new CwtLinkClient("127.0.0.1", server.getLocalPort(), expectedFingerprint, "device.cred");
        }

        CwtPairUri pairUri() {
            return new CwtPairUri(PC_ID, "PC", "127.0.0.1", server.getLocalPort(), fingerprint, SECRET, 0);
        }

        void respond(int code, String body) {
            respond(code, "application/json", body.getBytes(StandardCharsets.UTF_8));
        }

        void respond(int code, String contentType, byte[] body) {
            byte[] headers = ("HTTP/1.1 " + code + " X\r\nContent-Type: " + contentType + "\r\nConnection: close\r\n" +
                    "Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.UTF_8);
            byte[] response = Arrays.copyOf(headers, headers.length + body.length);
            System.arraycopy(body, 0, response, headers.length, body.length);
            synchronized (responses) {
                responses.add(response);
            }
        }

        private void serve() {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    requests.add(readRequest(socket.getInputStream()));
                    synchronized (responses) {
                        OutputStream out = socket.getOutputStream();
                        out.write(responses.remove());
                        out.flush();
                    }
                } catch (IOException e) {
                    // Rejected handshake, or the server was closed
                }
            }
        }

        private static String readRequest(InputStream in) throws IOException {
            ByteArrayOutputStream request = new ByteArrayOutputStream();
            int bodyBytesLeft = -1;
            while (bodyBytesLeft != 0) {
                int b = in.read();
                if (b < 0) {
                    throw new IOException("Truncated request");
                }
                request.write(b);
                if (bodyBytesLeft > 0) {
                    bodyBytesLeft--;
                }
                else if (b == '\n') {
                    String headers = request.toString("UTF-8");
                    if (headers.endsWith("\r\n\r\n")) {
                        bodyBytesLeft = 0;
                        for (String line : headers.split("\r\n")) {
                            if (line.toLowerCase().startsWith("content-length:")) {
                                bodyBytesLeft = Integer.parseInt(line.substring("content-length:".length()).trim());
                            }
                        }
                    }
                }
            }
            return request.toString("UTF-8");
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }
}
