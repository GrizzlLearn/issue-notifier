package ru.my.impl.util;

/**
 * Сокращает текст для каналов доставки. Длина строки Java измеряется в единицах UTF-16, поэтому один
 * видимый символ может занимать две позиции.
 */
public final class TextLimit {

    private TextLimit() {
    }

    /**
     * Ограничивает длину строки, сохраняя суррогатную пару целиком. Если граница проходит внутри пары,
     * исключает обе её части, чтобы получатель не увидел символ замены.
     *
     * @param text исходный текст сообщения
     * @param limit предельная длина текста в единицах UTF-16
     * @return исходная строка, если она короче предела; иначе обрезанная — она может быть на один
     *     символ короче {@code limit}
     */
    public static String cut(String text, int limit) {
        if (text == null || text.length() <= limit) {
            return text;
        }
        int end = limit;
        if (Character.isHighSurrogate(text.charAt(end - 1))) {
            end--;
        }
        return text.substring(0, end);
    }
}
