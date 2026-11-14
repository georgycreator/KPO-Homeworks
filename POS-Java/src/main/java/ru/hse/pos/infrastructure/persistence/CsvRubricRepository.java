package ru.hse.pos.infrastructure.persistence;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.CriterionName;
import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.MaximumScore;
import ru.hse.pos.domain.model.Rubric;
import ru.hse.pos.domain.model.RubricId;
import ru.hse.pos.domain.model.WeightFraction;
import ru.hse.pos.domain.repository.RubricRepository;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/** CSV-адаптер рубрикатора с миграцией ранее использовавшихся схем. */
public final class CsvRubricRepository implements RubricRepository {
    private static final List<String> HEADER = List.of(
            "rubric_id", "criterion_id", "name", "maximum_score", "weight_fraction");
    private static final List<String> FRACTION_WITHOUT_MAX_HEADER = List.of(
            "rubric_id", "criterion_id", "name", "weight_fraction");
    private static final List<String> LEGACY_PERCENT_HEADER = List.of(
            "rubric_id", "criterion_id", "name", "maximum_score", "weight_percent");
    private static final BigDecimal PERCENT = new BigDecimal("100");

    private final Path file;

    public CsvRubricRepository(Path dataDirectory) {
        this.file = dataDirectory.resolve("rubric.csv");
    }

    @Override
    public synchronized Optional<Rubric> find() {
        CsvSupport.CsvDocument document = CsvSupport.readDocument(file);
        if (document.header().isEmpty() && document.rows().isEmpty()) return Optional.empty();

        List<String> header = document.header();
        boolean fractionWithoutMaximum = header.equals(FRACTION_WITHOUT_MAX_HEADER);
        boolean legacyPercent = header.equals(LEGACY_PERCENT_HEADER);
        if (!fractionWithoutMaximum && !legacyPercent && !header.equals(HEADER)) {
            throw new DomainException("Неожиданный заголовок CSV-файла " + file
                    + ". Ожидалось: " + String.join(",", HEADER));
        }

        List<List<String>> rows = document.rows();
        if (rows.isEmpty()) return Optional.empty();
        try {
            RubricId rubricId = RubricId.parse(column(rows.getFirst(), 0));
            Rubric.Builder builder = Rubric.builder(rubricId);
            int rowNumber = 1;
            for (List<String> row : rows) {
                rowNumber++;
                int expectedColumns = fractionWithoutMaximum ? 4 : 5;
                if (row.size() != expectedColumns) {
                    throw new DomainException("Поврежден rubric.csv в строке " + rowNumber
                            + ": ожидалось " + expectedColumns + " колонок");
                }
                if (!rubricId.equals(RubricId.parse(row.get(0)))) {
                    throw new DomainException("В rubric.csv обнаружено несколько рубрикаторов");
                }

                MaximumScore maximumScore = fractionWithoutMaximum
                        ? MaximumScore.of("10")
                        : MaximumScore.of(row.get(3));
                BigDecimal fraction;
                if (legacyPercent) {
                    fraction = new BigDecimal(row.get(4)).divide(PERCENT);
                } else {
                    fraction = new BigDecimal(row.get(fractionWithoutMaximum ? 3 : 4));
                }

                builder.addCriterion(new Criterion(
                        CriterionId.parse(row.get(1)),
                        new CriterionName(row.get(2)),
                        maximumScore,
                        new WeightFraction(fraction)));
            }
            return Optional.of(builder.build());
        } catch (DomainException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            throw new DomainException("Не удалось восстановить рубрикатор из rubric.csv: "
                    + exception.getMessage(), exception);
        }
    }

    @Override
    public synchronized void save(Rubric rubric) {
        List<List<String>> rows = rubric.criteria().stream()
                .map(criterion -> List.of(
                        rubric.id().toString(),
                        criterion.id().toString(),
                        criterion.name().value(),
                        criterion.maximumScore().value().stripTrailingZeros().toPlainString(),
                        criterion.weight().value().stripTrailingZeros().toPlainString()))
                .toList();
        CsvSupport.write(file, HEADER, rows);
    }

    private static String column(List<String> row, int index) {
        if (row.size() <= index) throw new DomainException("Поврежден rubric.csv");
        return row.get(index);
    }
}
