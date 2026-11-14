package ru.hse.pos.domain.repository;

import ru.hse.pos.domain.model.Student;
import ru.hse.pos.domain.model.StudentId;

import java.util.List;
import java.util.Optional;

/** Repository port для агрегата Student. */
public interface StudentRepository {
    void save(Student student);
    Optional<Student> findById(StudentId id);
    List<Student> findAll();
    void deleteById(StudentId id);
}
