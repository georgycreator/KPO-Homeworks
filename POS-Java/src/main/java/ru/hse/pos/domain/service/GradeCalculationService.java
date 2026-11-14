package ru.hse.pos.domain.service;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Evaluation;
import ru.hse.pos.domain.model.GradeResult;
import ru.hse.pos.domain.model.Rubric;
import ru.hse.pos.domain.model.Student;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Domain Service: применяет одну выбранную политику и формирует неизменяемый снимок результата. */
public final class GradeCalculationService {
    private final GradeCalculationStrategy officialStrategy;

    public GradeCalculationService(GradeCalculationStrategy officialStrategy) {
        this.officialStrategy = Objects.requireNonNull(officialStrategy, "Стратегия расчета обязательна");
    }

    public GradeCalculationMode mode() { return officialStrategy.mode(); }

    public GradeResult calculate(Student student, Rubric rubric, List<Evaluation> studentEvaluations) {
        Objects.requireNonNull(student, "Студент не может быть null");
        Objects.requireNonNull(rubric, "Рубрикатор не может быть null");
        Objects.requireNonNull(studentEvaluations, "Список оценок не может быть null");

        Map<CriterionId, Criterion> criterionById = new HashMap<>();
        rubric.criteria().forEach(criterion -> criterionById.put(criterion.id(), criterion));
        Map<CriterionId, Evaluation> evaluationByCriterion = new HashMap<>();
        BigDecimal coveredWeight = BigDecimal.ZERO;

        for (Evaluation evaluation : studentEvaluations) {
            if (!evaluation.studentId().equals(student.id())) {
                throw new DomainException("В расчет передана оценка другого студента");
            }
            Criterion criterion = criterionById.get(evaluation.criterionId());
            if (criterion == null) {
                throw new DomainException("Оценка ссылается на критерий, отсутствующий в текущем рубрикаторе");
            }
            criterion.validateScore(evaluation.score());
            if (evaluationByCriterion.putIfAbsent(criterion.id(), evaluation) != null) {
                throw new DomainException("Для одного студента найдено несколько оценок по одному критерию");
            }
            coveredWeight = coveredWeight.add(criterion.weight().value());
        }

        BigDecimal grade = officialStrategy.calculate(rubric.criteria(), evaluationByCriterion)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal assessedAverage = GradeMath.assessedAverage(rubric.criteria(), evaluationByCriterion);
        return new GradeResult(
                student.id(), student.name(), grade, assessedAverage, !evaluationByCriterion.isEmpty(),
                coveredWeight.stripTrailingZeros(),
                rubric.configuredWeight().stripTrailingZeros(),
                evaluationByCriterion.size(), rubric.criteria().size());
    }
}
