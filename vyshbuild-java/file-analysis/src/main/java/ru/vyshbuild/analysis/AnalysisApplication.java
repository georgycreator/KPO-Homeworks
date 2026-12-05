package ru.vyshbuild.analysis;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ru.vyshbuild.common.HttpSupport;
import ru.vyshbuild.common.Json;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/** File Analysis: эвристический анализ, хранение отчётов, аналитические запросы. */
public final class AnalysisApplication {
    private static final Logger LOG = Logger.getLogger(AnalysisApplication.class.getName());
    private final String storeUrl;
    private final Duration storeTimeout;
    private final HttpClient client;
    private final ReportRepository repository;
    private final ArchiveAnalyzer analyzer = new ArchiveAnalyzer();

    private AnalysisApplication(String storeUrl, Duration connectTimeout, Duration storeTimeout, Path dataDir) throws IOException {
        this.storeUrl = storeUrl.replaceAll("/$", "");
        this.storeTimeout = storeTimeout;
        this.client = HttpClient.newBuilder().connectTimeout(connectTimeout).build();
        this.repository = new ReportRepository(dataDir);
    }

    public static void main(String[] args) throws Exception {
        String storeUrl = System.getenv().getOrDefault("STORE_URL", "http://localhost:8081");
        Path dataDir = Path.of(System.getenv().getOrDefault("DATA_DIR", "./data"));
        int port = envInt("PORT", 8082);
        AnalysisApplication app = new AnalysisApplication(storeUrl,
                Duration.ofSeconds(envInt("STORE_CONNECT_TIMEOUT", 2)),
                Duration.ofSeconds(envInt("STORE_READ_TIMEOUT", 10)), dataDir);
        HttpServer server = HttpSupport.server(port, "file-analysis", app::handle);
        server.start();
        LOG.info("File Analysis listening on " + port + ", reports=" + dataDir.toAbsolutePath());
    }

    private void handle(HttpExchange exchange) throws Exception {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        if ("GET".equals(method) && "/health".equals(path)) {
            try {
                repository.allReports();
                HttpSupport.sendJson(exchange, 200, HttpSupport.map("service", "file-analysis", "status", "UP"));
            } catch (Exception e) {
                HttpSupport.sendJson(exchange, 503, HttpSupport.map("service", "file-analysis", "status", "DOWN", "reason", e.getMessage()));
            }
            return;
        }
        if ("POST".equals(method) && "/analyze".equals(path)) { analyze(exchange); return; }
        if ("GET".equals(method) && path.matches("/reports/[^/]+")) { getReport(exchange, path.split("/")[2]); return; }
        if ("GET".equals(method) && path.matches("/submissions/[^/]+/report")) { getBySubmission(exchange, path.split("/")[2]); return; }
        if ("GET".equals(method) && path.matches("/assignments/[^/]+/reports")) { assignmentReports(exchange, path.split("/")[2]); return; }
        HttpSupport.sendError(exchange, 404, "NOT_FOUND", "Ресурс не найден", null, null);
    }

