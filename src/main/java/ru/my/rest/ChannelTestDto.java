package ru.my.rest;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Map;

/**
 * Запрос проверочной отправки с админ-страницы.
 * <p>
 * {@link #getSettings()} — значения полей канала прямо из формы, ещё не сохранённые:
 * администратор должен убедиться, что введённые домен и токен рабочие, до того как
 * запишет их в настройки.
 */
@SuppressWarnings("unused")
public class ChannelTestDto {

    // Jackson в Jira не всегда определяет свойства по методам чтения. Явно отмечаем поля через
    // @JsonProperty, чтобы они присутствовали в JSON.
    @JsonProperty
    private String channel;
    @JsonProperty
    private Map<String, String> settings;
    /**
     * Определяет способ поиска адресата. По умолчанию {@code me} означает инициатора проверки. Остальные
     * варианты принимают пользователя Jira, почту или идентификатор чата.
     */
    @JsonProperty
    private String recipientType;
    /**
     * Содержит значение для выбранного {@link #recipientType}. В зависимости от режима это логин или
     * ключ Jira, адрес почты либо номер чата Telegram.
     */
    @JsonProperty
    private String recipient;

    public ChannelTestDto() {}

    /**
     * Возвращает способ доставки пробного сообщения.
     *
     * @return способ доставки пробного сообщения
     */
    public String getChannel() { return channel; }
    /**
     * Задаёт способ доставки пробного сообщения.
     *
     * @param channel способ доставки пробного сообщения
     */
    public void setChannel(String channel) { this.channel = channel; }

    /**
     * Читает настройки пользователя через кеш. Отсутствие профиля и сбой чтения обрабатываются
     * раздельно.
     *
     * @return сохранённые или начальные личные настройки
     */
    public Map<String, String> getSettings() { return settings; }
    /**
     * Задаёт параметры подключения из формы для пробной отправки.
     *
     * @param settings значения полей проверяемого канала
     */
    public void setSettings(Map<String, String> settings) { this.settings = settings; }

    /**
     * Возвращает способ поиска адресата пробного сообщения.
     *
     * @return способ поиска адресата пробного сообщения
     */
    public String getRecipientType() { return recipientType; }
    /**
     * Задаёт способ поиска адресата пробного сообщения.
     *
     * @param recipientType способ поиска адресата пробного сообщения
     */
    public void setRecipientType(String recipientType) { this.recipientType = recipientType; }

    /**
     * Возвращает адрес или идентификатор, соответствующий выбранному способу поиска.
     *
     * @return адрес или идентификатор, соответствующий выбранному способу поиска
     */
    public String getRecipient() { return recipient; }
    /**
     * Задаёт адрес или идентификатор, соответствующий выбранному способу поиска.
     *
     * @param recipient адрес или ключ, заданный администратором
     */
    public void setRecipient(String recipient) { this.recipient = recipient; }
}
