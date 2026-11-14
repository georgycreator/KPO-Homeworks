package ru.hse.pos.infrastructure.di;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Небольшой DI-контейнер с singleton-жизненным циклом.
 * Регистрация выполняется в composition root, получение зависимостей — по типу.
 */
public final class ServiceContainer {
    private final Map<Class<?>, Supplier<?>> providers = new HashMap<>();
    private final Map<Class<?>, Object> instances = new HashMap<>();
    private final ThreadLocal<Set<Class<?>>> resolving = ThreadLocal.withInitial(HashSet::new);

    public synchronized <T> void registerSingleton(Class<T> type, Supplier<? extends T> provider) {
        if (type == null || provider == null) throw new IllegalArgumentException("Тип и DI-провайдер обязательны");
        if (providers.containsKey(type) || instances.containsKey(type)) {
            throw new IllegalStateException("Зависимость уже зарегистрирована: " + type.getName());
        }
        providers.put(type, provider);
    }

    public synchronized <T> void registerInstance(Class<T> type, T instance) {
        if (type == null || instance == null) throw new IllegalArgumentException("Тип и экземпляр обязательны");
        if (providers.containsKey(type) || instances.containsKey(type)) {
            throw new IllegalStateException("Зависимость уже зарегистрирована: " + type.getName());
        }
        instances.put(type, type.cast(instance));
    }

    public synchronized <T> T get(Class<T> type) {
        if (type == null) throw new IllegalArgumentException("Тип зависимости не может быть null");
        Object existing = instances.get(type);
        if (existing != null) return type.cast(existing);

        Set<Class<?>> stack = resolving.get();
        if (!stack.add(type)) {
            throw new IllegalStateException("Обнаружена циклическая DI-зависимость: " + stack + " -> " + type.getName());
        }

        try {
            Supplier<?> provider = providers.get(type);
            if (provider == null) {
                throw new IllegalStateException("Зависимость не зарегистрирована: " + type.getName());
            }
            Object created = provider.get();
            if (created == null) {
                throw new IllegalStateException("DI-провайдер вернул null: " + type.getName());
            }
            T instance = type.cast(created);
            instances.put(type, instance);
            return instance;
        } finally {
            stack.remove(type);
            if (stack.isEmpty()) resolving.remove();
        }
    }
}
