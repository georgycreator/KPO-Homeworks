package ru.hse.pos.domain.model;

import java.util.Objects;
import java.util.UUID;

public record StudentId(UUID value) {
    public StudentId {
        Objects.requireNonNull(value, "StudentId не может быть null");
    }

    public static StudentId create() {
        return new StudentId(UUID.randomUUID());
    }

    public static StudentId parse(String value) {
        return new StudentId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
