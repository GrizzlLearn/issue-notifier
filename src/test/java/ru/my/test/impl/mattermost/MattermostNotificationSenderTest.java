package ru.my.test.impl.mattermost;

import ru.my.impl.mattermost.MattermostClient;
import ru.my.impl.mattermost.MattermostNotificationSender;

import com.atlassian.jira.user.ApplicationUser;
import org.junit.Test;
import ru.my.model.NotificationChannel;

import java.util.Map;
import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

/**
 * Проверяет выбор адресата Mattermost на рабочей установке и на стенде. Преобразование логина для
 * тестового поиска не должно менять идентификатор пользователя Jira.
 */
public class MattermostNotificationSenderTest {

    private final MattermostClient client = mock(MattermostClient.class);
    private final MattermostNotificationSender sender = new MattermostNotificationSender(client);

    @Test
    public void channelIsMattermost() {
        assertEquals(NotificationChannel.MATTERMOST, sender.channel());
    }

    @Test
    public void stageUsesConfiguredPrefixOnlyForMattermostLogin() {
        Map<String, String> settings = Map.of("testing.environment", "stage",
                "testing.stripPrefix", "true", "testing.prefix", "stg_");
        ApplicationUser user = mockUser("alice@example.com");
        when(user.getName()).thenReturn("stg_Alice.Test");
        when(client.configuration()).thenReturn(settings);
        when(client.findByUsername("alice.test", settings)).thenReturn(Optional.of("chan"));
        sender.send(user, "hello");
        sender.sendTest(user, "test", settings);
        sender.sendTestTo("AlIce@Example.COM", "manual", settings);
        verify(client).sendMessage("chan", "hello", settings);
        verify(client).sendTestByUsername("alice.test", "test", settings);
        verify(client).sendTest("alice@example.com", "manual", settings);
        verify(user, never()).getEmailAddress();
    }

    @Test
    public void mixedCaseStageLoginUsesLowercaseMattermostUsername() {
        Map<String, String> settings = Map.of("testing.environment", "stage", "testing.stripPrefix", "true");
        ApplicationUser user = mockUser("alice@example.com");
        when(user.getName()).thenReturn("stgAlice.Ivanova");
        when(client.configuration()).thenReturn(settings);
        when(client.findByUsername("alice.ivanova", settings)).thenReturn(Optional.of("direct"));
        sender.send(user, "АААА");
        verify(client).sendMessage("direct", "АААА", settings);
        verify(user, never()).getEmailAddress();
    }

    @Test
    public void missingUsernameDoesNotRedirectToEmail() {
        Map<String, String> settings = Map.of("testing.environment", "stage", "testing.stripPrefix", "true");
        ApplicationUser user = mockUser("alice@example.com");
        when(user.getName()).thenReturn("stgAlice");
        when(client.configuration()).thenReturn(settings);
        org.junit.Assert.assertThrows(IllegalStateException.class, () -> sender.send(user, "hello"));
        verify(client).findByUsername("alice", settings);
        verify(client, never()).findDirectChannelId(anyString(), anyMap());
    }

    @Test
    public void prodAndUnprefixedUsersKeepEmailLookup() {
        ApplicationUser user = mockUser("alice@example.com");
        when(user.getName()).thenReturn("stgAlice", "Alice", "stgAlice");
        sender.sendTest(user, "prod", Map.of("testing.environment", "prod", "testing.stripPrefix", "true"));
        sender.sendTest(user, "normal", Map.of("testing.environment", "stage", "testing.stripPrefix", "true"));
        sender.sendTest(user, "disabled", Map.of("testing.environment", "stage", "testing.stripPrefix", "false"));
        verify(client, times(3)).sendTest(eq("alice@example.com"), anyString(), anyMap());
    }

    @Test
    public void sendsToDirectChannelWhenUserFound() {
        when(client.findDirectChannelId("alice@example.com", java.util.Map.of())).thenReturn(Optional.of("chan123"));

        sender.send(mockUser("AlIce@Example.COM"), "hello");

        verify(client).sendMessage("chan123", "hello", java.util.Map.of());
    }

    /**
     * Отсутствие адреса исключает доставку. Если отправщик просто вернёт управление, очередь ошибочно
     * запишет подтверждение.
     */
    @Test(expected = IllegalStateException.class)
    public void failsWhenUserNotFoundInMattermost() {
        when(client.findDirectChannelId("bob@example.com", java.util.Map.of())).thenReturn(Optional.empty());

        sender.send(mockUser("bob@example.com"), "hello");
    }

    @Test(expected = IllegalStateException.class)
    public void failsForUserWithEmptyEmail() {
        sender.send(mockUser(""), "hello");
    }

    @Test(expected = IllegalStateException.class)
    public void failsForUserWithNullEmail() {
        sender.send(mockUser(null), "hello");
    }

    @Test
    public void testSendPassesFormSettingsToClient() {
        Map<String, String> form = Map.of("mattermost.domain", "https://mm.example.com");

        sender.sendTest(mockUser("AlIce@Example.COM"), "проверка", form);

        verify(client).sendTest("alice@example.com", "проверка", form);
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
    @Test
    public void carriesSameSnapshotThroughResolutionDeliveryAndFailedCacheInvalidation() {
        Map<String, String> snapshot = Map.of("mattermost.domain", "https://old.example");
        when(client.configuration()).thenReturn(snapshot);
        when(client.findDirectChannelId("alice@example.com", snapshot)).thenReturn(Optional.of("channel"));
        doThrow(new IllegalStateException("send failed")).when(client).sendMessage("channel", "hello", snapshot);
        try {
            sender.send(mockUser("AlIce@Example.COM"), "hello");
            org.junit.Assert.fail("expected send failure");
        } catch (IllegalStateException expected) {
            verify(client).forgetChannel("alice@example.com", snapshot);
            verify(client, times(1)).configuration();
        }
    }

}
