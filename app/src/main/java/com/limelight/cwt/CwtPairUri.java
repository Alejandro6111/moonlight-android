package com.limelight.cwt;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Pairing code shown by Centro Windows Total:
 * cwtlink://pair?v=1&amp;pc=UUID&amp;name=NAME&amp;addr=HOST:PORT&amp;fp=SPKI_SHA256&amp;s=SECRET&amp;exp=MS
 */
public final class CwtPairUri {
    public enum Error {
        NOT_A_PAIR_CODE,
        UNSUPPORTED_VERSION,
        INVALID_PC,
        INVALID_ADDRESS,
        INVALID_FINGERPRINT,
        INVALID_SECRET,
        EXPIRED
    }

    public static final class InvalidCodeException extends Exception {
        public final Error error;

        InvalidCodeException(Error error) {
            super(error.name());
            this.error = error;
        }
    }

    private static final String PREFIX = "cwtlink://pair?";
    private static final Pattern UUID = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    private static final Pattern FINGERPRINT = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern IPV4 = Pattern.compile("[0-9]{1,3}(\\.[0-9]{1,3}){3}");
    private static final int MIN_SECRET_LENGTH = 16;

    public final String pcId;
    public final String pcName;
    public final String host;
    public final int port;
    public final String spkiFingerprint;
    public final String secret;
    /** UTC milliseconds, or 0 if the code doesn't carry an expiration. */
    public final long expiresMs;

    CwtPairUri(String pcId, String pcName, String host, int port, String spkiFingerprint,
               String secret, long expiresMs) {
        this.pcId = pcId;
        this.pcName = pcName;
        this.host = host;
        this.port = port;
        this.spkiFingerprint = spkiFingerprint;
        this.secret = secret;
        this.expiresMs = expiresMs;
    }

    public static CwtPairUri parse(String text, long nowMs) throws InvalidCodeException {
        String trimmed = text.trim();
        if (!trimmed.startsWith(PREFIX)) {
            throw new InvalidCodeException(Error.NOT_A_PAIR_CODE);
        }

        Map<String, String> query = new HashMap<>();
        for (String parameter : trimmed.substring(PREFIX.length()).split("&")) {
            int separator = parameter.indexOf('=');
            if (separator > 0) {
                query.put(parameter.substring(0, separator), decode(parameter.substring(separator + 1)));
            }
        }

        if (!Integer.toString(CwtLinkClient.CONTRACT_VERSION).equals(query.get("v"))) {
            throw new InvalidCodeException(Error.UNSUPPORTED_VERSION);
        }

        String pcId = get(query, "pc");
        if (!UUID.matcher(pcId).matches()) {
            throw new InvalidCodeException(Error.INVALID_PC);
        }

        String address = get(query, "addr");
        int portSeparator = address.lastIndexOf(':');
        String host = portSeparator < 0 ? "" : address.substring(0, portSeparator);
        long port = parseNumber(address.substring(portSeparator + 1));
        if (!isPrivateIpv4(host) || port < 1 || port > 65535) {
            throw new InvalidCodeException(Error.INVALID_ADDRESS);
        }

        String fingerprint = get(query, "fp").toLowerCase(Locale.ROOT);
        if (!FINGERPRINT.matcher(fingerprint).matches()) {
            throw new InvalidCodeException(Error.INVALID_FINGERPRINT);
        }

        String secret = get(query, "s");
        if (secret.length() < MIN_SECRET_LENGTH) {
            throw new InvalidCodeException(Error.INVALID_SECRET);
        }

        long expiresMs = Math.max(0, parseNumber(get(query, "exp")));
        if (expiresMs != 0 && expiresMs < nowMs) {
            throw new InvalidCodeException(Error.EXPIRED);
        }

        String name = get(query, "name").trim();
        return new CwtPairUri(pcId, name.isEmpty() ? "PC" : name, host, (int)port, fingerprint, secret, expiresMs);
    }

    private static String get(Map<String, String> query, String key) {
        String value = query.get(key);
        return value != null ? value : "";
    }

    private static String decode(String value) throws InvalidCodeException {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (IllegalArgumentException | UnsupportedEncodingException e) {
            throw new InvalidCodeException(Error.NOT_A_PAIR_CODE);
        }
    }

    private static long parseNumber(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static boolean isPrivateIpv4(String host) {
        if (!IPV4.matcher(host).matches()) {
            return false;
        }
        int[] octets = new int[4];
        String[] parts = host.split("\\.");
        for (int i = 0; i < octets.length; i++) {
            octets[i] = Integer.parseInt(parts[i]);
            if (octets[i] > 255) {
                return false;
            }
        }
        return octets[0] == 10 ||
                octets[0] == 127 ||
                (octets[0] == 100 && octets[1] >= 64 && octets[1] <= 127) ||
                (octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31) ||
                (octets[0] == 192 && octets[1] == 168);
    }
}
