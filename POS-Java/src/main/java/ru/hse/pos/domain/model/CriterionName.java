package ru.hse.pos.domain.model;

import java.util.Objects;

/** Value Object: нормализованное непустое название критерия. */
public record CriterionName(String value) {
    public CriterionName {
        Objects.requireNonNull(value, "Название критерия не может быть null");
        value = value.trim();
        if (value.isBlank()) {
            throw new DomainException("Название критерия не должно быть пустым");
        }
        if (value.length() > 100) {
            throw new DomainException("Название критерия не должно превышать 100 символов");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
