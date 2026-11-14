package ru.hse.pos.application.dto;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.Evaluation;
import ru.hse.pos.domain.model.GradeResult;
import ru.hse.pos.domain.model.Rubric;
import ru.hse.pos.domain.model.Student;

/** Преобразует доменные объекты в контракты представления на границе приложения. */
public final class PosDtoMapper {
    private PosDtoMapper() { }

    public static StudentView toView(Student student) {
        return new StudentView(student.id().toString(), student.name().value());
    }

    public static CriterionView toView(Criterion criterion) {
        return new CriterionView(criterion.id().toString(), criterion.name().value(),
                criterion.maximumScore().value(), criterion.weight().value());
    }

    public static RubricView toView(Rubric rubric) {
        return new RubricView(rubric.id().toString(),
                rubric.criteria().stream().map(PosDtoMapper::toView).toList(),
                rubric.configuredWeight(), rubric.unallocatedWeight(), rubric.hasCompleteWeights());
    }

    public static EvaluationView toView(Evaluation evaluation) {
        return new EvaluationView(evaluation.id().toString(), evaluation.studentId().toString(),
                evaluation.criterionId().toString(), evaluation.score().value(),
                evaluation.date(), evaluation.comment());
    }

    public static GradeResultView toView(GradeResult result) {
        return new GradeResultView(result.studentId().toString(), result.studentName().value(),
                result.calculatedGrade(), result.assessedAverage(), result.hasAssessedAverage(),
                result.coveredWeight(), result.configuredWeight(),
                result.assessedCriteria(), result.totalCriteria(), result.hasCompleteRubricWeights(),
                result.isFullyAssessed());
    }
}
