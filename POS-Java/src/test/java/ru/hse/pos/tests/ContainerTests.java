package ru.hse.pos.tests;

import ru.hse.pos.infrastructure.di.ServiceContainer;
import ru.hse.pos.infrastructure.config.CompositionRoot;
import ru.hse.pos.domain.service.GradeCalculationMode;
import ru.hse.pos.domain.service.GradeCalculationService;

import java.nio.file.Files;
import java.nio.file.Path;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

final class ContainerTests {
    static void run() throws Exception {
        ServiceContainer container = new ServiceContainer();
        container.registerSingleton(Settings.class, Settings::new);
        container.registerSingleton(Service.class, () -> new Service(container.get(Settings.class)));
        Service first = container.get(Service.class);
        Service second = container.get(Service.class);
        TestSupport.check(first == second, "DI-контейнер должен сохранять singleton-зависимости");
        TestSupport.check(first.settings == container.get(Settings.class), "DI-контейнер должен внедрять одну зависимость");

        ServiceContainer missing = new ServiceContainer();
        TestSupport.throwsType(IllegalStateException.class, () -> missing.get(Settings.class),
                "Неизвестная зависимость должна вызывать понятную ошибку");

        ServiceContainer cyclic = new ServiceContainer();
        cyclic.registerSingleton(A.class, () -> new A(cyclic.get(B.class)));
        cyclic.registerSingleton(B.class, () -> new B(cyclic.get(A.class)));
        TestSupport.throwsType(IllegalStateException.class, () -> cyclic.get(A.class),
                "Циклическая зависимость должна обнаруживаться");

        ServiceContainer concurrent = new ServiceContainer();
        AtomicInteger creations = new AtomicInteger();
        concurrent.registerSingleton(Settings.class, () -> {
            creations.incrementAndGet();
            try {
                Thread.sleep(10);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Создание прервано", exception);
            }
            return new Settings();
        });
        try (var pool = Executors.newFixedThreadPool(8)) {
            List<Callable<Settings>> calls = new ArrayList<>();
            for (int i = 0; i < 16; i++) calls.add(() -> concurrent.get(Settings.class));
            var results = pool.invokeAll(calls);
            Settings singleton = results.getFirst().get();
            for (var result : results) {
                TestSupport.check(result.get() == singleton,
                        "Параллельное получение должно возвращать один singleton-экземпляр");
            }
        }
        TestSupport.check(creations.get() == 1,
                "Провайдер singleton-зависимости должен выполняться ровно один раз при конкуренции");

        Path root = Files.createTempDirectory("pos-strategy-composition-test");
        try {
            var defaultContainer = CompositionRoot.createContainer(root.resolve("default"), root.resolve("default-export"));
            TestSupport.check(defaultContainer.get(GradeCalculationService.class).mode() == GradeCalculationMode.WEIGHTED_TOTAL,
                    "CompositionRoot должен выбирать взвешенный итог по умолчанию");
            var alternativeContainer = CompositionRoot.createContainer(root.resolve("alternative"),
                    root.resolve("alternative-export"), GradeCalculationMode.ASSESSED_AVERAGE);
            TestSupport.check(alternativeContainer.get(GradeCalculationService.class).mode()
                            == GradeCalculationMode.ASSESSED_AVERAGE,
                    "CompositionRoot должен подменять официальную Strategy при сборке приложения");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
            }
        }
    }

    private static final class Settings { }
    private static final class Service {
        private final Settings settings;
        private Service(Settings settings) { this.settings = settings; }
    }
    private record A(B b) { }
    private record B(A a) { }
}
