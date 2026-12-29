package ru.my.model;

import java.util.List;

/**
 * Описывает действие, доступные параметры шаблона и способ выбора адресатов. Администратор включает
 * действие в контексте проектов через {@link ProjectContext#isEnabled}. Пустой шаблон канала исключает
 * отправку по этому каналу.
 */
public enum NotificationAction {

    MENTION("mention", "Упоминание через @",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "comment"),
            false),

    /**
     * Зависит от списка закрывающих статусов конкретного проекта. Сам по себе переход в статус с
     * названием «Закрыто» не запускает рассылку.
     */
    CLOSED("closed", "Переход в закрывающий статус",
            List.of("issueKey", "issueUrl", "summary", "project", "author", "status"),
            true),

    /**
     * Уведомляет нового исполнителя из истории изменения. Если назначение снято, слушатель не передаёт
     * адресата.
     */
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

    /**
     * Связывает постоянный ключ действия с подписью и допустимыми параметрами. Форма использует эти
     * сведения при проверке шаблона.
     *
     * @param key строковый ключ действия в сохранённых настройках
     * @param title подпись действия в интерфейсе администратора
     * @param placeholders имена допустимых параметров шаблона
     * @param recipientsConfigurable можно ли выбрать источники получателей в контексте
     */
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

    /**
     * Связывает действие с сохранёнными настройками. Переименование ключа, например {@code mention},
     * требует учёта существующих конфигураций.
     *
     * @return постоянный ключ действия в настройках
     */
    public String key() {
        return key;
    }

    /**
     * Предоставляет подпись действия в редакторе. Для сохранения используется отдельный ключ.
     *
     * @return название действия
     */
    public String title() {
        return title;
    }

    /**
     * {@code true} — администратор выбирает получателей полями задачи
     * (см. {@link ru.my.impl.IssueRecipients}); {@code false} — уведомление
     * уходит наблюдателям или явному списку от вызывающего кода.
     *
     * @return {@code true}, если администратор может выбрать источники адресатов
     */
    public boolean isRecipientsConfigurable() {
        return recipientsConfigurable;
    }

    /**
     * {@code true} — в шаблоне действия есть текст комментария, поэтому у него
     * два шаблона на канал: обычный и на случай, когда текст отправлять нельзя.
     *
     * @return {@code true}, если для действия предусмотрен вариант с текстом комментария
     */
    public boolean carriesCommentText() {
        return placeholders.contains("comment");
    }

    /**
     * Объединяет действия для внешних и внутренних комментариев JSM.
     *
     * @return {@code true}, если действие относится к раздельным правилам JSM
     */
    public boolean isJsmComment() {
        return this == EXTERNAL_MENTION || this == INTERNAL_MENTION
                || this == EXTERNAL_COMMENT || this == INTERNAL_COMMENT;
    }

    /**
     * Учитывает общее упоминание и обе разновидности упоминаний JSM.
     *
     * @return {@code true}, если действие адресовано упомянутым пользователям
     */
    public boolean isMention() {
        return this == MENTION || this == EXTERNAL_MENTION || this == INTERNAL_MENTION;
    }

    /**
     * Перечисляет допустимые параметры шаблона без фигурных скобок. Редактор может показать только те
     * значения, которые доступны для данного действия.
     *
     * @return допустимые имена параметров без фигурных скобок
     */
    public List<String> placeholders() {
        return placeholders;
    }

    /**
     * Восстанавливает действие по {@link #key()}. Для неизвестного ключа возвращает {@code null}, чтобы
     * можно было пропустить устаревшую запись.
     *
     * @param key строковый ключ действия в сохранённых настройках
     * @return действие с таким ключом или {@code null} для неизвестного ключа
     */
    public static NotificationAction byKey(String key) {
        for (NotificationAction action : values()) {
            if (action.key.equals(key)) {
                return action;
            }
        }
        return null;
    }
}
