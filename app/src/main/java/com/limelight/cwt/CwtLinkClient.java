package com.limelight.cwt;

import android.annotation.SuppressLint;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

import okhttp3.ConnectionPool;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Client for the /v1 contract of Centro Windows Total. The PC uses a self-signed certificate, so
 * its identity is the public key fingerprint received while pairing and nothing else is trusted.
 *
 * All requests block and must be made off the main thread.
 */
public final class CwtLinkClient {
    static final int CONTRACT_VERSION = 1;

    // Error codes produced by this client, in addition to those sent by the PC
    public static final String ERROR_FINGERPRINT_MISMATCH = "fingerprint_mismatch";
    public static final String ERROR_BAD_RESPONSE = "bad_response";
    public static final String ERROR_REJECTED = "pairing_rejected";
    public static final String ERROR_EXPIRED = "pairing_expired";
    public static final String ERROR_NO_RESPONSE = "no_response";

    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");
    private static final int MAX_RESPONSE_BYTES = 256 * 1024;
    // Same limit as the PC (kMaxCuerpoJson), because a library may have hundreds of games
    static final int MAX_LIBRARY_BYTES = 2 * 1024 * 1024;
    private static final int MAX_COVER_BYTES = 1024 * 1024;
    // The PC drops idle connections after 5 seconds. Requests aren't retried, so a connection must
    // never be reused around that time.
    private static final long KEEP_ALIVE_MS = 4000;
    private static final long COMMAND_LIFETIME_MS = 30000;
    private static final long PAIR_POLL_INTERVAL_MS = 1000;
    // The PC keeps the pairing window open for 2 minutes
    private static final long PAIR_TIMEOUT_MS = 150000;

    /** The PC answered with an error, or its answer can't be trusted. */
    public static final class CwtException extends IOException {
        public final String code;

        CwtException(String code, String message) {
            super(message);
            this.code = code;
        }
    }

    private static final class FingerprintMismatchException extends CertificateException {
        FingerprintMismatchException() {
            super("The PC's key doesn't match the linked one");
        }
    }

    public static final class LiveState {
        /** 0 if the PC isn't tracking a running game. */
        public final long gameId;
        public final String gameName;
        public final boolean recordingClip;

        LiveState(long gameId, String gameName, boolean recordingClip) {
            this.gameId = gameId;
            this.gameName = gameName;
            this.recordingClip = recordingClip;
        }
    }

    public static final class CommandResult {
        public final String state;
        public final String code;
        public final String message;

        CommandResult(String state, String code, String message) {
            this.state = state;
            this.code = code;
            this.message = message;
        }

        public boolean isCompleted() {
            return "completed".equals(state);
        }

        public boolean isError() {
            return "rejected".equals(state) || "failed".equals(state);
        }

        /** The PC is carrying out the command, or already did. */
        public boolean isAccepted() {
            return !isError() && !ERROR_NO_RESPONSE.equals(code);
        }
    }

    private final String host;
    private final int port;
    private final String authorization;
    private final OkHttpClient http;

    /** @param authorization "deviceId.credential", or null while pairing */
    public CwtLinkClient(String host, int port, String spkiFingerprint, String authorization) {
        this.host = host;
        this.port = port;
        this.authorization = authorization;
        this.http = createHttpClient(spkiFingerprint);
    }

