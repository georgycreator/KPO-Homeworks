package ru.hse.pos.domain.model;

import java.util.Objects;
import java.util.UUID;

public record CriterionId(UUID value) {
    public CriterionId {
        Objects.requireNonNull(value, "CriterionId не может быть null");
    }

    public static CriterionId create() {
        return new CriterionId(UUID.randomUUID());
    }

    public static CriterionId parse(String value) {
        return new CriterionId(UUID.fromString(value));
    }

    @Override
    public String toString() {
        return value.toString();
    }
}
