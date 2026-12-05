package ru.vyshbuild.analysis;

import ru.vyshbuild.common.HttpSupport;
import ru.vyshbuild.common.Json;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/** Файловый репозиторий отчётов. Данные принадлежат только File Analysis. */
public final class ReportRepository {
    private final Path reportsDir;
    private final Object lock = new Object();

    public ReportRepository(Path dataDir) throws IOException {
        this.reportsDir = dataDir.resolve("reports");
        Files.createDirectories(reportsDir);
    }

    public Map<String, Object> findByReportId(String reportId) throws IOException {
        if (reportId == null || !reportId.matches("^[0-9a-f-]{36}$")) return null;
        Path path = reportsDir.resolve(reportId + ".json");
        if (!Files.isRegularFile(path)) return null;
        return Json.object(Json.parse(Files.readString(path, StandardCharsets.UTF_8)));
    }

    public Map<String, Object> findBySubmissionId(String submissionId) throws IOException {
        synchronized (lock) {
            for (Map<String, Object> report : allReports()) {
                if (submissionId.equals(report.get("submissionId"))) return report;
            }
        }
        return null;
    }

    public SaveResult saveNew(Map<String, Object> candidate) throws IOException, IdempotencyConflictException {
        synchronized (lock) {
            String submissionId = String.valueOf(candidate.get("submissionId"));
            Map<String, Object> existing = findBySubmissionIdUnlocked(submissionId);
            if (existing != null) {
                if (samePayload(existing, candidate)) return new SaveResult(existing, false);
                throw new IdempotencyConflictException("submissionId уже использован для другой сдачи");
            }
            String studentId = String.valueOf(candidate.get("studentId"));
            String assignmentId = String.valueOf(candidate.get("assignmentId"));
            int nextAttempt = allReports().stream()
                    .filter(r -> studentId.equals(r.get("studentId")) && assignmentId.equals(r.get("assignmentId")))
                    .mapToInt(r -> Json.integer(r.get("attempt"), 0)).max().orElse(0) + 1;
            candidate.put("attempt", nextAttempt);
            String reportId = UUID.randomUUID().toString();
            candidate.put("reportId", reportId);
            Path target = reportsDir.resolve(reportId + ".json");
            Path temporary = reportsDir.resolve(reportId + ".json.tmp");
            Files.writeString(temporary, Json.stringify(candidate), StandardCharsets.UTF_8);
            try {
                try { Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE); }
                catch (AtomicMoveNotSupportedException e) { Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING); }
            } finally { Files.deleteIfExists(temporary); }
            return new SaveResult(candidate, true);
        }
    }

    public List<Map<String, Object>> allReports() throws IOException {
        try (Stream<Path> paths = Files.list(reportsDir)) {
            List<Map<String, Object>> reports = new ArrayList<>();
            for (Path path : paths.filter(p -> p.getFileName().toString().endsWith(".json")).toList()) {
                try { reports.add(Json.object(Json.parse(Files.readString(path, StandardCharsets.UTF_8)))); }
                catch (RuntimeException ignored) { /* повреждённый отдельный файл не должен скрывать остальные отчёты */ }
            }
            return reports;
        }
    }

    private Map<String, Object> findBySubmissionIdUnlocked(String submissionId) throws IOException {
        for (Map<String, Object> report : allReports()) if (submissionId.equals(report.get("submissionId"))) return report;
        return null;
    }

    private static boolean samePayload(Map<String, Object> a, Map<String, Object> b) {
        return String.valueOf(a.get("studentId")).equals(String.valueOf(b.get("studentId"))) &&
                String.valueOf(a.get("assignmentId")).equals(String.valueOf(b.get("assignmentId"))) &&
                String.valueOf(a.get("sha256")).equals(String.valueOf(b.get("sha256"))) &&
                String.valueOf(a.get("filename")).equals(String.valueOf(b.get("filename")));
    }

    public record SaveResult(Map<String, Object> report, boolean created) {}
    public static final class IdempotencyConflictException extends Exception {
        public IdempotencyConflictException(String message) { super(message); }
    }
}