    private void analyze(HttpExchange exchange) throws Exception {
        Map<String, Object> body;
        try { body = HttpSupport.readJson(exchange, 256 * 1024); }
        catch (Exception e) { HttpSupport.sendError(exchange, 400, "BAD_REQUEST", "Ожидается JSON-объект", null, null); return; }
        String submissionId = clean(body.get("submissionId"));
        String studentId = clean(body.get("studentId"));
        String assignmentId = clean(body.get("assignmentId"));
        String fileId = clean(body.get("fileId"));
        String filename = clean(body.get("filename"));
        String submittedAt = clean(body.get("submittedAt"));
        String expectedSha = clean(body.get("sha256")).toLowerCase(Locale.ROOT);
        if (submissionId.isBlank() || studentId.isBlank() || assignmentId.isBlank() || fileId.isBlank() ||
                filename.isBlank() || submittedAt.isBlank() || !expectedSha.matches("^[0-9a-f]{64}$")) {
            HttpSupport.sendError(exchange, 422, "VALIDATION_ERROR", "Обязательны submissionId, studentId, assignmentId, fileId, filename, submittedAt и SHA-256", null, null);
            return;
        }

        Map<String, Object> existing = repository.findBySubmissionId(submissionId);
        if (existing != null) {
            if (!sameSubmission(existing, studentId, assignmentId, filename, expectedSha)) {
                HttpSupport.sendError(exchange, 409, "IDEMPOTENCY_KEY_REUSED", "submissionId уже использован для другой сдачи", null, null);
                return;
            }
            exchange.getResponseHeaders().set("Idempotent-Replay", "true");
            HttpSupport.sendJson(exchange, 200, existing);
            return;
        }

        FetchResult fetched = fetchFile(fileId, HttpSupport.requestId(exchange));
        if (fetched.error != null) {
            HttpSupport.sendError(exchange, fetched.error.status, fetched.error.code, fetched.error.message, "file-store", null);
            return;
        }
        String actualSha = sha256(fetched.bytes);
        if (!expectedSha.equals(actualSha)) {
            HttpSupport.sendError(exchange, 409, "FILE_HASH_MISMATCH", "SHA-256 файла в Store не совпадает с метаданными сдачи", "file-store", null);
            return;
        }

        Map<String, Object> result = analyzer.analyze(fetched.bytes, filename);
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("submissionId", submissionId);
        report.put("studentId", studentId);
        report.put("assignmentId", assignmentId);
        report.put("fileId", fileId);
        report.put("filename", filename);
        report.put("fileSize", fetched.bytes.length);
        report.put("sha256", actualSha);
        report.put("submittedAt", submittedAt);
        report.put("analyzedAt", Instant.now().toString());
        report.put("status", result.get("status"));
        report.put("success", result.get("success"));
        report.put("score", result.get("score"));
        report.put("stack", result.get("stack"));
        report.put("durationMs", result.get("durationMs"));
        report.put("summary", result.get("summary"));
        report.put("stats", result.get("stats"));
        report.put("checks", result.get("checks"));

        ReportRepository.SaveResult saved;
        try { saved = repository.saveNew(report); }
        catch (ReportRepository.IdempotencyConflictException e) {
            HttpSupport.sendError(exchange, 409, "IDEMPOTENCY_KEY_REUSED", e.getMessage(), null, null);
            return;
        }
        @SuppressWarnings("unchecked") Map<String, Object> stored = saved.report();
        if (saved.created()) {
            exchange.getResponseHeaders().set("Location", "/reports/" + stored.get("reportId"));
            HttpSupport.sendJson(exchange, 201, stored);
        } else {
            exchange.getResponseHeaders().set("Idempotent-Replay", "true");
            HttpSupport.sendJson(exchange, 200, stored);
        }
        LOG.info("analyzed submission=" + submissionId + " status=" + stored.get("status") + " requestId=" + HttpSupport.requestId(exchange));
    }

