package ru.my.test.impl.email;

import ru.my.impl.email.EmailNotificationSender;

import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.mail.queue.MailQueue;
import com.atlassian.mail.queue.MailQueueItem;
import com.atlassian.jira.mail.settings.MailSettings;
import com.atlassian.mail.server.MailServerManager;
import com.atlassian.mail.server.SMTPMailServer;
import org.junit.Test;
import ru.my.model.NotificationChannel;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Разделяет доступность почтового сервера и разрешение Jira на отправку. При запрете отправки
 * успешное добавление письма в очередь дало бы ложное подтверждение.
 */
public class EmailNotificationSenderTest {

    private final MailQueue mailQueue = mock(MailQueue.class);
    private final MailServerManager mailServerManager = mock(MailServerManager.class);
    private final MailSettings mailSettings = mock(MailSettings.class);
    private final MailSettings.Send sendSettings = mock(MailSettings.Send.class);
    private final EmailNotificationSender sender =
            new EmailNotificationSender(mailQueue, mailServerManager, mailSettings);

    @org.junit.Before
    public void smtpConfigured() {
        when(mailServerManager.getDefaultSMTPMailServer()).thenReturn(mock(SMTPMailServer.class));
        when(mailSettings.send()).thenReturn(sendSettings);
        when(sendSettings.isDisabled()).thenReturn(false);
    }

    @Test
    public void channelIsEmail() {
        assertEquals(NotificationChannel.EMAIL, sender.channel());
    }

    @Test
    public void stageLoginUsesLowercaseProfileAddress() {
        ApplicationUser user = mockUser("AlIce@Example.COM");
        when(user.getName()).thenReturn("stgAlice");
        sender.send(user, "hello");
        verify(mailQueue).addItem(argThat(item -> item instanceof com.atlassian.mail.queue.SingleMailQueueItem letter
                && "alice@example.com".equals(letter.getEmail().getTo())));
    }

    @Test
    public void testMessagesUseLowercaseAddresses() {
        sender.sendTest(mockUser("AlIce@Example.COM"), "test", Map.of());
        sender.sendTestTo("ALICE@Example.com", "test", Map.of());
        verify(mailQueue, times(2)).addItem(argThat(item -> item instanceof com.atlassian.mail.queue.SingleMailQueueItem letter
                && "alice@example.com".equals(letter.getEmail().getTo())));
    }

    @Test
    public void addsItemToQueueForUserWithEmail() {
        sender.send(mockUser("alice@example.com"), "<html>body</html>");

        verify(mailQueue).addItem(any(MailQueueItem.class));
    }

    @Test(expected = IllegalStateException.class)
    public void failsForUserWithEmptyEmail() {
        sender.send(mockUser(""), "body");
    }

    @Test(expected = IllegalStateException.class)
    public void failsForUserWithNullEmail() {
        sender.send(mockUser(null), "body");
    }

    @Test
    public void testSendQueuesMessage() {
        sender.sendTest(mockUser("alice@example.com"), "проверка", Map.of());

        verify(mailQueue).addItem(any(MailQueueItem.class));
    }

    /**
     * Подготавливает профиль Jira для выбора адреса доставки без обращения к каталогу.
     *
     * @param email адрес электронной почты получателя
     * @return пользователь с данными тестового сценария
     */
    private static ApplicationUser mockUser(String email) {
        ApplicationUser user = mock(ApplicationUser.class);
        when(user.getEmailAddress()).thenReturn(email);
        when(user.getDisplayName()).thenReturn("Test User");
        return user;
    }

    /**
     * Jira может принять письмо в очередь даже без исходящего сервера. Проверяем отказ до постановки
     * письма, чтобы администратор не получил ложное подтверждение.
     */
    @Test
    public void testFailsWhenSmtpServerIsNotConfigured() {
        when(mailServerManager.getDefaultSMTPMailServer()).thenReturn(null);

        try {
            sender.sendTestTo("alice@example.com", "проверка", Map.of());
            org.junit.Assert.fail("ожидали отказ из-за ненастроенной почты");
        } catch (IllegalStateException expected) {
            org.junit.Assert.assertTrue(expected.getMessage().contains("SMTP"));
        }
        verify(mailQueue, never()).addItem(any(MailQueueItem.class));
    }

    /**
     * Сервер настроен, но отправка отключена. Наличие SMTP-конфигурации само по себе не подтверждает
     * готовность канала.
     */
    @Test
    public void testFailsWhenSendingIsDisabled() {
        when(sendSettings.isDisabled()).thenReturn(true);

        try {
            sender.sendTestTo("alice@example.com", "проверка", Map.of());
            org.junit.Assert.fail("ожидали отказ из-за отключённой отправки");
        } catch (IllegalStateException expected) {
            org.junit.Assert.assertTrue(expected.getMessage().contains("отключена"));
        }
        verify(mailQueue, never()).addItem(any(MailQueueItem.class));
    }
}
