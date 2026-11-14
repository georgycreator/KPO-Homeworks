package ru.hse.pos.application.facade;

import ru.hse.pos.application.dto.CriterionView;
import ru.hse.pos.application.dto.EvaluationView;
import ru.hse.pos.application.dto.GradeResultView;
import ru.hse.pos.application.dto.PosDtoMapper;
import ru.hse.pos.application.dto.RubricView;
import ru.hse.pos.application.dto.StudentView;
import ru.hse.pos.application.exception.ApplicationException;
import ru.hse.pos.application.port.PosUseCases;
import ru.hse.pos.application.service.EvaluationApplicationService;
import ru.hse.pos.application.service.ExportApplicationService;
import ru.hse.pos.application.service.GradeApplicationService;
import ru.hse.pos.application.service.RubricApplicationService;
import ru.hse.pos.application.service.StudentApplicationService;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Score;
import ru.hse.pos.domain.model.StudentId;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/** Facade: единый вход для CLI, преобразование DTO и перевод доменных ошибок в ошибки Application. */
public final class PosFacade implements PosUseCases {
    private final StudentApplicationService students;
    private final RubricApplicationService rubrics;
    private final EvaluationApplicationService evaluations;
    private final GradeApplicationService grades;
    private final ExportApplicationService exports;

    public PosFacade(StudentApplicationService students,
                     RubricApplicationService rubrics,
                     EvaluationApplicationService evaluations,
                     GradeApplicationService grades,
                     ExportApplicationService exports) {
        this.students = Objects.requireNonNull(students);
        this.rubrics = Objects.requireNonNull(rubrics);
        this.evaluations = Objects.requireNonNull(evaluations);
        this.grades = Objects.requireNonNull(grades);
        this.exports = Objects.requireNonNull(exports);
    }

    @Override public StudentView addStudent(String name) {
        return execute(() -> PosDtoMapper.toView(students.add(name)));
    }

    @Override public List<StudentView> students() {
        return execute(() -> students.list().stream().map(PosDtoMapper::toView).toList());
    }

    @Override public StudentView renameStudent(String id, String newName) {
        return execute(() -> PosDtoMapper.toView(students.rename(parseStudentId(id), newName)));
    }

    @Override public void deleteStudent(String id) {
        executeVoid(() -> students.delete(parseStudentId(id)));
    }

    @Override public CriterionView addCriterion(String name, String maximumScore, String weightFraction) {
        return execute(() -> PosDtoMapper.toView(rubrics.addCriterion(name, maximumScore, weightFraction)));
    }

    @Override public CriterionView updateCriterion(String id, String name,
                                                    String maximumScore, String weightFraction) {
        return execute(() -> PosDtoMapper.toView(
                rubrics.updateCriterion(parseCriterionId(id), name, maximumScore, weightFraction)));
    }

    @Override public void removeCriterion(String id) {
        executeVoid(() -> rubrics.removeCriterion(parseCriterionId(id)));
    }

    @Override public Optional<RubricView> rubric() {
        return execute(() -> rubrics.current().map(PosDtoMapper::toView));
    }

    @Override public void validateScore(String criterionId, String score) {
        executeVoid(() -> evaluations.validateScore(parseCriterionId(criterionId), score));
    }

    @Override public boolean setEvaluation(String studentId, String criterionId, String score, String comment) {
        return execute(() -> evaluations.set(
                parseStudentId(studentId), parseCriterionId(criterionId), Score.of(score), comment));
    }

    @Override public List<EvaluationView> evaluations() {
        return execute(() -> evaluations.listAll().stream().map(PosDtoMapper::toView).toList());
    }

    @Override public List<EvaluationView> evaluationsFor(String studentId) {
        return execute(() -> evaluations.listForStudent(parseStudentId(studentId)).stream()
                .map(PosDtoMapper::toView).toList());
    }

    @Override public void removeEvaluation(String studentId, String criterionId) {
        executeVoid(() -> evaluations.remove(parseStudentId(studentId), parseCriterionId(criterionId)));
    }

    @Override public GradeResultView grade(String studentId) {
        return execute(() -> PosDtoMapper.toView(grades.calculate(parseStudentId(studentId))));
    }

    @Override public List<GradeResultView> grades() {
        return execute(() -> grades.calculateAll().stream().map(PosDtoMapper::toView).toList());
    }

    @Override public void exportResults() {
        executeVoid(exports::exportAll);
    }

    private static StudentId parseStudentId(String value) {
        try {
            return StudentId.parse(value);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ApplicationException("Некорректный ID студента: " + value, exception);
        }
    }

    private static CriterionId parseCriterionId(String value) {
        try {
            return CriterionId.parse(value);
        } catch (IllegalArgumentException | NullPointerException exception) {
            throw new ApplicationException("Некорректный ID критерия: " + value, exception);
        }
    }

    private static <T> T execute(Supplier<T> action) {
        try {
            return action.get();
        } catch (DomainException exception) {
            throw new ApplicationException(exception.getMessage(), exception);
        }
    }

    private static void executeVoid(Runnable action) {
        try {
            action.run();
        } catch (DomainException exception) {
            throw new ApplicationException(exception.getMessage(), exception);
        }
    }
}
