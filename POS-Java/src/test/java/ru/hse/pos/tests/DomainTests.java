package ru.hse.pos.tests;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.EvaluationFactory;
import ru.hse.pos.domain.model.MaximumScore;
import ru.hse.pos.domain.model.Rubric;
import ru.hse.pos.domain.model.Score;
import ru.hse.pos.domain.model.Student;
import ru.hse.pos.domain.model.WeightFraction;
import ru.hse.pos.domain.service.AssessedAverageStrategy;
import ru.hse.pos.domain.service.GradeCalculationService;
import ru.hse.pos.domain.service.WeightedTotalStrategy;

import java.time.LocalDate;
import java.util.List;

final class DomainTests {
    static void run() {
        valueObjectsRejectInvalidAndUnboundedValues();
        criteriaEnforceTheirOwnMaximumScores();
        evaluationFactoryAndRevisionProtectIdentityAndRubric();
        rubricAggregateSupportsIncrementalChanges();
        strategiesNormalizeDifferentCriterionMaximums();
        calculationRejectsInconsistentEvaluationSets();
    }

    private static void valueObjectsRejectInvalidAndUnboundedValues() {
        TestSupport.throwsType(DomainException.class, () -> Score.of("-0.1"),
                "Отрицательный балл запрещен");
        TestSupport.throwsType(DomainException.class, () -> MaximumScore.of("0"),
                "Максимум критерия должен быть положительным");
        TestSupport.throwsType(DomainException.class, () -> MaximumScore.of("-1"),
                "Отрицательный максимум запрещен");
        TestSupport.throwsType(DomainException.class, () -> Student.create("   "),
                "Пустое имя запрещено");
        TestSupport.throwsType(DomainException.class, () -> Score.of("1e999999999"),
                "Экспонента с огромным scale должна отклоняться до форматирования");
        TestSupport.throwsType(DomainException.class, () -> MaximumScore.of("1e999999999"),
                "Максимум с огромным scale должен отклоняться");
        TestSupport.throwsType(DomainException.class, () -> WeightFraction.of("1e999999999"),
                "Вес с огромным scale должен отклоняться");
        TestSupport.throwsType(DomainException.class, () -> WeightFraction.of("1.0001"),
                "Вес больше 1 запрещен");
        TestSupport.decimal("0", WeightFraction.of("0").value(),
                "Нулевой вес допустим в заданном диапазоне 0..1");
        TestSupport.throwsType(DomainException.class, () -> WeightFraction.of("-0.01"),
                "Отрицательный вес запрещен");
        TestSupport.throwsType(DomainException.class, () -> Score.of("123456789012345678901234567890"),
                "Чрезмерное число значащих цифр должно отклоняться");

        Rubric decimalWeights = Rubric.builder()
                .addCriterion(Criterion.create("Первая часть", "10", "0.333"))
                .addCriterion(Criterion.create("Вторая часть", "10", "0.333"))
                .addCriterion(Criterion.create("Третья часть", "10", "0.334"))
                .build();
        TestSupport.check(decimalWeights.criteria().size() == 3,
                "Вес должен поддерживать точные десятичные значения");
        TestSupport.decimal("1", decimalWeights.configuredWeight(),
                "Доли критериев должны суммироваться до единицы");
    }

    private static void criteriaEnforceTheirOwnMaximumScores() {
        Criterion practice = Criterion.create("Практика", "10", "0.4");
        Criterion courseProject = Criterion.create("Курсовой проект", "20", "0.6");
        Rubric rubric = Rubric.builder().addCriterion(practice).addCriterion(courseProject).build();

        practice.validateScore(Score.of("10"));
        courseProject.validateScore(Score.of("20"));
        courseProject.validateScore(Score.of("18.5"));
        TestSupport.throwsType(DomainException.class, () -> practice.validateScore(Score.of("10.01")),
                "Практика не принимает оценку выше собственного максимума 10");
        TestSupport.throwsType(DomainException.class, () -> courseProject.validateScore(Score.of("20.01")),
                "Курсовой проект не принимает оценку выше собственного максимума 20");
        TestSupport.decimal("20", rubric.findCriterion(courseProject.id()).maximumScore().value(),
                "Максимум хранится в Criterion");
    }

