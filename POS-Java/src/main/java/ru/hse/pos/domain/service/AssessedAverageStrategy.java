package ru.hse.pos.domain.service;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.Evaluation;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Альтернативная официальная политика: перенормирует результат только по оцененным весам. */
public final class AssessedAverageStrategy implements GradeCalculationStrategy {
    @Override
    public GradeCalculationMode mode() { return GradeCalculationMode.ASSESSED_AVERAGE; }

    @Override
    public BigDecimal calculate(List<Criterion> criteria, Map<CriterionId, Evaluation> evaluations) {
        return GradeMath.assessedAverage(criteria, evaluations);
    }
}
