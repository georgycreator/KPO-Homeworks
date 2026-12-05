package ru.vyshbuild.tests;

import ru.vyshbuild.common.Json;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

/** End-to-end smoke tests. Run after `docker compose up -d`. */
public final class SmokeTest {
    private static final String BASE = System.getenv().getOrDefault("BASE_URL", "http://localhost:8080");
    private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        HttpResponse<byte[]> health = get("/health/deps");
        check("all dependencies report healthy", health.statusCode() == 200);

        byte[] good = Files.readAllBytes(Path.of("samples", "good-java.zip"));
        byte[] bad = Files.readAllBytes(Path.of("samples", "readme-only.zip"));
        String key = UUID.randomUUID().toString();
        HttpResponse<byte[]> created = submit("smoke_student", "java-smoke", "good-java.zip", good, key);
        Map<String, Object> createdJson = object(created);
        Map<String, Object> report = Json.object(createdJson.get("report"));
        String submissionId = String.valueOf(createdJson.get("submissionId"));
        String reportId = String.valueOf(report.get("reportId"));
        String fileId = String.valueOf(report.get("fileId"));
        check("valid Java ZIP is accepted with HTTP 201", created.statusCode() == 201);
        check("valid Java ZIP receives SUCCESS report", Boolean.TRUE.equals(report.get("success")));

        check("report endpoint returns 200", get("/reports/" + reportId).statusCode() == 200);
        check("submission endpoint returns 200", get("/submissions/" + submissionId).statusCode() == 200);
        HttpResponse<byte[]> replay = submit("smoke_student", "java-smoke", "good-java.zip", good, key);
        check("same Idempotency-Key and same bytes replays with 200", replay.statusCode() == 200 && "true".equalsIgnoreCase(replay.headers().firstValue("Idempotent-Replay").orElse("")));
        HttpResponse<byte[]> conflict = submit("smoke_student", "java-smoke", "different.zip", bad, key);
        check("same Idempotency-Key and different bytes returns 409", conflict.statusCode() == 409);

        HttpResponse<byte[]> badSubmission = submit("smoke_student_2", "java-smoke", "readme-only.zip", bad, UUID.randomUUID().toString());
        Map<String, Object> badJson = object(badSubmission);
        Map<String, Object> badReport = Json.object(badJson.get("report"));
        check("invalid archive is accepted as a submission with HTTP 201", badSubmission.statusCode() == 201);
        check("invalid project has business status FAILED", Boolean.FALSE.equals(badReport.get("success")));

        check("assignment summary includes both attempts", get("/assignments/java-smoke/reports?latest=true").statusCode() == 200);
        check("file metadata endpoint returns 200", get("/files/" + fileId + "/meta").statusCode() == 200);
        HttpResponse<byte[]> downloaded = get("/files/" + fileId);
        check("download returns original archive bytes", downloaded.statusCode() == 200 && java.util.Arrays.equals(downloaded.body(), good));
        HttpResponse<byte[]> card = get("/reports/" + reportId + "/card");
        check("HTML report card renders", card.statusCode() == 200 && new String(card.body(), StandardCharsets.UTF_8).contains("Лог проверок"));
        HttpResponse<byte[]> dashboard = get("/assignments/java-smoke/dashboard?latest=true");
        check("HTML assignment dashboard renders", dashboard.statusCode() == 200 && new String(dashboard.body(), StandardCharsets.UTF_8).contains("Задание java-smoke"));

        System.out.printf("\nE2E RESULT: %d passed, %d failed%n", passed, failed);
        if (failed > 0) System.exit(1);
    }

    private static HttpResponse<byte[]> submit(String student, String assignment, String filename, byte[] file, String key) throws Exception {
        String boundary = "Smoke" + UUID.randomUUID().toString().replace("-", "");
        java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        addField(body, boundary, "studentId", student);
        addField(body, boundary, "assignmentId", assignment);
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\nContent-Type: application/zip\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        body.write(file);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.ISO_8859_1));
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + "/submissions")).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static void addField(java.io.ByteArrayOutputStream out, String boundary, String name, String value) throws Exception {
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private static HttpResponse<byte[]> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(BASE + path)).timeout(Duration.ofSeconds(20)).GET().build();
        return CLIENT.send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static Map<String, Object> object(HttpResponse<byte[]> response) {
        return Json.object(Json.parse(new String(response.body(), StandardCharsets.UTF_8)));
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("[PASS] " + name); }
        else { failed++; System.err.println("[FAIL] " + name); }
    }
}
