package ru.hse.pos.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/** Value Object неотрицательного балла; верхнюю границу задает Criterion. */
public record Score(BigDecimal value) {
    private static final int MAX_PRECISION = 18;
    private static final int MIN_SCALE = -18;
    private static final int MAX_SCALE = 18;

    public Score {
        value = DecimalPolicy.normalize(Objects.requireNonNull(value, "Балл не может быть null"),
                "Балл", MAX_PRECISION, MIN_SCALE, MAX_SCALE);
        if (value.compareTo(BigDecimal.ZERO) < 0) {
            throw new DomainException("Балл не может быть отрицательным");
        }
    }

    public static Score of(String value) {
        return new Score(DecimalPolicy.parse(value, "балл", MAX_PRECISION, MIN_SCALE, MAX_SCALE));
    }

    @Override
    public String toString() {
        return value.toPlainString();
    }
}
