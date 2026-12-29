package ru.my.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Сохраняет значения события для очереди. После перезапуска Jira обработчик сможет продолжить рассылку
 * без исходного объекта события.
 */
public final class QueuedIssueEvent {
    private final Long issueId;
    private final String authorKey;
    private final Long typeId;
    private final boolean hasComment;
    private final Long commentId;
    private final String commentBody;
    private final boolean restrictedByLevel;
    private final DiffResult diff;
    private final List<String> addedMentions;

    /**
     * Сохраняет значения на момент события. Изменения полей и редакция комментария нужны для
     * обработки после завершения транзакции Jira.
     *
     * @param issueId числовой идентификатор задачи Jira
     * @param authorKey ключ инициатора события или {@code null}, если автор неизвестен
     * @param typeId идентификатор типа события Jira
     * @param hasComment признак наличия комментария в событии
     * @param commentId идентификатор комментария или {@code null} для события без комментария
     * @param commentBody полный текст комментария на момент события
     * @param restrictedByLevel было ли ограничение по группе или роли в момент события
     * @param diff изменения полей на момент события
     */
    public QueuedIssueEvent(Long issueId, String authorKey, Long typeId, boolean hasComment, Long commentId, String commentBody, boolean restrictedByLevel, DiffResult diff) {
        this(issueId, authorKey, typeId, hasComment, commentId, commentBody, restrictedByLevel, diff, List.of());
    }

    /**
     * Сохраняет значения на момент события. Изменения полей и редакция комментария нужны для
     * обработки после завершения транзакции Jira.
     *
     * @param issueId числовой идентификатор задачи Jira
     * @param authorKey ключ инициатора события или {@code null}, если автор неизвестен
     * @param typeId идентификатор типа события Jira
     * @param hasComment признак наличия комментария в событии
     * @param commentId идентификатор комментария или {@code null} для события без комментария
     * @param commentBody полный текст комментария на момент события
     * @param restrictedByLevel было ли ограничение по группе или роли в момент события
     * @param diff изменения полей на момент события
     * @param addedMentions логины, впервые упомянутые в этой редакции комментария
     */
    public QueuedIssueEvent(Long issueId, String authorKey, Long typeId, boolean hasComment, Long commentId,
                            String commentBody, boolean restrictedByLevel, DiffResult diff, List<String> addedMentions) {
        this.addedMentions = List.copyOf(addedMentions);
        this.issueId = issueId;
        this.authorKey = authorKey;
        this.typeId = typeId;
        this.hasComment = hasComment;
        this.commentId = commentId;
        this.commentBody = commentBody;
        this.restrictedByLevel = restrictedByLevel;
        this.diff = diff;
    }

    /**
     * Позволяет загрузить задачу после перезапуска обработчика.
     *
     * @return идентификатор задачи на момент события
     */
    public Long issueId() { return issueId; }
    /**
     * Связывает действие с инициатором независимо от его отображаемого имени.
     *
     * @return ключ автора или {@code null} для события без автора
     */
    public String authorKey() { return authorKey; }
    /**
     * Определяет ветвь обработки сохранённого события.
     *
     * @return идентификатор типа события Jira
     */
    public Long typeId() { return typeId; }
    /**
     * Отличает событие комментария от изменения полей без комментария.
     *
     * @return {@code true}, если событие содержит комментарий
     */
    public boolean hasComment() { return hasComment; }
    /**
     * Позволяет проверить доступ к исходному комментарию перед отправкой.
     *
     * @return идентификатор комментария или {@code null} при его отсутствии
     */
    public Long commentId() { return commentId; }
    /**
     * Сохраняет полную версию для сравнения при доставке. Ограничение длины применяется к цитате
     * отдельно.
     *
     * @return исходный текст или {@code null} для события без комментария
     */
    public String commentBody() { return commentBody; }
    /**
     * Сохраняет прежние ограничения, даже если к моменту отправки их сняли.
     *
     * @return {@code true}, если в момент события действовало ограничение группы или роли
     */
    public boolean restrictedByLevel() { return restrictedByLevel; }
    /**
     * Отделяет новых адресатов от пользователей, упомянутых в прежней редакции.
     *
     * @return логины из новых упоминаний
     */
    public List<String> addedMentions() { return addedMentions; }
    /**
     * Передаёт изменения из снимка без повторного чтения истории.
     *
     * @return изменения полей при создании события
     */
    public DiffResult diff() { return diff; }

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * Сохраняет данные, необходимые очереди после перезапуска. В снимок входят исходные значения
     * полей и сведения о комментарии.
     *
     * @return снимок события в формате JSON
     */
    public String encode() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("issueId", issueId);
        data.put("authorKey", authorKey);
        data.put("typeId", typeId);
        data.put("hasComment", hasComment);
        data.put("commentId", commentId);
        data.put("commentBody", commentBody);
        if (!addedMentions.isEmpty()) data.put("addedMentions", addedMentions);
        data.put("restrictedByLevel", restrictedByLevel);
        List<Map<String, Object>> changes = new ArrayList<>();
        for (DiffResult.FieldChange change : diff.getChanges()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("fieldName", change.fieldName());
            row.put("fromValue", change.fromValue());
            row.put("toValue", change.toValue());
            row.put("toId", change.toId());
            row.put("custom", change.isCustom());
            changes.add(row);
        }
        data.put("changes", changes);
        try {
            return JSON.writeValueAsString(data);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось записать событие уведомления", e);
        }
    }

    /**
     * Восстанавливает событие без повторного чтения истории Jira. В старых записях может
     * отсутствовать список новых упоминаний. Используем пустой список, чтобы не принять все
     * упоминания текущей редакции за новые.
     *
     * @param payload снимок события Jira в формате JSON
     * @return событие с исходными изменениями и списком новых упоминаний
     * @throws IllegalArgumentException если снимок события не удалось разобрать
     */
    public static QueuedIssueEvent decode(String payload) {
        try {
            Object parsed = JSON.readValue(payload, Object.class);
            if (!(parsed instanceof Map<?, ?> data) || !(data.get("changes") instanceof List<?> rows)) {
                throw new IllegalArgumentException("Некорректное событие уведомления");
            }
            List<DiffResult.FieldChange> changes = new ArrayList<>();
            for (Object row : rows) {
                if (!(row instanceof Map<?, ?> change)) throw new IllegalArgumentException("Некорректное изменение");
                changes.add(new DiffResult.FieldChange((String) change.get("fieldName"),
                        (String) change.get("fromValue"), (String) change.get("toValue"),
                        (String) change.get("toId"), Boolean.TRUE.equals(change.get("custom"))));
            }
            return new QueuedIssueEvent(number(data.get("issueId")), (String) data.get("authorKey"),
                    number(data.get("typeId")), Boolean.TRUE.equals(data.get("hasComment")),
                    number(data.get("commentId")), (String) data.get("commentBody"),
                    Boolean.TRUE.equals(data.get("restrictedByLevel")), new DiffResult(changes),
                    data.get("addedMentions") instanceof List<?> names
                            ? names.stream().map(String.class::cast).toList() : List.of());
        } catch (IOException e) {
            throw new IllegalArgumentException("Не удалось прочитать событие уведомления", e);
        }
    }

    /**
     * Приводит числовой идентификатор из JSON к единому типу.
     *
     * @param value значение для обработки
     * @return число типа {@link Long} или {@code null} при отсутствии значения
     */
    private static Long number(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }
}
