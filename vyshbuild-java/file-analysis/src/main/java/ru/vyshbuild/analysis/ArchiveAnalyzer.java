package ru.vyshbuild.analysis;

import com.sun.source.util.JavacTask;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Безопасная эвристическая проверка ZIP без распаковки пользовательского кода. */
public final class ArchiveAnalyzer {
    private static final int MAX_ENTRIES = 5_000;
    private static final long MAX_UNCOMPRESSED = 200L * 1024 * 1024;
    private static final int MAX_READ_PER_FILE = 512 * 1024;
    private static final int MAX_FILES_SCANNED = 300;
    private static final long ANALYSIS_BUDGET_NANOS = TimeUnit.SECONDS.toNanos(8);

    private static final Map<String, String> SOURCE_EXT = Map.ofEntries(
            Map.entry(".java", "java"), Map.entry(".kt", "kotlin"), Map.entry(".go", "go"),
            Map.entry(".cs", "csharp"), Map.entry(".py", "python"), Map.entry(".js", "javascript"),
            Map.entry(".ts", "typescript"), Map.entry(".c", "c"), Map.entry(".h", "c"),
            Map.entry(".cpp", "cpp"), Map.entry(".cc", "cpp"), Map.entry(".hpp", "cpp"), Map.entry(".rs", "rust"));
    private static final Set<String> BRACE_LANGS = Set.of("java", "kotlin", "go", "csharp", "c", "cpp", "javascript", "typescript", "rust");
    private static final Map<String, String> MANIFEST_NAMES = Map.ofEntries(
            Map.entry("pom.xml", "jvm"), Map.entry("build.gradle", "jvm"), Map.entry("build.gradle.kts", "jvm"),
            Map.entry("settings.gradle", "jvm"), Map.entry("settings.gradle.kts", "jvm"),
            Map.entry("go.mod", "go"), Map.entry("package.json", "node"),
            Map.entry("requirements.txt", "python"), Map.entry("pyproject.toml", "python"),
            Map.entry("setup.py", "python"), Map.entry("cmakelists.txt", "cpp"),
            Map.entry("makefile", "make"), Map.entry("cargo.toml", "rust"));
    private static final Map<String, String> MANIFEST_SUFFIXES = Map.of(".csproj", "dotnet", ".fsproj", "dotnet", ".sln", "dotnet");
    private static final Map<String, Set<String>> STACK_LANGS = Map.of(
            "jvm", Set.of("java", "kotlin"), "go", Set.of("go"), "node", Set.of("javascript", "typescript"),
            "python", Set.of("python"), "dotnet", Set.of("csharp"), "cpp", Set.of("c", "cpp"), "rust", Set.of("rust"));
    private static final Map<String, Pattern> ENTRY_PATTERNS = Map.ofEntries(
            Map.entry("java", Pattern.compile("\\bstatic\\s+void\\s+main\\s*\\(")),
            Map.entry("kotlin", Pattern.compile("\\bfun\\s+main\\s*\\(")),
            Map.entry("go", Pattern.compile("\\bfunc\\s+main\\s*\\(\\s*\\)")),
            Map.entry("csharp", Pattern.compile("static\\s+(?:async\\s+)?(?:void|int|Task(?:<int>)?)\\s+Main\\s*\\(")),
            Map.entry("python", Pattern.compile("if\\s+__name__\\s*==\\s*['\"]__main__['\"]")),
            Map.entry("c", Pattern.compile("\\bint\\s+main\\s*\\(")),
            Map.entry("cpp", Pattern.compile("\\bint\\s+main\\s*\\(")),
            Map.entry("rust", Pattern.compile("\\bfn\\s+main\\s*\\(")));
    private static final Set<String> IGNORED_DIRS = Set.of("__macosx", ".git", ".idea", ".vscode");
    private static final Set<String> ARTIFACT_DIRS_ANYWHERE = Set.of("node_modules", "target", "obj", "__pycache__");
    private static final Set<String> ARTIFACT_DIRS_TOP = Set.of("bin", "build", "dist", "out");
    private static final List<String> ARTIFACT_SUFFIXES = List.of(".class", ".pyc", ".exe", ".dll", ".o", ".obj");

