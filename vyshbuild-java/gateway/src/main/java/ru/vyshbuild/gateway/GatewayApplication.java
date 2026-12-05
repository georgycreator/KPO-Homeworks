package ru.vyshbuild.gateway;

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
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Единая клиентская точка входа и синхронный оркестратор Store → Analysis. */
public final class GatewayApplication {
    private static final Logger LOG = Logger.getLogger(GatewayApplication.class.getName());
    private static final Pattern ID_PATTERN = Pattern.compile("^[A-Za-z0-9_.-]{1,64}$");
    private static final Pattern UUID_PATTERN = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private final String storeUrl;
    private final String analysisUrl;
    private final int maxUploadMb;
    private final Duration storeTimeout;
    private final Duration analysisTimeout;
    private final HttpClient client;
    private final Map<String, CircuitBreaker> breakers = new LinkedHashMap<>();
    private final CompensationJournal compensationJournal;
    private final Path webDir;
    private final Path openApiPath;

    private GatewayApplication() throws IOException {
        this.storeUrl = env("STORE_URL", "http://localhost:8081").replaceAll("/$", "");
        this.analysisUrl = env("ANALYSIS_URL", "http://localhost:8082").replaceAll("/$", "");
        this.maxUploadMb = envInt("MAX_UPLOAD_MB", 20);
        this.storeTimeout = Duration.ofSeconds(envInt("STORE_READ_TIMEOUT", 10));
        this.analysisTimeout = Duration.ofSeconds(envInt("ANALYSIS_READ_TIMEOUT", 20));
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(envInt("CONNECT_TIMEOUT", 2))).build();
        this.breakers.put("file-store", new CircuitBreaker(envInt("BREAKER_THRESHOLD", 3), envInt("BREAKER_COOLDOWN_SEC", 10)));
        this.breakers.put("file-analysis", new CircuitBreaker(envInt("BREAKER_THRESHOLD", 3), envInt("BREAKER_COOLDOWN_SEC", 10)));
        Path dataDir = Path.of(env("DATA_DIR", "./data"));
        this.compensationJournal = new CompensationJournal(dataDir.resolve("compensations"), storeUrl, analysisUrl);
        this.webDir = Path.of(env("WEB_DIR", "gateway/web"));
        this.openApiPath = Path.of(env("OPENAPI_PATH", "gateway/openapi.yaml"));
    }

    public static void main(String[] args) throws Exception {
        GatewayApplication app = new GatewayApplication();
        int port = envInt("PORT", 8080);
        HttpServer server = HttpSupport.server(port, "gateway", app::handle);
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(app.compensationJournal::close));
        LOG.info("Gateway listening on " + port + "; store=" + app.storeUrl + "; analysis=" + app.analysisUrl);
    }

    private void handle(HttpExchange exchange) throws Exception {
        try {
            String method = exchange.getRequestMethod();
            String path = exchange.getRequestURI().getPath();
            if ("GET".equals(method) && "/health".equals(path)) { health(exchange); return; }
            if ("GET".equals(method) && "/health/deps".equals(path)) { healthDeps(exchange); return; }
            if ("GET".equals(method) && "/openapi.yaml".equals(path)) { openApi(exchange); return; }
            if ("GET".equals(method) && "/docs".equals(path)) { staticPage(exchange, "swagger.html"); return; }
            if ("GET".equals(method) && "/".equals(path)) { staticPage(exchange, "index.html"); return; }
            if ("POST".equals(method) && "/submissions".equals(path)) { createSubmission(exchange); return; }
            if ("GET".equals(method) && path.matches("/submissions/[^/]+")) { getSubmission(exchange, path.split("/")[2]); return; }
            if ("GET".equals(method) && path.matches("/reports/[^/]+/card")) { reportCard(exchange, path.split("/")[2]); return; }
            if ("GET".equals(method) && path.matches("/reports/[^/]+")) { getReport(exchange, path.split("/")[2]); return; }
            if ("GET".equals(method) && path.matches("/assignments/[^/]+/reports")) { assignmentReports(exchange, path.split("/")[2]); return; }
            if ("GET".equals(method) && path.matches("/assignments/[^/]+/dashboard")) { assignmentDashboard(exchange, path.split("/")[2]); return; }
            if ("GET".equals(method) && path.matches("/files/[^/]+/meta")) { fileMeta(exchange, path.split("/")[2]); return; }
            if ("GET".equals(method) && path.matches("/files/[^/]+")) { fileDownload(exchange, path.split("/")[2]); return; }
            HttpSupport.sendError(exchange, 404, "NOT_FOUND", "Ресурс не найден", null, null);
        } catch (ServiceCallException e) {
            // Every upstream failure must be translated into a clear gateway response,
            // including calls made before/after the main analysis orchestration block.
            sendServiceError(exchange, e);
        }
    }

    private void health(HttpExchange exchange) throws IOException {
        HttpSupport.sendJson(exchange, 200, HttpSupport.map(
                "service", "gateway", "status", "UP",
                "breakers", HttpSupport.map("file-store", breakers.get("file-store").state(), "file-analysis", breakers.get("file-analysis").state()),
                "pendingCompensations", compensationJournal.pendingCount()));
    }

    private void healthDeps(HttpExchange exchange) throws IOException {
        String store = probe(storeUrl + "/health") ? "UP" : "DOWN";
        String analysis = probe(analysisUrl + "/health") ? "UP" : "DOWN";
        boolean ok = store.equals("UP") && analysis.equals("UP");
        HttpSupport.sendJson(exchange, ok ? 200 : 503, HttpSupport.map("service", "gateway", "status", ok ? "UP" : "DEGRADED",
                "dependencies", HttpSupport.map("file-store", store, "file-analysis", analysis),
                "pendingCompensations", compensationJournal.pendingCount()));
    }

    private boolean probe(String url) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(2)).GET().build();
            return client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
        } catch (Exception e) { return false; }
    }

    private void openApi(HttpExchange exchange) throws IOException {
        Path path = Files.isRegularFile(openApiPath) ? openApiPath : webDir.resolve("openapi.yaml");
        if (!Files.isRegularFile(path)) { HttpSupport.sendError(exchange, 404, "OPENAPI_NOT_FOUND", "OpenAPI файл не найден", null, null); return; }
        HttpSupport.sendBytes(exchange, 200, "application/yaml; charset=utf-8", Files.readAllBytes(path));
    }

    private void staticPage(HttpExchange exchange, String name) throws IOException {
        Path path = webDir.resolve(name);
        if (!Files.isRegularFile(path)) { HttpSupport.sendError(exchange, 404, "PAGE_NOT_FOUND", "Страница не найдена", null, null); return; }
        HttpSupport.sendBytes(exchange, 200, "text/html; charset=utf-8", Files.readAllBytes(path));
    }

    private void createSubmission(HttpExchange exchange) throws Exception {
        byte[] requestBody = HttpSupport.readBody(exchange, (long) maxUploadMb * 1024 * 1024 + 128 * 1024);
        HttpSupport.Multipart multipart;
        try { multipart = HttpSupport.multipart(requestBody, exchange.getRequestHeaders().getFirst("Content-Type")); }
        catch (IllegalArgumentException e) { HttpSupport.sendError(exchange, 400, "BAD_REQUEST", e.getMessage(), null, null); return; }
        String student = Normalizer.normalize(value(multipart.fields().get("studentId")), Normalizer.Form.NFC).trim();
        String assignment = Normalizer.normalize(value(multipart.fields().get("assignmentId")), Normalizer.Form.NFC).trim();
        String filename = HttpSupport.cleanFileName(multipart.filename());
        byte[] fileBytes = multipart.fileBytes();
        String key = value(exchange.getRequestHeaders().getFirst("Idempotency-Key")).toLowerCase(Locale.ROOT).trim();
        Map<String, Object> problems = new LinkedHashMap<>();
        if (student.isBlank() || student.length() > 128 || student.codePoints().anyMatch(Character::isISOControl))
            problems.put("studentId", "обязательное поле, до 128 символов, без управляющих символов");
        if (!ID_PATTERN.matcher(assignment).matches())
            problems.put("assignmentId", "обязательное поле: латиница, цифры, _ . - (до 64 символов)");
        if (fileBytes == null || multipart.filename() == null || multipart.filename().isBlank())
            problems.put("file", "обязательный файл в multipart-поле 'file'");
        if (!key.isBlank() && !UUID_PATTERN.matcher(key).matches()) problems.put("Idempotency-Key", "должен быть UUID");
        if (!problems.isEmpty()) {
            HttpSupport.sendError(exchange, 422, "VALIDATION_ERROR", "Некорректный запрос", null, problems);
            return;
        }
        if (fileBytes.length > (long) maxUploadMb * 1024 * 1024) {
            HttpSupport.sendError(exchange, 413, "FILE_TOO_LARGE", "Максимальный размер загрузки — " + maxUploadMb + " МБ", null, null);
            return;
        }

        String sha256 = sha256(fileBytes);
        String submissionId = key.isBlank() ? UUID.randomUUID().toString() : key;
        String requestId = HttpSupport.requestId(exchange);

        // Предварительная проверка идемпотентности до загрузки файла в Store.
        if (!key.isBlank()) {
            ServiceResponse previous = call("file-analysis", "GET", "/submissions/" + HttpSupport.encode(submissionId) + "/report", null, null, true, requestId);
            if (previous.statusCode == 200) {
                Map<String, Object> report = parseObject(previous.body);
                sendReplayOrConflict(exchange, report, student, assignment, filename, sha256);
                return;
            }
            if (previous.statusCode != 404) { relay(exchange, "file-analysis", previous, null); return; }
        }

        String submittedAt = Instant.now().toString();
        MultipartPayload storeMultipart = multipartBody("file", filename, multipart.contentType(), fileBytes);
        ServiceResponse storedResponse = call("file-store", "POST", "/files", storeMultipart.body(),
                "multipart/form-data; boundary=" + storeMultipart.boundary(), false, requestId);
        if (storedResponse.statusCode >= 400) { relay(exchange, "file-store", storedResponse, HttpSupport.map("stage", "store", "fileSaved", false)); return; }
        Map<String, Object> stored = parseObject(storedResponse.body);
        String fileId = value(stored.get("fileId"));

        Map<String, Object> payload = HttpSupport.map(
                "submissionId", submissionId, "studentId", student, "assignmentId", assignment,
                "fileId", fileId, "filename", filename, "submittedAt", submittedAt, "sha256", sha256);
        ServiceResponse analysisResponse;
        try {
            analysisResponse = call("file-analysis", "POST", "/analyze", Json.stringify(payload).getBytes(StandardCharsets.UTF_8),
                    "application/json; charset=utf-8", true, requestId);
        } catch (ServiceCallException e) {
            // Сначала проверяем, не успел ли Analysis сохранить отчёт, несмотря на потерянный ответ.
            ServiceResponse current = tryFindReport(submissionId, requestId);
            if (current != null && current.statusCode == 200) {
                Map<String, Object> report = parseObject(current.body);
                if (samePayload(report, student, assignment, filename, sha256)) {
                    if (!fileId.equals(value(report.get("fileId")))) enqueueCompensation(fileId, submissionId, true);
                    sendSubmission(exchange, 200, report, true);
                    return;
                }
                enqueueCompensation(fileId, submissionId, true);
                HttpSupport.sendError(exchange, 409, "IDEMPOTENCY_KEY_REUSED", "Этот Idempotency-Key уже использован для другой сдачи", null,
                        HttpSupport.map("submissionId", submissionId));
                return;
            }
            boolean pending = enqueueCompensation(fileId, submissionId, true);
            Map<String, Object> details = HttpSupport.map("stage", "analysis", "submissionId", submissionId,
                    "fileSaved", pending, "fileId", fileId,
                    "hint", pending ? "Результат анализа неизвестен; файл остался в хранилище и помещён в долговечный журнал сверки. После восстановления сервисов он будет проверен и лишний файл удалится автоматически." : "Файл удалён либо уже привязан к сохранённому отчёту; проверьте статус сдачи перед повторной отправкой.");
            HttpSupport.sendError(exchange, e.status, e.code, e.getMessage(), e.service, details);
            return;
        }

        if (analysisResponse.statusCode >= 400) {
            ServiceResponse current = tryFindReport(submissionId, requestId);
            if (current != null && current.statusCode == 200) {
                Map<String, Object> report = parseObject(current.body);
                if (samePayload(report, student, assignment, filename, sha256)) {
                    if (!fileId.equals(value(report.get("fileId")))) enqueueCompensation(fileId, submissionId, true);
                    sendSubmission(exchange, 200, report, true);
                    return;
                }
                enqueueCompensation(fileId, submissionId, true);
                HttpSupport.sendError(exchange, 409, "IDEMPOTENCY_KEY_REUSED", "Этот Idempotency-Key уже использован для другой сдачи", null, null);
                return;
            }
            boolean pending = enqueueCompensation(fileId, submissionId, true);
            relay(exchange, "file-analysis", analysisResponse,
                    HttpSupport.map("stage", "analysis", "submissionId", submissionId, "fileSaved", pending,
                            "hint", pending ? "Файл остался в хранилище и поставлен в долговечную очередь компенсации; очистка повторится после восстановления сервисов." : "Файл удалён либо уже привязан к отчёту."));
            return;
        }

        Map<String, Object> report = parseObject(analysisResponse.body);
        if (!samePayload(report, student, assignment, filename, sha256)) {
            enqueueCompensation(fileId, submissionId, true);
            HttpSupport.sendError(exchange, 409, "IDEMPOTENCY_KEY_REUSED", "Idempotency-Key уже использован для другого содержимого файла", null,
                    HttpSupport.map("submissionId", submissionId));
            return;
        }
        if (!fileId.equals(value(report.get("fileId")))) {
            // Конкурентный запрос с тем же ключом успел записать отчёт первым; удаляем наш дубликат.
            enqueueCompensation(fileId, submissionId, true);
            sendSubmission(exchange, 200, report, true);
            return;
        }
        int responseStatus = analysisResponse.statusCode == 200 ? 200 : 201;
        sendSubmission(exchange, responseStatus, report, false);
    }

    private void sendReplayOrConflict(HttpExchange exchange, Map<String, Object> report, String student,
                                      String assignment, String filename, String sha256) throws IOException {
        if (!samePayload(report, student, assignment, filename, sha256)) {
            HttpSupport.sendError(exchange, 409, "IDEMPOTENCY_KEY_REUSED", "Этот Idempotency-Key уже использован для другой сдачи или другого содержимого файла", null,
                    HttpSupport.map("submissionId", report.get("submissionId")));
            return;
        }
        sendSubmission(exchange, 200, report, true);
    }

    private void sendSubmission(HttpExchange exchange, int status, Map<String, Object> report, boolean replay) throws IOException {
        String submissionId = value(report.get("submissionId"));
        String reportId = value(report.get("reportId"));
        String fileId = value(report.get("fileId"));
        String assignmentId = value(report.get("assignmentId"));
        Map<String, Object> file = HttpSupport.map("fileId", fileId, "filename", report.get("filename"),
                "size", report.get("fileSize"), "sha256", report.get("sha256"));
        Map<String, Object> response = HttpSupport.map(
                "submissionId", submissionId, "studentId", report.get("studentId"), "assignmentId", assignmentId,
                "submittedAt", report.get("submittedAt"), "attempt", report.get("attempt"), "file", file,
                "report", report, "links", links(submissionId, reportId, fileId, assignmentId));
        exchange.getResponseHeaders().set("Location", "/submissions/" + submissionId);
        if (replay) exchange.getResponseHeaders().set("Idempotent-Replay", "true");
        HttpSupport.sendJson(exchange, status, response);
    }

    private static Map<String, Object> links(String submissionId, String reportId, String fileId, String assignmentId) {
        String aid = HttpSupport.encode(assignmentId);
        return HttpSupport.map("submission", "/submissions/" + HttpSupport.encode(submissionId),
                "report", "/reports/" + HttpSupport.encode(reportId), "reportCard", "/reports/" + HttpSupport.encode(reportId) + "/card",
                "file", "/files/" + HttpSupport.encode(fileId), "assignmentReports", "/assignments/" + aid + "/reports",
                "assignmentDashboard", "/assignments/" + aid + "/dashboard");
    }

    private ServiceResponse tryFindReport(String submissionId, String requestId) {
        try { return call("file-analysis", "GET", "/submissions/" + HttpSupport.encode(submissionId) + "/report", null, null, true, requestId); }
        catch (ServiceCallException ignored) { return null; }
    }

    private boolean enqueueCompensation(String fileId, String submissionId, boolean verifyFirst) {
        try {
            compensationJournal.enqueue(fileId, submissionId, verifyFirst);
            compensationJournal.tryNow(fileId);
            return compensationJournal.isPending(fileId);
        } catch (IOException e) {
            LOG.severe("cannot persist compensation for file=" + fileId + ": " + e.getMessage());
            // Не удалось записать журнал — нельзя утверждать, что файл удалён.
            return true;
        }
    }

    private static boolean samePayload(Map<String, Object> report, String student, String assignment, String filename, String sha256) {
        return student.equals(value(report.get("studentId"))) && assignment.equals(value(report.get("assignmentId"))) &&
                filename.equals(value(report.get("filename"))) && sha256.equals(value(report.get("sha256")));
    }

    private void getSubmission(HttpExchange exchange, String submissionId) throws IOException {
        try {
            ServiceResponse response = call("file-analysis", "GET", "/submissions/" + HttpSupport.encode(submissionId) + "/report", null, null, true, HttpSupport.requestId(exchange));
            if (response.statusCode >= 400) { relay(exchange, "file-analysis", response, null); return; }
            Map<String, Object> report = parseObject(response.body);
            HttpSupport.sendJson(exchange, 200, HttpSupport.map("submissionId", submissionId, "report", report,
                    "links", links(submissionId, value(report.get("reportId")), value(report.get("fileId")), value(report.get("assignmentId")))));
        } catch (ServiceCallException e) { sendServiceError(exchange, e); }
    }

    private void getReport(HttpExchange exchange, String reportId) throws IOException {
        try {
            ServiceResponse response = call("file-analysis", "GET", "/reports/" + HttpSupport.encode(reportId), null, null, true, HttpSupport.requestId(exchange));
            if (response.statusCode >= 400) relay(exchange, "file-analysis", response, null);
            else HttpSupport.sendBytes(exchange, 200, "application/json; charset=utf-8", response.body);
        } catch (ServiceCallException e) { sendServiceError(exchange, e); }
    }

    private void assignmentReports(HttpExchange exchange, String assignmentId) throws IOException {
        Map<String, String> query = HttpSupport.query(exchange);
        try {
            ServiceResponse response = call("file-analysis", "GET", "/assignments/" + HttpSupport.encode(assignmentId) + "/reports" + queryString(query), null, null, true, HttpSupport.requestId(exchange));
            if (response.statusCode >= 400) relay(exchange, "file-analysis", response, null);
            else HttpSupport.sendBytes(exchange, 200, "application/json; charset=utf-8", response.body);
        } catch (ServiceCallException e) { sendServiceError(exchange, e); }
    }

    private void fileMeta(HttpExchange exchange, String fileId) throws IOException {
        try {
            ServiceResponse response = call("file-store", "GET", "/files/" + HttpSupport.encode(fileId) + "/meta", null, null, true, HttpSupport.requestId(exchange));
            if (response.statusCode >= 400) relay(exchange, "file-store", response, null);
            else HttpSupport.sendBytes(exchange, 200, "application/json; charset=utf-8", response.body);
        } catch (ServiceCallException e) { sendServiceError(exchange, e); }
    }

    private void fileDownload(HttpExchange exchange, String fileId) throws IOException {
        try {
            ServiceResponse response = call("file-store", "GET", "/files/" + HttpSupport.encode(fileId), null, null, true, HttpSupport.requestId(exchange));
            if (response.statusCode >= 400) { relay(exchange, "file-store", response, null); return; }
            exchange.getResponseHeaders().set("Content-Disposition", response.headers.getOrDefault("content-disposition", "attachment; filename=artifact.zip"));
            exchange.getResponseHeaders().set("Content-Length", String.valueOf(response.body.length));
            HttpSupport.sendBytes(exchange, 200, "application/octet-stream", response.body);
        } catch (ServiceCallException e) { sendServiceError(exchange, e); }
    }

    private void reportCard(HttpExchange exchange, String reportId) throws IOException {
        try {
            ServiceResponse response = call("file-analysis", "GET", "/reports/" + HttpSupport.encode(reportId), null, null, true, HttpSupport.requestId(exchange));
            if (response.statusCode >= 400) { relay(exchange, "file-analysis", response, null); return; }
            renderCard(exchange, parseObject(response.body));
        } catch (ServiceCallException e) { sendServiceError(exchange, e); }
    }

    private void assignmentDashboard(HttpExchange exchange, String assignmentId) throws IOException {
        Map<String, String> query = new LinkedHashMap<>(HttpSupport.query(exchange));
        query.put("details", "false");
        try {
            ServiceResponse response = call("file-analysis", "GET", "/assignments/" + HttpSupport.encode(assignmentId) + "/reports" + queryString(query), null, null, true, HttpSupport.requestId(exchange));
            if (response.statusCode >= 400) { relay(exchange, "file-analysis", response, null); return; }
            renderDashboard(exchange, parseObject(response.body));
        } catch (ServiceCallException e) { sendServiceError(exchange, e); }
    }

    private ServiceResponse call(String service, String method, String path, byte[] body, String contentType,
                                 boolean retryable, String requestId) throws ServiceCallException {
        String base = service.equals("file-store") ? storeUrl : analysisUrl;
        Duration timeout = service.equals("file-store") ? storeTimeout : analysisTimeout;
        CircuitBreaker breaker = breakers.get(service);
        if (!breaker.allow()) throw new ServiceCallException(service, "CIRCUIT_OPEN", "Сервис " + service + " временно отключён circuit breaker", 503);
        int retries = retryable ? 1 : 0;
        ServiceCallException last = null;
        for (int attempt = 0; attempt <= retries; attempt++) {
            try {
                HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base + path)).timeout(timeout)
                        .header("X-Request-Id", requestId);
                if (contentType != null) builder.header("Content-Type", contentType);
                if (body == null) builder.method(method, HttpRequest.BodyPublishers.noBody());
                else builder.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
                HttpResponse<byte[]> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
                Map<String, Object> json = tryParseObject(response.body());
                Map<String, Object> error = json == null ? Map.of() : safeObject(json.get("error"));
                String dependency = value(error.get("service"));
                boolean dependencyFailure = response.statusCode() >= 500 && !dependency.isBlank() && !dependency.equals(service);
                if (response.statusCode() >= 500 && !dependencyFailure) {
                    last = new ServiceCallException(service, "UPSTREAM_ERROR", "Сервис " + service + " вернул " + response.statusCode(), 502);
                    breaker.failure();
                    if (attempt < retries) { sleep(200L * (attempt + 1)); continue; }
                    throw last;
                }
                breaker.success();
                Map<String, String> headers = new LinkedHashMap<>();
                response.headers().map().forEach((k, v) -> { if (!v.isEmpty()) headers.put(k.toLowerCase(Locale.ROOT), v.get(0)); });
                return new ServiceResponse(response.statusCode(), response.body(), headers);
            } catch (java.net.http.HttpTimeoutException e) {
                last = new ServiceCallException(service, "UPSTREAM_TIMEOUT", "Сервис " + service + " не ответил за отведённое время", 504);
            } catch (ConnectException e) {
                last = new ServiceCallException(service, "SERVICE_UNAVAILABLE", "Сервис " + service + " недоступен", 503);
            } catch (IOException e) {
                last = new ServiceCallException(service, "SERVICE_UNAVAILABLE", "Не удалось связаться с сервисом " + service, 503);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                last = new ServiceCallException(service, "SERVICE_UNAVAILABLE", "Вызов сервиса " + service + " прерван", 503);
            }
            breaker.failure();
            if (attempt < retries) { sleep(200L * (attempt + 1)); continue; }
        }
        LOG.warning(method + " " + service + path + " failed: " + (last == null ? "unknown" : last.code) + " requestId=" + requestId);
        throw last == null ? new ServiceCallException(service, "SERVICE_UNAVAILABLE", "Сервис недоступен", 503) : last;
    }

    private void relay(HttpExchange exchange, String service, ServiceResponse response, Map<String, Object> details) throws IOException {
        Map<String, Object> body = tryParseObject(response.body);
        Map<String, Object> error = body == null ? Map.of() : safeObject(body.get("error"));
        String code = value(error.get("code"));
        String message = value(error.get("message"));
        String sourceService = value(error.get("service"));
        if (code.isBlank()) code = "UPSTREAM_REJECTED";
        if (message.isBlank()) message = "Сервис " + service + " отклонил запрос";
        Map<String, Object> mergedDetails = details;
        if (details != null && error.get("details") instanceof Map<?, ?>) {
            Map<String, Object> copy = new LinkedHashMap<>(details);
            copy.putAll(safeObject(error.get("details")));
            mergedDetails = copy;
        }
        HttpSupport.sendError(exchange, response.statusCode, code, message, sourceService.isBlank() ? service : sourceService, mergedDetails);
    }

    private void sendServiceError(HttpExchange exchange, ServiceCallException e) throws IOException {
        HttpSupport.sendError(exchange, e.status, e.code, e.getMessage(), e.service, null);
    }

    private void renderCard(HttpExchange exchange, Map<String, Object> report) throws IOException {
        boolean success = Json.bool(report.get("success"), false);
        int score = Json.integer(report.get("score"), 0);
        String color = success ? "#0e9f6e" : "#d92d20";
        StringBuilder html = pageStart("Билд " + escape(shortId(report.get("submissionId"))) + " — ВышBuild");
        html.append("<nav><a href='/'>← Новая сдача</a><a href='/assignments/").append(escape(value(report.get("assignmentId")))).append("/dashboard?latest=true'>Сводка</a><a href='/reports/").append(escape(value(report.get("reportId")))).append("'>JSON</a></nav>");
        html.append("<section class='card'><div style='display:flex;gap:22px;align-items:center;flex-wrap:wrap'><div style='width:104px;height:104px;border-radius:50%;display:grid;place-items:center;background:conic-gradient(").append(color).append(' ').append(score).append("%,var(--line) 0)'><span style='width:80px;height:80px;border-radius:50%;background:var(--surface);display:grid;place-items:center;font-size:24px;font-weight:700'>").append(score).append("</span></div><div><span class='badge ").append(success ? "ok" : "bad").append("'>").append(success ? "✓ Билд зелёный" : "✕ Билд красный").append("</span><h1>").append(escape(value(report.get("studentId")))).append(" · ").append(escape(value(report.get("assignmentId")))).append("</h1><div class='muted'>").append(escape(value(report.get("summary")))).append("</div></div></div>");
        Map<String, Object> stats = safeObject(report.get("stats"));
        html.append("<div class='tiles'>");
        appendMeta(html, "Попытка", "#" + value(report.get("attempt")));
        appendMeta(html, "Файл", value(report.get("filename")) + " (" + value(report.get("fileSize")) + " Б)");
        appendMeta(html, "Стек", value(report.get("stack")).isBlank() ? "—" : value(report.get("stack")));
        appendMeta(html, "Сдано", value(report.get("submittedAt")));
        appendMeta(html, "Проверено", value(report.get("analyzedAt")) + " (" + value(report.get("durationMs")) + " мс)");
        appendMeta(html, "Исходники", value(stats.get("sourceFiles")) + " из " + value(stats.get("entries")));
        html.append("</div></section><h2>Лог проверок</h2><section class='card'>");
        Object checksValue = report.get("checks");
        if (checksValue instanceof List<?> checks) for (Object item : checks) {
            Map<String, Object> check = safeObject(item);
            String status = value(check.get("status"));
            String badge = switch (status) { case "PASSED" -> "ok"; case "FAILED" -> "bad"; case "WARNING" -> "warn"; default -> "skip"; };
            String icon = switch (status) { case "PASSED" -> "✓"; case "FAILED" -> "✕"; case "WARNING" -> "!"; default -> "–"; };
            html.append("<div class='check'><b>").append(icon).append("</b><div><strong>").append(escape(value(check.get("title")))).append("</strong> <span class='badge ").append(badge).append("'>").append(escape(status)).append("</span><div class='muted'>").append(escape(value(check.get("detail")))).append("</div></div></div>");
        }
        html.append("</section>");
        sendPage(exchange, html.append(pageEnd()).toString());
    }

    private void renderDashboard(HttpExchange exchange, Map<String, Object> data) throws IOException {
        Map<String, Object> summary = safeObject(data.get("summary"));
        List<?> reports = data.get("reports") instanceof List<?> l ? l : List.of();
        int total = Json.integer(summary.get("total"), 0);
        int successful = Json.integer(summary.get("successful"), 0);
        boolean latest = Json.bool(data.get("latestOnly"), false);
        String assignment = value(data.get("assignmentId"));
        StringBuilder html = pageStart(escape(assignment) + " — сводка — ВышBuild");
        html.append("<nav><a href='/'>← Новая сдача</a><a href='/assignments/").append(escape(assignment)).append("/reports").append(latest ? "?latest=true" : "").append("'>JSON</a><a href='?latest=").append(latest ? "false" : "true").append("'>").append(latest ? "Показать все попытки" : "Только последние попытки").append("</a></nav>");
        html.append("<h1>Задание ").append(escape(assignment)).append("</h1><div class='muted'>").append(latest ? "Последняя попытка каждого студента" : "Все попытки").append("</div><div class='tiles'>");
        appendTile(html, "Сдач", total, "");
        appendTile(html, "Зелёных", successful, "color:var(--ok)");
        appendTile(html, "Красных", total - successful, "color:var(--bad)");
        appendTile(html, "Средний score", value(summary.get("averageScore")), "");
        html.append("</div><div class='bar'><i style='width:").append(total == 0 ? 0 : (100.0 * successful / total)).append("%'></i></div><h2>Сдачи</h2><section class='card' style='overflow-x:auto;padding:6px 10px'>");
        if (reports.isEmpty()) html.append("<p class='muted'>По этому заданию сдач пока нет.</p>");
        else {
            html.append("<table><tr><th>Студент</th><th>Поп.</th><th>Итог</th><th>Score</th><th>Стек</th><th>Что не так</th><th></th></tr>");
            for (Object row : reports) {
                Map<String, Object> r = safeObject(row);
                boolean ok = Json.bool(r.get("success"), false);
                html.append("<tr><td>").append(escape(value(r.get("studentId")))).append("</td><td>#").append(value(r.get("attempt"))).append("</td><td><span class='badge ").append(ok ? "ok" : "bad").append("'>").append(ok ? "ЗЕЛЁНЫЙ" : "КРАСНЫЙ").append("</span></td><td>").append(value(r.get("score"))).append("</td><td>").append(escape(value(r.get("stack")))).append("</td><td class='muted'>").append(ok ? "" : escape(value(r.get("summary")))).append("</td><td><a href='/reports/").append(escape(value(r.get("reportId")))).append("/card'>карточка</a></td></tr>");
            }
            html.append("</table>");
        }
        html.append("</section>");
        Map<String, Object> page = safeObject(data.get("page"));
        if (Json.integer(page.get("returned"), 0) < total) html.append("<p class='muted'>Показано ").append(value(page.get("returned"))).append(" из ").append(total).append(" (limit=").append(value(page.get("limit"))).append(", offset=").append(value(page.get("offset"))).append("). Используйте ?limit=&amp;offset=.</p>");
        sendPage(exchange, html.append(pageEnd()).toString());
    }

    private StringBuilder pageStart(String title) {
        return new StringBuilder("<!doctype html><html lang='ru'><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'><title>")
                .append(title).append("</title><style>")
                .append(":root{--bg:#f6f7f9;--surface:#fff;--text:#1b2430;--muted:#667085;--line:#e4e7ec;--ok:#0e9f6e;--ok-bg:#e6f6ef;--bad:#d92d20;--bad-bg:#fdecea;--warn:#b54708;--warn-bg:#fff4e5;--accent:#0f766e}*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:15px/1.5 system-ui,-apple-system,Segoe UI,sans-serif}main{max-width:920px;margin:0 auto;padding:28px 18px 60px}h1{font-size:24px;margin:0 0 4px}h2{font-size:16px;margin:26px 0 10px}.muted{color:var(--muted)}.card{background:var(--surface);border:1px solid var(--line);border-radius:14px;padding:20px}.badge{display:inline-block;padding:3px 12px;border-radius:99px;font-weight:600;font-size:13px}.badge.ok{background:var(--ok-bg);color:var(--ok)}.badge.bad{background:var(--bad-bg);color:var(--bad)}.badge.warn{background:var(--warn-bg);color:var(--warn)}.badge.skip{background:var(--line);color:var(--muted)}a{color:var(--accent)}table{width:100%;border-collapse:collapse}th,td{text-align:left;padding:9px 10px;border-bottom:1px solid var(--line);vertical-align:top}th{font-size:12px;color:var(--muted)}nav{margin-bottom:18px;font-size:14px}nav a{margin-right:14px}.tiles{display:grid;grid-template-columns:repeat(auto-fit,minmax(150px,1fr));gap:12px;margin:18px 0}.tile b{display:block;font-size:28px}.bar{height:10px;border-radius:99px;background:var(--bad-bg);overflow:hidden}.bar i{display:block;height:100%;background:var(--ok)}.check{display:flex;gap:12px;padding:11px 0;border-bottom:1px solid var(--line)}.check:last-child{border:0}</style></head><body><main>");
    }

    private static String pageEnd() { return "</main></body></html>"; }
    private static void appendMeta(StringBuilder html, String label, String value) { html.append("<div class='muted' style='padding:10px'>").append(escape(label)).append("<b style='display:block;color:var(--text)'>").append(escape(value)).append("</b></div>"); }
    private static void appendTile(StringBuilder html, String label, Object value, String style) { html.append("<div class='card tile'><span class='muted'>").append(escape(label)).append("</span><b style='").append(style).append("'>").append(escape(String.valueOf(value))).append("</b></div>"); }
    private static void sendPage(HttpExchange exchange, String html) throws IOException { HttpSupport.sendText(exchange, 200, "text/html; charset=utf-8", html); }

    private static MultipartPayload multipartBody(String fieldName, String filename, String mime, byte[] content) {
        String boundary = "VyshBuild" + UUID.randomUUID().toString().replace("-", "");
        byte[] prefix = ("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + fieldName + "\"; filename=\"" + filename.replace("\"", "") + "\"\r\nContent-Type: " + value(mime) + "\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1);
        byte[] suffix = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.ISO_8859_1);
        byte[] result = new byte[prefix.length + content.length + suffix.length];
        System.arraycopy(prefix, 0, result, 0, prefix.length);
        System.arraycopy(content, 0, result, prefix.length, content.length);
        System.arraycopy(suffix, 0, result, prefix.length + content.length, suffix.length);
        return new MultipartPayload(boundary, result);
    }

    private static String queryString(Map<String, String> query) {
        if (query.isEmpty()) return "";
        List<String> pairs = new ArrayList<>();
        query.forEach((k, v) -> pairs.add(HttpSupport.encode(k) + "=" + HttpSupport.encode(v)));
        return "?" + String.join("&", pairs);
    }

    private static String sha256(byte[] bytes) throws Exception { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
    private static String value(Object value) { return value == null ? "" : value.toString(); }
    private static String shortId(Object value) { String s = value(value); return s.length() > 8 ? s.substring(0, 8) : s; }
    private static Map<String, Object> parseObject(byte[] body) { return Json.object(Json.parse(new String(body, StandardCharsets.UTF_8))); }
    private static Map<String, Object> tryParseObject(byte[] body) { try { return parseObject(body); } catch (Exception e) { return null; } }
    @SuppressWarnings("unchecked") private static Map<String, Object> safeObject(Object value) { return value instanceof Map<?, ?> ? (Map<String, Object>) value : Map.of(); }
    private static String escape(String text) { return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;"); }
    private static void sleep(long millis) { try { Thread.sleep(millis); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
    private static String env(String key, String fallback) { return System.getenv().getOrDefault(key, fallback); }
    private static int envInt(String name, int fallback) { try { return Integer.parseInt(System.getenv().getOrDefault(name, String.valueOf(fallback))); } catch (NumberFormatException ignored) { return fallback; } }

    private static final class CircuitBreaker {
        private final int threshold;
        private final long cooldownNanos;
        private int failures;
        private long openedAt;
        private boolean halfOpenProbe;
        private CircuitBreaker(int threshold, long cooldownSeconds) { this.threshold = threshold; this.cooldownNanos = TimeUnit.SECONDS.toNanos(cooldownSeconds); }
        synchronized boolean allow() {
            if (openedAt == 0) return true;
            if (System.nanoTime() - openedAt < cooldownNanos || halfOpenProbe) return false;
            halfOpenProbe = true;
            return true;
        }
        synchronized void success() { failures = 0; openedAt = 0; halfOpenProbe = false; }
        synchronized void failure() { failures++; halfOpenProbe = false; if (failures >= threshold) openedAt = System.nanoTime(); }
        synchronized String state() { return openedAt == 0 ? "CLOSED" : (System.nanoTime() - openedAt < cooldownNanos ? "OPEN" : "HALF_OPEN"); }
    }

    private static final class ServiceCallException extends Exception {
        final String service;
        final String code;
        final int status;
        ServiceCallException(String service, String code, String message, int status) { super(message); this.service = service; this.code = code; this.status = status; }
    }
    private record ServiceResponse(int statusCode, byte[] body, Map<String, String> headers) {}
    private record MultipartPayload(String boundary, byte[] body) {}
}
