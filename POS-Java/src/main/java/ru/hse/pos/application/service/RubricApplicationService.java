package ru.hse.pos.application.service;

import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.CriterionId;
import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Rubric;
import ru.hse.pos.domain.repository.EvaluationRepository;
import ru.hse.pos.domain.repository.RubricRepository;

import java.util.Optional;

/** Прикладные сценарии настройки рубрикатора; бизнес-инварианты остаются в Rubric/Criterion. */
public final class RubricApplicationService {
    private final RubricRepository rubrics;
    private final EvaluationRepository evaluations;

    public RubricApplicationService(RubricRepository rubrics, EvaluationRepository evaluations) {
        this.rubrics = rubrics;
        this.evaluations = evaluations;
    }

    public Criterion addCriterion(String name, String maximumScore, String weightFraction) {
        Criterion criterion = Criterion.create(name, maximumScore, weightFraction);
        Rubric updated = current()
                .map(existing -> existing.addCriterion(criterion))
                .orElseGet(() -> Rubric.builder().addCriterion(criterion).build());
        rubrics.save(updated);
        return criterion;
    }

    public Criterion updateCriterion(CriterionId criterionId, String name,
                                     String maximumScore, String weightFraction) {
        Rubric current = requireCurrent();
        Criterion previous = current.findCriterion(criterionId);
        Criterion revised = previous.revise(name, maximumScore, weightFraction);
        evaluations.findAll().stream()
                .filter(evaluation -> evaluation.criterionId().equals(criterionId))
                .filter(evaluation -> evaluation.score().value().compareTo(revised.maximumScore().value()) > 0)
                .findAny()
                .ifPresent(evaluation -> {
                    throw new DomainException("Нельзя уменьшить максимум критерия до "
                            + revised.maximumScore() + ": уже существует оценка " + evaluation.score()
                            + ". Сначала исправьте или отмените эту оценку.");
                });
        Rubric updated = current.updateCriterion(revised);
        rubrics.save(updated);
        return revised;
    }

    public void removeCriterion(CriterionId criterionId) {
        Rubric current = requireCurrent();
        current.findCriterion(criterionId);
        if (evaluations.existsForCriterion(criterionId)) {
            throw new DomainException("Нельзя удалить критерий, по которому уже есть оценки. Сначала отмените эти оценки.");
        }
        rubrics.save(current.removeCriterion(criterionId));
    }

    public Optional<Rubric> current() { return rubrics.find(); }

    public Rubric requireCurrent() {
        return current().orElseThrow(() -> new DomainException("Рубрикатор еще не настроен"));
    }
}
