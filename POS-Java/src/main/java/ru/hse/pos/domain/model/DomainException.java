package ru.hse.pos.domain.model;

/** Ошибка нарушения правила предметной области. */
public class DomainException extends RuntimeException {
    private static final long serialVersionUID = 1L;
    public DomainException(String message) {
        super(message);
    }

    public DomainException(String message, Throwable cause) {
        super(message, cause);
    }
}
