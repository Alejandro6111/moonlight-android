package com.limelight.cwt;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON support for the CWT /v1 contract. org.json is only a stub in local unit tests, and
 * this keeps the wire format testable without adding a dependency.
 */
final class CwtJson {
    private static final int MAX_DEPTH = 32;

    private final String text;
    private int pos;

    private CwtJson(String text) {
        this.text = text;
    }

    /** @throws IllegalArgumentException if the text isn't a valid JSON object */
    static Map<String, Object> parseObject(String text) {
        CwtJson parser = new CwtJson(text);
        parser.skipSpaces();
        if (parser.peek() != '{') {
            throw parser.error();
        }
        Map<String, Object> object = parser.readObject(0);
        parser.skipSpaces();
        if (parser.pos != text.length()) {
            throw parser.error();
        }
        return object;
    }

    /** Encodes a flat object of strings, numbers, booleans and nulls. */
    static String write(Map<String, ?> object) {
        StringBuilder sb = new StringBuilder("{");
        for (Map.Entry<String, ?> entry : object.entrySet()) {
            if (sb.length() > 1) {
                sb.append(',');
            }
            appendString(sb, entry.getKey());
            sb.append(':');
            if (entry.getValue() == null || entry.getValue() instanceof Number ||
                    entry.getValue() instanceof Boolean) {
                sb.append(entry.getValue());
            }
            else {
                appendString(sb, String.valueOf(entry.getValue()));
            }
        }
        return sb.append('}').toString();
    }

    static String getString(Map<String, Object> object, String key) {
        Object value = object.get(key);
        return value instanceof String ? (String)value : "";
    }

    static long getLong(Map<String, Object> object, String key) {
        Object value = object.get(key);
        return value instanceof Number ? ((Number)value).longValue() : 0;
    }

    /** Unlike getLong(), it distinguishes a null from a 0. */
    static int getIntOrDefault(Map<String, Object> object, String key, int defaultValue) {
        Object value = object.get(key);
        return value instanceof Number ? ((Number)value).intValue() : defaultValue;
    }

    static boolean getBoolean(Map<String, Object> object, String key) {
        return Boolean.TRUE.equals(object.get(key));
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> getObject(Map<String, Object> object, String key) {
        Object value = object.get(key);
        return value instanceof Map ? (Map<String, Object>)value : null;
    }

    /** Returns an empty list if there's no such array. */
    @SuppressWarnings("unchecked")
    static List<Object> getList(Map<String, Object> object, String key) {
        Object value = object.get(key);
        return value instanceof List ? (List<Object>)value : Collections.emptyList();
    }

    private static void appendString(StringBuilder sb, String value) {
        sb.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') {
                sb.append('\\').append(c);
            }
            else if (c < 0x20) {
                sb.append("\\u00").append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 0xF, 16));
            }
            else {
                sb.append(c);
            }
        }
        sb.append('"');
    }

    private Object readValue(int depth) {
        if (depth > MAX_DEPTH) {
            throw error();
        }
        skipSpaces();
        switch (peek()) {
            case '{':
                return readObject(depth);
            case '[':
                return readArray(depth);
            case '"':
                return readString();
            case 't':
                return readLiteral("true", Boolean.TRUE);
            case 'f':
                return readLiteral("false", Boolean.FALSE);
            case 'n':
                return readLiteral("null", null);
            default:
                return readNumber();
        }
    }

    private Map<String, Object> readObject(int depth) {
        Map<String, Object> object = new LinkedHashMap<>();
        expect('{');
        skipSpaces();
        if (peek() == '}') {
            pos++;
            return object;
        }
        while (true) {
            skipSpaces();
            String key = readString();
            skipSpaces();
            expect(':');
            object.put(key, readValue(depth + 1));
            skipSpaces();
            if (peek() == ',') {
                pos++;
            }
            else {
                expect('}');
                return object;
            }
        }
    }

    private List<Object> readArray(int depth) {
        List<Object> array = new ArrayList<>();
        expect('[');
        skipSpaces();
        if (peek() == ']') {
            pos++;
            return array;
        }
        while (true) {
            array.add(readValue(depth + 1));
            skipSpaces();
            if (peek() == ',') {
                pos++;
            }
            else {
                expect(']');
                return array;
            }
        }
    }

    private String readString() {
        StringBuilder sb = new StringBuilder();
        expect('"');
        while (true) {
            char c = next();
            if (c == '"') {
                return sb.toString();
            }
            else if (c < 0x20) {
                throw error();
            }
            else if (c != '\\') {
                sb.append(c);
                continue;
            }

            c = next();
            switch (c) {
                case '"':
                case '\\':
                case '/':
                    sb.append(c);
                    break;
                case 'b':
                    sb.append('\b');
                    break;
                case 'f':
                    sb.append('\f');
                    break;
                case 'n':
                    sb.append('\n');
                    break;
                case 'r':
                    sb.append('\r');
                    break;
                case 't':
                    sb.append('\t');
                    break;
                case 'u':
                    int code = 0;
                    for (int i = 0; i < 4; i++) {
                        int digit = Character.digit(next(), 16);
                        if (digit < 0) {
                            throw error();
                        }
                        code = code << 4 | digit;
                    }
                    sb.append((char)code);
                    break;
                default:
                    throw error();
            }
        }
    }

    private Object readLiteral(String literal, Object value) {
        if (!text.startsWith(literal, pos)) {
            throw error();
        }
        pos += literal.length();
        return value;
    }

    private Number readNumber() {
        int start = pos;
        while (pos < text.length() && "+-.0123456789eE".indexOf(text.charAt(pos)) >= 0) {
            pos++;
        }
        String number = text.substring(start, pos);
        try {
            return Long.parseLong(number);
        } catch (NumberFormatException e) {
            // NumberFormatException is an IllegalArgumentException, so malformed numbers are reported too
            return Double.parseDouble(number);
        }
    }

    private void skipSpaces() {
        while (pos < text.length() && " \t\r\n".indexOf(text.charAt(pos)) >= 0) {
            pos++;
        }
    }

    private char peek() {
        if (pos >= text.length()) {
            throw error();
        }
        return text.charAt(pos);
    }

    private char next() {
        char c = peek();
        pos++;
        return c;
    }

    private void expect(char c) {
        if (next() != c) {
            throw error();
        }
    }

    private IllegalArgumentException error() {
        return new IllegalArgumentException("Invalid JSON at offset " + pos);
    }
}
