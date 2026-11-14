package ru.hse.pos.infrastructure.export;

import ru.hse.pos.application.port.GradeReportExportPort;
import ru.hse.pos.domain.model.GradeResult;

import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** CSV-адаптер экспортного порта. Путь и формат остаются деталями инфраструктуры. */
public final class CsvGradeReportExporter implements GradeReportExportPort {
    private final Path exportDirectory;
    private final Clock clock;

    public CsvGradeReportExporter(Path exportDirectory, Clock clock) {
        this.exportDirectory = Objects.requireNonNull(exportDirectory);
        this.clock = Objects.requireNonNull(clock);
    }

    @Override
    public void export(List<GradeResult> results) {
        String timestamp = LocalDateTime.now(clock).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        String uniqueSuffix = UUID.randomUUID().toString().substring(0, 8);
        Path file = exportDirectory.resolve("pos-results-" + timestamp + "-" + uniqueSuffix + ".csv");
        List<List<String>> rows = results.stream().map(result -> List.of(
                result.studentId().toString(),
                result.studentName().value(),
                result.calculatedGrade().setScale(2, RoundingMode.HALF_UP).toPlainString(),
                result.hasAssessedAverage()
                        ? result.assessedAverage().setScale(2, RoundingMode.HALF_UP).toPlainString() : "",
                result.coveredWeight().stripTrailingZeros().toPlainString(),
                result.configuredWeight().stripTrailingZeros().toPlainString(),
                Integer.toString(result.assessedCriteria()),
                Integer.toString(result.totalCriteria()))).toList();
        CsvExportWriter.write(file, List.of("student_id", "student_name", "calculated_grade_10",
                "average_on_assessed_criteria_10", "covered_weight_fraction", "configured_weight_fraction",
                "assessed_criteria", "total_criteria"), rows);
    }
}
