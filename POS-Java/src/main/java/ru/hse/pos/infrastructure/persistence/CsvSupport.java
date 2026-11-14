package ru.hse.pos.infrastructure.persistence;

import ru.hse.pos.domain.model.DomainException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.AtomicMoveNotSupportedException;
import java.util.ArrayList;
import java.util.List;

/** Минимальная строгая поддержка CSV с экранированием по правилам RFC 4180. */
final class CsvSupport {
    private CsvSupport() { }

    static List<List<String>> read(Path path, List<String> expectedHeader) {
        CsvDocument document = readDocument(path);
        if (document.header().isEmpty() && document.rows().isEmpty()) {
            return List.of();
        }
        if (!document.header().equals(expectedHeader)) {
            throw new DomainException("Неожиданный заголовок CSV-файла " + path
                    + ". Ожидалось: " + String.join(",", expectedHeader));
        }
        return document.rows();
    }

    static CsvDocument readDocument(Path path) {
        if (!Files.exists(path)) {
            return new CsvDocument(List.of(), List.of());
        }
        try {
            String content = Files.readString(path, StandardCharsets.UTF_8);
            List<List<String>> rows = parse(content);
            if (rows.isEmpty()) {
                throw new DomainException("CSV-файл пуст или не содержит заголовок: " + path);
            }
            List<String> actualHeader = new ArrayList<>(rows.removeFirst());
            if (!actualHeader.isEmpty() && actualHeader.getFirst().startsWith("\uFEFF")) {
                actualHeader.set(0, actualHeader.getFirst().substring(1));
            }
            return new CsvDocument(actualHeader, rows);
        } catch (IOException exception) {
            throw new DomainException("Не удалось прочитать CSV-файл " + path + ": " + exception.getMessage(), exception);
        }
    }

    record CsvDocument(List<String> header, List<List<String>> rows) {
        CsvDocument {
            header = List.copyOf(header);
            rows = rows.stream().map(List::copyOf).toList();
        }
    }

    static void write(Path path, List<String> header, List<List<String>> rows) {
        Path temporary = null;
        try {
            Path absoluteTarget = path.toAbsolutePath().normalize();
            Path parent = absoluteTarget.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            StringBuilder content = new StringBuilder();
            appendRow(content, header);
            for (List<String> row : rows) {
                appendRow(content, row);
            }
            String prefix = absoluteTarget.getFileName().toString() + ".";
            temporary = Files.createTempFile(parent, prefix, ".tmp");
            Files.writeString(temporary, content, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, absoluteTarget, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, absoluteTarget, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException exception) {
            throw new DomainException("Не удалось записать CSV-файл " + path + ": " + exception.getMessage(), exception);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    // Временный файл не должен скрывать исходную ошибку записи/перемещения.
                }
            }
        }
    }

    private static void appendRow(StringBuilder target, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) target.append(',');
            String value = values.get(i) == null ? "" : values.get(i);
            boolean quote = value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r");
            if (quote) target.append('\"');
            target.append(value.replace("\"", "\"\""));
            if (quote) target.append('\"');
        }
        target.append("\r\n");
    }

    private static List<List<String>> parse(String content) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        boolean afterClosingQuote = false;

        for (int i = 0; i < content.length(); i++) {
            char ch = content.charAt(i);
            if (quoted) {
                if (ch == '\"') {
                    if (i + 1 < content.length() && content.charAt(i + 1) == '\"') {
                        field.append('\"');
                        i++;
                    } else {
                        quoted = false;
                        afterClosingQuote = true;
                    }
                } else {
                    field.append(ch);
                }
                continue;
            }

            if (afterClosingQuote) {
                if (ch == ',') {
                    row.add(field.toString());
                    field.setLength(0);
                    afterClosingQuote = false;
                } else if (ch == '\n' || ch == '\r') {
                    row.add(field.toString());
                    field.setLength(0);
                    afterClosingQuote = false;
                    addRow(rows, row);
                    row = new ArrayList<>();
                    if (ch == '\r' && i + 1 < content.length() && content.charAt(i + 1) == '\n') i++;
                } else {
                    throw new DomainException("CSV содержит символ после закрывающей кавычки");
                }
                continue;
            }

            if (ch == '\"') {
                if (!field.isEmpty()) {
                    throw new DomainException("CSV содержит кавычку внутри неэкранированного поля");
                }
                quoted = true;
            } else if (ch == ',') {
                row.add(field.toString());
                field.setLength(0);
            } else if (ch == '\n' || ch == '\r') {
                row.add(field.toString());
                field.setLength(0);
                addRow(rows, row);
                row = new ArrayList<>();
                if (ch == '\r' && i + 1 < content.length() && content.charAt(i + 1) == '\n') i++;
            } else {
                field.append(ch);
            }
        }

        if (quoted) {
            throw new DomainException("CSV-файл содержит незакрытое поле в кавычках");
        }
        if (!field.isEmpty() || !row.isEmpty() || afterClosingQuote) {
            row.add(field.toString());
            addRow(rows, row);
        }
        return rows;
    }

    private static void addRow(List<List<String>> rows, List<String> row) {
        if (!(row.size() == 1 && row.getFirst().isEmpty())) {
            rows.add(row);
        }
    }
}