    private static final LinkedHashMap<String, CheckDefinition> CHECKS = new LinkedHashMap<>();
    static {
        CHECKS.put("NON_EMPTY", new CheckDefinition("Файл не пустой", "error"));
        CHECKS.put("VALID_ARCHIVE", new CheckDefinition("Файл является корректным ZIP-архивом", "error"));
        CHECKS.put("SAFE_ARCHIVE", new CheckDefinition("Архив безопасен (нет path traversal / zip-бомбы)", "error"));
        CHECKS.put("HAS_SOURCES", new CheckDefinition("В архиве есть файлы с исходным кодом", "error"));
        CHECKS.put("BUILD_MANIFEST", new CheckDefinition("Найден файл описания сборки", "error"));
        CHECKS.put("MANIFEST_MATCHES_SOURCES", new CheckDefinition("Тип проекта соответствует языку исходников", "error"));
        CHECKS.put("ENTRY_POINT", new CheckDefinition("Есть точка входа (main)", "error"));
        CHECKS.put("SYNTAX_SANITY", new CheckDefinition("Java-файлы синтаксически корректны", "error"));
        CHECKS.put("BRACE_BALANCE", new CheckDefinition("Скобки в исходниках сбалансированы", "warning"));
        CHECKS.put("README", new CheckDefinition("Есть README", "warning"));
        CHECKS.put("TESTS", new CheckDefinition("Есть тесты", "warning"));
        CHECKS.put("NO_BUILD_ARTIFACTS", new CheckDefinition("В архиве нет мусора сборки", "warning"));
    }

