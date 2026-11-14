package ru.hse.pos.infrastructure.config;

import ru.hse.pos.application.facade.PosFacade;
import ru.hse.pos.application.port.GradeReportExportPort;
import ru.hse.pos.application.port.PosUseCases;
import ru.hse.pos.application.service.EvaluationApplicationService;
import ru.hse.pos.application.service.ExportApplicationService;
import ru.hse.pos.application.service.GradeApplicationService;
import ru.hse.pos.application.service.RubricApplicationService;
import ru.hse.pos.application.service.StudentApplicationService;
import ru.hse.pos.domain.model.EvaluationFactory;
import ru.hse.pos.domain.repository.EvaluationRepository;
import ru.hse.pos.domain.repository.RubricRepository;
import ru.hse.pos.domain.repository.StudentRepository;
import ru.hse.pos.domain.service.AssessedAverageStrategy;
import ru.hse.pos.domain.service.GradeCalculationMode;
import ru.hse.pos.domain.service.GradeCalculationService;
import ru.hse.pos.domain.service.GradeCalculationStrategy;
import ru.hse.pos.domain.service.WeightedTotalStrategy;
import ru.hse.pos.infrastructure.di.ServiceContainer;
import ru.hse.pos.infrastructure.export.CsvGradeReportExporter;
import ru.hse.pos.infrastructure.persistence.CsvEvaluationRepository;
import ru.hse.pos.infrastructure.persistence.CsvRubricRepository;
import ru.hse.pos.infrastructure.persistence.CsvStudentRepository;

import java.nio.file.Path;
import java.time.Clock;

/** Composition root: единственное место выбора политик и связывания абстракций с адаптерами. */
public final class CompositionRoot {
    private CompositionRoot() { }

    public static ServiceContainer createContainer(Path dataDirectory, Path exportDirectory) {
        return createContainer(dataDirectory, exportDirectory, GradeCalculationMode.WEIGHTED_TOTAL);
    }

    /** Перегрузка позволяет явно выбрать официальную политику расчета для конкретной сборки приложения. */
    public static ServiceContainer createContainer(Path dataDirectory, Path exportDirectory,
                                                   GradeCalculationMode calculationMode) {
        Clock clock = Clock.systemDefaultZone();
        ServiceContainer container = new ServiceContainer();
        container.registerInstance(Clock.class, clock);
        container.registerInstance(EvaluationFactory.class, new EvaluationFactory());
        container.registerSingleton(GradeCalculationStrategy.class, () -> switch (calculationMode) {
            case WEIGHTED_TOTAL -> new WeightedTotalStrategy();
            case ASSESSED_AVERAGE -> new AssessedAverageStrategy();
        });

        container.registerSingleton(StudentRepository.class, () -> new CsvStudentRepository(dataDirectory));
        container.registerSingleton(RubricRepository.class, () -> new CsvRubricRepository(dataDirectory));
        container.registerSingleton(EvaluationRepository.class, () -> new CsvEvaluationRepository(
                dataDirectory, container.get(RubricRepository.class), container.get(EvaluationFactory.class)));
        container.registerSingleton(GradeReportExportPort.class,
                () -> new CsvGradeReportExporter(exportDirectory, container.get(Clock.class)));

        container.registerSingleton(GradeCalculationService.class, () -> new GradeCalculationService(
                container.get(GradeCalculationStrategy.class)));
        container.registerSingleton(StudentApplicationService.class, () -> new StudentApplicationService(
                container.get(StudentRepository.class), container.get(EvaluationRepository.class)));
        container.registerSingleton(RubricApplicationService.class, () -> new RubricApplicationService(
                container.get(RubricRepository.class), container.get(EvaluationRepository.class)));
        container.registerSingleton(EvaluationApplicationService.class, () -> new EvaluationApplicationService(
                container.get(EvaluationRepository.class), container.get(StudentRepository.class),
                container.get(RubricRepository.class), container.get(EvaluationFactory.class), container.get(Clock.class)));
        container.registerSingleton(GradeApplicationService.class, () -> new GradeApplicationService(
                container.get(StudentRepository.class), container.get(EvaluationRepository.class),
                container.get(RubricApplicationService.class), container.get(GradeCalculationService.class)));
        container.registerSingleton(ExportApplicationService.class, () -> new ExportApplicationService(
                container.get(GradeApplicationService.class), container.get(GradeReportExportPort.class)));
        container.registerSingleton(PosFacade.class, () -> new PosFacade(
                container.get(StudentApplicationService.class), container.get(RubricApplicationService.class),
                container.get(EvaluationApplicationService.class), container.get(GradeApplicationService.class),
                container.get(ExportApplicationService.class)));
        container.registerSingleton(PosUseCases.class, () -> container.get(PosFacade.class));
        return container;
    }
}
