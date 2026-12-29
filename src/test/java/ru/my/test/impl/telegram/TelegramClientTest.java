package ru.my.test.impl.telegram;

import ru.my.impl.telegram.TelegramClient;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Проверяет сокращение HTML с учётом границ тегов. Даже сообщение допустимой длины Telegram может
 * отклонить, если в конце остался незакрытый тег.
 */
public class TelegramClientTest {

    @Test
    public void keepsShortMessageAsIs() {
        String html = "<b>PROJ-1</b> — привет";
        assertSame(html, TelegramClient.trimToLimit(html));
    }

    @Test
    public void trimsToLimit() {
        String html = "x".repeat(TelegramClient.MESSAGE_LIMIT * 2);
        assertTrue(TelegramClient.trimToLimit(html).length() <= TelegramClient.MESSAGE_LIMIT);
    }

    /**
     * Длинное сравнение может закончиться внутри {@code <pre>}. После сокращения все теги должны
     * закрыться, иначе Bot API отклонит сообщение.
     */
    @Test
    public void closesTagsLeftOpenByTrimming() {
        String html = "<b>PROJ-1</b>\n<pre>" + "строка\n".repeat(TelegramClient.MESSAGE_LIMIT);

        String trimmed = TelegramClient.trimToLimit(html);

        assertTrue(trimmed.endsWith("</pre>"));
        assertEquals(countOf(trimmed, "<pre>"), countOf(trimmed, "</pre>"));
    }

    /**
     * Проверяем границу внутри самого тега. Незавершённый фрагмент вроде {@code <b} нужно убрать
     * целиком.
     */
    @Test
    public void dropsDanglingTag() {
        String html = "y".repeat(TelegramClient.MESSAGE_LIMIT - 3) + "<b>текст</b>";

        String trimmed = TelegramClient.trimToLimit(html);

        assertFalse(trimmed.contains("<b"));
    }

    /**
     * URL Bot API содержит секрет. Проверяем текст исключения, поскольку он может попасть в диагностику
     * очереди.
     */
    @Test
    public void masksTokenInErrorText() {
        String token = "123456:AAH-secret";
        String message = "failed to connect to https://api.telegram.org/bot" + token + "/getUpdates";

        String masked = TelegramClient.mask(message, token);

        assertFalse(masked.contains(token));
        assertTrue(masked.contains("***"));
    }

    /**
     * Подсчитывает вхождения фрагмента для проверки числа открывающих и закрывающих тегов.
     *
     * @param haystack текст, в котором подсчитываются совпадения
     * @param needle искомая последовательность символов
     * @return число найденных совпадений
     */
    private static int countOf(String haystack, String needle) {
        int count = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) {
            count++;
        }
        return count;
    }

    /**
     * Пробел в токене приводит к ошибке создания URI. Проверяем, что исходный адрес с секретом не
     * появляется в сообщении об ошибке.
     */
    @Test
    public void rejectsTokenWithWhitespaceWithoutLeakingIt() {
        ru.my.api.AdminSettingsService settings = org.mockito.Mockito.mock(ru.my.api.AdminSettingsService.class);
        String token = "123456:AAH secret";
        org.mockito.Mockito.when(settings.get(ru.my.model.ChannelKeys.TELEGRAM_BOT_TOKEN, ""))
                .thenReturn(token);
        TelegramClient client = new TelegramClient(settings);

        try {
            client.sendMessage("42", "текст");
            org.junit.Assert.fail("ожидали отказ из-за недопустимого токена");
        } catch (TelegramClient.TelegramException expected) {
            org.junit.Assert.assertFalse(expected.getMessage().contains("secret"));
        }
    }

    @Test
    public void validatesResponseEnvelopeWithoutLeakingBody() {
        assertTrue(TelegramClient.parseResponse("{\"result\":[],\"ok\":true}").path("result").isArray());
        for (String json : new String[]{null, "null", "[]", "{", "{}", "{\"ok\":\"true\"}",
                "{\"ok\":null}", "{\"ok\":1}", "{\"ok\":false,\"description\":\"secret-token\"}"}) {
            try {
                TelegramClient.parseResponse(json);
                fail("Expected invalid response to be rejected");
            } catch (TelegramClient.TelegramException expected) {
                assertFalse(expected.getMessage().contains("secret-token"));
                assertNull(expected.getCause());
            }
        }
    }

    @Test
    public void dropsEntitiesSplitAtEveryPosition() {
        for (String entity : new String[]{"&amp;", "&lt;", "&#123;", "&#x1F600;"}) {
            for (int split = 1; split < entity.length(); split++) {
                String prefix = "x".repeat(TelegramClient.MESSAGE_LIMIT - 2 - split);
                assertEquals(prefix + "\n…", TelegramClient.trimToLimit(prefix + entity + "z".repeat(20)));
            }
        }
    }

}
