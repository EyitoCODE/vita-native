package dev.vitanative.library;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;

/** Strict JSON for untrusted data-only patch documents. No coercions or duplicate names. */
final class PatchJson {
    private final String input;
    private int position;

    private PatchJson(String input) { this.input = input; }

    static Object parse(byte[] bytes) throws IOException {
        String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
        var parser = new PatchJson(text);
        Object result = parser.value(0);
        parser.space();
        if (parser.position != text.length()) throw invalid();
        return result;
    }

    private void space() {
        while (position < input.length() && " \r\n\t".indexOf(input.charAt(position)) >= 0) position++;
    }

    private boolean take(char expected) {
        space();
        if (position == input.length() || input.charAt(position) != expected) return false;
        position++;
        return true;
    }

    private Object value(int depth) throws IOException {
        if (depth > 12) throw invalid();
        if (take('{')) {
            var fields = new LinkedHashMap<String, Object>();
            if (take('}')) return fields;
            do {
                if (!take('"') || fields.size() >= 16) throw invalid();
                String key = string();
                if (fields.containsKey(key) || !take(':')) throw invalid();
                fields.put(key, value(depth + 1));
            } while (take(','));
            if (!take('}')) throw invalid();
            return fields;
        }
        if (take('[')) {
            var values = new ArrayList<>();
            if (take(']')) return values;
            do {
                if (values.size() >= 65536) throw invalid();
                values.add(value(depth + 1));
            } while (take(','));
            if (!take(']')) throw invalid();
            return values;
        }
        if (take('"')) return string();
        int start = position;
        if (position < input.length() && input.charAt(position) == '-') position++;
        int digits = position;
        while (position < input.length() && input.charAt(position) >= '0' && input.charAt(position) <= '9') {
            if (position - digits >= 10) throw invalid();
            position++;
        }
        if (digits == position || position - digits > 1 && input.charAt(digits) == '0') throw invalid();
        try {
            return Integer.parseInt(input.substring(start, position));
        } catch (NumberFormatException invalid) {
            throw invalid();
        }
    }

    private String string() throws IOException {
        var result = new StringBuilder();
        while (position < input.length()) {
            char c = input.charAt(position++);
            if (c == '"') return result.toString();
            if (c < 0x20) throw invalid();
            if (c == '\\') {
                if (position >= input.length()) throw invalid();
                c = switch (input.charAt(position++)) {
                    case '"' -> '"';
                    case '\\' -> '\\';
                    case '/' -> '/';
                    case 'b' -> '\b';
                    case 'f' -> '\f';
                    case 'n' -> '\n';
                    case 'r' -> '\r';
                    case 't' -> '\t';
                    case 'u' -> unicode();
                    default -> throw invalid();
                };
            }
            result.append(c);
        }
        throw invalid();
    }

    private char unicode() throws IOException {
        if (position > input.length() - 4) throw invalid();
        int value = 0;
        for (int i = 0; i < 4; i++) {
            char ch = input.charAt(position++);
            int digit = "0123456789abcdefABCDEF".indexOf(ch);
            if (digit < 0) throw invalid();
            value = (value << 4) + (digit < 16 ? digit : digit - 6);
        }
        return (char)value;
    }

    private static IOException invalid() { return new IOException("Invalid Vita Native patch JSON."); }
}
