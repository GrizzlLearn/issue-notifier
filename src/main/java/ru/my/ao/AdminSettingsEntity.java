package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;
import net.java.ao.schema.Unique;

/**
 * Хранит каждую общую настройку в отдельной строке. Для нового параметра достаточно добавить ключ.
 * Структура таблицы при этом остаётся прежней.
 */
@Table("ADMIN_SETTINGS")
public interface AdminSettingsEntity extends Entity {

    /**
     * Определяет параметр, например {@code mattermost.token}. По этому ключу сервис находит строку для
     * чтения или обновления.
     *
     * @return уникальный ключ общей настройки
     */
    @Unique
    @NotNull
    String getSettingKey();
    /**
     * Задаёт уникальный ключ общей настройки.
     *
     * @param settingKey уникальный ключ общей настройки
     */
    @SuppressWarnings("unused") // Active Objects определяет свойство по сигнатуре метода.
    void setSettingKey(String settingKey);

    /**
     * Хранит значение в строковом виде. Тип параметра определяет код, который читает настройку по
     * ключу.
     *
     * @return сохранённое строковое значение
     */
    @StringLength(StringLength.UNLIMITED)
    String getSettingValue();
    /**
     * Задаёт значение общей настройки в строковом виде.
     *
     * @param settingValue значение общей настройки в строковом виде
     */
    void setSettingValue(String settingValue);
}
