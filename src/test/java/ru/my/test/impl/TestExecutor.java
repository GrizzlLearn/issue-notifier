package ru.my.test.impl;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// В Java 17 ExecutorService нельзя закрыть через try с ресурсами напрямую. Тестам нужен способ
// остановить рабочие потоки и при ошибке проверки.
final class TestExecutor extends ThreadPoolExecutor implements AutoCloseable {
    /**
     * Создаёт пул теста с заданным числом потоков. После проверки его нужно закрыть, чтобы задания не
     * переходили в следующий сценарий.
     *
     * @param size число рабочих потоков
     */
    TestExecutor(int size) {
        super(size, size, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    }

    @Override
    public void close() {
        shutdownNow();
    }
}
