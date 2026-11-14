package ru.hse.pos.domain.model;

import java.util.Objects;
import java.util.UUID;

public record EvaluationId(UUID value) {
    public EvaluationId {
        Objects.requireNonNull(value, "EvaluationId не может быть null");
    }

    public static EvaluationId create() {
        return new EvaluationId(UUID.randomUUID());
    }

    public static EvaluationId parse(String value) {
        return new EvaluationId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
