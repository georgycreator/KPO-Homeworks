package ru.hse.pos.tests;

import java.math.BigDecimal;

final class TestSupport {
    private TestSupport() { }

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static void decimal(String expected, BigDecimal actual, String message) {
        check(new BigDecimal(expected).compareTo(actual) == 0,
                message + ": ожидалось " + expected + ", получено " + actual);
    }

    static void throwsType(Class<? extends Throwable> expected, Runnable action, String message) {
        try {
            action.run();
        } catch (Throwable actual) {
            if (expected.isInstance(actual)) return;
            throw new AssertionError(message + ": ожидалось " + expected.getSimpleName()
                    + ", получено " + actual.getClass().getSimpleName(), actual);
        }
        throw new AssertionError(message + ": исключение не было выброшено");
    }
}
