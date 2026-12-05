package ru.vyshbuild.common;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;

/** Вспомогательные HTTP-примитивы для трёх сервисов на JDK HttpServer. */
public final class HttpSupport {
    private HttpSupport() {}

    @FunctionalInterface
    public interface ExchangeHandler { void handle(HttpExchange exchange) throws Exception; }

    public record Multipart(Map<String, String> fields, String filename, String contentType, byte[] fileBytes) {}

    public static HttpServer server(int port, String serviceName, ExchangeHandler handler) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.setExecutor(Executors.newFixedThreadPool(Math.max(8, Runtime.getRuntime().availableProcessors() * 2)));
        server.createContext("/", exchange -> {
            String requestId = exchange.getRequestHeaders().getFirst("X-Request-Id");
            if (requestId == null || requestId.isBlank()) requestId = UUID.randomUUID().toString();
            exchange.setAttribute("requestId", requestId);
            exchange.getResponseHeaders().set("X-Request-Id", requestId);
            try {
                handler.handle(exchange);
            } catch (BodyTooLargeException e) {
                sendError(exchange, 413, "FILE_TOO_LARGE", e.getMessage(), null, null);
            } catch (IllegalArgumentException e) {
                sendError(exchange, 400, "BAD_REQUEST", e.getMessage(), null, null);
            } catch (Exception e) {
                System.err.printf("%s unhandled requestId=%s: %s%n", serviceName, requestId, e);
                if (exchange.getResponseCode() == -1) {
                    sendError(exchange, 500, "INTERNAL_ERROR", "Внутренняя ошибка сервиса " + serviceName, null, null);
                }
            } finally {
                exchange.close();
            }
        });
        return server;
    }

    public static String requestId(HttpExchange exchange) { return String.valueOf(exchange.getAttribute("requestId")); }

    public static byte[] readBody(HttpExchange exchange, long maxBytes) throws IOException {
        long length = parseLong(exchange.getRequestHeaders().getFirst("Content-Length"), -1);
        if (length > maxBytes) throw new BodyTooLargeException("Максимальный размер запроса превышен");
        try (InputStream in = exchange.getRequestBody(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[64 * 1024];
            long total = 0;
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > maxBytes) throw new BodyTooLargeException("Максимальный размер запроса превышен");
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        }
    }

    public static Map<String, Object> readJson(HttpExchange exchange, long maxBytes) throws IOException {
        byte[] body = readBody(exchange, maxBytes);
        return Json.object(Json.parse(new String(body, StandardCharsets.UTF_8)));
    }

    public static Multipart multipart(byte[] body, String contentType) {
        String boundary = null;
        for (String part : contentType.split(";")) {
            String trimmed = part.trim();
            if (trimmed.toLowerCase().startsWith("boundary=")) {
                boundary = trimmed.substring("boundary=".length()).trim();
                if (boundary.startsWith("\"") && boundary.endsWith("\"")) boundary = boundary.substring(1, boundary.length() - 1);
            }
        }
        if (boundary == null || boundary.isBlank()) throw new IllegalArgumentException("Отсутствует boundary multipart/form-data");
        byte[] delimiter = ("--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        byte[] headerSeparator = "\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1);
        byte[] partSeparator = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        Map<String, String> fields = new LinkedHashMap<>();
        String filename = null, fileType = "application/octet-stream";
        byte[] file = null;
        int cursor = 0;
        while (true) {
            int start = indexOf(body, delimiter, cursor);
            if (start < 0) break;
            int after = start + delimiter.length;
            if (after + 2 <= body.length && body[after] == '-' && body[after + 1] == '-') break;
            if (after + 2 <= body.length && body[after] == '\r' && body[after + 1] == '\n') after += 2;
            int headerEnd = indexOf(body, headerSeparator, after);
            if (headerEnd < 0) break;
            String headers = new String(body, after, headerEnd - after, StandardCharsets.ISO_8859_1);
            int dataStart = headerEnd + headerSeparator.length;
            int next = indexOf(body, partSeparator, dataStart);
            if (next < 0) break;
            int dataEnd = next;
            String disposition = headerValue(headers, "Content-Disposition");
            String name = quotedParam(disposition, "name");
            String partFilename = quotedParam(disposition, "filename");
            String partContentType = headerValue(headers, "Content-Type");
            byte[] value = java.util.Arrays.copyOfRange(body, dataStart, dataEnd);
            if (partFilename != null) {
                filename = partFilename;
                if (partContentType != null && !partContentType.isBlank()) fileType = partContentType.trim();
                file = value;
            } else if (name != null) {
                fields.put(name, new String(value, StandardCharsets.UTF_8));
            }
            cursor = next + 2; // пропускаем CRLF, следующая итерация найдёт сам boundary
        }
        return new Multipart(fields, filename, fileType, file);
    }

    public static void sendJson(HttpExchange exchange, int status, Object body) throws IOException {
        byte[] bytes = Json.stringify(body).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    public static void sendText(HttpExchange exchange, int status, String contentType, String text) throws IOException {
        sendBytes(exchange, status, contentType, text.getBytes(StandardCharsets.UTF_8));
    }

    public static void sendBytes(HttpExchange exchange, int status, String contentType, byte[] bytes) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    public static void sendEmpty(HttpExchange exchange, int status) throws IOException {
        exchange.sendResponseHeaders(status, -1);
    }

    public static void sendError(HttpExchange exchange, int status, String code, String message, String service, Map<String, Object> details) throws IOException {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        if (service != null) error.put("service", service);
        if (details != null && !details.isEmpty()) error.put("details", details);
        if (status == 503) exchange.getResponseHeaders().set("Retry-After", "5");
        sendJson(exchange, status, Map.of("error", error, "requestId", requestId(exchange)));
    }

    public static Map<String, String> query(HttpExchange exchange) {
        Map<String, String> result = new LinkedHashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isBlank()) return result;
        for (String pair : raw.split("&")) {
            String[] kv = pair.split("=", 2);
            result.put(decode(kv[0]), kv.length > 1 ? decode(kv[1]) : "");
        }
        return result;
    }

    public static String decode(String value) { return URLDecoder.decode(value, StandardCharsets.UTF_8); }
    public static String encode(String value) { return java.net.URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20"); }

    public static String headerValue(String headers, String name) {
        for (String line : headers.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().equalsIgnoreCase(name)) return line.substring(colon + 1).trim();
        }
        return null;
    }

    private static String quotedParam(String header, String key) {
        if (header == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:^|;)\\s*" + key + "=\"([^\"]*)\"", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(header);
        if (m.find()) return m.group(1);
        m = java.util.regex.Pattern.compile("(?:^|;)\\s*" + key + "=([^;]+)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(header);
        return m.find() ? m.group(1).trim() : null;
    }

    private static int indexOf(byte[] haystack, byte[] needle, int from) {
        outer: for (int i = Math.max(0, from); i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) if (haystack[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static long parseLong(String value, long fallback) {
        try { return value == null ? fallback : Long.parseLong(value); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    public static Map<String, Object> map(Object... pairs) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pairs.length; i += 2) map.put(String.valueOf(pairs[i]), pairs[i + 1]);
        return map;
    }

    public static String pathSegment(String rawPath, int index) {
        String[] parts = rawPath.split("/");
        return index < parts.length ? parts[index] : "";
    }

    public static String cleanFileName(String input) {
        if (input == null || input.isBlank()) return "file";
        String normal = input.replace('\\', '/');
        normal = normal.substring(normal.lastIndexOf('/') + 1);
        StringBuilder out = new StringBuilder();
        normal.codePoints().filter(cp -> !Character.isISOControl(cp)).limit(200).forEach(out::appendCodePoint);
        return out.length() == 0 ? "file" : out.toString();
    }

    public static final class BodyTooLargeException extends IOException {
        public BodyTooLargeException(String message) { super(message); }
    }
}
