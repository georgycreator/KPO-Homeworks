package ru.hse.pos.cli;

import ru.hse.pos.application.dto.CriterionView;
import ru.hse.pos.application.dto.EvaluationView;
import ru.hse.pos.application.dto.GradeResultView;
import ru.hse.pos.application.dto.RubricView;
import ru.hse.pos.application.dto.StudentView;
import ru.hse.pos.application.port.PosUseCases;
import ru.hse.pos.application.exception.ApplicationException;

import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.RoundingMode;
import java.util.List;
import java.util.Optional;

/** Primary adapter: работает с Application DTO и не создает/изменяет Domain-объекты. */
public final class ConsoleApplication {
    private final PosUseCases pos;
    private final BufferedReader input;

    public ConsoleApplication(PosUseCases pos) {
        this(pos, new BufferedReader(new InputStreamReader(System.in)));
    }

    public ConsoleApplication(PosUseCases pos, BufferedReader input) {
        this.pos = pos;
        this.input = input;
    }

    public void run() {
        printWelcome();
        while (true) {
            printMenu();
            String choice;
            try {
                choice = read("Выберите действие: ");
            } catch (IOException exception) {
                System.out.println("Ошибка чтения ввода: " + exception.getMessage());
                return;
            }
            if (choice == null || choice.trim().equals("0")) {
                System.out.println("Работа завершена. Данные сохранены в папке data.");
                return;
            }
            try {
                switch (choice.trim()) {
                    case "1" -> addStudent();
                    case "2" -> showStudents();
                    case "3" -> renameStudent();
                    case "4" -> deleteStudent();
                    case "5" -> addCriterion();
                    case "6" -> showRubric();
                    case "7" -> updateCriterion();
                    case "8" -> removeCriterion();
                    case "9" -> setEvaluation();
                    case "10" -> showEvaluations();
                    case "11" -> removeEvaluation();
                    case "12" -> showOneGrade();
                    case "13" -> showAllGrades();
                    case "14" -> exportResults();
                    default -> System.out.println("Неизвестная команда. Выберите номер из меню.");
                }
            } catch (EOFException exception) {
                System.out.println("Ввод завершен. Текущая операция отменена.");
                System.out.println("Работа завершена. Данные сохранены в папке data.");
                return;
            } catch (ApplicationException | IllegalArgumentException exception) {
                System.out.println("Ошибка: " + exception.getMessage());
            } catch (IOException exception) {
                System.out.println("Ошибка ввода-вывода: " + exception.getMessage());
            } catch (RuntimeException exception) {
                System.out.println("Непредвиденная ошибка: " + exception.getMessage());
            }
            System.out.println();
        }
    }

    private void printWelcome() {
        System.out.println("====================================================");
        System.out.println("       ПОС — Преподавательская Оценка Студентов");
        System.out.println("====================================================");
        System.out.println("Консольный модуль учета оценок по критериям курса.");
        System.out.println();
    }

    private void printMenu() {
        System.out.println("--------------------- МЕНЮ -------------------------");
        System.out.println("1.  Добавить студента");
        System.out.println("2.  Показать студентов");
        System.out.println("3.  Изменить имя студента");
        System.out.println("4.  Удалить студента вместе с его оценками");
        System.out.println("5.  Добавить критерий");
        System.out.println("6.  Показать критерии рубрикатора");
        System.out.println("7.  Изменить критерий");
        System.out.println("8.  Удалить критерий");
        System.out.println("9.  Выставить / изменить оценку");
        System.out.println("10. Показать все оценки");
        System.out.println("11. Отменить оценку");
        System.out.println("12. Рассчитать итог одного студента");
        System.out.println("13. Рассчитать итоги всех студентов");
        System.out.println("14. Экспортировать итоги в CSV");
        System.out.println("0.  Выход");
        System.out.println("----------------------------------------------------");
    }

    private void addStudent() throws IOException {
        StudentView student = pos.addStudent(readRequired("Имя студента: "));
        System.out.println("Студент добавлен: " + student.name() + " (ID: " + student.id() + ")");
    }

    private void showStudents() {
        List<StudentView> students = pos.students();
        if (students.isEmpty()) {
            System.out.println("Список студентов пуст.");
            return;
        }
        System.out.println("Студенты:");
        for (int i = 0; i < students.size(); i++) {
            StudentView student = students.get(i);
            System.out.printf("%d. %s  [ID: %s]%n", i + 1, student.name(), student.id());
        }
    }

    private void renameStudent() throws IOException {
        StudentView student = selectStudent();
        if (student == null) return;
        StudentView updated = pos.renameStudent(student.id(), readRequired("Новое имя: "));
        System.out.println("Имя изменено: " + updated.name());
    }

    private void deleteStudent() throws IOException {
        StudentView student = selectStudent();
        if (student == null) return;
        String confirmation = read("Удалить студента и все его оценки? (да/нет): ");
        if (confirmation != null && confirmation.trim().equalsIgnoreCase("да")) {
            pos.deleteStudent(student.id());
            System.out.println("Студент и связанные оценки удалены.");
        } else {
            System.out.println("Удаление отменено.");
        }
    }

