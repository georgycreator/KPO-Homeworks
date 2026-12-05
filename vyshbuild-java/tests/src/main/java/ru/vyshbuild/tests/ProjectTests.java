package ru.vyshbuild.tests;

import ru.vyshbuild.analysis.ArchiveAnalyzer;
import ru.vyshbuild.analysis.ReportRepository;
import ru.vyshbuild.gateway.CompensationJournal;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Unit/regression tests using only the JDK; no test framework is required. */
public final class ProjectTests {
    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Exception {
        ArchiveAnalyzer analyzer = new ArchiveAnalyzer();
        testSample(analyzer, "good-java.zip", true, null);
        testSample(analyzer, "readme-only.zip", false, "HAS_SOURCES");
        testSample(analyzer, "no-manifest.zip", false, "BUILD_MANIFEST");
        testSample(analyzer, "no-entrypoint.zip", false, "ENTRY_POINT");
        testSample(analyzer, "manifest-mismatch.zip", false, "MANIFEST_MATCHES_SOURCES");
        testSample(analyzer, "java-syntax-error.zip", false, "SYNTAX_SANITY");
        testSample(analyzer, "path-traversal.zip", false, "SAFE_ARCHIVE");
        testSample(analyzer, "empty.zip", false, "NON_EMPTY");
        testSample(analyzer, "not-a-zip.zip", false, "VALID_ARCHIVE");
        testReportIdempotency();
        testCompensationJournalRecovery();
        testJsonCodec();

        System.out.printf("\nRESULT: %d passed, %d failed%n", passed, failed);
        if (failed > 0) System.exit(1);
    }

    private static void testSample(ArchiveAnalyzer analyzer, String filename, boolean expectedSuccess, String expectedFailedCheck) throws Exception {
        byte[] bytes = Files.readAllBytes(Path.of("samples", filename));
        Map<String, Object> result = analyzer.analyze(bytes, filename);
        boolean success = Boolean.TRUE.equals(result.get("success"));
        check(filename + " → success=" + expectedSuccess, success == expectedSuccess);
        if (expectedFailedCheck != null) {
            List<?> checks = (List<?>) result.get("checks");
            Map<?, ?> target = checks.stream().map(v -> (Map<?, ?>) v)
                    .filter(c -> expectedFailedCheck.equals(c.get("id"))).findFirst().orElseThrow();
            check(filename + " → " + expectedFailedCheck + " is FAILED", "FAILED".equals(target.get("status")));
        }
        if ("good-java.zip".equals(filename)) {
            check("good Java sample is detected as JVM", "jvm".equals(result.get("stack")));
            List<?> checks = (List<?>) result.get("checks");
            Map<?, ?> syntax = checks.stream().map(v -> (Map<?, ?>) v).filter(c -> "SYNTAX_SANITY".equals(c.get("id"))).findFirst().orElseThrow();
            check("good Java sample passes JDK syntax parser", "PASSED".equals(syntax.get("status")));
        }
    }

