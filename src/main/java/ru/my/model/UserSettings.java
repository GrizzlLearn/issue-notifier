package ru.my.model;

import java.util.List;

/**
 * Хранит личный выбор пользователя на момент чтения. При создании через {@link Builder} копирует списки
 * проектов и каналов, поэтому последующие изменения исходных списков не влияют на настройки.
 */
public class UserSettings {

    private final boolean enabled;
    private final List<String> projects;
    private final List<NotificationChannel> channels;
    private final String telegramChatId;
    private final boolean commentTextHidden;

    /**
     * Фиксирует личный выбор пользователя. Списки копируются, чтобы последующие изменения исходных
     * коллекций не меняли профиль.
     *
     * @param builder исходные параметры профиля, включая списки каналов и проектов
     */
    private UserSettings(Builder builder) {
        this.enabled = builder.enabled;
        this.projects = List.copyOf(builder.projects);
        this.channels = List.copyOf(builder.channels);
        this.telegramChatId = builder.telegramChatId;
        this.commentTextHidden = builder.commentTextHidden;
    }

    /**
     * Возвращает начальные личные настройки. Обязательный канал определяется отдельно, поэтому его смена
     * не требует обновлять профили пользователей.
     *
     * @return личные настройки до первого сохранения
     */
    public static UserSettings defaultSettings() {
        return builder().build();
    }

    /**
     * Создаёт {@link Builder} с начальными значениями. Вызывающий код может задать только известные
     * параметры профиля.
     *
     * @return новый {@link Builder} с начальными значениями
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Указывает, разрешил ли пользователь дополнительные каналы. Отключение этой настройки не отменяет
     * обязательную доставку.
     *
     * @return {@code true}, если пользователь включил дополнительные каналы
     */
    public boolean isEnabled() {
        return enabled;
    }

    /**
     * Ключи проектов, по которым пользователь хочет получать уведомления.
     * Специальное значение {@code "*"} означает все проекты.
     *
     * @return ключи проектов или {@code *} в списке для наблюдения за всеми проектами
     */
    public List<String> getProjects() {
        return projects;
    }

    /**
     * Возвращает личный список каналов. При отправке сервис дополнительно проверяет, какие каналы
     * доступны для всей установки.
     *
     * @return неизменяемый список выбранных каналов
     */
    public List<NotificationChannel> getChannels() {
        return channels;
    }

    /**
     * Идентификатор чата пользователя в Telegram.
     * {@code null} — Telegram не настроен.
     *
     * @return номер чата или {@code null}, если пользователь ещё не указал его
     */
    public String getTelegramChatId() {
        return telegramChatId;
    }

    /**
     * {@code true} — пользователь не хочет видеть текст комментария в уведомлении.
     * Флаг инвертирован: у существующих записей в БД значения нет, а текст
     * до появления настройки отправлялся.
     *
     * @return {@code true}, если пользователь предпочитает сообщения без цитаты
     */
    public boolean isCommentTextHidden() {
        return commentTextHidden;
    }

    /**
     * Собирает параметры профиля до создания {@link UserSettings}. При вызове {@code build()} списки
     * копируются в новый объект.
     */
    public static class Builder {

        private boolean enabled = true;
        private List<String> projects = List.of("*");
        private List<NotificationChannel> channels = List.of();
        private String telegramChatId;
        private boolean commentTextHidden;

        /**
         * Устанавливает личный переключатель доставки. Обязательный канал от него не зависит.
         *
         * @param enabled признак включения функции
         * @return этот же объект для настройки остальных полей
         * @see UserSettings#isEnabled()
         */
        public Builder enabled(boolean enabled) {
            this.enabled = enabled;
            return this;
        }

        /**
         * Задаёт область наблюдения за изменениями полей. Для всех проектов используйте {@code *}.
         *
         * @param projects ключи выбранных проектов
         * @return этот же объект для настройки остальных полей
         * @see UserSettings#getProjects()
         */
        public Builder projects(List<String> projects) {
            this.projects = projects;
            return this;
        }

        /**
         * Задаёт личный выбор каналов. Общие ограничения проверяются при доставке.
         *
         * @param channels выбранные каналы доставки
         * @return этот же объект для настройки остальных полей
         * @see UserSettings#getChannels()
         */
        public Builder channels(List<NotificationChannel> channels) {
            this.channels = channels;
            return this;
        }

        /**
         * Задаёт адрес для Telegram. Для других каналов это значение не используется.
         *
         * @param telegramChatId идентификатор личного чата с ботом Telegram
         * @return этот же объект для настройки остальных полей
         * @see UserSettings#getTelegramChatId()
         */
        public Builder telegramChatId(String telegramChatId) {
            this.telegramChatId = telegramChatId;
            return this;
        }

        /**
         * Сохраняет выбор варианта без текста комментария. Его учитывают, когда администратор разрешил
         * личный выбор.
         *
         * @param commentTextHidden скрывать ли цитату, когда администратор разрешает личный выбор
         * @return этот же объект для настройки остальных полей
         * @see UserSettings#isCommentTextHidden()
         */
        public Builder commentTextHidden(boolean commentTextHidden) {
            this.commentTextHidden = commentTextHidden;
            return this;
        }

        /**
         * Создаёт независимый снимок настроек. Дальнейшие изменения этого конструктора его не затронут.
         *
         * @return новый объект {@link UserSettings}
         */
        public UserSettings build() {
            return new UserSettings(this);
        }
    }
}
