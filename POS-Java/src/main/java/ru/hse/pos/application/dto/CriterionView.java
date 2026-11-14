package ru.hse.pos.application.dto;

import java.math.BigDecimal;

/** Модель представления критерия: индивидуальный максимум и вес-доля [0, 1]. */
public record CriterionView(String id, String name, BigDecimal maximumScore, BigDecimal weight) { }
