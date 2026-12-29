package ru.my.impl.util;

/**
 * Экранирует текст задач для писем и сообщений Telegram. Оба канала используют
 * HTML-разметку, поэтому текст из Jira не должен создавать новые теги.
 */
public final class HtmlText {
    private HtmlText() {
    }

    /**
     * Заменяет амперсанд первым, чтобы не экранировать повторно ссылки на символы
     * при замене угловых скобок. Кавычки остаются без изменений.
     *
     * @param text исходный текст из Jira или {@code null}
     * @return текст с экранированными символами разметки или пустая строка для {@code null}
     */
    public static String escape(String text) {
        if (text == null) return "";
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
