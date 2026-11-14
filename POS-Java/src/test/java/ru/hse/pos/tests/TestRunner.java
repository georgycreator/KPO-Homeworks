package ru.hse.pos.tests;

import java.util.ArrayList;
import java.util.List;

/** Автономный runner запускает все группы, собирает ошибки и завершает процесс с ненулевым кодом. */
public final class TestRunner {
    private TestRunner() { }

    public static void main(String[] args) throws Exception {
        List<String> failures = new ArrayList<>();
        int passed = 0;
        passed += run("DomainTests", DomainTests::run, failures);
        passed += run("ApplicationTests", ApplicationTests::run, failures);
        passed += run("ContainerTests", ContainerTests::run, failures);
        passed += run("CliTests", CliTests::run, failures);
        passed += run("CsvExportWriterTests", ru.hse.pos.infrastructure.export.CsvExportWriterTests::run, failures);
        System.out.println("\nИтог: " + passed + "/5 тестовых групп пройдено.");
        if (!failures.isEmpty()) {
            System.err.println("Группы с ошибками:");
            failures.forEach(message -> System.err.println(" - " + message));
            System.exit(1);
        }
    }

    private static int run(String name, TestAction action, List<String> failures) {
        try {
            action.run();
            System.out.println("[PASS] " + name);
            return 1;
        } catch (Throwable error) {
            System.err.println("[FAIL] " + name + ": " + error.getMessage());
            error.printStackTrace();
            failures.add(name + ": " + error.getMessage());
            return 0;
        }
    }

    @FunctionalInterface
    private interface TestAction { void run() throws Exception; }
}
