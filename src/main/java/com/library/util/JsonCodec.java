package com.library.util;

import com.library.exception.ErrorCode;
import com.library.exception.PersistenceException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Zero-dependency, depth-bounded RFC 8259 JSON serializer and parser.
 */
public final class JsonCodec {
    private static final int MAX_DEPTH = 32;
    private static final int MAX_INPUT_CHARS = 50 * 1024 * 1024;

    private JsonCodec() {
    }

    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder(256);
        writeValue(sb, value, 0);
        return sb.toString();
    }

    public static Object parse(String json) throws PersistenceException {
        if (json == null || json.isBlank()) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "JSON content is empty.");
        }
        if (json.length() > MAX_INPUT_CHARS) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "JSON content exceeds safety size limit.");
        }
        Parser parser = new Parser(json);
        Object result = parser.parseValue(0);
        parser.skipWhitespace();
        if (!parser.isAtEnd()) {
            throw new PersistenceException(
                    ErrorCode.PERSISTENCE_ERROR,
                    "Unexpected trailing characters in JSON at index " + parser.pos);
        }
        return result;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String json) throws PersistenceException {
        Object parsed = parse(json);
        if (!(parsed instanceof Map<?, ?>)) {
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Expected root JSON object.");
        }
        return (Map<String, Object>) parsed;
    }

    @SuppressWarnings("unchecked")
    private static void writeValue(StringBuilder sb, Object value, int indentLevel) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String s) {
            writeString(sb, s);
        } else if (value instanceof BigDecimal bd) {
            writeString(sb, bd.toPlainString());
        } else if (value instanceof Number || value instanceof Boolean) {
            sb.append(value);
        } else if (value instanceof Map<?, ?> map) {
            writeMap(sb, (Map<String, Object>) map, indentLevel);
        } else if (value instanceof List<?> list) {
            writeList(sb, list, indentLevel);
        } else {
            writeString(sb, value.toString());
        }
    }

    private static void writeMap(StringBuilder sb, Map<String, Object> map, int indentLevel) {
        if (map.isEmpty()) {
            sb.append("{}");
            return;
        }
        sb.append("{\n");
        int count = 0;
        int size = map.size();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            appendIndent(sb, indentLevel + 1);
            writeString(sb, String.valueOf(entry.getKey()));
            sb.append(": ");
            writeValue(sb, entry.getValue(), indentLevel + 1);
            count++;
            if (count < size) {
                sb.append(',');
            }
            sb.append('\n');
        }
        appendIndent(sb, indentLevel);
        sb.append('}');
    }

    private static void writeList(StringBuilder sb, List<?> list, int indentLevel) {
        if (list.isEmpty()) {
            sb.append("[]");
            return;
        }
        sb.append("[\n");
        for (int i = 0; i < list.size(); i++) {
            appendIndent(sb, indentLevel + 1);
            writeValue(sb, list.get(i), indentLevel + 1);
            if (i < list.size() - 1) {
                sb.append(',');
            }
            sb.append('\n');
        }
        appendIndent(sb, indentLevel);
        sb.append(']');
    }

    private static void appendIndent(StringBuilder sb, int level) {
        for (int i = 0; i < level; i++) {
            sb.append("  ");
        }
    }

    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    private static final class Parser {
        private final String input;
        private int pos;

        Parser(String input) {
            this.input = input;
            this.pos = 0;
        }

        boolean isAtEnd() {
            return pos >= input.length();
        }

        void skipWhitespace() {
            while (pos < input.length()) {
                char c = input.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    pos++;
                } else {
                    break;
                }
            }
        }

        Object parseValue(int depth) throws PersistenceException {
            if (depth > MAX_DEPTH) {
                throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "JSON nesting exceeds maximum depth.");
            }
            skipWhitespace();
            if (isAtEnd()) {
                throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Unexpected end of JSON input.");
            }
            char c = input.charAt(pos);
            return switch (c) {
                case '{' -> parseObject(depth);
                case '[' -> parseArray(depth);
                case '"' -> parseString();
                case 't', 'f' -> parseBoolean();
                case 'n' -> parseNull();
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        yield parseNumber();
                    }
                    throw new PersistenceException(
                            ErrorCode.PERSISTENCE_ERROR,
                            "Unexpected token '" + c + "' at index " + pos);
                }
            };
        }

        Map<String, Object> parseObject(int depth) throws PersistenceException {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWhitespace();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWhitespace();
                if (!peek('"')) {
                    throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Expected string key at index " + pos);
                }
                String key = parseString();
                skipWhitespace();
                expect(':');
                Object value = parseValue(depth + 1);
                map.put(key, value);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek('}')) {
                    pos++;
                    break;
                } else {
                    throw new PersistenceException(
                            ErrorCode.PERSISTENCE_ERROR,
                            "Expected ',' or '}' in JSON object at index " + pos);
                }
            }
            return map;
        }

        List<Object> parseArray(int depth) throws PersistenceException {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                Object value = parseValue(depth + 1);
                list.add(value);
                skipWhitespace();
                if (peek(',')) {
                    pos++;
                } else if (peek(']')) {
                    pos++;
                    break;
                } else {
                    throw new PersistenceException(
                            ErrorCode.PERSISTENCE_ERROR,
                            "Expected ',' or ']' in JSON array at index " + pos);
                }
            }
            return list;
        }

        String parseString() throws PersistenceException {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (!isAtEnd()) {
                char c = input.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c == '\\') {
                    if (isAtEnd()) {
                        throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Unterminated escape sequence.");
                    }
                    char esc = input.charAt(pos++);
                    switch (esc) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> sb.append(parseUnicodeEscape());
                        default -> throw new PersistenceException(
                                ErrorCode.PERSISTENCE_ERROR,
                                "Invalid JSON escape '\\" + esc + "' at index " + pos);
                    }
                } else if (c < 0x20) {
                    throw new PersistenceException(
                            ErrorCode.PERSISTENCE_ERROR,
                            "Unescaped control character in JSON string at index " + pos);
                } else {
                    sb.append(c);
                }
            }
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Unterminated JSON string.");
        }

        private char parseUnicodeEscape() throws PersistenceException {
            if (pos + 4 > input.length()) {
                throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Truncated \\u escape sequence.");
            }
            String hex = input.substring(pos, pos + 4);
            pos += 4;
            try {
                return (char) Integer.parseInt(hex, 16);
            } catch (NumberFormatException ex) {
                throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid hex in \\u escape: " + hex, ex);
            }
        }

        Boolean parseBoolean() throws PersistenceException {
            if (input.startsWith("true", pos)) {
                pos += 4;
                return Boolean.TRUE;
            }
            if (input.startsWith("false", pos)) {
                pos += 5;
                return Boolean.FALSE;
            }
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid boolean token at index " + pos);
        }

        Object parseNull() throws PersistenceException {
            if (input.startsWith("null", pos)) {
                pos += 4;
                return null;
            }
            throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid null token at index " + pos);
        }

        Number parseNumber() throws PersistenceException {
            int start = pos;
            if (peek('-')) {
                pos++;
            }
            if (isAtEnd() || !Character.isDigit(input.charAt(pos))) {
                throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid number at index " + start);
            }
            if (input.charAt(pos) == '0') {
                pos++;
            } else {
                while (!isAtEnd() && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            boolean isDecimal = false;
            if (!isAtEnd() && input.charAt(pos) == '.') {
                isDecimal = true;
                pos++;
                if (isAtEnd() || !Character.isDigit(input.charAt(pos))) {
                    throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid decimal at index " + start);
                }
                while (!isAtEnd() && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            if (!isAtEnd() && (input.charAt(pos) == 'e' || input.charAt(pos) == 'E')) {
                isDecimal = true;
                pos++;
                if (!isAtEnd() && (input.charAt(pos) == '+' || input.charAt(pos) == '-')) {
                    pos++;
                }
                if (isAtEnd() || !Character.isDigit(input.charAt(pos))) {
                    throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Invalid exponent at index " + start);
                }
                while (!isAtEnd() && Character.isDigit(input.charAt(pos))) {
                    pos++;
                }
            }
            String token = input.substring(start, pos);
            try {
                if (isDecimal) {
                    double d = Double.parseDouble(token);
                    if (Double.isNaN(d) || Double.isInfinite(d)) {
                        throw new PersistenceException(
                                ErrorCode.PERSISTENCE_ERROR,
                                "Non-finite JSON number: " + token);
                    }
                    return d;
                }
                return Long.parseLong(token);
            } catch (NumberFormatException ex) {
                throw new PersistenceException(ErrorCode.PERSISTENCE_ERROR, "Out-of-range JSON number: " + token, ex);
            }
        }

        private boolean peek(char expected) {
            return !isAtEnd() && input.charAt(pos) == expected;
        }

        private void expect(char expected) throws PersistenceException {
            if (isAtEnd() || input.charAt(pos) != expected) {
                throw new PersistenceException(
                        ErrorCode.PERSISTENCE_ERROR,
                        "Expected '" + expected + "' at index " + pos);
            }
            pos++;
        }
    }
}
