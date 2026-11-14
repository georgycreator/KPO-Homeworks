package ru.hse.pos.tests;

import ru.hse.pos.application.service.EvaluationApplicationService;
import ru.hse.pos.application.service.RubricApplicationService;
import ru.hse.pos.application.service.StudentApplicationService;
import ru.hse.pos.domain.model.Criterion;
import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Evaluation;
import ru.hse.pos.domain.model.EvaluationFactory;
import ru.hse.pos.domain.model.GradeResult;
import ru.hse.pos.domain.model.Score;
import ru.hse.pos.domain.model.Student;
import ru.hse.pos.domain.repository.EvaluationRepository;
import ru.hse.pos.domain.repository.RubricRepository;
import ru.hse.pos.domain.repository.StudentRepository;
import ru.hse.pos.infrastructure.export.CsvGradeReportExporter;
import ru.hse.pos.infrastructure.persistence.CsvEvaluationRepository;
import ru.hse.pos.infrastructure.persistence.CsvRubricRepository;
import ru.hse.pos.infrastructure.persistence.CsvStudentRepository;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class ApplicationTests {
    static void run() throws Exception {
        applicationSupportsIncrementalRubricChangesAndProtectsExistingEvaluations();
        evaluationServiceUsesInjectedClockAndPreservesIdentity();
        csvRepositoriesPersistAndRestoreData();
        legacyRubricCsvIsMigratedSafely();
        csvHeadersAndMalformedContentAreValidated();
        csvGradeExporterIsExcelFriendlyAndFormulaSafe();
    }

    private static void applicationSupportsIncrementalRubricChangesAndProtectsExistingEvaluations() {
        InMemoryStudents students = new InMemoryStudents();
        InMemoryRubric rubrics = new InMemoryRubric();
        InMemoryEvaluations evaluations = new InMemoryEvaluations();
        StudentApplicationService studentService = new StudentApplicationService(students, evaluations);
        RubricApplicationService rubricService = new RubricApplicationService(rubrics, evaluations);
        Student student = studentService.add("Мария");

        Criterion criterion = rubricService.addCriterion("Лабораторная", "10", "0.6");
        TestSupport.decimal("0.6", rubricService.current().orElseThrow().configuredWeight(),
                "Критерии можно создавать по одному с неполным суммарным весом");

        EvaluationApplicationService evaluationService = new EvaluationApplicationService(
                evaluations, students, rubrics, new EvaluationFactory(),
                Clock.fixed(Instant.parse("2026-11-12T10:15:30Z"), ZoneOffset.UTC));
        TestSupport.check(!evaluationService.set(student.id(), criterion.id(), Score.of("7"), "первая"),
                "Первая оценка должна создаваться");
        Evaluation firstVersion = evaluations.findByStudentAndCriterion(student.id(), criterion.id()).orElseThrow();
        TestSupport.check(firstVersion.date().equals(LocalDate.of(2026, 11, 12)),
                "Дата выставления оценки должна приходить из внедренных часов");
        TestSupport.check(evaluationService.set(student.id(), criterion.id(), Score.of("9"), "исправлена"),
                "Повторная оценка должна обновлять старую");
        Evaluation revisedVersion = evaluations.findByStudentAndCriterion(student.id(), criterion.id()).orElseThrow();
        TestSupport.check(firstVersion.id().equals(revisedVersion.id()), "При исправлении сохраняется EvaluationId");
        TestSupport.decimal("9", revisedVersion.score().value(), "Новая оценка должна сохраниться");

        Criterion second = rubricService.addCriterion("Проект", "20", "0.4");
        TestSupport.check(rubricService.current().orElseThrow().hasCompleteWeights(),
                "Новый критерий можно добавить после появления оценок");

        TestSupport.throwsType(DomainException.class,
                () -> rubricService.removeCriterion(criterion.id()),
                "Нельзя удалить критерий, по которому уже есть оценки");
        TestSupport.throwsType(DomainException.class,
                () -> rubricService.updateCriterion(criterion.id(), "Лабораторная", "10", "1.5"),
                "Вес отдельного критерия не может превышать 1");
        TestSupport.throwsType(DomainException.class,
                () -> rubricService.updateCriterion(criterion.id(), "Лабораторная", "8", "0.6"),
                "Нельзя уменьшить максимум ниже уже выставленной оценки");
        Criterion renamed = rubricService.updateCriterion(criterion.id(), "Лабораторная работа", "12", "0.5");
        TestSupport.check(renamed.id().equals(criterion.id()), "Редактирование критерия сохраняет CriterionId");
        TestSupport.decimal("12", rubricService.current().orElseThrow().findCriterion(criterion.id())
                .maximumScore().value(), "Изменение максимума сохраняется в рубрикаторе");
        TestSupport.decimal("0.5", rubricService.current().orElseThrow().findCriterion(criterion.id()).weight().value(),
                "Изменение веса должно сохраняться в рубрикаторе");
        rubricService.removeCriterion(second.id());
        TestSupport.check(rubricService.current().orElseThrow().criteria().size() == 1,
                "Неиспользуемый критерий можно удалить");

        studentService.rename(student.id(), "Мария Смирнова");
        TestSupport.check(studentService.get(student.id()).name().value().equals("Мария Смирнова"),
                "Имя студента изменяется через Entity");
        TestSupport.throwsType(DomainException.class,
                () -> evaluationService.set(ru.hse.pos.domain.model.StudentId.create(), criterion.id(), Score.of("5"), ""),
                "Нельзя выставить оценку несуществующему студенту");
        TestSupport.throwsType(DomainException.class,
                () -> evaluationService.set(student.id(), ru.hse.pos.domain.model.CriterionId.create(), Score.of("5"), ""),
                "Нельзя оценить критерий вне рубрикатора");
        TestSupport.throwsType(DomainException.class,
                () -> evaluationService.remove(ru.hse.pos.domain.model.StudentId.create(), criterion.id()),
                "Нельзя отменить оценку для отсутствующего студента");
        TestSupport.throwsType(DomainException.class,
                () -> evaluationService.remove(student.id(), ru.hse.pos.domain.model.CriterionId.create()),
                "Нельзя отменить оценку по критерию вне рубрикатора");
        evaluationService.remove(student.id(), criterion.id());
        TestSupport.check(evaluations.findAll().isEmpty(), "Отмена оценки удаляет ее из ведомости");
        evaluationService.set(student.id(), criterion.id(), Score.of("6"), "оценка для проверки удаления");
        studentService.delete(student.id());
        TestSupport.check(students.findById(student.id()).isEmpty(), "Студент удаляется");
        TestSupport.check(evaluations.findAll().isEmpty(),
                "При удалении студента прикладной сценарий удаляет и все его оценки");
    }

    private static void evaluationServiceUsesInjectedClockAndPreservesIdentity() {
        InMemoryStudents students = new InMemoryStudents();
        InMemoryRubric rubrics = new InMemoryRubric();
        InMemoryEvaluations evaluations = new InMemoryEvaluations();
        Student student = Student.create("Игорь");
        students.save(student);
        Criterion criterion = Criterion.create("Тест", "10", "1");
        rubrics.save(ru.hse.pos.domain.model.Rubric.builder().addCriterion(criterion).build());
        Clock fixed = Clock.fixed(Instant.parse("2026-05-01T12:00:00Z"), ZoneOffset.UTC);
        EvaluationApplicationService service = new EvaluationApplicationService(
                evaluations, students, rubrics, new EvaluationFactory(), fixed);
        service.set(student.id(), criterion.id(), Score.of("6"), "");
        TestSupport.check(evaluations.findAll().getFirst().date().equals(LocalDate.of(2026, 5, 1)),
                "Clock делает дату сценария детерминированной в тестах");
    }

    private static void csvRepositoriesPersistAndRestoreData() throws Exception {
        Path directory = Files.createTempDirectory("pos-csv-test");
        try {
            StudentRepository students = new CsvStudentRepository(directory);
            RubricRepository rubrics = new CsvRubricRepository(directory);
            EvaluationRepository evaluations = new CsvEvaluationRepository(directory, rubrics, new EvaluationFactory());
            Student student = Student.create("Иванов, Иван \"И\"");
            students.save(student);
            Criterion criterion = Criterion.create("Проект, часть 1", "20", "0.6");
            Criterion second = Criterion.create("Устный ответ", "5", "0.4");
            rubrics.save(ru.hse.pos.domain.model.Rubric.builder().addCriterion(criterion).build().addCriterion(second));
            String rubricCsv = Files.readString(directory.resolve("rubric.csv"), StandardCharsets.UTF_8);
            TestSupport.check(rubricCsv.startsWith("rubric_id,criterion_id,name,maximum_score,weight_fraction"),
                    "Новое хранилище рубрикатора сохраняет индивидуальный максимум и вес-долю");
            TestSupport.check(!rubricCsv.contains("weight_percent"),
                    "Новая схема CSV хранит веса как доли, а не проценты");
            var rubric = rubrics.find().orElseThrow();
            evaluations.save(new EvaluationFactory().create(student.id(), rubric, criterion.id(), Score.of("8.5"),
                    LocalDate.of(2026, 11, 12), "Комментарий, с запятой, \"кавычками\"\nи второй строкой"));

            TestSupport.check(students.findById(student.id()).isPresent(), "Студент читается из CSV");
            TestSupport.check(students.findAll().getFirst().name().value().equals("Иванов, Иван \"И\""),
                    "CSV сохраняет запятые и кавычки в имени");
            TestSupport.check(rubrics.find().orElseThrow().criteria().size() == 2,
                    "Рубрикатор с частичной/полной настройкой восстанавливается");
            TestSupport.decimal("20", rubrics.find().orElseThrow().findCriterion(criterion.id())
                    .maximumScore().value(), "Индивидуальный максимум сохраняется в CSV");
            TestSupport.decimal("5", rubrics.find().orElseThrow().findCriterion(second.id())
                    .maximumScore().value(), "Для каждого критерия восстанавливается свой максимум");
            Evaluation restored = evaluations.findAll().getFirst();
            TestSupport.decimal("8.5", restored.score().value(), "Оценка читается из CSV");
            TestSupport.check(restored.comment().equals("Комментарий, с запятой, \"кавычками\"\nи второй строкой"),
                    "CSV сохраняет запятые, кавычки и переводы строк в комментарии");

            StudentRepository studentsAfterRestart = new CsvStudentRepository(directory);
            RubricRepository rubricsAfterRestart = new CsvRubricRepository(directory);
            EvaluationRepository evaluationsAfterRestart = new CsvEvaluationRepository(
                    directory, rubricsAfterRestart, new EvaluationFactory());
            TestSupport.check(studentsAfterRestart.findById(student.id()).isPresent(),
                    "Студенты восстанавливаются после перезапуска");
            TestSupport.check(evaluationsAfterRestart.findAll().getFirst().id().equals(restored.id()),
                    "Идентичность оценки сохраняется при восстановлении");
        } finally {
            deleteDirectory(directory);
        }
    }

    private static void legacyRubricCsvIsMigratedSafely() throws Exception {
        Path fractionDirectory = Files.createTempDirectory("pos-rubric-fraction-legacy");
        Path percentDirectory = Files.createTempDirectory("pos-rubric-percent-legacy");
        Path individualMaximumDirectory = Files.createTempDirectory("pos-rubric-maximum-legacy");
        try {
            var rubricId = ru.hse.pos.domain.model.RubricId.create();
            var criterionId = ru.hse.pos.domain.model.CriterionId.create();

            String fractionCsv = "rubric_id,criterion_id,name,weight_fraction\r\n"
                    + rubricId + "," + criterionId + ",Практика,0.6\r\n";
            Files.writeString(fractionDirectory.resolve("rubric.csv"), fractionCsv, StandardCharsets.UTF_8);
            CsvRubricRepository fractionRepository = new CsvRubricRepository(fractionDirectory);
            var fractionRubric = fractionRepository.find().orElseThrow();
            TestSupport.decimal("10", fractionRubric.findCriterion(criterionId).maximumScore().value(),
                    "Старая схема без maximum_score получает прежнее значение максимума 10");
            TestSupport.decimal("0.6", fractionRubric.configuredWeight(),
                    "Старая схема с весами-долями сохраняет их без пересчета");
            fractionRepository.save(fractionRubric);
            TestSupport.check(Files.readString(fractionDirectory.resolve("rubric.csv"), StandardCharsets.UTF_8)
                            .startsWith("rubric_id,criterion_id,name,maximum_score,weight_fraction"),
                    "Старая схема с весами-долями мигрирует в текущую схему");

            String percentCsv = "rubric_id,criterion_id,name,maximum_score,weight_percent\r\n"
                    + rubricId + "," + criterionId + ",Практика,10,60\r\n";
            Files.writeString(percentDirectory.resolve("rubric.csv"), percentCsv, StandardCharsets.UTF_8);
            CsvRubricRepository percentRepository = new CsvRubricRepository(percentDirectory);
            var percentRubric = percentRepository.find().orElseThrow();
            TestSupport.decimal("0.6", percentRubric.configuredWeight(),
                    "Старая схема с процентами переводит их в дробные веса");
            percentRepository.save(percentRubric);
            TestSupport.check(Files.readString(percentDirectory.resolve("rubric.csv"), StandardCharsets.UTF_8)
                            .startsWith("rubric_id,criterion_id,name,maximum_score,weight_fraction"),
                    "Схема с процентами мигрирует в текущую схему");

            String individualMaximumCsv = "rubric_id,criterion_id,name,maximum_score,weight_percent\r\n"
                    + rubricId + "," + criterionId + ",Курсовая,20,60\r\n";
            Files.writeString(individualMaximumDirectory.resolve("rubric.csv"), individualMaximumCsv,
                    StandardCharsets.UTF_8);
            CsvRubricRepository individualMaximumRepository = new CsvRubricRepository(individualMaximumDirectory);
            var preservedRubric = individualMaximumRepository.find().orElseThrow();
            TestSupport.decimal("20", preservedRubric.findCriterion(criterionId).maximumScore().value(),
                    "Legacy-схема с индивидуальным максимумом сохраняет его без потери данных");
            TestSupport.decimal("0.6", preservedRubric.findCriterion(criterionId).weight().value(),
                    "Старые проценты веса мигрируют в дроби");
            individualMaximumRepository.save(preservedRubric);
            TestSupport.check(Files.readString(individualMaximumDirectory.resolve("rubric.csv"),
                            StandardCharsets.UTF_8).contains("Курсовая,20,0.6"),
                    "Миграция сохраняет индивидуальный максимум в новом формате");
        } finally {
            deleteDirectory(fractionDirectory);
            deleteDirectory(percentDirectory);
            deleteDirectory(individualMaximumDirectory);
        }
    }

    private static void csvHeadersAndMalformedContentAreValidated() throws Exception {
        Path directory = Files.createTempDirectory("pos-csv-invalid-test");
        try {
            Path studentsFile = directory.resolve("students.csv");
            Files.writeString(studentsFile, "wrong_header,name\r\nabc,Test\r\n");
            StudentRepository students = new CsvStudentRepository(directory);
            TestSupport.throwsType(DomainException.class, students::findAll,
                    "Хранилище отвергает неожиданный заголовок CSV");
            Files.writeString(studentsFile, "student_id,name\r\nabc,\"Иван\"лишний_текст\r\n");
            TestSupport.throwsType(DomainException.class, students::findAll,
                    "CSV-парсер отвергает символы после закрывающей кавычки");
        } finally {
            deleteDirectory(directory);
        }
    }

    private static void csvGradeExporterIsExcelFriendlyAndFormulaSafe() throws Exception {
        Path directory = Files.createTempDirectory("pos-export-test");
        try {
            List<String> potentiallyDangerousNames = List.of(
                    "  =1+1",
                    "+SUM(1+1)",
                    "-1+2",
                    "@SUM(1+1)",
                    "\t=1+1",
                    "\r=1+1",
                    "\n=1+1",
                    "\u00A0=1+1");
            List<GradeResult> results = potentiallyDangerousNames.stream()
                    .map(name -> new GradeResult(
                            ru.hse.pos.domain.model.StudentId.create(),
                            new ru.hse.pos.domain.model.StudentName(name),
                            new java.math.BigDecimal("8.50"), new java.math.BigDecimal("8.50"), true,
                            new java.math.BigDecimal("1.00"), new java.math.BigDecimal("1.00"), 1, 1))
                    .toList();
            Clock fixed = Clock.fixed(Instant.parse("2026-11-12T20:00:00Z"), ZoneOffset.UTC);
            CsvGradeReportExporter exporter = new CsvGradeReportExporter(directory, fixed);
            exporter.export(results);
            exporter.export(results);
            try (var files = Files.list(directory)) {
                List<Path> exports = files.filter(path -> path.toString().endsWith(".csv")).toList();
                TestSupport.check(exports.size() == 2, "Экспортер создает отдельные уникальные файлы");
                byte[] bytes = Files.readAllBytes(exports.getFirst());
                String content = new String(bytes, StandardCharsets.UTF_8);
                TestSupport.check(bytes.length >= 3 && bytes[0] == (byte) 0xEF
                                && bytes[1] == (byte) 0xBB && bytes[2] == (byte) 0xBF,
                        "Экспорт содержит UTF-8 BOM для совместимости с Excel");
                TestSupport.check(content.contains("student_id;student_name;calculated_grade_10"),
                        "Экспорт использует разделитель, ожидаемый Excel в русской локали");
                for (String dangerousName : potentiallyDangerousNames) {
                    String normalizedName = new ru.hse.pos.domain.model.StudentName(dangerousName).value();
                    TestSupport.check(content.contains("'" + normalizedName),
                            "Опасное начало текстовой ячейки экранируется: " + printable(dangerousName));
                }
            }
        } finally {
            deleteDirectory(directory);
        }
    }

    private static String printable(String value) {
        return value.replace("\t", "<TAB>").replace("\r", "<CR>")
                .replace("\n", "<LF>").replace("\u00A0", "<NBSP>");
    }

    private static void deleteDirectory(Path directory) throws Exception {
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private static final class InMemoryStudents implements StudentRepository {
        private final Map<ru.hse.pos.domain.model.StudentId, Student> data = new HashMap<>();
        public void save(Student student) { data.put(student.id(), student); }
        public Optional<Student> findById(ru.hse.pos.domain.model.StudentId id) { return Optional.ofNullable(data.get(id)); }
        public List<Student> findAll() { return List.copyOf(data.values()); }
        public void deleteById(ru.hse.pos.domain.model.StudentId id) { data.remove(id); }
    }

    private static final class InMemoryRubric implements RubricRepository {
        private ru.hse.pos.domain.model.Rubric rubric;
        public Optional<ru.hse.pos.domain.model.Rubric> find() { return Optional.ofNullable(rubric); }
        public void save(ru.hse.pos.domain.model.Rubric rubric) { this.rubric = rubric; }
    }

    private static final class InMemoryEvaluations implements EvaluationRepository {
        private final Map<String, Evaluation> data = new HashMap<>();
        private static String key(ru.hse.pos.domain.model.StudentId student,
                                  ru.hse.pos.domain.model.CriterionId criterion) {
            return student + ":" + criterion;
        }
        public void save(Evaluation evaluation) { data.put(key(evaluation.studentId(), evaluation.criterionId()), evaluation); }
        public List<Evaluation> findAll() { return List.copyOf(data.values()); }
        public List<Evaluation> findByStudent(ru.hse.pos.domain.model.StudentId id) {
            return data.values().stream().filter(item -> item.studentId().equals(id)).toList();
        }
        public Optional<Evaluation> findByStudentAndCriterion(ru.hse.pos.domain.model.StudentId s,
                                                                ru.hse.pos.domain.model.CriterionId c) {
            return Optional.ofNullable(data.get(key(s, c)));
        }
        public boolean existsForCriterion(ru.hse.pos.domain.model.CriterionId id) {
            return data.values().stream().anyMatch(item -> item.criterionId().equals(id));
        }
        public void deleteByStudentAndCriterion(ru.hse.pos.domain.model.StudentId s,
                                                ru.hse.pos.domain.model.CriterionId c) { data.remove(key(s, c)); }
        public void deleteByStudent(ru.hse.pos.domain.model.StudentId id) {
            data.values().removeIf(item -> item.studentId().equals(id));
        }
    }
}
