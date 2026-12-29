package ru.my.model;

/**
 * Задаёт ключи настроек подключения в {@link ru.my.api.AdminSettingsService}. REST и клиенты каналов
 * используют одни константы, чтобы проверка формы и отправка читали одинаковые параметры.
 */
public final class ChannelKeys {

    private ChannelKeys() {}

    public static final String MATTERMOST_DOMAIN  = "mattermost.domain";
    public static final String MATTERMOST_TOKEN   = "mattermost.token";
    public static final String MATTERMOST_BOT_ID  = "mattermost.botId";

    public static final String TELEGRAM_BOT_TOKEN    = "telegram.botToken";
    public static final String TELEGRAM_BOT_USERNAME = "telegram.botUsername";
}
