package ru.my.impl.email;

import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.mail.Email;
import com.atlassian.mail.queue.MailQueue;
import com.atlassian.mail.queue.SingleMailQueueItem;
import com.atlassian.jira.mail.settings.MailSettings;
import com.atlassian.mail.server.MailServerManager;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.NotificationSender;
import ru.my.model.NotificationChannel;
import ru.my.model.TestMessages;

import javax.inject.Inject;
import javax.inject.Named;
import java.util.Locale;
import java.util.Map;

/**
 * Передаёт письмо в почтовую очередь Jira. Успешный возврат означает, что Jira приняла письмо.
 * Дальнейшая доставка через SMTP происходит вне очереди плагина.
 */
@Named
@ExportAsService(NotificationSender.class)
public class EmailNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(EmailNotificationSender.class);

    private static final String SUBJECT = "Jira: изменения в задаче";

    private final MailQueue mailQueue;
    private final MailServerManager mailServerManager;
    private final MailSettings mailSettings;

    /**
     * Подключает почтовую очередь Jira. До передачи письма проверяет наличие сервера и разрешение на
     * отправку.
     *
     * @param mailQueue очередь исходящей почты Jira
     * @param mailServerManager источник настроек исходящего SMTP-сервера
     * @param mailSettings проверка разрешения на отправку почты из Jira
     */
    @Inject
    public EmailNotificationSender(@ComponentImport MailQueue mailQueue,
                                   @ComponentImport MailServerManager mailServerManager,
                                   @ComponentImport MailSettings mailSettings) {
        this.mailQueue = mailQueue;
        this.mailServerManager = mailServerManager;
        this.mailSettings = mailSettings;
    }

    /**
     * Доставляет готовое уведомление по настройкам адресата. Ошибку передаёт вызывающему коду для
     * учёта результата этого канала.
     *
     * @param recipient фактический получатель сообщения
     * @param message текст сообщения
     */
    @Override
    public void send(ApplicationUser recipient, String message) {
        send(recipient, null, message);
    }

    /**
     * Тема приходит от вызывающего: у уведомлений о действиях она своя, настроенная
     * администратором, у рассылки об изменениях полей — собранная из ключа задачи.
     * Пустая тема означает «своей нет» — тогда ставим общую.
     *
     * @param recipient фактический получатель сообщения
     * @param subject тема письма
     * @param message текст сообщения
     */
    @Override
    public void send(ApplicationUser recipient, String subject, String message) {
        String address = recipient.getEmailAddress();
        if (address == null || address.isBlank()) {
            throw new IllegalStateException(
                    "У пользователя " + recipient.getKey() + " не указан email в Jira");
        }
        Email email = new Email(address.toLowerCase(Locale.ROOT));
        email.setSubject(subject == null || subject.isBlank() ? SUBJECT : subject);
        email.setBody(message);
        email.setMimeType("text/html");
        mailQueue.addItem(new SingleMailQueueItem(email));
        log.debug("Email: письмо для {} поставлено в почтовую очередь Jira ({} символов)",
                recipient.getKey(), message.length());
    }

    /**
     * Проверяет доставку через ту же очередь Jira, что и обычные письма. Тему и содержимое предоставляет
     * {@link TestMessages}, поэтому для проверки не нужен готовый шаблон действия.
     *
     * @param recipient фактический получатель сообщения
     * @param message текст сообщения
     * @param settings параметры пробной отправки, почтовый сервер берётся из Jira
     */
    @Override
    public void sendTest(ApplicationUser recipient, String message, Map<String, String> settings) {
        String address = recipient.getEmailAddress();
        if (address == null || address.isBlank()) {
            throw new IllegalStateException(
                    "У пользователя " + recipient.getKey() + " не указан email в Jira");
        }
        sendTestTo(address, message, settings);
    }

    /**
     * Проверяет доставку по указанному адресу без записи в профиль Jira.
     *
     * @param email адрес электронной почты получателя
     * @param message текст сообщения
     * @param settings параметры пробной отправки, почтовый сервер берётся из Jira
     */
    @Override
    public void sendTestTo(String email, String message, Map<String, String> settings) {
        requireSmtpServer();
        Email letter = new Email(email.toLowerCase(Locale.ROOT));
        letter.setSubject(TestMessages.EMAIL_SUBJECT);
        letter.setBody(message);
        letter.setMimeType("text/html");
        mailQueue.addItem(new SingleMailQueueItem(letter));
        log.debug("Email: проверочное письмо для {} поставлено в почтовую очередь Jira", email);
    }

    /**
     * Проверяет наличие исходящего сервера и разрешение на отправку в Jira. Без этой проверки очередь
     * могла бы принять письмо даже при отключённой почте.
     */
    private void requireSmtpServer() {
        if (mailServerManager.getDefaultSMTPMailServer() == null) {
            throw new IllegalStateException(
                    "В Jira не настроен исходящий SMTP-сервер — письма отправлять некуда "
                    + "(Администрирование → Система → Исходящая почта)");
        }
        // Наличие почтового сервера не гарантирует отправку. Jira примет письмо в очередь даже при
        // запрете отправки в настройках или через atlassian.mail.senddisabled. Проверяем разрешение
        // через MailSettings до постановки письма в очередь.
        if (mailSettings.send().isDisabled()) {
            throw new IllegalStateException(
                    "Исходящая почта Jira отключена — включите отправку, иначе письма "
                    + "останутся в очереди");
        }
    }

    /**
     * Позволяет выбрать этот компонент при подготовке или отправке сообщения.
     *
     * @return канал, который обслуживает компонент
     */
    @Override
    public NotificationChannel channel() {
        return NotificationChannel.EMAIL;
    }
}
