package ru.hse.pos.domain.service;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.Evaluation;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Strategy официального расчета итоговой оценки; в сервис внедряется ровно одна политика. */
public interface GradeCalculationStrategy {
    GradeCalculationMode mode();
    BigDecimal calculate(List<Criterion> criteria, Map<CriterionId, Evaluation> evaluations);
}
