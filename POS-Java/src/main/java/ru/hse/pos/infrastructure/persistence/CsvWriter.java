package ru.hse.pos.infrastructure.persistence;

import java.nio.file.Path;
import java.util.List;

/** Публичная для инфраструктурных адаптеров точка записи CSV. */
public final class CsvWriter {
    private CsvWriter() { }

    public static void write(Path file, List<String> header, List<List<String>> rows) {
        CsvSupport.write(file, header, rows);
    }
}
