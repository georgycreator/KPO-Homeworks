package ru.hse.pos.domain.model;

import java.util.Objects;

/** Entity: студент имеет устойчивую идентичность StudentId. */
public final class Student {
    private final StudentId id;
    private StudentName name;

    public Student(StudentId id, StudentName name) {
        this.id = Objects.requireNonNull(id, "StudentId не может быть null");
        this.name = Objects.requireNonNull(name, "StudentName не может быть null");
    }

    public static Student create(String name) {
        return new Student(StudentId.create(), new StudentName(name));
    }

    public StudentId id() {
        return id;
    }

    public StudentName name() {
        return name;
    }

    /** Изменение имени проходит через Entity и повторно проверяет Value Object. */
    public void rename(String newName) {
        this.name = new StudentName(newName);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Student student && id.equals(student.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
