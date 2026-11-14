package ru.hse.pos.application.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/** Неизменяемая модель представления рубрикатора для внешнего адаптера. */
public record RubricView(
        String id,
        List<CriterionView> criteria,
        BigDecimal configuredWeight,
        BigDecimal unallocatedWeight,
        boolean hasCompleteWeights) {
    public RubricView {
        Objects.requireNonNull(id, "ID рубрикатора обязателен");
        criteria = List.copyOf(Objects.requireNonNull(criteria, "Список критериев обязателен"));
        Objects.requireNonNull(configuredWeight, "Настроенный вес обязателен");
        Objects.requireNonNull(unallocatedWeight, "Остаток веса обязателен");
    }
}
