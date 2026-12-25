package ru.my.api;

import ru.my.model.NotificationChannel;
import ru.my.model.NotificationAction;

/**
 * Сервис глобальных настроек плагина.
 * Данные хранятся в Active Objects ({@code ADMIN_SETTINGS}) в формате key-value.
 * Изменение настроек доступно только администратору Jira через REST API.
 */
public interface AdminSettingsService {

    String DELEGATION_ENABLED_KEY = "features.delegation";

    static boolean delegationEnabled(AdminSettingsService settings) {
        return Boolean.parseBoolean(settings.get(DELEGATION_ENABLED_KEY, "false"));
    }

    static boolean actionEnabled(AdminSettingsService settings, NotificationAction action) {
        return action.isJsmComment() || action == NotificationAction.MENTION
                || Boolean.parseBoolean(settings.get("features." + action.key(), "false"));
    }

    /**
     * Возвращает значение настройки по ключу.
     *
     * @param key          ключ настройки, например {@code "mattermost.token"}
     * @param defaultValue значение по умолчанию, если ключ не найден
     * @return сохранённое значение или {@code defaultValue}
     */
    String get(String key, String defaultValue);

    /** Согласованный снимок сохранённых значений; отсутствующие ключи не включаются. */
    java.util.Map<String, String> snapshot();

    /** Единый снимок параметров отправки Mattermost без настроек остальных каналов. */
    java.util.Map<String, String> mattermostConfiguration();

    /** Атомарно сохраняет набор настроек. */
    void setAll(java.util.Map<String, String> values);

    boolean setAllIfUnchanged(java.util.Map<String, String> expected, java.util.Map<String, String> values);


    /**
     * Сохраняет значение настройки (upsert: создаёт или обновляет).
     *
     * @param key   ключ настройки
     * @param value новое значение
     */
    void set(String key, String value);

    /**
     * Сохраняет настройку, только если текущее значение в БД равно ожидаемому.
     * Проверка и запись защищены общей для нод блокировкой; кеш для проверки не используется.
     *
     * @param expectedValue значение, прочитанное клиентом; для отсутствующей настройки — пустая строка
     * @return false при конфликте, без изменения настройки
     */
    boolean compareAndSet(String key, String expectedValue, String value);

    /**
     * Проверяет, включён ли канал уведомлений в глобальных настройках.
     * Ключ в хранилище: {@code channel.name().toLowerCase() + ".enabled"}.
     *
     * @param channel канал уведомлений
     * @return {@code true} если канал включён администратором
     */
    boolean isChannelEnabled(NotificationChannel channel);
}
