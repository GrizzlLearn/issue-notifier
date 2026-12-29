package ru.my.test.impl;

import ru.my.impl.CommentVisibility;

import com.atlassian.jira.entity.property.EntityProperty;
import com.atlassian.jira.entity.property.JsonEntityPropertyManager;
import com.atlassian.jira.issue.comments.Comment;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Проверяет видимость комментариев Service Desk. Отсутствие свойства, явный внешний комментарий и ошибка
 * чтения требуют отдельных сценариев, поскольку от результата зависит доступ к внутренней переписке.
 */
public class CommentVisibilityTest {

    private final JsonEntityPropertyManager properties = mock(JsonEntityPropertyManager.class);

    /**
     * Явно задаёт отсутствие ограничений по группе и роли. Mockito может вернуть нулевой идентификатор
     * роли, и тогда тест проверит закрытый комментарий вместо общедоступного.
     */
    @Test
    public void commentWithoutLevelsIsNotRestricted() {
        Comment comment = mock(Comment.class);
        when(comment.getGroupLevel()).thenReturn(null);
        when(comment.getRoleLevelId()).thenReturn(null);

        assertFalse(CommentVisibility.isRestrictedByLevel(comment));
    }

    @Test
    public void groupLevelRestrictsComment() {
        Comment comment = mock(Comment.class);
        when(comment.getGroupLevel()).thenReturn("jira-developers");
        when(comment.getRoleLevelId()).thenReturn(null);

        assertTrue(CommentVisibility.isRestrictedByLevel(comment));
    }

    @Test
    public void roleLevelRestrictsComment() {
        Comment comment = mock(Comment.class);
        when(comment.getRoleLevelId()).thenReturn(10100L);

        assertTrue(CommentVisibility.isRestrictedByLevel(comment));
    }

    @Test
    public void nullCommentIdIsNotInternalAndDoesNotTouchDatabase() {
        assertFalse(CommentVisibility.isServiceDeskInternal(null, properties));

        verifyNoInteractions(properties);
    }

    @Test
    public void commentWithoutPropertyIsExternal() {
        when(properties.get("CommentProperty", 42L, "sd.public.comment")).thenReturn(null);

        assertFalse(CommentVisibility.isServiceDeskInternal(42L, properties));
        verify(properties).get("CommentProperty", 42L, "sd.public.comment");
    }

    @Test(expected = IllegalStateException.class)
    public void propertyWithoutValueStopsNotification() {
        CommentVisibility.isServiceDeskInternal(42L, propertyValued(null));
    }

    @Test
    public void internalTrueIsInternal() {
        assertTrue(CommentVisibility.isServiceDeskInternal(42L, propertyValued("{\"internal\":true}")));
    }

    @Test
    public void internalTrueWithSpacesIsInternal() {
        assertTrue(CommentVisibility.isServiceDeskInternal(42L, propertyValued("{ \"internal\" : true }")));
    }

    @Test
    public void internalFalseIsExternal() {
        assertFalse(CommentVisibility.isServiceDeskInternal(42L, propertyValued("{\"internal\":false}")));
    }

    /**
     * Подставляет исходные данные свойства JSM для проверки разбора видимости.
     *
     * @param value значение для обработки
     * @return свойство с переданным содержимым
     */
    private static JsonEntityPropertyManager propertyValued(String value) {
        EntityProperty property = mock(EntityProperty.class);
        when(property.getValue()).thenReturn(value);
        JsonEntityPropertyManager properties = mock(JsonEntityPropertyManager.class);
        when(properties.get("CommentProperty", 42L, "sd.public.comment")).thenReturn(property);
        return properties;
    }

    @Test
    public void readsRootBooleanRegardlessOfFormatting() {
        assertTrue(CommentVisibility.isServiceDeskInternal(42L,
                propertyValued("{\n\"internal\":\t\ntrue,\"nested\":{\"internal\":false}}")));
        assertFalse(CommentVisibility.isServiceDeskInternal(42L,
                propertyValued("{\"nested\":{\"internal\":true},\"internal\":false}")));
    }

    @Test
    public void rejectsInvalidVisibilityWithoutLeakingProperty() {
        for (String json : new String[]{"{", "null", "[]", "{}",
                "{\"nested\":{\"internal\":true}}", "{\"internal\":\"true\"}",
                "{\"internal\":null}", "{\"internal\":1}", "private invalid text"}) {
            try {
                CommentVisibility.isServiceDeskInternal(42L, propertyValued(json));
                org.junit.Assert.fail("Expected invalid visibility to stop notification");
            } catch (IllegalStateException expected) {
                assertFalse(expected.getMessage().contains(json));
            }
        }
    }

}
