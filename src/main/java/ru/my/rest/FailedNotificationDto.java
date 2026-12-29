package ru.my.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * Передаёт сведения о задании для списка очереди. Для доступного комментария достаточно короткого
 * фрагмента, по которому администратор узнает событие.
 */
public class FailedNotificationDto {
    @JsonProperty
    public int id;
    @JsonProperty
    public Long quarantinedAt;
    @JsonProperty
    public boolean retryableQuarantine;
    public boolean retryPending;
    @JsonProperty
    public Long issueId;
    @JsonProperty
    public String issueKey;
    @JsonProperty
    public String issueUrl;
    @JsonProperty
    public String event;
    @JsonProperty
    public String context;
    @JsonProperty
    public String commentPreview;
    @JsonProperty
    public String error;
    @JsonProperty
    public int attempts;
    @JsonProperty
    public Long lastFailedAt;
    @JsonProperty
    public Long nextAttemptAt;

    public static class Page {
        @JsonProperty
        public final List<FailedNotificationDto> items;
        @JsonProperty
        public final Integer nextBeforeId;

        /**
         * Возвращает записи после проверки прав и отдельную границу продолжения. Страница может
         * оказаться пустой, даже когда в базе есть следующие записи.
         *
         * @param items записи текущей страницы
         * @param nextBeforeId граница следующей страницы или {@code null}, если выдача закончилась
         */
        public Page(List<FailedNotificationDto> items, Integer nextBeforeId) {
            this.items = items;
            this.nextBeforeId = nextBeforeId;
        }
    }
}
