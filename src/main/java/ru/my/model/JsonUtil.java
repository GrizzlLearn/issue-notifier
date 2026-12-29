package ru.my.model;

/**
 * Утилита для ручной сериализации строк в JSON без внешних зависимостей.
 * Экранирует все управляющие символы U+0000–U+001F согласно RFC 8259,
 * а также одиночные суррогаты (невалидный UTF-16).
 * Символы вне BMP (emoji, U+10000+) передаются как есть — они корректны в UTF-8.
 */
public final class JsonUtil {

    private JsonUtil() {}

    /**
     * Экранирует содержимое строки и добавляет кавычки. Отсутствующее значение записывается отдельным
     * литералом JSON.
     *
     * @param s исходная строка
     * @return строка JSON с кавычками либо литерал {@code null}
     */
    public static String jsonString(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2).append('"');
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp > 0xFFFF) {
                // Корректная пара суррогатов кодирует один символ за пределами BMP. Сохраняем оба
                // элемента, чтобы не повредить символ при передаче в UTF-8.
                sb.appendCodePoint(cp);
            } else {
                char c = (char) cp;
                switch (c) {
                    case '"'  -> sb.append("\\\"");
                    case '\\' -> sb.append("\\\\");
                    case '\n' -> sb.append("\\n");
                    case '\r' -> sb.append("\\r");
                    case '\t' -> sb.append("\\t");
                    default   -> {
                        if (c < 0x20 || Character.isSurrogate(c)) {
                            // Управляющие символы и непарные суррогаты нельзя безопасно вставить в
                            // строку напрямую. Записываем их в форме escape-последовательности Unicode.
                            sb.append(String.format("\\u%04x", (int) c));
                        } else {
                            sb.append(c);
                        }
                    }
                }
            }
        }
        return sb.append('"').toString();
    }
}
