package ru.hse.pos.domain.repository;

import ru.hse.pos.domain.model.Rubric;

import java.util.Optional;

/** Repository port для единого рубрикатора курса. */
public interface RubricRepository {
    Optional<Rubric> find();
    void save(Rubric rubric);
}
