package ru.my.impl;

import com.atlassian.jira.entity.property.EntityProperty;
import com.atlassian.jira.entity.property.JsonEntityPropertyManager;
import com.atlassian.jira.issue.comments.Comment;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;

/**
 * Определяет ограничения доступа к комментарию перед выбором получателей.
 * <p>
 * Различаем два вида ограничений:
 * <ul>
 *   <li>внутренний комментарий Service Desk скрыт от заказчика. При раздельной
 *       обработке комментариев JSM получателей задаёт правило для внутренних заметок;</li>
 *   <li>ограничение по группе или роли проекта — сервис проверяет доступ каждого
 *       получателя, текст в уведомление не включается.</li>
 * </ul>
 */
public final class CommentVisibility {

    /**
     * Jira Service Desk записывает признак внутренней заметки в свойство комментария. Ограничения по
     * группе и роли проверяются отдельно.
     */
    private static final String SD_PROPERTY_ENTITY = "CommentProperty";
    private static final String SD_PROPERTY_KEY = "sd.public.comment";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CommentVisibility() {
    }

    /**
     * Проверяет группу и роль по данным самого комментария. Для этой проверки не требуется загружать
     * свойства Service Desk.
     *
     * @param comment комментарий события для проверки доступа
     * @return {@code true}, если чтение ограничено ролью проекта или группой
     */
    public static boolean isRestrictedByLevel(Comment comment) {
        return comment.getGroupLevel() != null || comment.getRoleLevelId() != null;
    }

    /**
     * Читает признак внутренней заметки. Если свойства нет, комментарий считается внешним. Если
     * свойство есть, но значение не читается, прерывает проверку, чтобы не раскрыть внутренний текст.
     *
     * @param commentId id комментария; {@code null} — считаем внешним
     * @param properties хранилище свойств комментариев JSM
     * @return {@code true}, если свойство JSM помечает комментарий как внутренний
     * @throws IllegalStateException если свойство есть, но не содержит корректного логического
     *     признака
     */
    public static boolean isServiceDeskInternal(Long commentId, JsonEntityPropertyManager properties) {
        if (commentId == null) {
            return false;
        }
        EntityProperty property = properties.get(SD_PROPERTY_ENTITY, commentId, SD_PROPERTY_KEY);
        if (property == null) {
            return false;
        }
        try {
            JsonNode value = property.getValue() == null ? null : MAPPER.readTree(property.getValue());
            JsonNode internal = value == null ? null : value.get("internal");
            if (internal == null || !internal.isBoolean()) {
                throw new IllegalStateException("Некорректный признак видимости комментария " + commentId);
            }
            return internal.booleanValue();
        } catch (IOException e) {
            // Ошибка разбора может содержать фрагмент исходного свойства. В журнал пишем только
            // сведения, по которым можно найти проблемный комментарий.
            throw new IllegalStateException("Не удалось прочитать видимость комментария " + commentId);
        }
    }
}
