package ru.hse.pos;

import ru.hse.pos.application.port.PosUseCases;
import ru.hse.pos.infrastructure.config.CompositionRoot;
import ru.hse.pos.infrastructure.di.ServiceContainer;
import ru.hse.pos.cli.ConsoleApplication;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;

public final class Main {
    private Main() { }

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && args[0].equalsIgnoreCase("--demo")) {
            runDemo();
            return;
        }
        Path dataDirectory = Path.of(System.getProperty("pos.data.dir", "data"));
        Path exportDirectory = Path.of(System.getProperty("pos.export.dir", "exports"));
        ServiceContainer container = CompositionRoot.createContainer(dataDirectory, exportDirectory);
        new ConsoleApplication(container.get(PosUseCases.class)).run();
    }

    private static void runDemo() throws Exception {
        Path demoDirectory = Path.of("build", "demo-data");
        Path exportDirectory = Path.of("build", "demo-exports");
        deleteRecursively(demoDirectory);
        deleteRecursively(exportDirectory);
        ServiceContainer container = CompositionRoot.createContainer(demoDirectory, exportDirectory);
        PosUseCases pos = container.get(PosUseCases.class);

        var anna = pos.addStudent("Анна Петрова");
        var boris = pos.addStudent("Борис Иванов");
        var practice = pos.addCriterion("Практические задания", "10", "0.4");
        var project = pos.addCriterion("Курсовой проект", "20", "0.4");
        var activity = pos.addCriterion("Активность на занятиях", "10", "0.2");
        pos.setEvaluation(anna.id(), practice.id(), "9", "Все задания сданы");
        pos.setEvaluation(anna.id(), project.id(), "17", "Хорошая работа");
        pos.setEvaluation(anna.id(), activity.id(), "8", "Активно участвовала");
        pos.setEvaluation(boris.id(), practice.id(), "7", "Есть недочеты");

        System.out.println("=== Демонстрация сквозного сценария ===");
        System.out.println("1) Созданы два студента и три критерия с максимумами 10/20/10 и весами 0.4/0.4/0.2.");
        System.out.println("2) Выставлены оценки: Анне — по всем критериям, Борису — по одному.");
        System.out.println("3) Рассчитаны результаты:");
        pos.grades().forEach(result -> System.out.printf(
                "   %-16s итог %s/10; среднее по оцененным %s; покрытие %s%n",
                result.studentName(), result.calculatedGrade().toPlainString(),
                result.hasAssessedAverage() ? result.assessedAverage().toPlainString() : "нет оценок",
                result.coveredWeight().toPlainString()));
        pos.exportResults();
        try (var files = Files.list(exportDirectory)) {
            System.out.println("4) CSV-экспорт создан: " + files.findFirst().orElseThrow().toAbsolutePath());
        }
    }

    private static void deleteRecursively(Path directory) throws Exception {
        if (!Files.exists(directory)) return;
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
