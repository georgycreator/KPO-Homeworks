package ru.hse.pos.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/** Неизменяемый снимок результата: не удерживает изменяемую Entity Student. */
public record GradeResult(
        StudentId studentId,
        StudentName studentName,
        BigDecimal calculatedGrade,
        BigDecimal assessedAverage,
        boolean hasAssessedAverage,
        BigDecimal coveredWeight,
        BigDecimal configuredWeight,
        int assessedCriteria,
        int totalCriteria) {
    public GradeResult {
        Objects.requireNonNull(studentId, "StudentId не может быть null");
        Objects.requireNonNull(studentName, "Имя студента не может быть null");
        Objects.requireNonNull(calculatedGrade, "Итог не может быть null");
        Objects.requireNonNull(assessedAverage, "Среднее не может быть null");
        Objects.requireNonNull(coveredWeight, "Покрытый вес не может быть null");
        Objects.requireNonNull(configuredWeight, "Настроенный вес не может быть null");
        ensureRange(calculatedGrade, BigDecimal.ZERO, new BigDecimal("10"), "Итоговый балл");
        ensureRange(assessedAverage, BigDecimal.ZERO, new BigDecimal("10"), "Среднее по оцененным критериям");
        ensureRange(coveredWeight, BigDecimal.ZERO, BigDecimal.ONE, "Покрытый вес");
        ensureRange(configuredWeight, BigDecimal.ZERO, BigDecimal.ONE, "Настроенный вес");
        if (assessedCriteria < 0 || totalCriteria < 1 || assessedCriteria > totalCriteria) {
            throw new DomainException("Некорректное количество оцененных критериев");
        }
        if (coveredWeight.compareTo(configuredWeight) > 0) {
            throw new DomainException("Покрытый вес не может превышать настроенный вес");
        }
        if (hasAssessedAverage != (assessedCriteria > 0)) {
            throw new DomainException("Наличие промежуточного среднего не согласовано с числом оценок");
        }
    }

    public boolean hasCompleteRubricWeights() {
        return configuredWeight.compareTo(BigDecimal.ONE) == 0;
    }

    public boolean isFullyAssessed() {
        return hasCompleteRubricWeights() && assessedCriteria == totalCriteria;
    }

    private static void ensureRange(BigDecimal value, BigDecimal minimum, BigDecimal maximum, String label) {
        if (value.compareTo(minimum) < 0 || value.compareTo(maximum) > 0) {
            throw new DomainException(label + " должен находиться в диапазоне ["
                    + minimum.toPlainString() + ", " + maximum.toPlainString() + "]");
        }
    }
}
