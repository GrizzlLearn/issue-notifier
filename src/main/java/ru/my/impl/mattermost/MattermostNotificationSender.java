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

@Named
@ExportAsService(NotificationSender.class)
public class MattermostNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(MattermostNotificationSender.class);

    private final MattermostClient client;

    @Inject
    public MattermostNotificationSender(MattermostClient client) {
        this.client = client;
    }

    // В логах и в тексте исключений — ключ пользователя, а не email и не имя:
    // сообщение об ошибке отправки уходит в plugin.log на WARN, а связка
    // «кто получает уведомления + его email» доступна всем, кто читает логи Jira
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

    @Override
    public void sendTest(ApplicationUser recipient, String message, Map<String, String> settings) {
        String login = TestingSettings.mattermostLogin(recipient.getName(), settings);
        if (login != null) client.sendTestByUsername(login, message, settings);
        else client.sendTest(email(recipient), message, settings);
    }

    /** Mattermost и так адресует по email, поэтому пользователь Jira здесь не нужен. */
    @Override
    public void sendTestTo(String email, String message, Map<String, String> settings) {
        client.sendTest(email.toLowerCase(Locale.ROOT), message, settings);
    }

    /** Обычная доставка по email из Jira. */
    private static String email(ApplicationUser recipient) {
        String email = recipient.getEmailAddress();
        if (email == null || email.isBlank()) {
            throw new IllegalStateException(
                    "У пользователя " + recipient.getKey() + " не указан email в Jira");
        }
        return email.toLowerCase(Locale.ROOT);
    }

    /**
     * id канала кешируется, поэтому при сбое отправки его надо забыть: пользователя
     * могли удалить или пересоздать, и иначе канал остался бы битым до истечения кеша.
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

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.MATTERMOST;
    }
}