    private static void testReportIdempotency() throws Exception {
        Path temp = Files.createTempDirectory("vyshbuild-repository-test-");
        try {
            ReportRepository repo = new ReportRepository(temp);
            Map<String, Object> report = new java.util.LinkedHashMap<>();
            report.put("submissionId", "00000000-0000-0000-0000-000000000001");
            report.put("studentId", "tester");
            report.put("assignmentId", "hw-java");
            report.put("filename", "submission.zip");
            report.put("sha256", "a".repeat(64));
            report.put("attempt", 0);
            ReportRepository.SaveResult first = repo.saveNew(new java.util.LinkedHashMap<>(report));
            check("first submission creates report", first.created());
            ReportRepository.SaveResult second = repo.saveNew(new java.util.LinkedHashMap<>(report));
            check("same submissionId and same content replays report", !second.created() &&
                    first.report().get("reportId").equals(second.report().get("reportId")));
            Map<String, Object> changed = new java.util.LinkedHashMap<>(report);
            changed.put("sha256", "b".repeat(64));
            boolean conflict = false;
            try { repo.saveNew(changed); } catch (ReportRepository.IdempotencyConflictException expected) { conflict = true; }
            check("same submissionId with different SHA-256 conflicts", conflict);
            check("repository persisted report", repo.findBySubmissionId("00000000-0000-0000-0000-000000000001") != null);
        } finally {
            try (var files = Files.walk(temp)) {
                for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }


    private static void testCompensationJournalRecovery() throws Exception {
        AtomicBoolean storeUnavailable = new AtomicBoolean(true);
        AtomicInteger deleteCalls = new AtomicInteger();
        AtomicReference<Integer> analysisStatus = new AtomicReference<>(404);
        AtomicReference<String> analysisBody = new AtomicReference<>("{}");

        HttpServer store = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        store.createContext("/files/", exchange -> {
            if ("DELETE".equals(exchange.getRequestMethod())) {
                deleteCalls.incrementAndGet();
                if (storeUnavailable.get()) exchange.sendResponseHeaders(503, -1);
                else exchange.sendResponseHeaders(204, -1);
            } else exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        store.start();

        HttpServer analysis = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        analysis.createContext("/submissions/", exchange -> {
            byte[] body = analysisBody.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(analysisStatus.get(), analysisStatus.get() == 204 ? -1 : body.length);
            if (analysisStatus.get() != 204) exchange.getResponseBody().write(body);
            exchange.close();
        });
        analysis.start();

        Path temp = Files.createTempDirectory("vyshbuild-compensation-test-");
        String fileId = "00000000-0000-0000-0000-000000000010";
        String otherFileId = "00000000-0000-0000-0000-000000000011";
        String submissionId = "00000000-0000-0000-0000-000000000012";
        try (CompensationJournal journal = new CompensationJournal(temp,
                "http://127.0.0.1:" + store.getAddress().getPort(),
                "http://127.0.0.1:" + analysis.getAddress().getPort())) {
            journal.enqueue(fileId, submissionId, true);
            check("compensation remains journaled while Store is unavailable", !journal.tryNow(fileId) && journal.isPending(fileId));
            storeUnavailable.set(false);
            check("journal retries deletion after Store recovers", journal.tryNow(fileId) && !journal.isPending(fileId));
            check("Store DELETE was retried", deleteCalls.get() == 2);

            analysisStatus.set(200);
            analysisBody.set("{\"fileId\":\"" + otherFileId + "\"}");
            journal.enqueue(fileId, submissionId, true);
            check("orphan is deleted when existing report points to another file", journal.tryNow(fileId) && deleteCalls.get() == 3);

            analysisBody.set("{\"fileId\":\"" + fileId + "\"}");
            journal.enqueue(fileId, submissionId, true);
            check("file referenced by report is preserved", journal.tryNow(fileId) && deleteCalls.get() == 3);

            analysisStatus.set(503);
            journal.enqueue(fileId, submissionId, true);
            check("journal waits when Analysis is unavailable", !journal.tryNow(fileId) && journal.isPending(fileId) && deleteCalls.get() == 3);
        } finally {
            analysis.stop(0);
            store.stop(0);
            try (var files = Files.walk(temp)) {
                for (Path path : files.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static void testJsonCodec() {
        Object decoded = ru.vyshbuild.common.Json.parse("{\"x\":1,\"ok\":true,\"items\":[\"а\",null]}");
        String encoded = ru.vyshbuild.common.Json.stringify(decoded);
        check("JSON codec parses and serializes object/arrays/unicode", encoded.contains("\"x\":1") && encoded.contains("а"));
    }

    private static void check(String name, boolean condition) {
        if (condition) { passed++; System.out.println("[PASS] " + name); }
        else { failed++; System.err.println("[FAIL] " + name); }
    }
}
