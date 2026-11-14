package ru.hse.pos.application.exception;

/** Ошибка сценария, публикуемая Application на входном порту вместо DomainException. */
public final class ApplicationException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ApplicationException(String message) {
        super(message);
    }

    public ApplicationException(String message, Throwable cause) {
        super(message, cause);
    }
}
