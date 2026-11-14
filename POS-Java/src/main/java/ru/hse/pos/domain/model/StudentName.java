package ru.hse.pos.domain.model;

import java.util.Objects;

/** Value Object: имя студента сравнивается по значению и всегда валидно. */
public record StudentName(String value) {
    public StudentName {
        Objects.requireNonNull(value, "Имя студента не может быть null");
        value = value.trim();
        if (value.isBlank()) {
            throw new DomainException("Имя студента не должно быть пустым");
        }
        if (value.length() > 120) {
            throw new DomainException("Имя студента не должно превышать 120 символов");
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
