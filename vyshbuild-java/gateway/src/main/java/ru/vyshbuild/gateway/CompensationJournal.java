package ru.vyshbuild.gateway;

import ru.vyshbuild.common.HttpSupport;
import ru.vyshbuild.common.Json;

import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.stream.Stream;

/** Долговечный журнал компенсаций Saga: удаление повторяется после восстановления Store. */
public final class CompensationJournal implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(CompensationJournal.class.getName());
    private final Path directory;
    private final String storeUrl;
    private final String analysisUrl;
    private final HttpClient client;
    private final ScheduledExecutorService scheduler;

    public CompensationJournal(Path directory, String storeUrl, String analysisUrl) throws IOException {
        this.directory = directory;
        this.storeUrl = storeUrl.replaceAll("/$", "");
        this.analysisUrl = analysisUrl.replaceAll("/$", "");
        Files.createDirectories(directory);
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "vyshbuild-compensation-reconciler");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::processPendingSafely, 5, 5, TimeUnit.SECONDS);
    }

    public void enqueue(String fileId, String submissionId, boolean verifyReportFirst) throws IOException {
        Map<String, Object> record = HttpSupport.map(
                "fileId", fileId,
                "submissionId", submissionId,
                "verifyReportFirst", verifyReportFirst,
                "createdAt", Instant.now().toString());
        Path target = directory.resolve(fileId + ".json");
        Path temp = directory.resolve(fileId + ".json.tmp");
        Files.writeString(temp, Json.stringify(record), StandardCharsets.UTF_8);
        try {
            try { Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temp); }
    }

    public boolean tryNow(String fileId) {
        Path path = directory.resolve(fileId + ".json");
        if (!Files.isRegularFile(path)) return true;
        return processOne(path);
    }

    public int pendingCount() {
        try (Stream<Path> paths = Files.list(directory)) {
            return (int) paths.filter(p -> p.getFileName().toString().endsWith(".json")).count();
        } catch (IOException e) { return -1; }
    }

    public boolean isPending(String fileId) {
        return Files.isRegularFile(directory.resolve(fileId + ".json"));
    }

    private void processPendingSafely() {
        try (Stream<Path> paths = Files.list(directory)) {
            for (Path path : paths.filter(p -> p.getFileName().toString().endsWith(".json")).toList()) processOne(path);
        } catch (Exception e) {
            LOG.warning("compensation journal scan failed: " + e.getMessage());
        }
    }

    private boolean processOne(Path recordPath) {
        try {
            Map<String, Object> record = Json.object(Json.parse(Files.readString(recordPath, StandardCharsets.UTF_8)));
            String fileId = String.valueOf(record.get("fileId"));
            String submissionId = String.valueOf(record.get("submissionId"));
            boolean verifyFirst = Json.bool(record.get("verifyReportFirst"), true);

            if (verifyFirst) {
                HttpResponse<byte[]> reportResponse = send("GET", analysisUrl + "/submissions/" + HttpSupport.encode(submissionId) + "/report", null);
                if (reportResponse == null || (reportResponse.statusCode() >= 500)) return false;
                if (reportResponse.statusCode() == 200) {
                    Map<String, Object> report = Json.object(Json.parse(new String(reportResponse.body(), StandardCharsets.UTF_8)));
                    if (fileId.equals(report.get("fileId"))) {
                        Files.deleteIfExists(recordPath); // отчёт существует и владеет именно этим файлом
                        return true;
                    }
                    // Та же заявка уже записана с другим fileId: этот объект — дубликат, его можно удалить.
                } else if (reportResponse.statusCode() != 404) {
                    return false;
                }
            }

            HttpResponse<byte[]> deleteResponse = send("DELETE", storeUrl + "/files/" + HttpSupport.encode(fileId), null);
            if (deleteResponse == null || deleteResponse.statusCode() >= 500) return false;
            if (deleteResponse.statusCode() == 204 || deleteResponse.statusCode() == 404) {
                Files.deleteIfExists(recordPath);
                LOG.info("compensated orphan file=" + fileId + " submission=" + submissionId);
                return true;
            }
            return false;
        } catch (Exception e) {
            LOG.warning("compensation retry failed for " + recordPath.getFileName() + ": " + e.getMessage());
            return false;
        }
    }

    private HttpResponse<byte[]> send(String method, String url, byte[] body) {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(3));
            if (body == null) builder.method(method, HttpRequest.BodyPublishers.noBody());
            else builder.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
            return client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (Exception e) { return null; }
    }

    @Override public void close() { scheduler.shutdownNow(); }
}
