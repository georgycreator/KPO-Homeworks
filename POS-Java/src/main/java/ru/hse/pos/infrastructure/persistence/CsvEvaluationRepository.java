package ru.hse.pos.infrastructure.persistence;

import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Evaluation;
import ru.hse.pos.domain.model.EvaluationFactory;
import ru.hse.pos.domain.model.EvaluationId;
import ru.hse.pos.domain.model.Score;
import ru.hse.pos.domain.model.StudentId;
import ru.hse.pos.domain.repository.EvaluationRepository;
import ru.hse.pos.domain.repository.RubricRepository;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Optional;

public final class CsvEvaluationRepository implements EvaluationRepository {
    private static final List<String> HEADER = List.of(
            "evaluation_id", "student_id", "criterion_id", "score", "date", "comment");
    private final Path file;
    private final RubricRepository rubrics;
    private final EvaluationFactory factory;

    public CsvEvaluationRepository(Path dataDirectory, RubricRepository rubrics, EvaluationFactory factory) {
        this.file = dataDirectory.resolve("evaluations.csv");
        this.rubrics = rubrics;
        this.factory = factory;
    }

    @Override
    public synchronized void save(Evaluation evaluation) {
        List<Evaluation> all = new ArrayList<>(findAll());
        all.removeIf(existing -> existing.studentId().equals(evaluation.studentId())
                && existing.criterionId().equals(evaluation.criterionId()));
        all.add(evaluation);
        CsvSupport.write(file, HEADER, toRows(all));
    }

    @Override
    public synchronized List<Evaluation> findAll() {
        List<List<String>> rows = CsvSupport.read(file, HEADER);
        if (rows.isEmpty()) return List.of();
        var rubric = rubrics.find().orElseThrow(() ->
                new DomainException("Найдены оценки, но рубрикатор отсутствует. Восстановите rubric.csv."));
        List<Evaluation> result = new ArrayList<>();
        Set<EvaluationId> evaluationIds = new HashSet<>();
        Set<EvaluationKey> businessKeys = new HashSet<>();
        int rowNumber = 1;
        for (List<String> row : rows) {
            rowNumber++;
            if (row.size() != 6) throw new DomainException("Поврежден evaluations.csv в строке " + rowNumber + ": ожидалось 6 колонок");
            try {
                EvaluationId evaluationId = EvaluationId.parse(row.get(0));
                StudentId studentId = StudentId.parse(row.get(1));
                CriterionId criterionId = CriterionId.parse(row.get(2));
                if (!evaluationIds.add(evaluationId)) {
                    throw new DomainException("В evaluations.csv повторяется EvaluationId в строке " + rowNumber);
                }
                if (!businessKeys.add(new EvaluationKey(studentId, criterionId))) {
                    throw new DomainException("Для одной пары студент-критерий найдено несколько оценок (строка " + rowNumber + ")");
                }
                result.add(factory.restore(
                        evaluationId,
                        studentId,
                        rubric,
                        criterionId,
                        Score.of(row.get(3)),
                        LocalDate.parse(row.get(4)),
                        row.get(5)));
            } catch (DomainException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                throw new DomainException("Не удалось восстановить оценку из evaluations.csv, строка "
                        + rowNumber + ": " + exception.getMessage(), exception);
            }
        }
        return List.copyOf(result);
    }

    @Override
    public synchronized List<Evaluation> findByStudent(StudentId studentId) {
        return findAll().stream().filter(item -> item.studentId().equals(studentId)).toList();
    }

    @Override
    public synchronized Optional<Evaluation> findByStudentAndCriterion(StudentId studentId, CriterionId criterionId) {
        return findAll().stream()
                .filter(item -> item.studentId().equals(studentId) && item.criterionId().equals(criterionId))
                .findFirst();
    }

    @Override
    public synchronized boolean existsForCriterion(CriterionId criterionId) {
        return findAll().stream().anyMatch(item -> item.criterionId().equals(criterionId));
    }

    @Override
    public synchronized void deleteByStudentAndCriterion(StudentId studentId, CriterionId criterionId) {
        List<Evaluation> remaining = findAll().stream()
                .filter(item -> !(item.studentId().equals(studentId) && item.criterionId().equals(criterionId)))
                .toList();
        CsvSupport.write(file, HEADER, toRows(remaining));
    }

    @Override
    public synchronized void deleteByStudent(StudentId studentId) {
        List<Evaluation> remaining = findAll().stream()
                .filter(item -> !item.studentId().equals(studentId))
                .toList();
        CsvSupport.write(file, HEADER, toRows(remaining));
    }

    private record EvaluationKey(StudentId studentId, CriterionId criterionId) { }

    private static List<List<String>> toRows(List<Evaluation> evaluations) {
        return evaluations.stream().map(item -> List.of(
                item.id().toString(),
                item.studentId().toString(),
                item.criterionId().toString(),
                item.score().toString(),
                item.date().toString(),
                item.comment())).toList();
    }
}
