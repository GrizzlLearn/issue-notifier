package ru.my.model;

import java.util.List;

/**
 * Результат разбора изменений в задаче Jira: список изменённых полей с их
 * старыми и новыми значениями. Не зависит от канала доставки — форматирование
 * под конкретный канал делает {@code MessageFormatter}.
 */
public class DiffResult {

    private final List<FieldChange> changes;

    /**
     * @param changes список изменённых полей; копируется, исходный список не изменяется
     */
    public DiffResult(List<FieldChange> changes) {
        this.changes = List.copyOf(changes);
    }

    /**
     * Возвращает снимок изменений полей. Конструктор копирует список, поэтому последующие изменения
     * исходной коллекции на него не влияют.
     *
     * @return неизменяемый список изменений полей
     */
    public List<FieldChange> getChanges() {
        return changes;
    }

    /**
     * Проверяет, остались ли изменения для сообщения. Пустой результат позволяет завершить рассылку до
     * поиска наблюдателей.
     *
     * @return {@code true}, если список изменений пуст
     */
    public boolean isEmpty() {
        return changes.isEmpty();
    }

    /**
     * Описывает одно изменение поля. Пустое исходное значение представлено как {@code null} в {@code
     * fromValue}, очистка поля — как {@code null} в {@code toValue}. Тип поля помогает различать
     * одноимённые системные и пользовательские поля.
     */
    public static final class FieldChange {
        private final String fieldName;
        private final String fromValue;
        private final String toValue;
        private final String toId;
        private final boolean custom;

        /**
         * Сохраняет обе версии поля из истории Jira. Отсутствие значения до изменения отличает первое
         * заполнение от очистки поля.
         *
         * @param fieldName имя поля в истории изменений Jira
         * @param fromValue текст до изменения или {@code null} для пустого поля
         * @param toValue текст после изменения или {@code null} при очистке
         */
        public FieldChange(String fieldName, String fromValue, String toValue) {
            this(fieldName, fromValue, toValue, null);
        }

        /**
         * Сохраняет обе версии поля из истории Jira. Отсутствие значения до изменения отличает первое
         * заполнение от очистки поля.
         *
         * @param fieldName имя поля в истории изменений Jira
         * @param fromValue текст до изменения или {@code null} для пустого поля
         * @param toValue текст после изменения или {@code null} при очистке
         * @param toId идентификатор нового значения из истории Jira
         */
        public FieldChange(String fieldName, String fromValue, String toValue, String toId) {
            this(fieldName, fromValue, toValue, toId, false);
        }

        /**
         * Сохраняет обе версии поля из истории Jira. Отсутствие значения до изменения отличает первое
         * заполнение от очистки поля.
         *
         * @param fieldName имя поля в истории изменений Jira
         * @param fromValue текст до изменения или {@code null} для пустого поля
         * @param toValue текст после изменения или {@code null} при очистке
         * @param toId идентификатор нового значения из истории Jira
         * @param custom признак пользовательского поля в истории Jira
         */
        public FieldChange(String fieldName, String fromValue, String toValue, String toId, boolean custom) {
            this.fieldName = fieldName;
            this.fromValue = fromValue;
            this.toValue = toValue;
            this.toId = toId;
            this.custom = custom;
        }

        /**
         * Предоставляет название поля из истории события для подписи изменения.
         *
         * @return имя изменённого поля
         */
        public String fieldName()  { return fieldName; }
        /**
         * Показывает состояние поля до изменения.
         *
         * @return исходный текст или {@code null} при первом заполнении
         */
        public String fromValue()  { return fromValue; }
        /**
         * Показывает состояние поля после изменения.
         *
         * @return новый текст или {@code null} при очистке
         */
        public String toValue()    { return toValue; }

        /**
         * Возвращает идентификатор нового значения из истории Jira. При очистке поля идентификатор
         * отсутствует, поэтому метод может вернуть {@code null}.
         *
         * @return идентификатор нового значения или {@code null}, если идентификатор отсутствует
         */
        public String toId()       { return toId; }

        /**
         * Определяет тип поля по признаку {@code fieldtype=custom} из истории. Фильтр {@link
         * WatchedFields} использует этот признак, поскольку имя поля может совпасть с системным.
         *
         * @return {@code true}, если Jira пометила поле как пользовательское
         */
        public boolean isCustom()  { return custom; }
    }
}
