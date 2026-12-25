package ru.my.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/** Задание очереди с коротким фрагментом доступного комментария. */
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

        public Page(List<FailedNotificationDto> items, Integer nextBeforeId) {
            this.items = items;
            this.nextBeforeId = nextBeforeId;
        }
    }
}
