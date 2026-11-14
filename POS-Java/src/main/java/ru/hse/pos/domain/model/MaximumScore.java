package ru.hse.pos.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/** Value Object положительного максимума баллов конкретного критерия. */
public record MaximumScore(BigDecimal value) {
    private static final int MAX_PRECISION = 18;
    private static final int MIN_SCALE = -18;
    private static final int MAX_SCALE = 18;

    public MaximumScore {
        value = DecimalPolicy.normalize(Objects.requireNonNull(value, "Максимум баллов не может быть null"),
                "Максимум баллов", MAX_PRECISION, MIN_SCALE, MAX_SCALE);
        if (value.compareTo(BigDecimal.ZERO) <= 0) {
            throw new DomainException("Максимум баллов должен быть больше нуля");
        }
    }

    public static MaximumScore of(String value) {
        return new MaximumScore(DecimalPolicy.parse(value, "максимум баллов",
                MAX_PRECISION, MIN_SCALE, MAX_SCALE));
    }

    @Override
    public String toString() {
        return value.toPlainString();
    }
}
