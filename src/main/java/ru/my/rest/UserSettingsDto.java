package ru.my.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import ru.my.model.CommentTextMode;
import ru.my.model.NotificationChannel;
import ru.my.model.UserSettings;

import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Передаёт личный выбор вместе с действующими ограничениями администратора. Общие параметры нужны для
 * отображения доступных элементов формы. При сохранении профиля клиент не может изменить их для
 * остальных пользователей.
 */
@SuppressWarnings("unused")
public class UserSettingsDto {

    // Jackson в Jira не всегда определяет свойства по методам чтения. Явно отмечаем поля через
    // @JsonProperty, чтобы они присутствовали в JSON.
    @JsonProperty
    private boolean enabled = true;
    @JsonProperty
    private List<String> projects;
    @JsonProperty
    private List<String> channels;
    @JsonProperty
    private String telegramChatId;
    @JsonProperty
    private String telegramBotUsername;
    @JsonProperty
    private List<String> enabledChannels;
    @JsonProperty
    private boolean commentTextHidden;
    @JsonProperty
    private String commentTextMode;
    /**
     * Передаёт состояние общей подписки наблюдателей в личную форму. Если функция отключена, вкладку
     * выбора проектов можно скрыть.
     */
    @JsonProperty
    private boolean watchersEnabled;
    @JsonProperty
    private String requiredChannel;

    /**
     * Возвращает обязательный канал, назначенный администратором.
     *
     * @return обязательный канал, назначенный администратором
     */
    public String getRequiredChannel() { return requiredChannel; }

    public UserSettingsDto() {}

    /**
     * Подготавливает параметры личной формы. При отсутствии списка проектов сохраняет выбор всех
     * проектов, а при отсутствии каналов оставляет список пустым.
     *
     * @param enabled признак включения функции
     * @param projects ключи выбранных проектов
     * @param channels выбранные каналы доставки
     * @param telegramChatId идентификатор личного чата с ботом Telegram
     * @param telegramBotUsername имя бота Telegram без токена
     */
    public UserSettingsDto(boolean enabled, List<String> projects, List<String> channels,
                           String telegramChatId, String telegramBotUsername) {
        this.enabled = enabled;
        this.projects = projects != null ? List.copyOf(projects) : List.of("*");
        this.channels = channels != null ? List.copyOf(channels) : List.of();
        this.telegramChatId = telegramChatId;
        this.telegramBotUsername = telegramBotUsername;
    }

    /**
     * Добавляет к личным параметрам доступные каналы и ограничения администратора. Эти значения нужны
     * для отображения формы.
     *
     * @param settings личные настройки из профиля пользователя
     * @param telegramBotUsername имя бота Telegram без токена
     * @param enabledChannels каналы, включённые администратором
     * @param commentTextMode общий режим показа текста комментария
     * @param watchersEnabled включена ли общая рассылка наблюдателям
     * @param required обязательный канал доставки или {@code null}, если он не задан
     * @return профиль для ответа REST
     */
    public static UserSettingsDto from(UserSettings settings, String telegramBotUsername,
                                       List<String> enabledChannels, CommentTextMode commentTextMode,
                                       boolean watchersEnabled, NotificationChannel required) {
        UserSettingsDto dto = new UserSettingsDto(
                settings.isEnabled(),
                settings.getProjects(),
                settings.getChannels().stream().map(NotificationChannel::name).collect(Collectors.toList()),
                settings.getTelegramChatId(),
                telegramBotUsername);
        dto.enabledChannels = enabledChannels;
        dto.commentTextHidden = settings.isCommentTextHidden();
        dto.commentTextMode = commentTextMode.key();
        dto.watchersEnabled = watchersEnabled;
        if (required != null) {
            dto.requiredChannel = required.name();
            if (!dto.channels.contains(dto.requiredChannel)) {
                dto.channels = Stream.concat(dto.channels.stream(), Stream.of(dto.requiredChannel)).toList();
            }
        }
        return dto;
    }

