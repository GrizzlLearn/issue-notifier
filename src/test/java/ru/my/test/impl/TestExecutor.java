package ru.my.test.impl;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

// В Java 17 ExecutorService ещё не реализует AutoCloseable.
final class TestExecutor extends ThreadPoolExecutor implements AutoCloseable {
    TestExecutor(int size) {
        super(size, size, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    }

    @Override
    public void close() {
        shutdownNow();
    }
}
