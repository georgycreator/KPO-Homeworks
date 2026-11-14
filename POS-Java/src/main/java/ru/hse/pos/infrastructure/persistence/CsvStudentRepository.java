package ru.hse.pos.infrastructure.persistence;

import ru.hse.pos.domain.model.DomainException;
import ru.hse.pos.domain.model.Student;
import ru.hse.pos.domain.model.StudentId;
import ru.hse.pos.domain.model.StudentName;
import ru.hse.pos.domain.repository.StudentRepository;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Optional;

public final class CsvStudentRepository implements StudentRepository {
    private static final List<String> HEADER = List.of("student_id", "name");
    private final Path file;

    public CsvStudentRepository(Path dataDirectory) {
        this.file = dataDirectory.resolve("students.csv");
    }

    @Override
    public synchronized void save(Student student) {
        List<Student> all = new ArrayList<>(findAll());
        all.removeIf(existing -> existing.id().equals(student.id()));
        all.add(student);
        List<List<String>> rows = all.stream()
                .map(item -> List.of(item.id().toString(), item.name().value()))
                .toList();
        CsvSupport.write(file, HEADER, rows);
    }

    @Override
    public synchronized Optional<Student> findById(StudentId id) {
        return findAll().stream().filter(student -> student.id().equals(id)).findFirst();
    }

    @Override
    public synchronized List<Student> findAll() {
        List<Student> students = new ArrayList<>();
        Set<StudentId> ids = new HashSet<>();
        int rowNumber = 1;
        for (List<String> row : CsvSupport.read(file, HEADER)) {
            rowNumber++;
            requireColumns(row, 2);
            try {
                Student student = new Student(StudentId.parse(row.get(0)), new StudentName(row.get(1)));
                if (!ids.add(student.id())) {
                    throw new DomainException("В students.csv повторяется StudentId в строке " + rowNumber);
                }
                students.add(student);
            } catch (DomainException exception) {
                throw exception;
            } catch (RuntimeException exception) {
                throw new DomainException("Некорректная запись students.csv в строке " + rowNumber, exception);
            }
        }
        return List.copyOf(students);
    }

    @Override
    public synchronized void deleteById(StudentId id) {
        List<List<String>> rows = findAll().stream()
                .filter(student -> !student.id().equals(id))
                .map(student -> List.of(student.id().toString(), student.name().value()))
                .toList();
        CsvSupport.write(file, HEADER, rows);
    }

    private static void requireColumns(List<String> row, int expected) {
        if (row.size() != expected) {
            throw new DomainException("Поврежден students.csv: ожидалось " + expected + " колонок, получено " + row.size());
        }
    }
}
