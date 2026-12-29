package ru.my.model;

import java.util.Arrays;
import java.util.Optional;

/**
 * Определяет доступные области диагностики и их ключи. Классы, для которых нужно изменить уровень
 * записи, выбирает служба журналирования.
 */
public final class LoggingSettings {

    private LoggingSettings() {}

    /**
     * Задаёт имя файла внутри {@code <jira-home>/log/}. Администратор использует тот же путь при поиске
     * записей на каждом узле.
     */
    public static final String LOG_FILE_NAME = "issue-notifier.log";

    /**
     * Объединяет связанные операции под одним переключателем диагностики. Один переключатель может
     * менять уровень записи сразу для нескольких классов.
     */
    public enum Area {

        ALL("logging.verbose", "Все действия плагина"),
        CHANNELS("logging.channels", "Каналы: обращения к Mattermost, Telegram и почте"),
        RECIPIENTS("logging.recipients", "Отбор получателей и делегирование"),
        REST("logging.rest", "Запросы из интерфейса: настройки, контексты, справочники"),
        SCHEDULER("logging.scheduler", "Планировщик: очередь уведомлений и опрос Telegram");

        private final String key;
        private final String label;

        /**
         * Связывает переключатель диагностики с ключом настройки. Изменение подписи не должно
         * затрагивать сохранённое значение.
         *
         * @param key ключ настройки
         * @param label подпись, которую увидит пользователь
         */
        Area(String key, String label) {
            this.key = key;
            this.label = label;
        }

        /**
         * Сохраняет выбор области независимо от её подписи в интерфейсе.
         *
         * @return ключ переключателя диагностики
         */
        public String key() {
            return key;
        }

        /**
         * Показывает область диагностики в настройках администратора.
         *
         * @return подпись переключателя
         */
        public String label() {
            return label;
        }

        /**
         * Ищет область диагностики по ключу настройки. Только ключи известных областей должны влиять на
         * уровни журналирования.
         *
         * @param key ключ настройки
         * @return найденная область или пустой {@link Optional} для неизвестного ключа
         */
        public static Optional<Area> byKey(String key) {
            return Arrays.stream(values()).filter(area -> area.key.equals(key)).findFirst();
        }
    }
}
