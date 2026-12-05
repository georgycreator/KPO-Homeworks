package ru.vyshbuild.store;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import ru.vyshbuild.common.HttpSupport;
import ru.vyshbuild.common.Json;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** File Store: единственный владелец файлов артефактов и их метаданных. */
public final class FileStoreApplication {
    private static final Logger LOG = Logger.getLogger(FileStoreApplication.class.getName());
    private static final Pattern UUID_PATTERN = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final long ORPHAN_AGE_SECONDS = 600;

    private final Path dataDir;
    private final Path filesDir;
    private final Path metaDir;
    private final int maxFileMb;

    private FileStoreApplication(Path dataDir, int maxFileMb) throws IOException {
        this.dataDir = dataDir;
        this.filesDir = dataDir.resolve("files");
        this.metaDir = dataDir.resolve("meta");
        this.maxFileMb = maxFileMb;
        Files.createDirectories(filesDir);
        Files.createDirectories(metaDir);
        LOG.info("startup sweep removed " + sweepOrphans() + " orphan file(s)");
    }

    public static void main(String[] args) throws Exception {
        Path data = Path.of(System.getenv().getOrDefault("DATA_DIR", "./data"));
        int maxMb = envInt("MAX_FILE_MB", 20);
        int port = envInt("PORT", 8081);
        FileStoreApplication app = new FileStoreApplication(data, maxMb);
        HttpServer server = HttpSupport.server(port, "file-store", app::handle);
        server.start();
        LOG.info("File Store listening on " + port + ", data=" + data.toAbsolutePath());
    }

    private void handle(HttpExchange exchange) throws Exception {
        String method = exchange.getRequestMethod();
        String path = exchange.getRequestURI().getPath();
        if ("GET".equals(method) && "/health".equals(path)) {
            HttpSupport.sendJson(exchange, 200, HttpSupport.map("service", "file-store", "status", "UP"));
            return;
        }
        if ("POST".equals(method) && "/files".equals(path)) {
            upload(exchange);
            return;
        }
        if (path.matches("/files/[^/]+/meta") && "GET".equals(method)) {
            String fileId = path.split("/")[2];
            Map<String, Object> meta = loadMeta(fileId);
            if (meta == null) {
                HttpSupport.sendError(exchange, 404, "FILE_NOT_FOUND", "Файл " + fileId + " не найден", null, null);
            } else HttpSupport.sendJson(exchange, 200, meta);
            return;
        }
        if (path.matches("/files/[^/]+") && "GET".equals(method)) {
            download(exchange, path.split("/")[2]);
            return;
        }
        if (path.matches("/files/[^/]+") && "DELETE".equals(method)) {
            delete(exchange, path.split("/")[2]);
            return;
        }
        HttpSupport.sendError(exchange, path.equals("/health") ? 405 : 404,
                path.equals("/health") ? "METHOD_NOT_ALLOWED" : "NOT_FOUND",
                path.equals("/health") ? "Метод не поддерживается" : "Ресурс не найден", null, null);
    }

    private void upload(HttpExchange exchange) throws Exception {
        byte[] body = HttpSupport.readBody(exchange, (long) maxFileMb * 1024 * 1024 + 128 * 1024);
        HttpSupport.Multipart multipart = HttpSupport.multipart(body, exchange.getRequestHeaders().getFirst("Content-Type"));
        if (multipart.fileBytes() == null || multipart.filename() == null || multipart.filename().isBlank()) {
            HttpSupport.sendError(exchange, 400, "MISSING_FILE", "Ожидается multipart-поле 'file'", null, null);
            return;
        }
        byte[] content = multipart.fileBytes();
        if (content.length > (long) maxFileMb * 1024 * 1024) {
            HttpSupport.sendError(exchange, 413, "FILE_TOO_LARGE", "Максимальный размер файла — " + maxFileMb + " МБ", null, null);
            return;
        }

        String fileId = UUID.randomUUID().toString();
        String filename = HttpSupport.cleanFileName(multipart.filename());
        String sha256 = sha256(content);
        Path dataPath = filesDir.resolve(fileId);
        Path tmpPath = filesDir.resolve(fileId + ".part");
        Path metaPath = metaDir.resolve(fileId + ".json");
        Path metaTmp = metaDir.resolve(fileId + ".json.tmp");

        try {
            Files.write(tmpPath, content);
            atomicMove(tmpPath, dataPath);
            Map<String, Object> meta = HttpSupport.map(
                    "fileId", fileId,
                    "filename", filename,
                    "size", content.length,
                    "sha256", sha256,
                    "contentType", multipart.contentType() == null ? "application/octet-stream" : multipart.contentType(),
                    "createdAt", Instant.now().toString());
            Files.writeString(metaTmp, Json.stringify(meta), StandardCharsets.UTF_8);
            atomicMove(metaTmp, metaPath); // метаданные публикуются последними
            exchange.getResponseHeaders().set("Location", "/files/" + fileId);
            HttpSupport.sendJson(exchange, 201, meta);
            LOG.info(() -> "stored " + fileId + " (" + content.length + " bytes) requestId=" + HttpSupport.requestId(exchange));
        } catch (Exception e) {
            Files.deleteIfExists(tmpPath);
            Files.deleteIfExists(metaTmp);
            Files.deleteIfExists(metaPath);
            Files.deleteIfExists(dataPath);
            throw e;
        }
    }

