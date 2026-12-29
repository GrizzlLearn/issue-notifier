package ru.my.impl;

import com.fasterxml.jackson.annotation.JsonProperty;
import javax.inject.Named;
import java.util.UUID;

/**
 * Учитывает приём событий на текущем узле. Счётчики остаются доступны даже при отказе Active Objects,
 * когда очередь не может сохранить событие.
 */
@Named
public class EventIntakeDiagnostics {
    private final long startedAt = System.currentTimeMillis();
    private final String instanceId = UUID.randomUUID().toString();
    private long failures;
    private Long lastFailedAt;
    private String lastError;

    /**
     * Увеличивает локальный счётчик ошибок приёма. Запоминает время и тип последней ошибки без её
     * исходного сообщения.
     *
     * @param failure ошибка, которую нужно учесть при обработке
     */
    public synchronized void recordFailure(Exception failure) {
        if (failures < Long.MAX_VALUE) failures++;
        lastFailedAt = System.currentTimeMillis();
        // Текст исключения может содержать SQL, секреты или описание задачи. В диагностике оставляем
        // только безопасные сведения о сбое.
        lastError = "Ошибка приёма события (" + failure.getClass().getSimpleName() + ")";
    }

    /**
     * Читает счётчик и последнюю ошибку под одной блокировкой. Оба значения относятся к одному
     * моменту.
     *
     * @return состояние приёма событий на этом узле
     */
    public synchronized Snapshot snapshot() {
        return new Snapshot(instanceId, startedAt, failures, lastFailedAt, lastError);
    }

    public static final class Snapshot {
        @JsonProperty public final String instanceId;
        @JsonProperty public final long startedAt;
        @JsonProperty public final long failures;
        @JsonProperty public final Long lastFailedAt;
        @JsonProperty public final String lastError;

        /**
         * Фиксирует показатели одного экземпляра плагина. По идентификатору и времени старта можно
         * отличить сброс счётчика от смены узла.
         *
         * @param instanceId идентификатор текущего экземпляра плагина
         * @param startedAt время запуска экземпляра в миллисекундах с начала эпохи Unix
         * @param failures число ошибок приёма за время работы экземпляра
         * @param lastFailedAt время последней ошибки в миллисекундах или {@code null}, если ошибок не
         *     было
         * @param lastError безопасное описание последней ошибки
         */
        private Snapshot(String instanceId, long startedAt, long failures, Long lastFailedAt, String lastError) {
            this.instanceId = instanceId;
            this.startedAt = startedAt;
            this.failures = failures;
            this.lastFailedAt = lastFailedAt;
            this.lastError = lastError;
        }
    }
}
