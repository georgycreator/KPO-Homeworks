package ru.hse.pos.domain.model;

import java.math.BigDecimal;
import java.util.Objects;

/** Ограничивает размер десятичных значений до любых операций форматирования и хранения. */
final class DecimalPolicy {
    private DecimalPolicy() { }

    static BigDecimal normalize(BigDecimal value, String label,
                                int maximumPrecision, int minimumScale, int maximumScale) {
        Objects.requireNonNull(value, label + " не может быть null");
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.precision() > maximumPrecision
                || normalized.scale() < minimumScale
                || normalized.scale() > maximumScale) {
            throw new DomainException(label + " имеет слишком большую точность или масштаб"
                    + " (значащих цифр не более " + maximumPrecision
                    + ", масштаб от " + Integer.toString(minimumScale)
                    + " до " + maximumScale + ")");
        }
        return normalized;
    }

    static BigDecimal parse(String text, String label,
                            int maximumPrecision, int minimumScale, int maximumScale) {
        if (text == null || text.isBlank()) {
            throw new DomainException(label + " не может быть пустым");
        }
        if (text.length() > 64) {
            throw new DomainException(label + " слишком длинное");
        }
        try {
            return normalize(new BigDecimal(text.trim().replace(',', '.')), label,
                    maximumPrecision, minimumScale, maximumScale);
        } catch (NumberFormatException exception) {
            throw new DomainException("Некорректный формат: " + label, exception);
        }
    }

}