    private static void evaluationFactoryAndRevisionProtectIdentityAndRubric() {
        Criterion allowed = Criterion.create("Домашняя работа", "20", "1");
        Criterion outside = Criterion.create("Не входит в рубрикатор", "10", "1");
        Rubric rubric = Rubric.builder().addCriterion(allowed).build();
        EvaluationFactory factory = new EvaluationFactory();
        Student student = Student.create("Тестовый студент");

        TestSupport.throwsType(DomainException.class,
                () -> factory.create(student.id(), rubric, outside.id(), Score.of("4"), LocalDate.now(), ""),
                "Нельзя создать оценку по критерию вне рубрикатора");
        TestSupport.throwsType(DomainException.class,
                () -> factory.create(student.id(), rubric, allowed.id(), Score.of("20.01"), LocalDate.now(), ""),
                "Фабрика не позволяет превысить индивидуальный максимум");

        var original = factory.create(student.id(), rubric, allowed.id(), Score.of("20"), LocalDate.now(), "первая");
        var revised = original.revise(Score.of("19"), rubric, LocalDate.now(), "исправлена");
        TestSupport.check(original.id().equals(revised.id()), "Редактирование сохраняет EvaluationId");
        TestSupport.decimal("19", revised.score().value(), "После редактирования хранится новый балл");
        TestSupport.throwsType(DomainException.class,
                () -> original.revise(Score.of("20.1"), rubric, LocalDate.now(), "выше максимума"),
                "При исправлении оценка повторно проверяется по максимуму критерия");
    }

    private static void rubricAggregateSupportsIncrementalChanges() {
        Criterion first = Criterion.create("Практика", "10", "0.6");
        Rubric rubric = Rubric.builder().addCriterion(first).build();
        TestSupport.decimal("0.6", rubric.configuredWeight(), "Разрешена поэтапная настройка веса");
        TestSupport.decimal("0.4", rubric.unallocatedWeight(), "Остаток веса показывается явно");
        TestSupport.check(!rubric.hasCompleteWeights(), "Неполный рубрикатор не считается завершенным");

        Criterion second = Criterion.create("Проект", "20", "0.4");
        Rubric completed = rubric.addCriterion(second);
        TestSupport.check(completed.id().equals(rubric.id()), "Изменение рубрикатора сохраняет RubricId");
        TestSupport.check(completed.hasCompleteWeights(), "Сумма весов 1 завершает настройку");

        Criterion revised = first.revise("Практика и семинары", "12", "0.5");
        Rubric updated = completed.updateCriterion(revised);
        TestSupport.check(updated.findCriterion(first.id()).id().equals(first.id()),
                "При изменении критерия сохраняется CriterionId");
        TestSupport.decimal("12", updated.findCriterion(first.id()).maximumScore().value(),
                "Изменение максимума сохраняется в критерии");
        TestSupport.decimal("0.9", updated.configuredWeight(), "Изменение веса пересчитывает сумму");
        Rubric withoutSecond = updated.removeCriterion(second.id());
        TestSupport.check(withoutSecond.criteria().size() == 1, "Неиспользуемый критерий можно удалить");

        TestSupport.throwsType(DomainException.class,
                () -> Rubric.builder().addCriterion(first)
                        .addCriterion(Criterion.create("Слишком много", "10", "0.5")),
                "Сумма весов свыше 1 отклоняется сразу при добавлении");
        TestSupport.throwsType(DomainException.class,
                () -> Rubric.builder().addCriterion(first)
                        .addCriterion(Criterion.create("ПРАКТИКА", "10", "0.1")),
                "Дублирующееся имя отклоняется при добавлении в Builder");
        TestSupport.throwsType(DomainException.class,
                () -> withoutSecond.removeCriterion(first.id()),
                "Нельзя удалить последний критерий");
    }

