package ru.my.model;

import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Канал доставки уведомлений.
 * <p>
 * Имя константы используется как ключ при хранении списка каналов
 * в {@link ru.my.ao.UserNotificationSettingsEntity#getChannelsRaw()},
 * а ключ глобальной настройки строит {@link #enabledKey()} — чтобы новый
 * канал не требовал правок в списках ключей.
 */
public enum NotificationChannel {

    /**
     * Направляет личное сообщение через бота Mattermost. Публикацию сводок в общие каналы настраивают
     * отдельно.
     */
    MATTERMOST(true),

    /**
     * Отправляет сообщение через Bot API. Адресом служит идентификатор чата, который пользователь указал
     * в личных настройках.
     */
    TELEGRAM(true),

    /**
     * Передаёт письмо в очередь Jira для адреса из профиля. Успешная постановка в очередь ещё не
     * подтверждает доставку в почтовый ящик.
     */
    EMAIL(true);

    public static final String REQUIRED_KEY = "delivery.requiredChannel";

    /**
     * Возвращает обязательный канал, только если он включён. Для старых настроек без явного выбора
     * проверяет Mattermost. Если выбранный канал отключён, возвращает {@code null}.
     *
     * @param configured имя обязательного канала или пустое значение для старой конфигурации
     * @param enabled проверка доступности канала в общих настройках
     * @return доступный обязательный канал или {@code null}, если он отключён либо неизвестен
     */
    public static NotificationChannel required(String configured, java.util.function.Predicate<NotificationChannel> enabled) {
        String name = configured == null || configured.isBlank() ? MATTERMOST.name() : configured;
        for (NotificationChannel channel : values()) {
            if (channel.name().equals(name) && enabled.test(channel)) return channel;
        }
        return null;
    }

    private final boolean supportsActionTemplates;

    /**
     * Определяет, можно ли использовать канал при отправке действий по шаблонам администратора.
     *
     * @param supportsActionTemplates поддерживает ли канал шаблоны действий
     */
    NotificationChannel(boolean supportsActionTemplates) {
        this.supportsActionTemplates = supportsActionTemplates;
    }

    /**
     * Строит ключ общего переключателя канала, например {@code telegram.enabled}. Использует одинаковый
     * регистр независимо от языка узла Jira.
     *
     * @return ключ общего переключателя в нижнем регистре
     */
    public String enabledKey() {
        return name().toLowerCase(Locale.ROOT) + ".enabled";
    }

    /**
     * Каналы, по которым рассылаются уведомления о действиях. У почты шаблон
     * свой: тело — разметка письма, плюс отдельная тема ({@link ActionTemplates#subjectKey}).
     *
     * @return каналы, поддерживающие шаблоны действий
     */
    public static List<NotificationChannel> actionChannels() {
        return ACTION_CHANNELS;
    }

    private static final List<NotificationChannel> ACTION_CHANNELS = Stream.of(values())
            .filter(c -> c.supportsActionTemplates)
            .toList();
}
