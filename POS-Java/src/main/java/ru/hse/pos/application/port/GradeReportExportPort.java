package ru.hse.pos.application.port;

import ru.hse.pos.domain.model.GradeResult;

import java.util.List;

/** Output port: приложение просит экспортировать результаты, не зная формата и места хранения. */
public interface GradeReportExportPort {
    void export(List<GradeResult> results);
}
