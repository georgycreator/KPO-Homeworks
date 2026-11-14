package ru.hse.pos.domain.model;

import java.time.LocalDate;
import java.util.Objects;

/** Entity: факт выставления студенту балла по конкретному критерию. */
public final class Evaluation {
    private final EvaluationId id;
    private final StudentId studentId;
    private final CriterionId criterionId;
    private final Score score;
    private final LocalDate date;
    private final String comment;

    Evaluation(EvaluationId id, StudentId studentId, CriterionId criterionId,
               Score score, LocalDate date, String comment) {
        this.id = Objects.requireNonNull(id, "EvaluationId не может быть null");
        this.studentId = Objects.requireNonNull(studentId, "StudentId не может быть null");
        this.criterionId = Objects.requireNonNull(criterionId, "CriterionId не может быть null");
        this.score = Objects.requireNonNull(score, "Score не может быть null");
        this.date = Objects.requireNonNull(date, "Дата оценки не может быть null");
        this.comment = comment == null ? "" : comment.trim();
        if (this.comment.length() > 1000) {
            throw new DomainException("Комментарий не должен превышать 1000 символов");
        }
    }

    public EvaluationId id() { return id; }
    public StudentId studentId() { return studentId; }
    public CriterionId criterionId() { return criterionId; }
    public Score score() { return score; }
    public LocalDate date() { return date; }
    public String comment() { return comment; }

    /** Возвращает новую версию той же Entity; критерий определяется самой оценкой. */
    public Evaluation revise(Score newScore, Rubric rubric, LocalDate newDate, String newComment) {
        Objects.requireNonNull(rubric, "Рубрикатор не может быть null");
        Objects.requireNonNull(newScore, "Балл не может быть null");
        rubric.findCriterion(criterionId).validateScore(newScore);
        return new Evaluation(id, studentId, criterionId, newScore, newDate, newComment);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Evaluation evaluation && id.equals(evaluation.id);
    }

    @Override
    public int hashCode() { return id.hashCode(); }
}
