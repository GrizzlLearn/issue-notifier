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

import jakarta.inject.Inject;
import jakarta.inject.Named;
import java.util.Map;

@Named
@ExportAsService(NotificationSender.class)
public class EmailNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(EmailNotificationSender.class);

    private static final String SUBJECT = "Jira: изменения в задаче";

    private final MailQueue mailQueue;
    private final MailServerManager mailServerManager;
    private final MailSettings mailSettings;

    @Inject
    public EmailNotificationSender(@ComponentImport MailQueue mailQueue,
                                   @ComponentImport MailServerManager mailServerManager,
                                   @ComponentImport MailSettings mailSettings) {
        this.mailQueue = mailQueue;
        this.mailServerManager = mailServerManager;
        this.mailSettings = mailSettings;
    }

    @Override
    public void send(ApplicationUser recipient, String message) {
        send(recipient, null, message);
    }

    /**
     * Тема приходит от вызывающего: у уведомлений о действиях она своя, настроенная
     * администратором, у рассылки об изменениях полей — собранная из ключа задачи.
     * Пустая тема означает «своей нет» — тогда ставим общую.
     */
    @Override
    public void send(ApplicationUser recipient, String subject, String message) {
        String address = recipient.getEmailAddress();
        if (address == null || address.isBlank()) {
            throw new IllegalStateException(
                    "У пользователя " + recipient.getKey() + " не указан email в Jira");
        }
        Email email = new Email(address);
        email.setSubject(subject == null || subject.isBlank() ? SUBJECT : subject);
        email.setBody(message);
        email.setMimeType("text/html");
        enqueue(email);
        log.debug("Email: письмо для {} поставлено в почтовую очередь Jira ({} символов)",
                recipient.getKey(), message.length());
    }

    /**
     * Своих настроек у канала нет, поэтому проверка — та же отправка, но своей
     * темой и телом (см. {@link TestMessages}): в ящике письмо лежит рядом с
     * настоящими уведомлениями и должно от них отличаться.
     * <p>
     * Письмо попадает в почтовую очередь Jira: успех здесь означает, что оно
     * принято в очередь, а не что дошло до ящика. Поэтому перед постановкой
     * проверяется исходящий SMTP-сервер Jira — без него {@code addItem} тоже
     * успешен, и проверка канала подтверждала бы работу неработающей почты,
     * а запрет «не включить канал без успешной проверки» был бы формальным.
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

    @Override
    public void sendTestTo(String email, String message, Map<String, String> settings) {
        requireSmtpServer();
        Email letter = new Email(email);
        letter.setSubject(TestMessages.EMAIL_SUBJECT);
        letter.setBody(message);
        letter.setMimeType("text/html");
        enqueue(letter);
        log.debug("Email: проверочное письмо для {} поставлено в почтовую очередь Jira", email);
    }

    private void enqueue(Email email) {
        mailQueue.addItem(new SingleMailQueueItem(email, mailServerManager, () -> mailSettings.send().isDisabled()));
    }

    /**
     * Исходящая почта Jira настраивается штатно (Администрирование → Почта),
     * своих настроек у канала нет — проверять остаётся только её наличие.
     */
    private void requireSmtpServer() {
        if (mailServerManager.getDefaultSMTPMailServer() == null) {
            throw new IllegalStateException(
                    "В Jira не настроен исходящий SMTP-сервер — письма отправлять некуда "
                    + "(Администрирование → Система → Исходящая почта)");
        }
        // сервер настроен, но отправка выключена флагом запуска (-Datlassian.mail.senddisabled)
        // или из интерфейса: очередь примет письмо и никуда его не отправит.
        // Спрашиваем MailSettings Jira, а не статический MailFactory: тот вне
        // контейнера тянет конфигурацию OFBiz и падает
        if (mailSettings.send().isDisabled()) {
            throw new IllegalStateException(
                    "Исходящая почта Jira отключена — включите отправку, иначе письма "
                    + "останутся в очереди");
        }
    }

    @Override
    public NotificationChannel channel() {
        return NotificationChannel.EMAIL;
    }
}
