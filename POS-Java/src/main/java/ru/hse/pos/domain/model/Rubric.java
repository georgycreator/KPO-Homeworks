package ru.hse.pos.domain.model;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Aggregate Root рубрикатора. Изменения выполняются его методами и возвращают
 * новую версию агрегата с тем же RubricId. Сумма весов может быть меньше 1
 * во время поэтапной настройки, но никогда не может превышать 1.
 */
public final class Rubric {
    private static final BigDecimal REQUIRED_WEIGHT = BigDecimal.ONE;

    private final RubricId id;
    private final List<Criterion> criteria;
    private final BigDecimal configuredWeight;

    private Rubric(RubricId id, List<Criterion> criteria) {
        this.id = Objects.requireNonNull(id, "RubricId не может быть null");
        this.criteria = List.copyOf(criteria);
        this.configuredWeight = validateCriteria(this.criteria);
    }

    public static Builder builder() {
        return new Builder(RubricId.create());
    }

    public static Builder builder(RubricId id) {
        return new Builder(id);
    }

    private static BigDecimal validateCriteria(List<Criterion> criteria) {
        if (criteria.isEmpty()) {
            throw new DomainException("Рубрикатор должен содержать хотя бы один критерий");
        }
        Set<CriterionId> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        for (Criterion criterion : criteria) {
            Objects.requireNonNull(criterion, "Критерий не может быть null");
            if (!ids.add(criterion.id())) {
                throw new DomainException("В рубрикаторе обнаружен повторяющийся ID критерия");
            }
            String normalizedName = criterion.name().value().toLowerCase(Locale.ROOT);
            if (!names.add(normalizedName)) {
                throw new DomainException("Названия критериев должны быть уникальными: " + criterion.name());
            }
            total = total.add(criterion.weight().value());
        }
        if (total.compareTo(REQUIRED_WEIGHT) > 0) {
            throw new DomainException("Сумма весов критериев не может превышать 1. Сейчас: "
                    + total.stripTrailingZeros().toPlainString());
        }
        return total.stripTrailingZeros();
    }

    public Rubric addCriterion(Criterion criterion) {
        Objects.requireNonNull(criterion, "Критерий не может быть null");
        List<Criterion> updated = new ArrayList<>(criteria);
        updated.add(criterion);
        return new Rubric(id, updated);
    }

    /** Обновляет название или вес, сохраняя CriterionId. */
    public Rubric updateCriterion(Criterion revised) {
        Objects.requireNonNull(revised, "Новая версия критерия не может быть null");
        if (criteria.stream().noneMatch(item -> item.id().equals(revised.id()))) {
            throw new DomainException("Нельзя изменить критерий, которого нет в рубрикаторе");
        }
        List<Criterion> updated = criteria.stream()
                .map(item -> item.id().equals(revised.id()) ? revised : item)
                .toList();
        return new Rubric(id, updated);
    }

    public Rubric removeCriterion(CriterionId criterionId) {
        findCriterion(criterionId);
        if (criteria.size() == 1) {
            throw new DomainException("Нельзя удалить последний критерий рубрикатора");
        }
        List<Criterion> updated = criteria.stream()
                .filter(item -> !item.id().equals(criterionId))
                .toList();
        return new Rubric(id, updated);
    }

    public RubricId id() { return id; }
    public List<Criterion> criteria() { return criteria; }
    public BigDecimal configuredWeight() { return configuredWeight; }
    public BigDecimal unallocatedWeight() { return REQUIRED_WEIGHT.subtract(configuredWeight); }
    public boolean hasCompleteWeights() { return configuredWeight.compareTo(REQUIRED_WEIGHT) == 0; }

    public Criterion findCriterion(CriterionId criterionId) {
        Objects.requireNonNull(criterionId, "CriterionId не может быть null");
        return criteria.stream()
                .filter(criterion -> criterion.id().equals(criterionId))
                .findFirst()
                .orElseThrow(() -> new DomainException("Критерий с ID " + criterionId + " отсутствует в рубрикаторе"));
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Rubric rubric && id.equals(rubric.id);
    }

    @Override
    public int hashCode() { return id.hashCode(); }

    /** Builder выполняет раннюю проверку дубликатов и суммарного веса при каждом добавлении. */
    public static final class Builder {
        private final RubricId id;
        private final List<Criterion> criteria = new ArrayList<>();
        private BigDecimal accumulatedWeight = BigDecimal.ZERO;
        private final Set<CriterionId> ids = new HashSet<>();
        private final Set<String> normalizedNames = new HashSet<>();

        private Builder(RubricId id) {
            this.id = Objects.requireNonNull(id, "RubricId не может быть null");
        }

        public Builder addCriterion(Criterion criterion) {
            Objects.requireNonNull(criterion, "Критерий не может быть null");
            String normalizedName = criterion.name().value().toLowerCase(Locale.ROOT);
            if (ids.contains(criterion.id())) {
                throw new DomainException("В рубрикаторе обнаружен повторяющийся ID критерия");
            }
            if (normalizedNames.contains(normalizedName)) {
                throw new DomainException("Названия критериев должны быть уникальными: " + criterion.name());
            }
            BigDecimal nextWeight = accumulatedWeight.add(criterion.weight().value());
            if (nextWeight.compareTo(REQUIRED_WEIGHT) > 0) {
                throw new DomainException("Сумма весов критериев не может превышать 1. Сейчас: "
                        + nextWeight.stripTrailingZeros().toPlainString());
            }
            ids.add(criterion.id());
            normalizedNames.add(normalizedName);
            accumulatedWeight = nextWeight;
            criteria.add(criterion);
            return this;
        }

        public BigDecimal accumulatedWeight() {
            return accumulatedWeight.stripTrailingZeros();
        }

        public BigDecimal unallocatedWeight() {
            return REQUIRED_WEIGHT.subtract(accumulatedWeight).stripTrailingZeros();
        }

        public Rubric build() {
            return new Rubric(id, criteria);
        }
    }
}