    private FetchResult fetchFile(String fileId, String requestId) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(storeUrl + "/files/" + HttpSupport.encode(fileId)))
                    .timeout(storeTimeout).header("X-Request-Id", requestId).GET().build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            if (response.statusCode() == 404) return new FetchResult(null, new ApiFailure(404, "FILE_NOT_FOUND", "Файл " + fileId + " не найден в хранилище"));
            if (response.statusCode() >= 400) return new FetchResult(null, new ApiFailure(502, "STORE_ERROR", "File Store вернул " + response.statusCode()));
            return new FetchResult(response.body(), null);
        } catch (java.net.http.HttpTimeoutException e) {
            return new FetchResult(null, new ApiFailure(504, "STORE_TIMEOUT", "File Store не ответил вовремя"));
        } catch (java.net.ConnectException e) {
            return new FetchResult(null, new ApiFailure(503, "STORE_UNAVAILABLE", "File Store недоступен"));
        } catch (IOException e) {
            return new FetchResult(null, new ApiFailure(503, "STORE_UNAVAILABLE", "File Store недоступен"));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new FetchResult(null, new ApiFailure(503, "STORE_UNAVAILABLE", "Вызов File Store прерван"));
        }
    }

    private void getReport(HttpExchange exchange, String reportId) throws Exception {
        Map<String, Object> report = repository.findByReportId(reportId);
        if (report == null) HttpSupport.sendError(exchange, 404, "REPORT_NOT_FOUND", "Отчёт " + reportId + " не найден", null, null);
        else HttpSupport.sendJson(exchange, 200, report);
    }

    private void getBySubmission(HttpExchange exchange, String submissionId) throws Exception {
        Map<String, Object> report = repository.findBySubmissionId(submissionId);
        if (report == null) HttpSupport.sendError(exchange, 404, "REPORT_NOT_FOUND", "Для сдачи " + submissionId + " отчёта нет", null, null);
        else HttpSupport.sendJson(exchange, 200, report);
    }

    private void assignmentReports(HttpExchange exchange, String assignmentId) throws Exception {
        Map<String, String> query = HttpSupport.query(exchange);
        int limit = parseInt(query.get("limit"), 200, 1, 1000);
        int offset = parseInt(query.get("offset"), 0, 0, 1_000_000_000);
        if (limit < 0 || offset < 0) {
            HttpSupport.sendError(exchange, 400, "VALIDATION_ERROR", "limit должен быть 1..1000, offset — неотрицательным целым", null, null);
            return;
        }
        String status = query.get("status");
        if (status != null && !status.equals("SUCCESS") && !status.equals("FAILED")) {
            HttpSupport.sendError(exchange, 400, "VALIDATION_ERROR", "status: SUCCESS или FAILED", null, null);
            return;
        }
        String studentId = query.get("studentId");
        boolean latest = bool(query.get("latest"), false);
        boolean details = bool(query.get("details"), true);

        List<Map<String, Object>> all = repository.allReports().stream()
                .filter(r -> assignmentId.equals(r.get("assignmentId")))
                .filter(r -> studentId == null || studentId.isBlank() || studentId.equals(r.get("studentId")))
                .filter(r -> status == null || status.equals(r.get("status")))
                .toList();
        if (latest) {
            Map<String, Map<String, Object>> last = new LinkedHashMap<>();
            for (Map<String, Object> report : all) {
                String key = String.valueOf(report.get("studentId"));
                Map<String, Object> prev = last.get(key);
                if (prev == null || Json.integer(report.get("attempt"), 0) > Json.integer(prev.get("attempt"), 0)) last.put(key, report);
            }
            all = new ArrayList<>(last.values());
        }
        int total = all.size();
        int successful = (int) all.stream().filter(r -> Json.bool(r.get("success"), false)).count();
        long students = all.stream().map(r -> String.valueOf(r.get("studentId"))).distinct().count();
        double avg = all.stream().mapToInt(r -> Json.integer(r.get("score"), 0)).average().orElse(0);
        all = all.stream().sorted(Comparator.comparing((Map<String, Object> r) -> String.valueOf(r.get("submittedAt")))
                .thenComparing(r -> String.valueOf(r.get("studentId")))
                .thenComparingInt(r -> Json.integer(r.get("attempt"), 0))).toList();
        int from = Math.min(offset, all.size()), to = Math.min(from + limit, all.size());
        List<Map<String, Object>> page = new ArrayList<>();
        for (Map<String, Object> report : all.subList(from, to)) {
            Map<String, Object> copy = new LinkedHashMap<>(report);
            if (!details) copy.remove("checks");
            page.add(copy);
        }
        HttpSupport.sendJson(exchange, 200, HttpSupport.map(
                "assignmentId", assignmentId, "latestOnly", latest,
                "summary", HttpSupport.map("total", total, "successful", successful, "failed", total - successful,
                        "students", students, "averageScore", Math.round(avg * 10.0) / 10.0),
                "page", HttpSupport.map("limit", limit, "offset", offset, "returned", page.size()),
                "reports", page));
    }

    private static boolean sameSubmission(Map<String, Object> report, String student, String assignment, String filename, String sha256) {
        return student.equals(report.get("studentId")) && assignment.equals(report.get("assignmentId")) &&
                filename.equals(report.get("filename")) && sha256.equals(report.get("sha256"));
    }

    private static int parseInt(String value, int fallback, int min, int max) {
        if (value == null) return fallback;
        try { int result = Integer.parseInt(value); return result < min || result > max ? -1 : result; }
        catch (NumberFormatException e) { return -1; }
    }
    private static boolean bool(String value, boolean fallback) {
        return value == null ? fallback : value.equalsIgnoreCase("true") || value.equals("1") || value.equalsIgnoreCase("yes");
    }
    private static String clean(Object value) { return value == null ? "" : value.toString().trim(); }
    private static String sha256(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    private static int envInt(String name, int fallback) {
        try { return Integer.parseInt(System.getenv().getOrDefault(name, String.valueOf(fallback))); }
        catch (NumberFormatException ignored) { return fallback; }
    }
    private record ApiFailure(int status, String code, String message) {}
    private record FetchResult(byte[] bytes, ApiFailure error) {}
}
