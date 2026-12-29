package ru.my.test.impl;

import ru.my.impl.EventIntakeDiagnostics;

import org.junit.Test;
import static org.junit.Assert.*;

/**
 * Проверяет границы локальной диагностики. После создания нового экземпляра счётчики начинаются с
 * нуля, а произвольный текст исключений не попадает в ответ.
 */
public class EventIntakeDiagnosticsTest {
    @Test
    public void countsFailuresWithoutExceptionMessagesAndResetsWithNewInstance() {
        EventIntakeDiagnostics diagnostics = new EventIntakeDiagnostics();
        EventIntakeDiagnostics.Snapshot initial = diagnostics.snapshot();
        assertEquals(0, initial.failures);
        assertNull(initial.lastFailedAt);
        diagnostics.recordFailure(new IllegalStateException("secret body token"));
        diagnostics.recordFailure(new IllegalArgumentException("secret"));
        var result = diagnostics.snapshot();
        assertEquals(2, result.failures);
        assertTrue(result.lastFailedAt >= initial.startedAt);
        assertEquals("Ошибка приёма события (IllegalArgumentException)", result.lastError);
        assertEquals(0, initial.failures);
        var restarted = new EventIntakeDiagnostics().snapshot();
        assertEquals(0, restarted.failures);
        assertNotEquals(result.instanceId, restarted.instanceId);
    }
}
