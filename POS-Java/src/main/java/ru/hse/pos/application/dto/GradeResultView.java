package ru.hse.pos.application.dto;

import java.math.BigDecimal;
import java.util.Objects;

/** Неизменяемый результат расчета, подготовленный для отображения/экспорта адаптером. */
public record GradeResultView(
        String studentId,
        String studentName,
        BigDecimal calculatedGrade,
        BigDecimal assessedAverage,
        boolean hasAssessedAverage,
        BigDecimal coveredWeight,
        BigDecimal configuredWeight,
        int assessedCriteria,
        int totalCriteria,
        boolean hasCompleteRubricWeights,
        boolean isFullyAssessed) {
    public GradeResultView {
        Objects.requireNonNull(studentId, "ID студента обязателен");
        Objects.requireNonNull(studentName, "Имя студента обязательно");
        Objects.requireNonNull(calculatedGrade, "Итог обязателен");
        Objects.requireNonNull(assessedAverage, "Среднее обязательно");
        Objects.requireNonNull(coveredWeight, "Покрытый вес обязателен");
        Objects.requireNonNull(configuredWeight, "Настроенный вес обязателен");
        if (assessedCriteria < 0 || totalCriteria < 1 || assessedCriteria > totalCriteria) {
            throw new IllegalArgumentException("Некорректное количество оцененных критериев в DTO");
        }
    }
}
