package ru.my.api;

import ru.my.model.NotificationChannel;
import ru.my.model.NotificationAction;

/**
 * Управляет общими настройками плагина. Для связанных параметров используйте один снимок, чтобы не
 * смешать значения из разных версий настроек.
 */
public interface AdminSettingsService {

    String DELEGATION_ENABLED_KEY = "features.delegation";

    /**
     * Проверяет общий переключатель перед чтением правил замещения. На новой установке делегирование
     * выключено.
     *
     * @param settings общие настройки плагина
     * @return {@code true}, если администратор разрешил замещение
     */
    static boolean delegationEnabled(AdminSettingsService settings) {
        return Boolean.parseBoolean(settings.get(DELEGATION_ENABLED_KEY, "false"));
    }

    /**
     * Проверяет общий переключатель функции до выбора контекста. Упоминания и действия с
     * комментариями JSM доступны без отдельного переключателя. Для отправки всё равно нужны правила
     * проекта.
     *
     * @param settings общие настройки плагина
     * @param action действие, для которого формируется уведомление
     * @return {@code true}, если функция доступна до проверки контекста проекта
     */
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

    /**
     * Возвращает настройки на момент чтения. Отсутствующие ключи пропускаются, поэтому вызывающий код
     * может отличить их от сохранённых пустых строк.
     *
     * @return пары ключей и значений, присутствующих в хранилище
     */
    java.util.Map<String, String> snapshot();

    /**
     * Читает параметры Mattermost за один раз. Так адрес сервера и токен относятся к одной версии
     * настроек.
     *
     * @return согласованный набор настроек подключения Mattermost
     */
    java.util.Map<String, String> mattermostConfiguration();

    /**
     * Сохраняет все переданные значения в одной транзакции. При ошибке записи ни одна из правок не
     * вступает в силу.
     *
     * @param values новые значения общих настроек по ключам
     */
    void setAll(java.util.Map<String, String> values);

    /**
     * Записывает набор изменений, если все проверяемые ключи сохранили ожидаемые значения. Проверка и
     * запись проходят под одной блокировкой кластера. Изменения ключей вне {@code expected} сами по
     * себе не вызывают конфликт.
     *
     * @param expected значения, на основании которых вызывающий код подготовил правку
     * @param values новые значения для записи
     * @return {@code false} при конфликте, если ни одна правка не применена
     */
    boolean setAllIfUnchanged(java.util.Map<String, String> expected, java.util.Map<String, String> values);


    /**
     * Записывает значение по ключу. Если ключ встречается впервые, сервис создаёт строку.
     *
     * @param key   ключ настройки
     * @param value новое значение
     */
    void set(String key, String value);

    /**
     * Сравнивает значение в базе с ожидаемым и при совпадении записывает новое. Общая блокировка узлов
     * исключает запись между проверкой и обновлением.
     *
     * @param key ключ настройки
     * @param expectedValue значение, прочитанное клиентом; для отсутствующей настройки — пустая
     *     строка
     * @param value новое значение общей настройки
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
