package ru.my.impl.mattermost;

import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.NotificationSender;
import ru.my.model.NotificationChannel;
import ru.my.model.TestingSettings;

import javax.inject.Inject;
import javax.inject.Named;
import java.util.Locale;
import java.util.Map;

/**
 * Находит личный канал адресата и отправляет сообщение от имени бота. На стенде адресата можно искать
 * по преобразованному логину. Эта подстановка действует только при поиске в Mattermost.
 */
@Named
@ExportAsService(NotificationSender.class)
public class MattermostNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(MattermostNotificationSender.class);

    private final MattermostClient client;

    /**
     * Подключает клиент поиска и отправки. Один снимок подключения используется до завершения
     * публикации.
     *
     * @param client клиент внешнего сервиса для поиска адресата и отправки
     */
    @Inject
    public MattermostNotificationSender(MattermostClient client) {
        this.client = client;
    }

    // Ошибка отправки попадает в журнал Jira. Указываем ключ пользователя, чтобы найти адресата без
    // публикации имени и адреса почты.
    /**
     * Доставляет готовое уведомление по настройкам адресата. Ошибку передаёт вызывающему коду для
     * учёта результата этого канала.
     *
     * @param recipient фактический получатель сообщения
     * @param message текст сообщения
     */
    @Override
    public void send(ApplicationUser recipient, String message) {
        Map<String, String> settings = client.configuration();
        String login = TestingSettings.mattermostLogin(recipient.getName(), settings);
        String address = login == null ? email(recipient) : login;
        String channelId = (login == null ? client.findDirectChannelId(address, settings)
                : client.findByUsername(login, settings)).orElseThrow(() -> new IllegalStateException(
                        "Пользователь " + recipient.getKey() + " не найден в Mattermost по "
                                + (login == null ? "своему email" : "логину")));
        log.debug("Mattermost: уведомление для {} → канал {} ({} символов)",
                recipient.getKey(), channelId, message.length());
        sendOrForget(address, login != null, channelId, message, settings);
    }

    /**
     * Отправляет пробное сообщение с параметрами открытой формы. Проверка не изменяет настройки
     * получателя.
     *
     * @param recipient фактический получатель сообщения
     * @param message текст сообщения
     * @param settings параметры подключения и поиска адресата для текущей отправки
     */
    @Override
    public void sendTest(ApplicationUser recipient, String message, Map<String, String> settings) {
        String login = TestingSettings.mattermostLogin(recipient.getName(), settings);
        if (login != null) client.sendTestByUsername(login, message, settings);
        else client.sendTest(email(recipient), message, settings);
    }

    /**
     * При проверке администратор может указать адрес напрямую. Для поиска по почте в Mattermost учётная
     * запись Jira не требуется.
     *
     * @param email адрес электронной почты получателя
     * @param message текст сообщения
     * @param settings параметры подключения и поиска адресата для текущей отправки
     */
    @Override
    public void sendTestTo(String email, String message, Map<String, String> settings) {
        client.sendTest(email.toLowerCase(Locale.ROOT), message, settings);
    }

    /**
     * Для обычной доставки берём почту из профиля Jira. Отдельный адрес из пробной отправки на эту
     * настройку не влияет.
     *
     * @param recipient фактический получатель сообщения
     * @return почтовый адрес пользователя для поиска в Mattermost
     */
    private static String email(ApplicationUser recipient) {
        String email = recipient.getEmailAddress();
        if (email == null || email.isBlank()) {
            throw new IllegalStateException(
                    "У пользователя " + recipient.getKey() + " не указан email в Jira");
        }
        return email.toLowerCase(Locale.ROOT);
    }

    /**
     * После сбоя удаляем сохранённый идентификатор канала. Иначе после пересоздания пользователя клиент
     * продолжил бы отправлять сообщения в прежний канал до истечения срока кеша.
     *
     * @param address логин или адрес почты, по которому нашли личный канал
     * @param byUsername искать ли адресата по логину вместо почты
     * @param channelId идентификатор канала Mattermost для публикации
     * @param message текст сообщения
     * @param settings параметры подключения и поиска адресата для текущей отправки
     */
    private void sendOrForget(String address, boolean byUsername, String channelId, String message, Map<String, String> settings) {
        try {
            client.sendMessage(channelId, message, settings);
        } catch (RuntimeException e) {
            log.debug("Mattermost: отправка в канал {} не удалась, кеш канала сброшен: {}",
                    channelId, e.getMessage());
            if (byUsername) client.forgetUsername(address, settings);
            else client.forgetChannel(address, settings);
            throw e;
        }
    }

    /**
     * Позволяет выбрать этот компонент при подготовке или отправке сообщения.
     *
     * @return канал, который обслуживает компонент
     */
    @Override
    public NotificationChannel channel() {
        return NotificationChannel.MATTERMOST;
    }
}
