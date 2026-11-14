package ru.hse.pos.domain.model;

import java.time.LocalDate;
import java.util.Objects;

/** Фабрика создания и восстановления оценок с проверкой принадлежности критерия рубрикатору. */
public final class EvaluationFactory {
    public Evaluation create(StudentId studentId, Rubric rubric, CriterionId criterionId,
                             Score score, LocalDate date, String comment) {
        Objects.requireNonNull(rubric, "Рубрикатор не может быть null");
        Criterion criterion = rubric.findCriterion(criterionId);
        criterion.validateScore(score);
        return new Evaluation(EvaluationId.create(), studentId, criterion.id(), score, date, comment);
    }

    /** Восстановление из хранилища проходит те же проверки, что и создание. */
    public Evaluation restore(EvaluationId id, StudentId studentId, Rubric rubric, CriterionId criterionId,
                              Score score, LocalDate date, String comment) {
        Objects.requireNonNull(rubric, "Рубрикатор не может быть null");
        Criterion criterion = rubric.findCriterion(criterionId);
        criterion.validateScore(score);
        return new Evaluation(id, studentId, criterion.id(), score, date, comment);
    }

}