    public Map<String, Object> analyze(byte[] data, String filename) {
        long started = System.nanoTime();
        Context context = new Context();
        Map<String, Object> stats = HttpMaps.map("entries", 0, "sourceFiles", 0, "uncompressedBytes", 0L);
        String stack = null;
        Path temp = null;
        try {
            temp = Files.createTempFile("vyshbuild-analysis-", ".zip");
            Files.write(temp, data);
            stack = run(data.length, filename == null ? "file" : filename, temp, context, stats);
        } catch (Exception e) {
            context.set("VALID_ARCHIVE", "FAILED", "Не удалось разобрать архив: " + safeMessage(e));
        } finally {
            if (temp != null) try { Files.deleteIfExists(temp); } catch (IOException ignored) { }
        }

        List<Map<String, Object>> checks = new ArrayList<>();
        int passedWeight = 0, totalWeight = 0, failedErrors = 0, passedCount = 0;
        List<String> warnings = new ArrayList<>();
        for (Map.Entry<String, CheckDefinition> item : CHECKS.entrySet()) {
            String id = item.getKey();
            CheckDefinition definition = item.getValue();
            CheckResult result = context.results.getOrDefault(id, new CheckResult("SKIPPED", "Пропущено: не выполнено предусловие"));
            String status = "warning".equals(definition.severity) && "FAILED".equals(result.status) ? "WARNING" : result.status;
            int weight = "error".equals(definition.severity) ? 10 : 4;
            totalWeight += weight;
            if ("PASSED".equals(status)) { passedWeight += weight; passedCount++; }
            if ("WARNING".equals(status)) warnings.add(id);
            if ("error".equals(definition.severity) && ("FAILED".equals(status) || "SKIPPED".equals(status))) failedErrors++;
            checks.add(HttpMaps.map("id", id, "title", definition.title, "severity", definition.severity,
                    "status", status, "detail", result.detail));
        }
        boolean success = failedErrors == 0;
        int score = Math.round(100f * passedWeight / totalWeight);
        String summary;
        if (success) {
            summary = "Проверка успешна: пройдено " + passedCount + "/" + checks.size() + " проверок" +
                    (warnings.isEmpty() ? "" : ", предупреждения: " + String.join(", ", warnings));
        } else {
            Map<String, Object> first = checks.stream().filter(c -> "error".equals(c.get("severity")) &&
                    ("FAILED".equals(c.get("status")) || "SKIPPED".equals(c.get("status")))).findFirst().orElse(checks.get(0));
            summary = "Проверка не удалась: " + first.get("title") + " — " + first.get("detail");
        }
        return HttpMaps.map("status", success ? "SUCCESS" : "FAILED", "success", success, "score", score,
                "stack", stack, "stats", stats, "summary", summary, "checks", checks,
                "durationMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
    }

    private String run(int byteLength, String filename, Path zipPath, Context context, Map<String, Object> stats) throws Exception {
        if (byteLength == 0) {
            context.set("NON_EMPTY", "FAILED", "Размер файла 0 байт");
            return null;
        }
        context.set("NON_EMPTY", "PASSED", byteLength + " байт");
        if (!filename.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            context.set("VALID_ARCHIVE", "FAILED", "Ожидается .zip, получено «" + filename + "»");
            return null;
        }

        List<ZipEntry> entries = new ArrayList<>();
        long totalUncompressed = 0;
        try (ZipFile zip = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> enumeration = zip.entries();
            while (enumeration.hasMoreElements()) {
                ZipEntry entry = enumeration.nextElement();
                if (entry.isDirectory()) continue;
                entries.add(entry);
                if (entries.size() > MAX_ENTRIES) {
                    context.set("VALID_ARCHIVE", "PASSED", "ZIP-каталог читается");
                    context.set("SAFE_ARCHIVE", "FAILED", "Слишком много файлов (" + entries.size() + " > " + MAX_ENTRIES + ")");
                    return null;
                }
                if (entry.getSize() >= 0) totalUncompressed += entry.getSize();
                if (totalUncompressed > MAX_UNCOMPRESSED) break;
            }
            context.set("VALID_ARCHIVE", "PASSED", "ZIP-каталог читается");
            stats.put("entries", entries.size());
            stats.put("uncompressedBytes", totalUncompressed);
            List<String> safetyProblems = new ArrayList<>();
            if (totalUncompressed > MAX_UNCOMPRESSED) safetyProblems.add("Распакованный размер превышает 200 МБ");
            if (totalUncompressed > 50L * 1024 * 1024 && totalUncompressed / (double) Math.max(byteLength, 1) > 100)
                safetyProblems.add("Подозрительная степень сжатия (возможная ZIP-бомба)");
            for (ZipEntry entry : entries) {
                String normalized = entry.getName().replace('\\', '/');
                if (normalized.startsWith("/") || normalized.matches("^[A-Za-z]:.*") || hasDotDot(normalized)) {
                    safetyProblems.add("Небезопасный путь «" + entry.getName() + "»");
                    break;
                }
            }
            if (!safetyProblems.isEmpty()) {
                context.set("SAFE_ARCHIVE", "FAILED", String.join("; ", safetyProblems));
                return null;
            }
            context.set("SAFE_ARCHIVE", "PASSED", entries.size() + " файлов, " + totalUncompressed + " байт после распаковки");

            List<String> names = entries.stream().map(e -> e.getName().replace('\\', '/')).toList();
            List<String> useful = names.stream().filter(n -> !ignored(n) && !n.endsWith(".DS_Store")).toList();
            Map<String, String> sources = new LinkedHashMap<>();
            for (String name : useful) {
                String ext = extension(name);
                if (SOURCE_EXT.containsKey(ext)) sources.put(name, SOURCE_EXT.get(ext));
            }
            stats.put("sourceFiles", sources.size());
            if (sources.isEmpty()) {
                context.set("HAS_SOURCES", "FAILED", "Нет файлов с исходным кодом (найдено: " + String.join(", ", useful.stream().limit(5).toList()) + ")");
                return null;
            }
            Set<String> languages = new LinkedHashSet<>(sources.values());
            context.set("HAS_SOURCES", "PASSED", sources.size() + " файлов, языки: " + String.join(", ", languages));

            Map<String, String> manifests = new LinkedHashMap<>();
            for (String name : useful) {
                String base = basename(name).toLowerCase(Locale.ROOT);
                String suffix = extension(name);
                if (MANIFEST_NAMES.containsKey(base)) manifests.put(name, MANIFEST_NAMES.get(base));
                else if (MANIFEST_SUFFIXES.containsKey(suffix)) manifests.put(name, MANIFEST_SUFFIXES.get(suffix));
            }
            if (manifests.isEmpty()) {
                context.set("BUILD_MANIFEST", "FAILED", "Не найден ни один файл описания сборки");
                return null;
            }
            List<String> stacks = manifests.values().stream().distinct().sorted(Comparator.comparing(s -> s.equals("make") ? "zz" : s)).toList();
            context.set("BUILD_MANIFEST", "PASSED", String.join("; ", manifests.entrySet().stream().limit(4).map(e -> e.getKey() + " → " + e.getValue()).toList()));
            List<String> matching = stacks.stream().filter(st -> !STACK_LANGS.containsKey(st) ||
                    STACK_LANGS.get(st).stream().anyMatch(languages::contains)).toList();
            String stack;
            if (!matching.isEmpty()) {
                stack = matching.get(0);
                context.set("MANIFEST_MATCHES_SOURCES", "PASSED", "Стек " + stack + ", языки " + String.join(", ", languages));
            } else {
                stack = stacks.get(0);
                context.set("MANIFEST_MATCHES_SOURCES", "FAILED", "Проект типа «" + String.join("/", stacks) +
                        "», но исходники на: " + String.join(", ", languages));
            }

            long deadline = System.nanoTime() + ANALYSIS_BUDGET_NANOS;
            Map<String, String> texts = new LinkedHashMap<>();
            int scanned = 0;
            for (Map.Entry<String, String> source : sources.entrySet()) {
                if (scanned++ >= MAX_FILES_SCANNED) break;
                ZipEntry entry = findEntry(entries, source.getKey());
                try (var in = zip.getInputStream(entry)) {
                    byte[] content = in.readNBytes(MAX_READ_PER_FILE);
                    texts.put(source.getKey(), new String(content, StandardCharsets.UTF_8));
                }
            }
            String entryPoint = findEntryPoint(sources, texts, useful);
            if (entryPoint != null) context.set("ENTRY_POINT", "PASSED", entryPoint);
            else context.set("ENTRY_POINT", "FAILED", "Не найдена точка входа (public static void main / main / scripts.start)");

            List<String> syntaxErrors = new ArrayList<>();
            int javaCount = 0;
            for (Map.Entry<String, String> source : sources.entrySet()) {
                if (!"java".equals(source.getValue()) || !texts.containsKey(source.getKey())) continue;
                if (System.nanoTime() > deadline) break;
                javaCount++;
                String error = javaSyntaxError(source.getKey(), texts.get(source.getKey()));
                if (error != null) syntaxErrors.add(error);
            }
            if (!syntaxErrors.isEmpty()) context.set("SYNTAX_SANITY", "FAILED", String.join("; ", syntaxErrors.stream().limit(3).toList()));
            else context.set("SYNTAX_SANITY", "PASSED", javaCount == 0 ? "Java-файлов нет; проверка синтаксиса Java не требуется" : "Проверено Java-файлов: " + javaCount + " (без компиляции и разрешения зависимостей)");

            List<String> unbalanced = new ArrayList<>();
            for (Map.Entry<String, String> source : sources.entrySet()) {
                if (!BRACE_LANGS.contains(source.getValue()) || !texts.containsKey(source.getKey())) continue;
                if (System.nanoTime() > deadline) break;
                if (!balanced(texts.get(source.getKey()))) unbalanced.add(source.getKey());
            }
            if (!unbalanced.isEmpty()) context.set("BRACE_BALANCE", "FAILED", "Несбалансированы скобки: " + String.join(", ", unbalanced.stream().limit(3).toList()));
            else context.set("BRACE_BALANCE", "PASSED", "ok");

            String readme = useful.stream().filter(n -> basename(n).toLowerCase(Locale.ROOT).startsWith("readme")).findFirst().orElse(null);
            context.set("README", readme == null ? "FAILED" : "PASSED", readme == null ? "README не найден" : readme);
            boolean hasTests = useful.stream().map(n -> n.toLowerCase(Locale.ROOT)).anyMatch(this::isTestPath);
            context.set("TESTS", hasTests ? "PASSED" : "FAILED", hasTests ? "Найдены тестовые файлы" : "Тесты не найдены");
            List<String> junk = names.stream().filter(n -> isArtifact(n)).toList();
            context.set("NO_BUILD_ARTIFACTS", junk.isEmpty() ? "PASSED" : "FAILED", junk.isEmpty() ? "ok" : "Найдено: " + String.join(", ", junk.stream().limit(3).toList()));
            return stack;
        } catch (IOException e) {
            context.set("VALID_ARCHIVE", "FAILED", "Повреждённый или неподдерживаемый ZIP: " + safeMessage(e));
            return null;
        }
    }

    private String javaSyntaxError(String name, String source) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null) return name + ": JDK compiler недоступен";
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///Source.java"), JavaFileObject.Kind.SOURCE) {
            @Override public CharSequence getCharContent(boolean ignoreEncodingErrors) { return source; }
        };
        try {
            JavacTask task = (JavacTask) compiler.getTask(null, null, diagnostics, List.of("-proc:none", "-Xlint:none"), null, List.of(file));
            task.parse(); // только синтаксический разбор: никакого исполнения и компиляции артефактов
            return diagnostics.getDiagnostics().stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .findFirst()
                    .map(d -> name + ": строка " + d.getLineNumber() + " — " + d.getMessage(Locale.forLanguageTag("ru")))
                    .orElse(null);
        } catch (Exception e) {
            return name + ": не удалось разобрать Java-файл (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static boolean balanced(String source) {
        Deque<Character> stack = new ArrayDeque<>();
        int i = 0;
        while (i < source.length()) {
            char c = source.charAt(i);
            if (c == '/' && i + 1 < source.length() && source.charAt(i + 1) == '/') {
                i += 2; while (i < source.length() && source.charAt(i) != '\n') i++; continue;
            }
            if (c == '/' && i + 1 < source.length() && source.charAt(i + 1) == '*') {
                i += 2; while (i + 1 < source.length() && !(source.charAt(i) == '*' && source.charAt(i + 1) == '/')) i++;
                i = Math.min(source.length(), i + 2); continue;
            }
            if (c == '"' && source.startsWith("\"\"\"", i)) {
                i += 3; int end = source.indexOf("\"\"\"", i); i = end < 0 ? source.length() : end + 3; continue;
            }
            if (c == '"' || c == '\'') {
                char quote = c; i++;
                while (i < source.length()) {
                    char q = source.charAt(i++);
                    if (q == '\\' && i < source.length()) i++;
                    else if (q == quote) break;
                }
                continue;
            }
            if (c == '(' || c == '[' || c == '{') stack.push(c);
            else if (c == ')' || c == ']' || c == '}') {
                if (stack.isEmpty()) return false;
                char open = stack.pop();
                if (!((open == '(' && c == ')') || (open == '[' && c == ']') || (open == '{' && c == '}'))) return false;
            }
            i++;
        }
        return stack.isEmpty();
    }

    private static String findEntryPoint(Map<String, String> sources, Map<String, String> texts, List<String> useful) {
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Pattern pattern = ENTRY_PATTERNS.get(source.getValue());
            String text = texts.getOrDefault(source.getKey(), "");
            if (pattern != null && pattern.matcher(text).find()) {
                if ("go".equals(source.getValue()) && !Pattern.compile("(?m)^\\s*package\\s+main\\b").matcher(text).find()) continue;
                return source.getKey() + " (" + source.getValue() + " main)";
            }
        }
        for (String name : useful) {
            String base = basename(name).toLowerCase(Locale.ROOT);
            if (base.equals("program.cs") || base.equals("main.py") || base.equals("__main__.py") || base.equals("main.js") || base.equals("index.js")) return name;
        }
        return null;
    }

    private boolean isTestPath(String low) {
        return low.matches(".*(^|/)(tests?|__tests__|spec)/.*") || low.matches(".*_test\\.go$") ||
                low.matches(".*test_[^/]*\\.py$") || low.matches(".*[^/]*tests?\\.(java|kt|cs)$") ||
                low.matches(".*\\.(test|spec)\\.(js|ts)$");
    }

    private static boolean isArtifact(String name) {
        List<String> parts = pathParts(name.toLowerCase(Locale.ROOT));
        if (parts.isEmpty()) return false;
        String filename = parts.get(parts.size() - 1);
        List<String> dirs = parts.subList(0, parts.size() - 1);
        return dirs.stream().anyMatch(ARTIFACT_DIRS_ANYWHERE::contains) ||
                (!dirs.isEmpty() && ARTIFACT_DIRS_TOP.contains(dirs.get(0))) || ARTIFACT_SUFFIXES.stream().anyMatch(filename::endsWith);
    }

    private static boolean ignored(String name) {
        List<String> parts = pathParts(name);
        for (int i = 0; i + 1 < parts.size(); i++) if (IGNORED_DIRS.contains(parts.get(i).toLowerCase(Locale.ROOT))) return true;
        return false;
    }

    private static boolean hasDotDot(String path) {
        for (String part : path.split("/")) if (part.equals("..")) return true;
        return false;
    }

    private static List<String> pathParts(String path) {
        return java.util.Arrays.stream(path.replace('\\', '/').split("/" )).filter(p -> !p.isBlank()).toList();
    }

    private static String extension(String path) {
        String base = basename(path);
        int dot = base.lastIndexOf('.');
        return dot < 0 ? "" : base.substring(dot).toLowerCase(Locale.ROOT);
    }

    private static String basename(String path) {
        String normalized = path.replace('\\', '/');
        return normalized.substring(normalized.lastIndexOf('/') + 1);
    }

    private static ZipEntry findEntry(List<ZipEntry> entries, String name) {
        return entries.stream().filter(e -> e.getName().replace('\\', '/').equals(name)).findFirst().orElseThrow();
    }

    private static String safeMessage(Exception e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getSimpleName() : message;
    }

    private record CheckDefinition(String title, String severity) {}
    private record CheckResult(String status, String detail) {}
    private static final class Context {
        private final Map<String, CheckResult> results = new LinkedHashMap<>();
        void set(String id, String status, String detail) { results.put(id, new CheckResult(status, detail)); }
    }

    /** Локальный helper не даёт анализатору зависеть от HTTP-слоя. */
    private static final class HttpMaps {
        static Map<String, Object> map(Object... pairs) {
            Map<String, Object> map = new LinkedHashMap<>();
            for (int i = 0; i + 1 < pairs.length; i += 2) map.put(String.valueOf(pairs[i]), pairs[i + 1]);
            return map;
        }
    }
}
