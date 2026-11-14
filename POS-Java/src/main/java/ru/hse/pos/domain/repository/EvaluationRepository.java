package ru.hse.pos.domain.repository;

import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.Evaluation;
import ru.hse.pos.domain.model.StudentId;

import java.util.List;
import java.util.Optional;

/** Repository port для оценок; пара студент-критерий уникальна. */
public interface EvaluationRepository {
    void save(Evaluation evaluation);
    List<Evaluation> findAll();
    List<Evaluation> findByStudent(StudentId studentId);
    Optional<Evaluation> findByStudentAndCriterion(StudentId studentId, CriterionId criterionId);
    boolean existsForCriterion(CriterionId criterionId);
    void deleteByStudentAndCriterion(StudentId studentId, CriterionId criterionId);
    void deleteByStudent(StudentId studentId);
}
