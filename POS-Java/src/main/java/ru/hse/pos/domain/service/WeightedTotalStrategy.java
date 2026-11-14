package ru.hse.pos.domain.service;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.Evaluation;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/** Официальный итог: критерии без оценки дают нулевой вклад в общую шкалу 0..10. */
public final class WeightedTotalStrategy implements GradeCalculationStrategy {
    @Override
    public GradeCalculationMode mode() { return GradeCalculationMode.WEIGHTED_TOTAL; }

    @Override
    public BigDecimal calculate(List<Criterion> criteria, Map<CriterionId, Evaluation> evaluations) {
        BigDecimal total = GradeMath.assessedParts(criteria, evaluations)
                .weightedPoints();
        return total.setScale(2, RoundingMode.HALF_UP);
    }
}
