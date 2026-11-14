package ru.hse.pos.application.service;

import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Student;
import ru.hse.pos.domain.model.StudentId;
import ru.hse.pos.domain.repository.EvaluationRepository;
import ru.hse.pos.domain.repository.StudentRepository;

import java.util.Comparator;
import java.util.List;

public final class StudentApplicationService {
    private final StudentRepository students;
    private final EvaluationRepository evaluations;

    public StudentApplicationService(StudentRepository students, EvaluationRepository evaluations) {
        this.students = students;
        this.evaluations = evaluations;
    }

    public Student add(String name) {
        Student student = Student.create(name);
        students.save(student);
        return student;
    }

    public List<Student> list() {
        return students.findAll().stream()
                .sorted(Comparator.comparing(student -> student.name().value(), String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    public Student rename(StudentId id, String newName) {
        Student student = get(id);
        student.rename(newName);
        students.save(student);
        return student;
    }

    public Student get(StudentId id) {
        return students.findById(id)
                .orElseThrow(() -> new DomainException("Студент с ID " + id + " не найден"));
    }

    /** Удаление студента также удаляет принадлежащие ему оценки в рамках одного прикладного сценария. */
    public void delete(StudentId id) {
        get(id);
        evaluations.deleteByStudent(id);
        students.deleteById(id);
    }
}
