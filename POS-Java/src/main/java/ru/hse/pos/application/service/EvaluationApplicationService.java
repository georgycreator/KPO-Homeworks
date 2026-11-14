package ru.hse.pos.application.service;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Evaluation;
import ru.hse.pos.domain.model.EvaluationFactory;
import ru.hse.pos.domain.model.Score;
import ru.hse.pos.domain.model.StudentId;
import ru.hse.pos.domain.repository.EvaluationRepository;
import ru.hse.pos.domain.repository.StudentRepository;
import ru.hse.pos.domain.repository.RubricRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class EvaluationApplicationService {
    private final EvaluationRepository evaluations;
    private final StudentRepository students;
    private final RubricRepository rubrics;
    private final EvaluationFactory evaluationFactory;
    private final Clock clock;

    public EvaluationApplicationService(EvaluationRepository evaluations,
                                        StudentRepository students,
                                        RubricRepository rubrics,
                                        EvaluationFactory evaluationFactory,
                                        Clock clock) {
        this.evaluations = Objects.requireNonNull(evaluations);
        this.students = Objects.requireNonNull(students);
        this.rubrics = Objects.requireNonNull(rubrics);
        this.evaluationFactory = Objects.requireNonNull(evaluationFactory);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Предварительная проверка для UI: не запрашивает комментарий к заведомо недопустимому баллу. */
    public void validateScore(CriterionId criterionId, String scoreText) {
        var rubric = rubrics.find()
                .orElseThrow(() -> new DomainException("Сначала настройте рубрикатор"));
        Criterion criterion = rubric.findCriterion(criterionId);
        criterion.validateScore(Score.of(scoreText));
    }

    /** @return true, если оценка заменяет ранее выставленную; false, если создается впервые. */
    public boolean set(StudentId studentId, CriterionId criterionId, Score score, String comment) {
        students.findById(studentId)
                .orElseThrow(() -> new DomainException("Нельзя выставить оценку: студент не найден"));
        var rubric = rubrics.find()
                .orElseThrow(() -> new DomainException("Сначала настройте рубрикатор"));
        rubric.findCriterion(criterionId);
        LocalDate today = LocalDate.now(clock);
        Optional<Evaluation> previous = evaluations.findByStudentAndCriterion(studentId, criterionId);
        Evaluation evaluation = previous
                .map(existing -> existing.revise(score, rubric, today, comment))
                .orElseGet(() -> evaluationFactory.create(studentId, rubric, criterionId, score, today, comment));
        evaluations.save(evaluation);
        return previous.isPresent();
    }

    public List<Evaluation> listAll() {
        return evaluations.findAll().stream()
                .sorted(Comparator.comparing(Evaluation::date).reversed())
                .toList();
    }

    public List<Evaluation> listForStudent(StudentId studentId) {
        students.findById(studentId).orElseThrow(() -> new DomainException("Студент не найден"));
        return evaluations.findByStudent(studentId);
    }

    public void remove(StudentId studentId, CriterionId criterionId) {
        students.findById(studentId)
                .orElseThrow(() -> new DomainException("Нельзя отменить оценку: студент не найден"));
        var rubric = rubrics.find()
                .orElseThrow(() -> new DomainException("Нельзя отменить оценку: рубрикатор не настроен"));
        rubric.findCriterion(criterionId);
        if (evaluations.findByStudentAndCriterion(studentId, criterionId).isEmpty()) {
            throw new DomainException("Оценка по выбранному критерию не найдена");
        }
        evaluations.deleteByStudentAndCriterion(studentId, criterionId);
    }
}
