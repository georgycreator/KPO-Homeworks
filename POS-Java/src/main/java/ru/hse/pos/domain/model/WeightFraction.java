package ru.hse.pos.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/** Value Object доли критерия в итоговой оценке: от 0 до 1 включительно. */
public record WeightFraction(BigDecimal value) {
    private static final int MAX_PRECISION = 18;
    private static final int MIN_SCALE = -18;
    private static final int MAX_SCALE = 18;
    private static final BigDecimal MAXIMUM = BigDecimal.ONE;

    public WeightFraction {
        value = DecimalPolicy.normalize(Objects.requireNonNull(value, "Вес не может быть null"),
                "Вес", MAX_PRECISION, MIN_SCALE, MAX_SCALE);
        if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(MAXIMUM) > 0) {
            throw new DomainException("Вес критерия должен быть от 0 до 1 включительно");
        }
    }

    public static WeightFraction of(String value) {
        return new WeightFraction(DecimalPolicy.parse(value, "вес", MAX_PRECISION, MIN_SCALE, MAX_SCALE));
    }

    @Override
    public String toString() {
        return value.toPlainString();
    }
}
