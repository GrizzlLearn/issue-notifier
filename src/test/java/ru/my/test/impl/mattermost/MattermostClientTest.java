package ru.my.test.impl.mattermost;

import ru.my.impl.mattermost.MattermostClient;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Проверяет ограничения публикации в Mattermost. Если длинное сообщение пришлось сократить, разметка
 * последнего блока должна остаться корректной.
 */
public class MattermostClientTest {

    /**
     * Если имена совпадают, оба канала остаются доступны по ID.
     * Личные чаты и архивные каналы не должны попадать в справочник.
     *
     * @throws Exception если не удалось обработать ответ со списком каналов
     */
    @Test
    public void duplicateNamesRequireIdAndDirectChannelsAreExcluded() throws Exception {
        var channels = new com.fasterxml.jackson.databind.ObjectMapper().readTree("""
                [{"type":"O","name":"support","id":"a"},{"type":"P","name":"support","id":"b"},
                 {"type":"D","id":"d"},{"type":"O","id":"e","delete_at":10}]
                """);
        assertEquals(java.util.Map.of("a", "a", "b", "b", "support", ""), MattermostClient.indexChannels(channels));
    }

    @Test
    public void extractIdFindsFirstIdField() {
        String json = "{\"id\":\"abc123\",\"name\":\"test\"}";
        assertEquals("abc123", MattermostClient.extractId(json));
    }

    @Test
    public void extractIdHandlesSpacesAroundColon() {
        String json = "{\"id\" : \"xyz789\"}";
        assertEquals("xyz789", MattermostClient.extractId(json));
    }

    @Test(expected = MattermostClient.MattermostException.class)
    public void extractIdThrowsWhenFieldMissing() {
        MattermostClient.extractId("{\"name\":\"test\"}");
    }

    /**
     * Длинная публикация превышает ограничение Mattermost. Проверяем длину именно отправляемого текста
     * после сокращения.
     */
    @Test
    public void trimsMessageToPostLimit() {
        String trimmed = MattermostClient.trimToLimit("x".repeat(MattermostClient.MESSAGE_LIMIT + 500));

        assertTrue(trimmed.length() <= MattermostClient.MESSAGE_LIMIT);
        assertTrue(trimmed.endsWith("…"));
    }

    @Test
    public void shortMessageIsNotTouched() {
        assertEquals("коротко", MattermostClient.trimToLimit("коротко"));
    }

    /**
     * Граница сокращения попадает внутрь блока кода. Оставляем место для закрывающих кавычек, чтобы
     * сохранить разметку сообщения.
     */
    @Test
    public void closesCodeFenceWhenCutInsideIt() {
        String text = "```diff\n" + "+ строка\n".repeat(3000);

        String trimmed = MattermostClient.trimToLimit(text);

        assertTrue(trimmed.endsWith("```"));
    }

    @Test
    public void readsOnlyRootIdAndDecodesEscapes() {
        assertEquals("root", MattermostClient.extractId(
                "{\"nested\":{\"id\":\"wrong\"},\"id\":\n\t\"r\\u006fot\"}"));
    }

    @Test
    public void rejectsInvalidIdsWithoutLeakingResponse() {
        for (String json : new String[]{null, "null", "[]", "{", "{\"id\":null}",
                "{\"id\":123}", "{\"id\":\" \"}", "{\"nested\":{\"id\":\"wrong\"}}"}) {
            try {
                MattermostClient.extractId(json);
                fail("Expected invalid id to be rejected");
            } catch (MattermostClient.MattermostException expected) {
                if (json != null) assertFalse(expected.getMessage().contains(json));
            }
        }
    }

}
