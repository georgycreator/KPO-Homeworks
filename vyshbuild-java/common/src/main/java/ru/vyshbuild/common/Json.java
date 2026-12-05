package ru.vyshbuild.common;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Минимальный JSON-кодек на стандартной библиотеке JDK (без внешних зависимостей). */
public final class Json {
    private Json() {}

    public static Object parse(String source) {
        if (source == null) throw new IllegalArgumentException("JSON is null");
        Parser parser = new Parser(source);
        Object result = parser.value();
        parser.space();
        if (!parser.end()) throw parser.error("Лишние символы после JSON");
        return result;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> object(Object value) {
        if (!(value instanceof Map<?, ?>)) throw new IllegalArgumentException("Ожидается JSON-объект");
        return (Map<String, Object>) value;
    }

    public static String string(Object value, String fallback) {
        return value instanceof String s ? s : fallback;
    }

    public static int integer(Object value, int fallback) {
        if (value instanceof Number n) return n.intValue();
        try { return value == null ? fallback : Integer.parseInt(value.toString()); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    public static long longValue(Object value, long fallback) {
        if (value instanceof Number n) return n.longValue();
        try { return value == null ? fallback : Long.parseLong(value.toString()); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    public static boolean bool(Object value, boolean fallback) {
        if (value instanceof Boolean b) return b;
        if (value instanceof Number n) return n.intValue() != 0;
        if (value instanceof String s) return s.equalsIgnoreCase("true") || s.equals("1") || s.equalsIgnoreCase("yes");
        return fallback;
    }

    public static String stringify(Object value) {
        StringBuilder out = new StringBuilder();
        write(value, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        if (value == null) { out.append("null"); return; }
        if (value instanceof String s) { quote(s, out); return; }
        if (value instanceof Number || value instanceof Boolean) { out.append(value); return; }
        if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) out.append(',');
                first = false;
                quote(String.valueOf(entry.getKey()), out);
                out.append(':');
                write(entry.getValue(), out);
            }
            out.append('}');
            return;
        }
        if (value instanceof Iterable<?> values) {
            out.append('[');
            boolean first = true;
            for (Object item : values) {
                if (!first) out.append(',');
                first = false;
                write(item, out);
            }
            out.append(']');
            return;
        }
        if (value.getClass().isArray()) {
            out.append('[');
            int length = java.lang.reflect.Array.getLength(value);
            for (int i = 0; i < length; i++) {
                if (i > 0) out.append(',');
                write(java.lang.reflect.Array.get(value, i), out);
            }
            out.append(']');
            return;
        }
        quote(value.toString(), out);
    }

    private static void quote(String s, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
    }

    private static final class Parser {
        private final String s;
        private int i;
        private Parser(String s) { this.s = s; }
        private boolean end() { return i >= s.length(); }
        private void space() { while (!end() && Character.isWhitespace(s.charAt(i))) i++; }
        private IllegalArgumentException error(String message) { return new IllegalArgumentException(message + " (позиция " + i + ")"); }

        private Object value() {
            space();
            if (end()) throw error("Ожидалось значение");
            return switch (s.charAt(i)) {
                case '{' -> objectValue();
                case '[' -> arrayValue();
                case '"' -> stringValue();
                case 't' -> literal("true", Boolean.TRUE);
                case 'f' -> literal("false", Boolean.FALSE);
                case 'n' -> literal("null", null);
                default -> numberValue();
            };
        }

        private Map<String, Object> objectValue() {
            i++;
            Map<String, Object> map = new LinkedHashMap<>();
            space();
            if (take('}')) return map;
            while (true) {
                space();
                if (end() || s.charAt(i) != '"') throw error("Ожидался ключ объекта");
                String key = stringValue();
                space();
                if (!take(':')) throw error("Ожидалось ':'");
                map.put(key, value());
                space();
                if (take('}')) return map;
                if (!take(',')) throw error("Ожидалась ',' или '}'");
            }
        }

        private List<Object> arrayValue() {
            i++;
            List<Object> list = new ArrayList<>();
            space();
            if (take(']')) return list;
            while (true) {
                list.add(value());
                space();
                if (take(']')) return list;
                if (!take(',')) throw error("Ожидалась ',' или ']'");
            }
        }

        private String stringValue() {
            i++;
            StringBuilder out = new StringBuilder();
            while (!end()) {
                char c = s.charAt(i++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    if (end()) throw error("Незавершённая escape-последовательность");
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"', '\\', '/' -> out.append(e);
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> {
                            if (i + 4 > s.length()) throw error("Незавершённый unicode escape");
                            try { out.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); }
                            catch (NumberFormatException ex) { throw error("Некорректный unicode escape"); }
                            i += 4;
                        }
                        default -> throw error("Некорректная escape-последовательность");
                    }
                } else {
                    if (c < 0x20) throw error("Управляющий символ в строке");
                    out.append(c);
                }
            }
            throw error("Незакрытая строка");
        }

        private Object numberValue() {
            int start = i;
            if (take('-')) { /* sign */ }
            if (take('0')) { /* zero */ }
            else {
                if (end() || !Character.isDigit(s.charAt(i))) throw error("Некорректное число");
                while (!end() && Character.isDigit(s.charAt(i))) i++;
            }
            if (take('.')) {
                if (end() || !Character.isDigit(s.charAt(i))) throw error("Некорректная дробная часть");
                while (!end() && Character.isDigit(s.charAt(i))) i++;
            }
            if (!end() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                i++;
                if (!end() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                if (end() || !Character.isDigit(s.charAt(i))) throw error("Некорректный exponent");
                while (!end() && Character.isDigit(s.charAt(i))) i++;
            }
            try {
                BigDecimal n = new BigDecimal(s.substring(start, i));
                return n.scale() <= 0 ? n.longValueExact() : n.doubleValue();
            } catch (RuntimeException ex) { throw error("Некорректное число"); }
        }

        private Object literal(String token, Object result) {
            if (!s.startsWith(token, i)) throw error("Некорректное значение");
            i += token.length();
            return result;
        }

        private boolean take(char c) {
            if (!end() && s.charAt(i) == c) { i++; return true; }
            return false;
        }
    }
}
