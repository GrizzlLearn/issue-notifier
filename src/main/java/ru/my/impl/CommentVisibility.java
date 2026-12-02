package ru.my.impl;

import com.atlassian.jira.entity.property.EntityProperty;
import com.atlassian.jira.entity.property.JsonEntityPropertyManager;
import com.atlassian.jira.issue.comments.Comment;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Кому можно рассказать о комментарии.
 * <p>
 * Различаем два вида ограничений:
 * <ul>
 *   <li>внутренний комментарий Service Desk — заказчик его не видит, поэтому
 *       уведомление уходит только исполнителю;</li>
 *   <li>ограничение по группе или роли проекта — сервис проверяет доступ каждого
 *       получателя, текст в уведомление не включается.</li>
 * </ul>
 */
public final class CommentVisibility {

    /** Свойство комментария, которым Jira Service Desk помечает внутренние комментарии. */
    private static final String SD_PROPERTY_ENTITY = "CommentProperty";
    private static final String SD_PROPERTY_KEY = "sd.public.comment";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private CommentVisibility() {
    }

    /** Ограничен ли комментарий группой или ролью проекта — читается без обращения к БД. */
    public static boolean isRestrictedByLevel(Comment comment) {
        return comment.getGroupLevel() != null || comment.getRoleLevelId() != null;
    }

    /**
     * Внутренний ли комментарий Service Desk. Комментарий без свойства считается
     * внешним: так его показывает и сама Jira.
     * <p>
     * @param commentId id комментария; {@code null} — считаем внешним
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
        } catch (JacksonException e) {
            // Тело свойства и ошибка парсера не должны попасть в лог вместе с данными.
            throw new IllegalStateException("Не удалось прочитать видимость комментария " + commentId);
        }
    }
}