    /**
     * Переносит в профиль только личный выбор. Общие настройки повторно определяются на сервере.
     *
     * @return личные настройки для сохранения
     */
    public UserSettings toModel() {
        List<String> src = channels != null ? channels : List.of();
        List<NotificationChannel> parsedChannels = src.stream()
                .flatMap(name -> {
                    try {
                        return Stream.of(NotificationChannel.valueOf(name));
                    } catch (IllegalArgumentException e) {
                        return Stream.empty();
                    }
                })
                .collect(Collectors.toList());

        return UserSettings.builder()
                .enabled(enabled)
                .projects(projects != null ? projects : List.of("*"))
                .channels(parsedChannels)
                .telegramChatId(telegramChatId)
                .commentTextHidden(commentTextHidden)
                .build();
    }

    /**
     * Возвращает признак включения дополнительных каналов пользователя.
     *
     * @return признак включения дополнительных каналов пользователя
     */
    public boolean isEnabled() { return enabled; }
    /**
     * Задаёт признак включения дополнительных каналов пользователя.
     *
     * @param enabled признак включения дополнительных каналов пользователя
     */
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    /**
     * Возвращает ключи проектов, выбранных в форме.
     *
     * @return ключи проектов, выбранных в форме
     */
    public List<String> getProjects() { return projects; }
    /**
     * Задаёт ключи проектов, выбранных в форме.
     *
     * @param projects ключи проектов, выбранных в форме
     */
    public void setProjects(List<String> projects) { this.projects = projects; }

    /**
     * Возвращает имена каналов для личной доставки.
     *
     * @return имена каналов для личной доставки
     */
    public List<String> getChannels() { return channels; }
    /**
     * Задаёт имена каналов для личной доставки.
     *
     * @param channels имена каналов для личной доставки
     */
    public void setChannels(List<String> channels) { this.channels = channels; }

    /**
     * Возвращает идентификатор личного чата с ботом Telegram.
     *
     * @return идентификатор личного чата с ботом Telegram
     */
    public String getTelegramChatId() { return telegramChatId; }
    /**
     * Задаёт идентификатор личного чата с ботом Telegram.
     *
     * @param telegramChatId идентификатор личного чата с ботом Telegram
     */
    public void setTelegramChatId(String telegramChatId) { this.telegramChatId = telegramChatId; }

    /**
     * Возвращает имя бота для открытия чата в Telegram.
     *
     * @return имя бота для открытия чата в Telegram
     */
    public String getTelegramBotUsername() { return telegramBotUsername; }
    /**
     * Задаёт имя бота для открытия чата в Telegram.
     *
     * @param telegramBotUsername имя бота для открытия чата в Telegram
     */
    public void setTelegramBotUsername(String telegramBotUsername) { this.telegramBotUsername = telegramBotUsername; }

    /**
     * Возвращает имена доступных каналов из общих настроек.
     *
     * @return имена доступных каналов из общих настроек
     */
    public List<String> getEnabledChannels() { return enabledChannels; }
    /**
     * Задаёт имена доступных каналов из общих настроек.
     *
     * @param enabledChannels имена доступных каналов из общих настроек
     */
    public void setEnabledChannels(List<String> enabledChannels) { this.enabledChannels = enabledChannels; }

    /**
     * Возвращает признак скрытия текста комментария по выбору пользователя.
     *
     * @return признак скрытия текста комментария по выбору пользователя
     */
    public boolean isCommentTextHidden() { return commentTextHidden; }
    /**
     * Задаёт признак скрытия текста комментария по выбору пользователя.
     *
     * @param commentTextHidden признак скрытия текста комментария по выбору пользователя
     */
    public void setCommentTextHidden(boolean commentTextHidden) { this.commentTextHidden = commentTextHidden; }

    /**
     * Возвращает общий режим показа текста комментария.
     *
     * @return общий режим показа текста комментария
     */
    public String getCommentTextMode() { return commentTextMode; }
    /**
     * Задаёт общий режим показа текста комментария.
     *
     * @param commentTextMode общий режим показа текста комментария
     */
    public void setCommentTextMode(String commentTextMode) { this.commentTextMode = commentTextMode; }

    /**
     * Возвращает признак доступности настроек наблюдения за изменениями полей.
     *
     * @return признак доступности настроек наблюдения за изменениями полей
     */
    public boolean isWatchersEnabled() { return watchersEnabled; }
    /**
     * Задаёт признак доступности настроек наблюдения за изменениями полей.
     *
     * @param watchersEnabled признак доступности настроек наблюдения за изменениями полей
     */
    public void setWatchersEnabled(boolean watchersEnabled) { this.watchersEnabled = watchersEnabled; }
}