    private static void strategiesNormalizeDifferentCriterionMaximums() {
        Criterion practice = Criterion.create("Практика", "10", "0.4");
        Criterion project = Criterion.create("Проект", "20", "0.6");
        Rubric rubric = Rubric.builder().addCriterion(practice).addCriterion(project).build();
        Student student = Student.create("Иван");
        EvaluationFactory factory = new EvaluationFactory();
        var practiceGrade = factory.create(student.id(), rubric, practice.id(), Score.of("8"), LocalDate.now(), "");
        var projectGrade = factory.create(student.id(), rubric, project.id(), Score.of("18"), LocalDate.now(), "");

        GradeCalculationService weighted = new GradeCalculationService(new WeightedTotalStrategy());
        GradeCalculationService assessedOnly = new GradeCalculationService(new AssessedAverageStrategy());
        var fullWeighted = weighted.calculate(student, rubric, List.of(practiceGrade, projectGrade));
        var fullAssessed = assessedOnly.calculate(student, rubric, List.of(practiceGrade, projectGrade));
        TestSupport.decimal("8.60", fullWeighted.calculatedGrade(),
                "Итог нормирует баллы на индивидуальные максимумы критериев");
        TestSupport.decimal("8.60", fullAssessed.calculatedGrade(),
                "Среднее тоже использует нормированные оценки");

        var partialWeighted = weighted.calculate(student, rubric, List.of(practiceGrade));
        var partialAssessed = assessedOnly.calculate(student, rubric, List.of(practiceGrade));
        TestSupport.decimal("3.20", partialWeighted.calculatedGrade(), "Неоцененный вес дает нулевой вклад");
        TestSupport.decimal("8.00", partialAssessed.calculatedGrade(),
                "Альтернативная стратегия нормирует только оцененный вес");
        TestSupport.decimal("8.00", partialWeighted.assessedAverage(),
                "Среднее по оцененной части показывается отдельно");
        TestSupport.decimal("0.4", partialWeighted.coveredWeight(), "Частичное покрытие рассчитывается по весу");
        TestSupport.check(!partialWeighted.isFullyAssessed(), "Частичная ведомость помечается как предварительная");

        Criterion almostFullWeight = Criterion.create("Почти весь вес", "10", "0.99999");
        Rubric almostCompleteRubric = Rubric.builder().addCriterion(almostFullWeight).build();
        var almostComplete = weighted.calculate(student, almostCompleteRubric, List.of());
        TestSupport.check(!almostComplete.hasCompleteRubricWeights(),
                "Вес 0.99999 нельзя считать равным 1 из-за округления отображения");
        TestSupport.decimal("0.99999", almostComplete.configuredWeight(),
                "Результат должен сохранять точную сумму веса, не только форматированную сумму");

        var empty = weighted.calculate(student, rubric, List.of());
        TestSupport.decimal("0.00", empty.calculatedGrade(), "Без оценок накопленный итог нулевой");
        TestSupport.check(!empty.hasAssessedAverage(), "Без оценок среднего нет");
        TestSupport.decimal("0", empty.coveredWeight(), "Без оценок покрытие равно нулю");
    }

    private static void calculationRejectsInconsistentEvaluationSets() {
        Criterion criterion = Criterion.create("Тест", "10", "1");
        Rubric rubric = Rubric.builder().addCriterion(criterion).build();
        Student student = Student.create("Иван");
        Student other = Student.create("Петр");
        EvaluationFactory factory = new EvaluationFactory();
        var evaluation = factory.create(student.id(), rubric, criterion.id(), Score.of("5"), LocalDate.now(), "");
        GradeCalculationService service = new GradeCalculationService(new WeightedTotalStrategy());
        TestSupport.throwsType(DomainException.class,
                () -> service.calculate(other, rubric, List.of(evaluation)),
                "Нельзя рассчитывать результат по оценке другого студента");
        TestSupport.throwsType(DomainException.class,
                () -> service.calculate(student, rubric, List.of(evaluation, evaluation)),
                "Повторные оценки одного критерия должны обнаруживаться");
    }
}
