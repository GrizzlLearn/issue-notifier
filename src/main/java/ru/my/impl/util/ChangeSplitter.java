package ru.my.impl.util;

import ru.my.model.DiffResult;

import java.util.List;

/**
 * Разделяет изменения по суммарной длине старого и нового значений. Изменение на границе порога входит в
 * короткую группу. Так каждое поле попадает ровно в один раздел сообщения, даже если одно значение
 * отсутствует.
 */
public final class ChangeSplitter {

    private ChangeSplitter() {}

    /**
     * Выбирает поля для компактного представления. Значение точно на границе остаётся в этой группе.
     *
     * @param changes список изменений до разделения по длине
     * @param threshold максимальная суммарная длина короткого изменения
     * @return изменения с суммарной длиной не больше порога
     */
    public static List<DiffResult.FieldChange> shortChanges(List<DiffResult.FieldChange> changes, int threshold) {
        return changes.stream().filter(c -> length(c) <= threshold).toList();
    }

    /**
     * Выбирает поля для построчного сравнения. Использует тот же порог, что и компактное
     * представление.
     *
     * @param changes список изменений до разделения по длине
     * @param threshold максимальная суммарная длина короткого изменения
     * @return изменения с суммарной длиной больше порога
     */
    public static List<DiffResult.FieldChange> longChanges(List<DiffResult.FieldChange> changes, int threshold) {
        return changes.stream().filter(c -> length(c) > threshold).toList();
    }

    /**
     * Учитывает обе версии, поскольку форматировщик показывает их в одном сообщении.
     *
     * @param c изменение одного поля с исходным и новым значениями
     * @return сумма длин исходного и нового значений
     */
    private static int length(DiffResult.FieldChange c) {
        return len(c.fromValue()) + len(c.toValue());
    }

    /**
     * Отсутствующее значение занимает ноль позиций при выборе формата.
     *
     * @param s исходная строка
     * @return длина строки в единицах UTF-16 или ноль для {@code null}
     */
    private static int len(String s) {
        return s == null ? 0 : s.length();
    }
}