    private void addCriterion() throws IOException {
        CriterionView criterion = pos.addCriterion(
                readRequired("Название критерия: "),
                readRequired("Максимальный балл критерия (больше 0): "),
                readRequired("Вес-доля (0 ≤ вес ≤ 1, например 0.4): "));
        RubricView rubric = pos.rubric().orElseThrow();
        System.out.println("Критерий добавлен: " + criterion.name() + ". "
                + "Настроено " + rubric.configuredWeight().toPlainString()
                + " из 1; осталось распределить " + rubric.unallocatedWeight().toPlainString() + ". ");
        if (!rubric.hasCompleteWeights()) {
            System.out.println("Пока сумма весов меньше 1; результаты будут помечаться как предварительные.");
        }
    }

    private void updateCriterion() throws IOException {
        CriterionView criterion = selectCriterion();
        if (criterion == null) return;
        CriterionView updated = pos.updateCriterion(criterion.id(),
                readRequired("Новое название: "),
                readRequired("Новый максимальный балл (больше 0): "),
                readRequired("Новый вес-доля (0 ≤ вес ≤ 1): "));
        System.out.println("Критерий изменен. ID сохранен: " + updated.id());
    }

    private void removeCriterion() throws IOException {
        CriterionView criterion = selectCriterion();
        if (criterion == null) return;
        String confirmation = read("Удалить критерий '" + criterion.name() + "'? (да/нет): ");
        if (confirmation != null && confirmation.trim().equalsIgnoreCase("да")) {
            pos.removeCriterion(criterion.id());
            System.out.println("Критерий удален.");
        } else {
            System.out.println("Удаление отменено.");
        }
    }

    private void showRubric() {
        Optional<RubricView> optional = pos.rubric();
        if (optional.isEmpty()) {
            System.out.println("Рубрикатор еще не настроен. Добавьте первый критерий.");
            return;
        }
        RubricView rubric = optional.orElseThrow();
        System.out.println("Критерии рубрикатора:");
        for (int i = 0; i < rubric.criteria().size(); i++) {
            CriterionView criterion = rubric.criteria().get(i);
            System.out.printf("%d. %s — максимум %s, вес %s [ID: %s]%n",
                    i + 1, criterion.name(), criterion.maximumScore().toPlainString(),
                    criterion.weight().toPlainString(), criterion.id());
        }
        System.out.println("Сумма весов: " + rubric.configuredWeight().toPlainString() + " / 1.");
        if (!rubric.hasCompleteWeights()) {
            System.out.println("Не распределено: " + rubric.unallocatedWeight().toPlainString() + ". "
                    + "Итоги предварительные до завершения настройки.");
        }
    }

    private void setEvaluation() throws IOException {
        StudentView student = selectStudent();
        if (student == null) return;
        RubricView rubric = pos.rubric().orElseThrow(() -> new ApplicationException("Сначала добавьте критерии рубрикатора"));
        System.out.println("Критерии:");
        for (int i = 0; i < rubric.criteria().size(); i++) {
            CriterionView criterion = rubric.criteria().get(i);
            System.out.printf("%d. %s (0..%s; вес %s)%n", i + 1, criterion.name(),
                    criterion.maximumScore().toPlainString(), criterion.weight().toPlainString());
        }
        int criterionIndex = readInt("Номер критерия: ", 1, rubric.criteria().size()) - 1;
        CriterionView criterion = rubric.criteria().get(criterionIndex);
        String score = readRequired("Балл (от 0 до " + criterion.maximumScore().toPlainString() + "): ");
        pos.validateScore(criterion.id(), score);
        String comment = read("Комментарий (можно оставить пустым): ");
        if (comment == null) throw new EOFException("Ввод завершен до подтверждения оценки");
        boolean replaced = pos.setEvaluation(student.id(), criterion.id(), score, comment);
        System.out.println(replaced ? "Оценка обновлена." : "Оценка выставлена.");
    }

    private void showEvaluations() {
        List<EvaluationView> evaluations = pos.evaluations();
        if (evaluations.isEmpty()) {
            System.out.println("Оценок пока нет.");
            return;
        }
        List<StudentView> students = pos.students();
        List<CriterionView> criteria = pos.rubric().map(RubricView::criteria).orElse(List.of());
        System.out.println("Выставленные оценки:");
        for (EvaluationView evaluation : evaluations) {
            String studentName = students.stream().filter(student -> student.id().equals(evaluation.studentId()))
                    .map(StudentView::name).findFirst().orElse("[студент удален]");
            CriterionView criterion = criteria.stream()
                    .filter(item -> item.id().equals(evaluation.criterionId())).findFirst().orElse(null);
            String criterionName = criterion == null ? "[критерий отсутствует]" : criterion.name();
            String scoreText = criterion == null
                    ? evaluation.score().toPlainString()
                    : evaluation.score().toPlainString() + " / " + criterion.maximumScore().toPlainString();
            System.out.printf("- %s | %s: %s | %s | %s%n", studentName, criterionName,
                    scoreText, evaluation.date(),
                    evaluation.comment().isBlank() ? "без комментария" : evaluation.comment());
        }
    }

