package ru.hse.pos.infrastructure.export;

import ru.hse.pos.domain.model.DomainException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** Экспорт в CSV, удобный для русской локали Excel и защищенный от formula injection. */
final class CsvExportWriter {
    private static final char DELIMITER = ';';
    private CsvExportWriter() { }

    static void write(Path file, List<String> header, List<List<String>> rows) {
        try {
            Path target = file.toAbsolutePath().normalize();
            Path parent = target.getParent();
            if (parent != null) Files.createDirectories(parent);
            StringBuilder content = new StringBuilder("\uFEFF");
            appendRow(content, header);
            for (List<String> row : rows) appendRow(content, row);
            Path temporary = Files.createTempFile(parent, target.getFileName().toString() + ".", ".tmp");
            try {
                Files.writeString(temporary, content, StandardCharsets.UTF_8);
                try {
                    Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                            java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                } catch (java.nio.file.AtomicMoveNotSupportedException unsupported) {
                    Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException exception) {
            throw new DomainException("Не удалось экспортировать ведомость: " + exception.getMessage(), exception);
        }
    }

    private static void appendRow(StringBuilder target, List<String> values) {
        for (int index = 0; index < values.size(); index++) {
            if (index > 0) target.append(DELIMITER);
            String value = protectFormula(values.get(index) == null ? "" : values.get(index));
            boolean quote = value.indexOf(DELIMITER) >= 0 || value.contains("\"")
                    || value.contains("\n") || value.contains("\r");
            if (quote) target.append('"');
            target.append(value.replace("\"", "\"\""));
            if (quote) target.append('"');
        }
        target.append("\r\n");
    }

    /** Префикс апострофом не дает табличным редакторам трактовать текст как формулу. */
    static String protectFormula(String value) {
        if (value.isEmpty()) return value;

        // Табуляция/CR/LF сами могут быть опасными начальными символами;
        // проверяем их ДО пропуска пробельных символов.
        char firstCharacter = value.charAt(0);
        if (isFormulaPrefix(firstCharacter) || firstCharacter == '\t'
                || firstCharacter == '\r' || firstCharacter == '\n') {
            return "'" + value;
        }

        // Табличные редакторы могут игнорировать пробелы перед формулой.
        int firstNonWhitespace = 0;
        while (firstNonWhitespace < value.length()) {
            char current = value.charAt(firstNonWhitespace);
            if (!Character.isWhitespace(current) && !Character.isSpaceChar(current)) break;
            firstNonWhitespace++;
        }
        if (firstNonWhitespace < value.length()
                && isFormulaPrefix(value.charAt(firstNonWhitespace))) {
            return "'" + value;
        }
        return value;
    }

    private static boolean isFormulaPrefix(char value) {
        return value == '=' || value == '+' || value == '-' || value == '@';
    }
}
