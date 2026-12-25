package ru.my.model;

import java.util.List;

/**
 * Действие в задаче, на которое плагин шлёт уведомление по шаблону из настроек.
 * <p>
 * Текст задаёт администратор на вкладке «Действия» — ключ
 * {@code action.<key>.template.<channel>}. Включается действие не здесь,
 * а в контексте проектов ({@link ProjectContext#isEnabled}).
 * Встроенных текстов нет — пустой шаблон означает, что по этому каналу
 * уведомление не отправляется. Шаблоны поддерживаются для Mattermost,
 * Telegram и email.
 */
public enum NotificationAction {

    MENTION("mention", "Упоминание через @",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "comment"),
            false),

    /** Работает в проектах, для которых в контексте выбраны закрывающие статусы. */
    CLOSED("closed", "Переход в закрывающий статус",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "status"),
            true),

    /** Получатель — тот, кого назначили; список приходит от слушателя событий. */
    ASSIGNED("assigned", "Назначение исполнителем",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "assignee"),
            false),

    COMMENT_ADDED("commentAdded", "Новый комментарий",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "comment"),
            true),

    EXTERNAL_MENTION("externalMention", "Упоминание во внешнем комментарии",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "comment"), false),
    INTERNAL_MENTION("internalMention", "Упоминание во внутреннем комментарии",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "comment"), false),
    EXTERNAL_COMMENT("externalComment", "Новый внешний комментарий",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "comment"), true),
    INTERNAL_COMMENT("internalComment", "Новый внутренний комментарий",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "comment"), true),

    DAILY_REMINDER("dailyReminder", "Ежедневное напоминание исполнителям",
            List.of("assignee", "list_of_tasks"), false),

    MONTHLY_SUMMARY("monthlySummary", "Ежемесячная сводка по задачам",
            List.of("user", "list_of_tasks"), false);

    private final String key;
    private final String title;
    private final List<String> placeholders;
    private final boolean recipientsConfigurable;

    NotificationAction(String key, String title, List<String> placeholders,
                       boolean recipientsConfigurable) {
        this.key = key;
        this.title = title;
        var fields = new java.util.ArrayList<>(placeholders);
        if (fields.contains("issueUrl")) fields.addAll(List.of("portalUrl", "reporter"));
        fields.add("recipient");
        for (String role : List.of("author", "assignee", "reporter", "recipient")) {
            if (fields.contains(role)) {
                fields.addAll(List.of(role + ".displayName", role + ".email", role + ".username"));
            }
        }
        this.placeholders = List.copyOf(fields);
        this.recipientsConfigurable = recipientsConfigurable;
    }

    /** Идентификатор действия в ключах настроек, например {@code "mention"}. */
    public String key() {
        return key;
    }

    /** Человекочитаемое название для админ-страницы. */
    public String title() {
        return title;
    }

    /**
     * {@code true} — администратор выбирает получателей полями задачи
     * (см. {@link ru.my.impl.IssueRecipients}); {@code false} — уведомление
     * уходит наблюдателям или явному списку от вызывающего кода.
     */
    public boolean isRecipientsConfigurable() {
        return recipientsConfigurable;
    }

    /**
     * {@code true} — в шаблоне действия есть текст комментария, поэтому у него
     * два шаблона на канал: обычный и на случай, когда текст отправлять нельзя.
     */
    public boolean carriesCommentText() {
        return placeholders.contains("comment");
    }

    public boolean isJsmComment() {
        return this == EXTERNAL_MENTION || this == INTERNAL_MENTION
                || this == EXTERNAL_COMMENT || this == INTERNAL_COMMENT;
    }

    public boolean isMention() {
        return this == MENTION || this == EXTERNAL_MENTION || this == INTERNAL_MENTION;
    }

    /** Плейсхолдеры, допустимые в шаблоне этого действия (без фигурных скобок). */
    public List<String> placeholders() {
        return placeholders;
    }

    /** Находит действие по {@link #key()}; {@code null} — неизвестный ключ. */
    public static NotificationAction byKey(String key) {
        for (NotificationAction action : values()) {
            if (action.key.equals(key)) {
                return action;
            }
        }
        return null;
    }
}
