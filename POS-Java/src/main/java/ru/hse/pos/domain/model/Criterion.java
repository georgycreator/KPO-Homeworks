package ru.hse.pos.domain.model;

import java.util.Objects;

/** Entity рубрикатора: идентичность сохраняется при изменении названия, максимума или веса. */
public final class Criterion {
    private final CriterionId id;
    private final CriterionName name;
    private final MaximumScore maximumScore;
    private final WeightFraction weight;

    public Criterion(CriterionId id, CriterionName name, MaximumScore maximumScore, WeightFraction weight) {
        this.id = Objects.requireNonNull(id, "CriterionId не может быть null");
        this.name = Objects.requireNonNull(name, "CriterionName не может быть null");
        this.maximumScore = Objects.requireNonNull(maximumScore, "Максимум баллов не может быть null");
        this.weight = Objects.requireNonNull(weight, "Вес критерия не может быть null");
    }

    public static Criterion create(String name, String maximumScore, String weightFraction) {
        return new Criterion(CriterionId.create(), new CriterionName(name),
                MaximumScore.of(maximumScore), WeightFraction.of(weightFraction));
    }

    /** Создает новую версию критерия с прежней идентичностью. */
    public Criterion revise(String newName, String newMaximumScore, String newWeightFraction) {
        return new Criterion(id, new CriterionName(newName),
                MaximumScore.of(newMaximumScore), WeightFraction.of(newWeightFraction));
    }

    /** Проверяет верхнюю границу балла, заданную именно этим критерием. */
    public void validateScore(Score score) {
        Objects.requireNonNull(score, "Балл не может быть null");
        if (score.value().compareTo(maximumScore.value()) > 0) {
            throw new DomainException("Балл " + score + " превышает максимум критерия '" + name
                    + "': " + maximumScore);
        }
    }

    public CriterionId id() { return id; }
    public CriterionName name() { return name; }
    public MaximumScore maximumScore() { return maximumScore; }
    public WeightFraction weight() { return weight; }

    @Override
    public boolean equals(Object other) {
        return other instanceof Criterion criterion && id.equals(criterion.id);
    }

    @Override
    public int hashCode() { return id.hashCode(); }
}
