package ru.hse.pos.domain.model;

import java.util.Objects;
import java.util.UUID;

public record RubricId(UUID value) {
    public RubricId {
        Objects.requireNonNull(value, "RubricId не может быть null");
    }

    public static RubricId create() {
        return new RubricId(UUID.randomUUID());
    }

    public static RubricId parse(String value) {
        return new RubricId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
