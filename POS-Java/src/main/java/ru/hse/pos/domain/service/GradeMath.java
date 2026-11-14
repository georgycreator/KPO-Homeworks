package ru.hse.pos.domain.service;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.Evaluation;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;

/** Общие точные вычисления для стратегий, чтобы формулы не дублировались. */
final class GradeMath {
    private static final MathContext MC = new MathContext(34, RoundingMode.HALF_UP);

    private GradeMath() { }

    static WeightedParts assessedParts(List<Criterion> criteria, Map<CriterionId, Evaluation> evaluations) {
        BigDecimal weightedPoints = BigDecimal.ZERO;
        BigDecimal assessedWeight = BigDecimal.ZERO;
        for (Criterion criterion : criteria) {
            Evaluation evaluation = evaluations.get(criterion.id());
            if (evaluation == null) continue;
            BigDecimal normalizedScore = evaluation.score().value()
                    .multiply(BigDecimal.TEN)
                    .divide(criterion.maximumScore().value(), MC);
            // После нормирования умножаем и складываем без дополнительного округления:
            // сумма весов <= 1, а нормированный балл каждого критерия <= 10.
            weightedPoints = weightedPoints.add(normalizedScore.multiply(criterion.weight().value()));
            assessedWeight = assessedWeight.add(criterion.weight().value());
        }
        return new WeightedParts(weightedPoints, assessedWeight);
    }

    static BigDecimal assessedAverage(List<Criterion> criteria, Map<CriterionId, Evaluation> evaluations) {
        WeightedParts parts = assessedParts(criteria, evaluations);
        if (parts.assessedWeight().signum() == 0) return BigDecimal.ZERO.setScale(2);
        return parts.weightedPoints().divide(parts.assessedWeight(), MC).setScale(2, RoundingMode.HALF_UP);
    }

    record WeightedParts(BigDecimal weightedPoints, BigDecimal assessedWeight) { }
}
