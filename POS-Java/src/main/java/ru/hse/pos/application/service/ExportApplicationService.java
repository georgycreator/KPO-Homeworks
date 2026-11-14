package ru.hse.pos.application.service;

import ru.hse.pos.application.port.GradeReportExportPort;

import java.util.Objects;

public final class ExportApplicationService {
    private final GradeApplicationService grades;
    private final GradeReportExportPort exporter;

    public ExportApplicationService(GradeApplicationService grades, GradeReportExportPort exporter) {
        this.grades = Objects.requireNonNull(grades);
        this.exporter = Objects.requireNonNull(exporter);
    }

    public void exportAll() {
        exporter.export(grades.calculateAll());
    }
}
