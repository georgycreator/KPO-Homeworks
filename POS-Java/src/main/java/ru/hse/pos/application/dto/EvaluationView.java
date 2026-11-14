package ru.hse.pos.application.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/** Модель представления выставленной оценки. */
public record EvaluationView(
        String id,
        String studentId,
        String criterionId,
        BigDecimal score,
        LocalDate date,
        String comment) {
    public EvaluationView {
        Objects.requireNonNull(id, "ID оценки обязателен");
        Objects.requireNonNull(studentId, "ID студента обязателен");
        Objects.requireNonNull(criterionId, "ID критерия обязателен");
        Objects.requireNonNull(score, "Балл обязателен");
        Objects.requireNonNull(date, "Дата оценки обязательна");
        comment = comment == null ? "" : comment;
    }
}