    private void removeEvaluation() throws IOException {
        StudentView student = selectStudent();
        if (student == null) return;
        List<EvaluationView> evaluations = pos.evaluationsFor(student.id());
        if (evaluations.isEmpty()) {
            System.out.println("У выбранного студента пока нет оценок.");
            return;
        }
        RubricView rubric = pos.rubric().orElseThrow(() -> new ApplicationException("Рубрикатор не настроен"));
        for (int i = 0; i < evaluations.size(); i++) {
            EvaluationView evaluation = evaluations.get(i);
            String criterionName = findCriterion(rubric, evaluation.criterionId()).name();
            System.out.printf("%d. %s — %s баллов%n", i + 1, criterionName, evaluation.score().toPlainString());
        }
        int index = readInt("Какую оценку удалить: ", 1, evaluations.size()) - 1;
        pos.removeEvaluation(student.id(), evaluations.get(index).criterionId());
        System.out.println("Оценка отменена.");
    }

    private void showOneGrade() throws IOException {
        StudentView student = selectStudent();
        if (student != null) printGrade(pos.grade(student.id()));
    }

    private void showAllGrades() {
        List<GradeResultView> grades = pos.grades();
        if (grades.isEmpty()) {
            System.out.println("Нет студентов для расчета.");
            return;
        }
        grades.forEach(this::printGrade);
    }

    private void printGrade(GradeResultView result) {
        System.out.println("Студент: " + result.studentName());
        System.out.printf("Рассчитанный итог: %s / 10%n", result.calculatedGrade().toPlainString());
        if (result.hasAssessedAverage()) {
            System.out.printf("Среднее по выставленным критериям: %s / 10 (информационный показатель)%n",
                    result.assessedAverage().toPlainString());
        } else {
            System.out.println("Среднее по выставленным критериям: пока нет оценок");
        }
        System.out.printf("Покрытие рубрикатора: %s из 1 (%d из %d критериев)%n",
                result.coveredWeight().stripTrailingZeros().toPlainString(),
                result.assessedCriteria(), result.totalCriteria());
        if (!result.hasCompleteRubricWeights()) {
            System.out.printf("ВНИМАНИЕ: распределено только %s из 1 веса; настройка рубрикатора не завершена.%n",
                    result.configuredWeight().stripTrailingZeros().toPlainString());
        }
        if (result.assessedCriteria() < result.totalCriteria()) {
            System.out.println("ВНИМАНИЕ: часть критериев еще не оценена; результат предварительный.");
        }
        if (result.isFullyAssessed()) System.out.println("Все критерии оценены, рубрикатор полностью настроен.");
        System.out.println();
    }

    private void exportResults() {
        pos.exportResults();
        System.out.println("Экспорт завершен. CSV сохранен в настроенном каталоге (по умолчанию exports).");
    }

    private StudentView selectStudent() throws IOException {
        List<StudentView> students = pos.students();
        if (students.isEmpty()) {
            System.out.println("Сначала добавьте хотя бы одного студента.");
            return null;
        }
        for (int i = 0; i < students.size(); i++) {
            System.out.printf("%d. %s%n", i + 1, students.get(i).name());
        }
        return students.get(readInt("Номер студента: ", 1, students.size()) - 1);
    }

    private CriterionView selectCriterion() throws IOException {
        RubricView rubric = pos.rubric().orElse(null);
        if (rubric == null) {
            System.out.println("Рубрикатор еще не настроен.");
            return null;
        }
        for (int i = 0; i < rubric.criteria().size(); i++) {
            CriterionView criterion = rubric.criteria().get(i);
            System.out.printf("%d. %s — максимум %s, вес %s%n", i + 1,
                    criterion.name(), criterion.maximumScore().toPlainString(), criterion.weight().toPlainString());
        }
        return rubric.criteria().get(readInt("Номер критерия: ", 1, rubric.criteria().size()) - 1);
    }

    private static CriterionView findCriterion(RubricView rubric, String id) {
        return rubric.criteria().stream().filter(criterion -> criterion.id().equals(id)).findFirst()
                .orElseThrow(() -> new ApplicationException("Критерий оценки отсутствует в текущем рубрикаторе"));
    }

    private int readInt(String prompt, int minimum, int maximum) throws IOException {
        while (true) {
            String value = readRequired(prompt);
            try {
                int parsed = Integer.parseInt(value);
                if (parsed >= minimum && parsed <= maximum) return parsed;
            } catch (NumberFormatException ignored) {
                // Неподходящий ввод запрашивается повторно.
            }
            System.out.printf("Введите целое число от %d до %d.%n", minimum, maximum);
        }
    }

    private String readRequired(String prompt) throws IOException {
        while (true) {
            String value = read(prompt);
            if (value == null) throw new EOFException("Ввод завершен");
            if (!value.trim().isEmpty()) return value.trim();
            System.out.println("Значение обязательно.");
        }
    }

    private String read(String prompt) throws IOException {
        System.out.print(prompt);
        return input.readLine();
    }
}
