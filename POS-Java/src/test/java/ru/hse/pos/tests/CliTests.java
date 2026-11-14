package ru.hse.pos.tests;

import ru.hse.pos.application.port.PosUseCases;
import ru.hse.pos.infrastructure.config.CompositionRoot;
import ru.hse.pos.infrastructure.di.ServiceContainer;
import ru.hse.pos.cli.ConsoleApplication;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class CliTests {
    static void run() throws Exception {
        eofAtRequiredPromptDoesNotLoopForever();
        inputPortRejectsMalformedIdentifiers();
        eofAtOptionalCommentDoesNotCreateEvaluation();
        consoleRejectsInvalidScoresAndAllowsRetry();
        consoleCanRunTheCompleteScenario();
    }

    private static void eofAtRequiredPromptDoesNotLoopForever() throws Exception {
        Path directory = Files.createTempDirectory("pos-cli-eof-required");
        InputState original = replaceInput("1\n");
        PrintStream previousOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            ServiceContainer container = CompositionRoot.createContainer(directory, directory.resolve("exports"));
            try (PrintStream testOut = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
                System.setOut(testOut);
                new ConsoleApplication(container.get(PosUseCases.class)).run();
            }
            String output = captured.toString(StandardCharsets.UTF_8);
            TestSupport.check(output.contains("Ввод завершен"), "EOF должен корректно прервать обязательный ввод");
            TestSupport.check(output.contains("Работа завершена"), "После EOF приложение завершается");
        } finally {
            System.setOut(previousOut);
            original.restore();
            deleteDirectory(directory);
        }
    }


    private static void inputPortRejectsMalformedIdentifiers() throws Exception {
        Path directory = Files.createTempDirectory("pos-invalid-id");
        try {
            PosUseCases pos = CompositionRoot.createContainer(directory, directory.resolve("exports"))
                    .get(PosUseCases.class);
            TestSupport.throwsType(ru.hse.pos.application.exception.ApplicationException.class,
                    () -> pos.grade("not-a-uuid"),
                    "Input port должен преобразовать некорректный ID в понятную ошибку приложения");
            TestSupport.throwsType(ru.hse.pos.application.exception.ApplicationException.class,
                    () -> pos.validateScore("not-a-uuid", "5"),
                    "Некорректный ID критерия должен быть отклонен на границе Application");
        } finally {
            deleteDirectory(directory);
        }
    }

    private static void eofAtOptionalCommentDoesNotCreateEvaluation() throws Exception {
        Path directory = Files.createTempDirectory("pos-cli-eof-comment");
        InputState original = replaceInput("9\n1\n1\n7\n");
        PrintStream previousOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            ServiceContainer container = CompositionRoot.createContainer(directory, directory.resolve("exports"));
            PosUseCases pos = container.get(PosUseCases.class);
            pos.addStudent("Тестовый студент");
            pos.addCriterion("Практика", "10", "1");
            try (PrintStream testOut = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
                System.setOut(testOut);
                new ConsoleApplication(pos).run();
            }
            TestSupport.check(pos.evaluations().isEmpty(),
                    "EOF до подтверждения комментария не должен сохранять неполную оценку");
        } finally {
            System.setOut(previousOut);
            original.restore();
            deleteDirectory(directory);
        }
    }

    private static void consoleRejectsInvalidScoresAndAllowsRetry() throws Exception {
        Path directory = Files.createTempDirectory("pos-cli-invalid-score");
        String commands = String.join("\n",
                "9", "1", "1", "12",
                "9", "1", "1", "-1",
                "9", "1", "1", "abc",
                "9", "1", "1", "8.5", "валидная оценка",
                "0", "");
        InputState original = replaceInput(commands);
        PrintStream previousOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            ServiceContainer container = CompositionRoot.createContainer(directory, directory.resolve("exports"));
            PosUseCases pos = container.get(PosUseCases.class);
            var student = pos.addStudent("Проверка ввода");
            var criterion = pos.addCriterion("Тест", "10", "1");
            try (PrintStream testOut = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
                System.setOut(testOut);
                new ConsoleApplication(pos).run();
            }
            TestSupport.check(pos.evaluations().size() == 1,
                    "После нескольких неверных вводов должна сохраниться только одна валидная оценка");
            TestSupport.decimal("8.5", pos.evaluationsFor(student.id()).getFirst().score(),
                    "Ввод с десятичной точкой должен приниматься");
            String output = captured.toString(StandardCharsets.UTF_8);
            TestSupport.check(output.contains("превышает максимум")
                            && output.contains("не может быть отрицательным")
                            && output.contains("Некорректный формат"),
                    "CLI должен сообщать о превышении, отрицательном и нечисловом балле");
        } finally {
            System.setOut(previousOut);
            original.restore();
            deleteDirectory(directory);
        }
    }

    private static void consoleCanRunTheCompleteScenario() throws Exception {
        Path directory = Files.createTempDirectory("pos-cli-scenario");
        String commands = String.join("\n",
                "1", "Анна Петрова",
                "1", "Борис Иванов",
                "5", "Практические задания", "10", "0.4",
                "5", "Курсовой проект", "20", "0.4",
                "5", "Активность на занятиях", "10", "0.2",
                "9", "1", "1", "9", "Все задания сданы",
                "9", "1", "2", "17", "Хорошая работа",
                "9", "1", "3", "8", "Активное участие",
                "9", "2", "1", "7", "Есть недочеты",
                "10", "13", "14", "0", "");
        InputState original = replaceInput(commands);
        PrintStream previousOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            ServiceContainer container = CompositionRoot.createContainer(directory.resolve("data"), directory.resolve("exports"));
            PosUseCases pos = container.get(PosUseCases.class);
            try (PrintStream testOut = new PrintStream(captured, true, StandardCharsets.UTF_8)) {
                System.setOut(testOut);
                new ConsoleApplication(pos).run();
            }

            TestSupport.check(pos.students().size() == 2, "CLI добавляет двух студентов");
            TestSupport.check(pos.evaluations().size() == 4, "CLI сохраняет четыре оценки");
            TestSupport.decimal("8.60", pos.grades().getFirst().calculatedGrade(), "CLI рассчитывает итог Анны");
            TestSupport.decimal("2.80", pos.grades().getLast().calculatedGrade(), "CLI рассчитывает итог Бориса");
            try (var files = Files.list(directory.resolve("exports"))) {
                TestSupport.check(files.filter(path -> path.getFileName().toString().endsWith(".csv")).count() == 1,
                        "CLI создает CSV-экспорт");
            }
            String output = captured.toString(StandardCharsets.UTF_8);
            TestSupport.check(output.contains("Рассчитанный итог: 8.60 / 10")
                            && output.contains("Рассчитанный итог: 2.80 / 10"),
                    "CLI выводит рассчитанные итоги");
            TestSupport.check(output.contains("0..20") && output.contains("17 / 20"),
                    "CLI показывает индивидуальный максимум критерия и оценку относительно него");
            TestSupport.check(output.contains("Экспорт завершен"), "CLI сообщает об экспорте");
        } finally {
            System.setOut(previousOut);
            original.restore();
            deleteDirectory(directory);
        }
    }

    private static InputState replaceInput(String input) {
        InputState state = new InputState(System.in);
        System.setIn(new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8)));
        return state;
    }

    private static void deleteDirectory(Path directory) throws Exception {
        if (!Files.exists(directory)) return;
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private record InputState(java.io.InputStream previous) {
        private void restore() { System.setIn(previous); }
    }
}