    private void download(HttpExchange exchange, String fileId) throws Exception {
        Map<String, Object> meta = loadMeta(fileId);
        if (meta == null) {
            HttpSupport.sendError(exchange, 404, "FILE_NOT_FOUND", "Файл " + fileId + " не найден", null, null);
            return;
        }
        Path path = filesDir.resolve(fileId);
        if (!Files.isRegularFile(path)) {
            HttpSupport.sendError(exchange, 410, "FILE_CORRUPTED", "Метаданные файла есть, но содержимое утрачено", null, null);
            return;
        }
        String filename = String.valueOf(meta.get("filename"));
        exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename*=UTF-8''" + HttpSupport.encode(filename));
        HttpSupport.sendBytes(exchange, 200, "application/octet-stream", Files.readAllBytes(path));
    }

    private void delete(HttpExchange exchange, String fileId) throws Exception {
        if (!UUID_PATTERN.matcher(fileId).matches()) {
            HttpSupport.sendError(exchange, 404, "FILE_NOT_FOUND", "Файл не найден", null, null);
            return;
        }
        Files.deleteIfExists(metaDir.resolve(fileId + ".json"));
        Files.deleteIfExists(metaDir.resolve(fileId + ".json.tmp"));
        Files.deleteIfExists(filesDir.resolve(fileId));
        HttpSupport.sendEmpty(exchange, 204); // DELETE идемпотентен: повторная компенсация безопасна
    }

    private Map<String, Object> loadMeta(String fileId) throws IOException {
        if (fileId == null || !UUID_PATTERN.matcher(fileId).matches()) return null;
        Path path = metaDir.resolve(fileId + ".json");
        if (!Files.isRegularFile(path)) return null;
        return Json.object(Json.parse(Files.readString(path, StandardCharsets.UTF_8)));
    }

    private int sweepOrphans() throws IOException {
        int removed = 0;
        long cutoff = Instant.now().getEpochSecond() - ORPHAN_AGE_SECONDS;
        try (Stream<Path> paths = Files.list(filesDir)) {
            for (Path path : paths.toList()) {
                String name = path.getFileName().toString();
                String id = name.endsWith(".part") ? name.substring(0, name.length() - 5) : name;
                boolean orphan = name.endsWith(".part") || !Files.exists(metaDir.resolve(id + ".json"));
                if (orphan && Files.getLastModifiedTime(path).toInstant().getEpochSecond() < cutoff) {
                    Files.deleteIfExists(path);
                    removed++;
                }
            }
        }
        try (Stream<Path> paths = Files.list(metaDir)) {
            for (Path path : paths.toList()) {
                String name = path.getFileName().toString();
                boolean temporary = name.endsWith(".tmp");
                String id = name.endsWith(".json") ? name.substring(0, name.length() - 5) : name;
                boolean orphan = temporary || !Files.exists(filesDir.resolve(id));
                if (orphan && Files.getLastModifiedTime(path).toInstant().getEpochSecond() < cutoff) {
                    Files.deleteIfExists(path);
                    removed++;
                }
            }
        }
        return removed;
    }

    private static String sha256(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static void atomicMove(Path source, Path target) throws IOException {
        try { Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
        catch (AtomicMoveNotSupportedException e) { Files.move(source, target, StandardCopyOption.REPLACE_EXISTING); }
    }

    private static int envInt(String name, int fallback) {
        try { return Integer.parseInt(System.getenv().getOrDefault(name, String.valueOf(fallback))); }
        catch (NumberFormatException ignored) { return fallback; }
    }
}
