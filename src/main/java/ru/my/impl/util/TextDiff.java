package ru.my.impl.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Построчный diff двух строк на основе LCS.
 * Статический утилитный класс, не является Spring-бином.
 */
public final class TextDiff {

    private TextDiff() {}

    public static final class Line {
        private final char marker;
        private final String text;

        /**
         * Сохраняет текст отдельно от типа изменения. Канал может заменить текстовый маркер цветом
         * или разметкой.
         *
         * @param marker обозначение добавленной, удалённой или неизменённой строки
         * @param text исходный текст сообщения
         */
        public Line(char marker, String text) { this.marker = marker; this.text = text; }

        /**
         * Определяет, как показать строку рядом с соседними изменениями.
         *
         * @return маркер добавления, удаления или неизменённого текста
         */
        public char marker()   { return marker; }
        /**
         * Отделяет содержимое строки от обозначения операции. Форматировщик сам выбирает разметку
         * канала.
         *
         * @return текст строки без служебного маркера
         */
        public String text()   { return text; }
    }

    /**
     * Предел строк на сторону. LCS требует матрицы {@code m×n}: правка description
     * на пару тысяч строк дала бы десятки мегабайт на одно событие, а в сообщение
     * такой diff всё равно не помещается.
     */
    public static final int MAX_LINES = 400;

    /**
     * Возвращает список строк с маркерами: ' ' — контекст, '+' — добавлено, '-' — удалено.
     * null трактуется как пустая строка.
     * <p>
     * Поле длиннее {@link #MAX_LINES} строк не диффится: обе версии возвращаются
     * целиком как удалённая и добавленная — построчное сравнение такого объёма
     * читателю всё равно ничего не даёт.
     *
     * @param from исходное значение поля или {@code null}, если поле было пустым
     * @param to новое значение поля или {@code null} после очистки
     * @return строки в порядке вывода с признаками добавления, удаления или совпадения
     */
    public static List<Line> diff(String from, String to) {
        String[] a = splitLines(from);
        String[] b = splitLines(to);
        if (a.length > MAX_LINES || b.length > MAX_LINES) {
            return tooBig(a, b);
        }
        int m = a.length, n = b.length;

        // Ячейка хранит длину общей подпоследовательности для оставшихся строк обоих текстов. При
        // восстановлении изменений соседние ячейки помогают выбрать добавление или удаление.
        int[][] lcs = new int[m + 1][n + 1];
        for (int i = m - 1; i >= 0; i--) {
            for (int j = n - 1; j >= 0; j--) {
                lcs[i][j] = a[i].equals(b[j])
                        ? 1 + lcs[i + 1][j + 1]
                        : Math.max(lcs[i + 1][j], lcs[i][j + 1]);
            }
        }

        List<Line> result = new ArrayList<>();
        int i = 0, j = 0;
        while (i < m || j < n) {
            if (i < m && j < n && a[i].equals(b[j])) {
                result.add(new Line(' ', a[i]));
                i++; j++;
            } else if (i < m && (j >= n || lcs[i + 1][j] >= lcs[i][j + 1])) {
                result.add(new Line('-', a[i++]));
            } else {
                result.add(new Line('+', b[j++]));
            }
        }
        return result;
    }

    /**
     * Возвращает обе версии целиком. Этот путь позволяет обойтись без матрицы сравнения для больших
     * текстов.
     *
     * @param a строки исходного текста
     * @param b строки нового текста
     * @return обе версии текста с отметками удаления старых и добавления новых строк
     */
    private static List<Line> tooBig(String[] a, String[] b) {
        List<Line> result = new ArrayList<>(a.length + b.length);
        for (String line : a) {
            result.add(new Line('-', line));
        }
        for (String line : b) {
            result.add(new Line('+', line));
        }
        return result;
    }

    /**
     * Разбивает значение поля перед построчным сравнением. Пустое значение не добавляет строку с
     * вымышленным изменением.
     *
     * @param s исходная строка
     * @return строки в исходном порядке
     */
    private static String[] splitLines(String s) {
        if (s == null || s.isEmpty()) return new String[0];
        return s.split("\n", -1);
    }
}