    /**
     * Requests the link and waits until the user approves it on the PC.
     *
     * @return the credential for this device, or null if cancelled
     */
    public static String pair(CwtPairUri uri, String deviceId, String deviceName, AtomicBoolean cancelled)
            throws IOException, InterruptedException {
        CwtLinkClient client = new CwtLinkClient(uri.host, uri.port, uri.spkiFingerprint, null);
        try {
            String requestId = CwtJson.getString(
                    client.execute(client.request("pair").post(RequestBody.create(
                            pairRequestJson(uri.secret, deviceId, deviceName), JSON))), "request_id");
            if (requestId.isEmpty()) {
                throw new CwtException(ERROR_BAD_RESPONSE, "");
            }

            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PAIR_TIMEOUT_MS);
            while (!cancelled.get()) {
                Map<String, Object> response = null;
                try {
                    response = client.execute(client.request("pair", requestId)
                            .header("X-CWT-Pair-Secret", uri.secret));
                } catch (CwtException e) {
                    throw e;
                } catch (IOException e) {
                    // The user may take a while to approve, so tolerate Wi-Fi hiccups until the deadline
                }

                String state = response != null ? CwtJson.getString(response, "state") : "pending";
                switch (state) {
                    case "approved":
                        String credential = CwtJson.getString(response, "credential");
                        if (credential.isEmpty()) {
                            throw new CwtException(ERROR_BAD_RESPONSE, "");
                        }
                        return cancelled.get() ? null : credential;
                    case "rejected":
                        throw new CwtException(ERROR_REJECTED, "");
                    case "expired":
                        throw new CwtException(ERROR_EXPIRED, "");
                    case "pending":
                        break;
                    default:
                        throw new CwtException(ERROR_BAD_RESPONSE, "");
                }

                if (System.nanoTime() - deadline > 0) {
                    throw new CwtException(ERROR_EXPIRED, "");
                }
                Thread.sleep(PAIR_POLL_INTERVAL_MS);
            }
            return null;
        } finally {
            client.close();
        }
    }

    public LiveState fetchLive() throws IOException {
        return parseLive(execute(request("live")));
    }

    /** @param ifNoneMatchEtag ETag of the library that is already known, or empty */
    public CwtLibraryResult fetchLibrary(String ifNoneMatchEtag) throws IOException {
        Request.Builder request = request("library");
        boolean conditional = ifNoneMatchEtag != null && !ifNoneMatchEtag.isEmpty();
        if (conditional) {
            request.header("If-None-Match", "\"" + ifNoneMatchEtag + "\"");
        }
        try (Response response = send(request)) {
            if (conditional && response.code() == 304) {
                return new CwtLibraryResult(ifNoneMatchEtag, true, new ArrayList<>(), "");
            }
            try {
                return parseLibrary(readText(response, MAX_LIBRARY_BYTES));
            } catch (IllegalArgumentException e) {
                throw new CwtException(ERROR_BAD_RESPONSE, "");
            }
        }
    }

    /** Returns the cover as a JPEG, or null if the PC doesn't provide it. */
    public byte[] fetchCoverBytes(long gameId) throws IOException {
        try (Response response = send(request("library", Long.toString(gameId), "cover"))) {
            ResponseBody body = response.body();
            if (!response.isSuccessful() || body.source().request(MAX_COVER_BYTES + 1)) {
                return null;
            }
            return body.bytes();
        }
    }

    public List<CwtMonitor> fetchMonitors() throws IOException {
        return parseMonitors(execute(request("monitors")));
    }

    /**
     * Never throws, like sendCommand().
     *
     * @param monitorId monitor for the game, or null to let the PC decide
     * @param button what to do with CWT's own floating button: keep, same or hide
     */
    public CommandResult launchGame(long gameId, String monitorId, boolean makePrimary, String button) {
        return launchGame(gameId, monitorId, makePrimary, false, button);
    }

    /**
     * Like the other launchGame(), but it can also move the PC's windows to the monitor of the game
     * until it's closed.
     *
     * @param migrateWindows requires a monitor, and then the primary monitor is never changed
     */
    public CommandResult launchGame(long gameId, String monitorId, boolean makePrimary, boolean migrateWindows,
                                    String button) {
        return postCommand(launchGameJson(UUID.randomUUID().toString(), gameId, monitorId, makePrimary,
                migrateWindows, button, System.currentTimeMillis()));
    }

    /**
     * Changes the favorite mark and/or the rating of a game. Never throws, like sendCommand().
     *
     * @param favorite new state, or null to leave it as it is
     * @param rating tenths of a star from 0 to 50, {@link CwtGame#NO_RATING} to remove the rating
     *               (sent as a JSON null), or a Java null to leave it as it is (not sent)
     */
    public CommandResult updateGameMeta(long gameId, Boolean favorite, Integer rating) {
        try {
            Map<String, Object> response = execute(request("library", Long.toString(gameId), "meta")
                    .post(RequestBody.create(gameMetaJson(favorite, rating), JSON)));
            return CwtJson.getBoolean(response, "ok") ? new CommandResult("completed", "", "") :
                    new CommandResult("rejected", ERROR_BAD_RESPONSE, "");
        } catch (IOException e) {
            return failedResult(e);
        }
    }

    /** Never throws: a command that got no answer is reported as unconfirmed. */
    public CommandResult sendCommand(String kind, long gameId) {
        return postCommand(commandJson(UUID.randomUUID().toString(), kind, gameId, System.currentTimeMillis()));
    }

    /**
     * Adds the lines of a finished streaming session to the PC's logs.
     *
     * @param text lines separated by \n
     * @return false if the PC rejected them, for example because its version is too old
     */
    public boolean uploadMoonlightLog(String text) throws IOException {
        try (Response response = send(request("moonlight", "log")
                .post(RequestBody.create(moonlightLogJson(text), JSON)))) {
            return response.isSuccessful();
        }
    }

    private CommandResult postCommand(String json) {
        try {
            return parseCommandResult(execute(request("commands").post(RequestBody.create(json, JSON))));
        } catch (IOException e) {
            return failedResult(e);
        }
    }

    private static CommandResult failedResult(IOException e) {
        if (e instanceof CwtException) {
            return new CommandResult("rejected", ((CwtException)e).code, e.getMessage());
        }
        return new CommandResult("unconfirmed", ERROR_NO_RESPONSE, "");
    }

    /** Drops idle connections. */
    public void close() {
        http.connectionPool().evictAll();
    }

    static String spkiFingerprint(byte[] spkiDer) {
        try {
            StringBuilder hex = new StringBuilder(64);
            for (byte b : MessageDigest.getInstance("SHA-256").digest(spkiDer)) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String pairRequestJson(String secret, String deviceId, String deviceName) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("secret", secret);
        json.put("device_id", deviceId);
        json.put("device_name", deviceName);
        json.put("platform", "android");
        json.put("app_version", "moonlight-cwt");
        return CwtJson.write(json);
    }

    static String commandJson(String id, String kind, long gameId, long nowMs) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", id);
        json.put("kind", kind);
        json.put("game_id", gameId);
        json.put("expires_ms", nowMs + COMMAND_LIFETIME_MS);
        return CwtJson.write(json);
    }

    static String launchGameJson(String id, long gameId, String monitorId, boolean makePrimary,
                                 boolean migrateWindows, String button, long nowMs) {
        boolean hasMonitor = monitorId != null && !monitorId.isEmpty();
        boolean migrate = migrateWindows && hasMonitor;
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("id", id);
        json.put("kind", "launch_game");
        json.put("game_id", gameId);
        if (hasMonitor) {
            json.put("monitor_id", monitorId);
        }
        json.put("make_primary", makePrimary && !migrate);
        if (migrate) {
            json.put("migrate_windows", true);
        }
        json.put("button", button);
        json.put("expires_ms", nowMs + COMMAND_LIFETIME_MS);
        return CwtJson.write(json);
    }

    static String gameMetaJson(Boolean favorite, Integer rating) {
        Map<String, Object> json = new LinkedHashMap<>();
        if (favorite != null) {
            json.put("favorite", favorite);
        }
        if (rating != null) {
            json.put("rating", rating == CwtGame.NO_RATING ? null : rating);
        }
        return CwtJson.write(json);
    }

    static String moonlightLogJson(String text) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("text", text);
        return CwtJson.write(json);
    }

    /** @throws IllegalArgumentException if the text isn't valid JSON */
    @SuppressWarnings("unchecked")
    static CwtLibraryResult parseLibrary(String text) {
        Map<String, Object> json = CwtJson.parseObject(text);
        List<CwtGame> games = new ArrayList<>();
        for (Object item : CwtJson.getList(json, "games")) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<String, Object> game = (Map<String, Object>)item;
            long id = CwtJson.getLong(game, "id");
            if (id <= 0) {
                continue;
            }
            games.add(new CwtGame(id,
                    CwtJson.getString(game, "name"),
                    CwtJson.getString(game, "sort_name"),
                    CwtJson.getString(game, "source"),
                    CwtJson.getBoolean(game, "installed"),
                    CwtJson.getBoolean(game, "favorite"),
                    CwtJson.getLong(game, "playtime_ms"),
                    CwtJson.getLong(game, "last_played_ms"),
                    CwtJson.getBoolean(game, "has_cover"),
                    CwtJson.getIntOrDefault(game, "rating", CwtGame.NO_RATING),
                    CwtJson.getLong(game, "added_ms"),
                    CwtJson.getIntOrDefault(game, "completion", CwtGame.NO_COMPLETION)));
        }
        return new CwtLibraryResult(CwtJson.getString(json, "etag"), false, games, text);
    }

    @SuppressWarnings("unchecked")
    static List<CwtMonitor> parseMonitors(Map<String, Object> json) {
        List<CwtMonitor> monitors = new ArrayList<>();
        for (Object item : CwtJson.getList(json, "monitors")) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<String, Object> monitor = (Map<String, Object>)item;
            String id = CwtJson.getString(monitor, "id");
            if (id.isEmpty()) {
                continue;
            }
            Object virtual = monitor.get("virtual");
            monitors.add(new CwtMonitor(id,
                    (int)CwtJson.getLong(monitor, "number"),
                    CwtJson.getString(monitor, "name"),
                    (int)CwtJson.getLong(monitor, "width"),
                    (int)CwtJson.getLong(monitor, "height"),
                    (int)CwtJson.getLong(monitor, "hz"),
                    CwtJson.getBoolean(monitor, "primary"),
                    virtual instanceof Boolean ? (Boolean)virtual : null));
        }
        return monitors;
    }

    static LiveState parseLive(Map<String, Object> json) {
        Map<String, Object> game = CwtJson.getObject(json, "game");
        return new LiveState(
                game != null ? CwtJson.getLong(game, "id") : 0,
                game != null ? CwtJson.getString(game, "name") : "",
                CwtJson.getBoolean(json, "recording_clip"));
    }

    static CommandResult parseCommandResult(Map<String, Object> json) {
        return new CommandResult(CwtJson.getString(json, "state"), CwtJson.getString(json, "code"),
                CwtJson.getString(json, "message"));
    }

    static CwtException parseError(int httpCode, String body) {
        String code = "";
        String message = "";
        try {
            Map<String, Object> error = CwtJson.getObject(CwtJson.parseObject(body), "error");
            if (error != null) {
                code = CwtJson.getString(error, "code");
                message = CwtJson.getString(error, "message");
            }
        } catch (IllegalArgumentException e) {
            // Not a response from the contract. The HTTP code is all we know.
        }
        return new CwtException(code.isEmpty() ? "http_" + httpCode : code, message);
    }

    private Request.Builder request(String... path) {
        HttpUrl.Builder url = new HttpUrl.Builder().scheme("https").host(host).port(port).addPathSegment("v1");
        for (String segment : path) {
            url.addPathSegment(segment);
        }

        Request.Builder request = new Request.Builder()
                .url(url.build())
                .header("X-CWT-Contract", Integer.toString(CONTRACT_VERSION));
        if (authorization != null) {
            request.header("Authorization", "Bearer " + authorization);
        }
        return request;
    }

    private Map<String, Object> execute(Request.Builder request) throws IOException {
        try (Response response = send(request)) {
            try {
                return CwtJson.parseObject(readText(response, MAX_RESPONSE_BYTES));
            } catch (IllegalArgumentException e) {
                throw new CwtException(ERROR_BAD_RESPONSE, "");
            }
        }
    }

    /** Returns the body of a successful response, or throws the error sent by the PC. */
    private static String readText(Response response, int maxBytes) throws IOException {
        ResponseBody body = response.body();
        if (body.source().request(maxBytes + 1L)) {
            throw new CwtException(ERROR_BAD_RESPONSE, "");
        }

        String text = body.string();
        if (!response.isSuccessful()) {
            throw parseError(response.code(), text);
        }
        return text;
    }

    private Response send(Request.Builder request) throws IOException {
        try {
            return http.newCall(request.build()).execute();
        } catch (IOException e) {
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof FingerprintMismatchException) {
                    throw new CwtException(ERROR_FINGERPRINT_MISMATCH, "");
                }
            }
            throw e;
        }
    }

    // Pinning the key is deliberately stricter than the system's trust: certificates issued by
    // system CAs are rejected too, and the hostname is irrelevant because the key is the identity.
    @SuppressLint({"CustomX509TrustManager", "BadHostnameVerifier"})
    private static OkHttpClient createHttpClient(final String spkiFingerprint) {
        X509TrustManager trustManager = new X509TrustManager() {
            @Override
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("Client certificates aren't supported");
            }

            @Override
            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                if (chain == null || chain.length == 0 ||
                        !spkiFingerprint(chain[0].getPublicKey().getEncoded()).equals(spkiFingerprint)) {
                    throw new FingerprintMismatchException();
                }
            }

            @Override
            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };

        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[] { trustManager }, null);
            return new OkHttpClient.Builder()
                    .sslSocketFactory(context.getSocketFactory(), trustManager)
                    .hostnameVerifier((hostname, session) -> true)
                    .connectTimeout(4, TimeUnit.SECONDS)
                    .readTimeout(25, TimeUnit.SECONDS)
                    .writeTimeout(12, TimeUnit.SECONDS)
                    .connectionPool(new ConnectionPool(3, KEEP_ALIVE_MS, TimeUnit.MILLISECONDS))
                    .retryOnConnectionFailure(false)
                    .build();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
