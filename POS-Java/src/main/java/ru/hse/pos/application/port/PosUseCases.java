package ru.hse.pos.application.port;

import ru.hse.pos.application.dto.CriterionView;
import ru.hse.pos.application.dto.EvaluationView;
import ru.hse.pos.application.dto.GradeResultView;
import ru.hse.pos.application.dto.RubricView;
import ru.hse.pos.application.dto.StudentView;

import java.util.List;
import java.util.Optional;

/** Input port: внешний адаптер общается с Application через простые строки и DTO. */
public interface PosUseCases {
    StudentView addStudent(String name);
    List<StudentView> students();
    StudentView renameStudent(String id, String newName);
    void deleteStudent(String id);

    CriterionView addCriterion(String name, String maximumScore, String weightFraction);
    CriterionView updateCriterion(String id, String name, String maximumScore, String weightFraction);
    void removeCriterion(String id);
    Optional<RubricView> rubric();

    void validateScore(String criterionId, String score);
    boolean setEvaluation(String studentId, String criterionId, String score, String comment);
    List<EvaluationView> evaluations();
    List<EvaluationView> evaluationsFor(String studentId);
    void removeEvaluation(String studentId, String criterionId);

    GradeResultView grade(String studentId);
    List<GradeResultView> grades();
    void exportResults();
}
