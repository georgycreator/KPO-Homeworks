package ru.hse.pos.application.service;

import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Evaluation;
import ru.hse.pos.domain.model.GradeResult;
import ru.hse.pos.domain.model.Student;
import ru.hse.pos.domain.model.StudentId;
import ru.hse.pos.domain.repository.EvaluationRepository;
import ru.hse.pos.domain.repository.StudentRepository;
import ru.hse.pos.domain.service.GradeCalculationService;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

public final class GradeApplicationService {
    private final StudentRepository students;
    private final EvaluationRepository evaluations;
    private final RubricApplicationService rubrics;
    private final GradeCalculationService calculationService;

    public GradeApplicationService(StudentRepository students,
                                   EvaluationRepository evaluations,
                                   RubricApplicationService rubrics,
                                   GradeCalculationService calculationService) {
        this.students = students;
        this.evaluations = evaluations;
        this.rubrics = rubrics;
        this.calculationService = calculationService;
    }

    public GradeResult calculate(StudentId studentId) {
        Student student = students.findById(studentId)
                .orElseThrow(() -> new DomainException("Студент не найден"));
        return calculationService.calculate(student, rubrics.requireCurrent(), evaluations.findByStudent(studentId));
    }

    public List<GradeResult> calculateAll() {
        List<Student> allStudents = students.findAll();
        if (allStudents.isEmpty()) return List.of();
        // Загружаем рубрикатор и оценки один раз, а не перечитываем CSV для каждого студента.
        var rubric = rubrics.requireCurrent();
        Map<StudentId, List<Evaluation>> evaluationsByStudent = evaluations.findAll()
                .stream()
                .collect(Collectors.groupingBy(Evaluation::studentId));

        Set<StudentId> knownStudentIds = allStudents.stream()
                .map(Student::id)
                .collect(Collectors.toSet());
        boolean hasOrphanEvaluation = evaluationsByStudent.keySet().stream()
                .anyMatch(studentId -> !knownStudentIds.contains(studentId));
        if (hasOrphanEvaluation) {
            throw new DomainException(
                    "В хранилище найдены оценки для отсутствующих студентов. Проверьте students.csv и evaluations.csv.");
        }

        return allStudents.stream()
                .sorted(Comparator.comparing(student -> student.name().value(), String.CASE_INSENSITIVE_ORDER))
                .map(student -> calculationService.calculate(
                        student, rubric, evaluationsByStudent.getOrDefault(student.id(), List.of())))
                .toList();
    }
}
