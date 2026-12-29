package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;
import net.java.ao.schema.Unique;

/**
 * Хранит личные настройки доставки. Уникальный ключ пользователя защищает от дублирования записей при
 * одновременном сохранении с разных узлов Jira.
 */
@Table("USER_NOTIF_SETTINGS")
public interface UserNotificationSettingsEntity extends Entity {

    /**
     * Связывает настройки с {@code ApplicationUser.getKey()}. Изменение отображаемого имени не меняет
     * эту связь.
     *
     * @return постоянный ключ пользователя Jira
     */
    @Unique
    @NotNull
    String getUserKey();
    /**
     * Задаёт постоянный ключ владельца личных настроек.
     *
     * @param userKey постоянный ключ владельца личных настроек
     */
    @SuppressWarnings("unused") // Active Objects определяет свойство по сигнатуре метода.
    void setUserKey(String userKey);

    /**
     * Управляет дополнительными каналами пользователя. Обязательный канал администратор задаёт отдельно
     * для всей установки.
     *
     * @return {@code true}, если пользователь включил дополнительные каналы
     */
    boolean isEnabled();
    /**
     * Задаёт признак включения дополнительных каналов пользователя.
     *
     * @param enabled признак включения дополнительных каналов пользователя
     */
    void setEnabled(boolean enabled);

    /**
     * Ограничивает уведомления об изменениях полей списком проектов, например {@code PROJ,TEST}.
     * Значение {@code *} включает все проекты.
     *
     * @return ключи через запятую или {@code *} для всех проектов
     */
    @StringLength(StringLength.UNLIMITED)
    String getProjectsRaw();
    /**
     * Задаёт ключи проектов через запятую или {@code *} для всех проектов. Значение {@code *}
     * распространяет настройку и на будущие проекты.
     *
     * @param projectsRaw ключи проектов через запятую или {@code *} для всех проектов
     */
    void setProjectsRaw(String projectsRaw);

    /**
     * Хранит имена констант {@link ru.my.model.NotificationChannel} через запятую. Например, {@code
     * MATTERMOST,EMAIL} задаёт два способа доставки.
     *
     * @return имена каналов через запятую
     */
    String getChannelsRaw();
    /**
     * Задаёт имена каналов через запятую.
     *
     * @param channelsRaw имена каналов через запятую
     */
    void setChannelsRaw(String channelsRaw);

    /**
     * Указывает личный чат для отправки через Telegram. Если пользователь ещё не указал идентификатор,
     * поле может содержать {@code null}.
     *
     * @return номер чата Telegram или {@code null} при отсутствии привязки
     */
    String getTelegramChatId();
    /**
     * Задаёт идентификатор личного чата с ботом Telegram.
     *
     * @param telegramChatId идентификатор личного чата с ботом Telegram
     */
    void setTelegramChatId(String telegramChatId);

    /**
     * {@code true} — не показывать текст комментария в уведомлениях.
     * <p>
     * Флаг инвертирован намеренно: Active Objects добавляет новую колонку
     * со значением {@code false}, поэтому у всех существующих пользователей
     * текст продолжит отправляться, как и до появления настройки.
     *
     * @return {@code true}, если пользователь выбрал сообщения без текста комментария
     */
    boolean isCommentTextHidden();
    /**
     * Задаёт признак скрытия текста комментария по выбору пользователя.
     *
     * @param commentTextHidden признак скрытия текста комментария по выбору пользователя
     */
    void setCommentTextHidden(boolean commentTextHidden);
}
