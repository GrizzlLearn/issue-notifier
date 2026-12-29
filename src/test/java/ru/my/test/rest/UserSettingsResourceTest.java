package ru.my.test.rest;

import ru.my.rest.UserSettingsDto;
import ru.my.rest.UserSettingsResource;

import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.MockApplicationUser;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import ru.my.api.AdminSettingsService;
import ru.my.api.UserSettingsService;
import ru.my.model.ActionTemplates;
import ru.my.model.NotificationChannel;
import ru.my.model.UserSettings;

import javax.ws.rs.core.Response;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.*;

/**
 * Проверяет права и формат личных настроек. Список проектов и адрес Telegram должны сохранить свой
 * смысл после преобразования запроса в запись и обратного чтения.
 */
@RunWith(MockitoJUnitRunner.class)
public class UserSettingsResourceTest {

    @Mock private JiraAuthenticationContext authContext;
    @Mock private UserSettingsService userSettingsService;
    @Mock private AdminSettingsService adminSettingsService;

    private UserSettingsResource resource;
    private final MockApplicationUser user = new MockApplicationUser("jdoe");

    @Before
    public void setUp() {
        resource = new UserSettingsResource(authContext, userSettingsService, adminSettingsService);
        when(adminSettingsService.get(anyString(), anyString())).thenReturn("");
        org.mockito.Mockito.lenient().when(adminSettingsService.get(ru.my.impl.UserAccess.KEY, "")).thenReturn("jdoe");
    }

    @Test
    public void allUsersOverridesListUntilDisabled() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(adminSettingsService.get(ru.my.impl.UserAccess.KEY, "")).thenReturn("other");
        when(adminSettingsService.get(ru.my.impl.UserAccess.ALL, "false")).thenReturn("true", "false");
        assertEquals(204, resource.access().getStatus());
        assertEquals(403, resource.access().getStatus());
    }

    @Test
    public void missingOrPartialKeyDeniesAccess() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        for (String keys : java.util.List.of("", "jdoe2", "other")) {
            when(adminSettingsService.get(ru.my.impl.UserAccess.KEY, "")).thenReturn(keys);
            assertEquals(403, resource.access().getStatus());
            assertEquals(403, resource.get().getStatus());
        }
    }

    @Test
    public void getReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);
        assertEquals(401, resource.get().getStatus());
    }

    @Test
    public void staleRequiredChannelCannotBecomeAnAccidentalPersonalSubscription() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(adminSettingsService.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn("MATTERMOST", "EMAIL");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        when(userSettingsService.getSettings(user)).thenReturn(UserSettings.defaultSettings());
        UserSettingsDto dto = (UserSettingsDto) resource.get().getEntity();
        assertEquals(409, resource.save(dto).getStatus());
    }

    @Test
    public void optionalTelegramRequiresTrimmedIdOnlyWhenActive() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(adminSettingsService.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn("EMAIL");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        when(adminSettingsService.isChannelEnabled(NotificationChannel.TELEGRAM)).thenReturn(true);
        when(userSettingsService.getSettings(user)).thenReturn(UserSettings.defaultSettings());
        UserSettingsDto dto = (UserSettingsDto) resource.get().getEntity();
        dto.setChannels(List.of("EMAIL", "TELEGRAM"));
        dto.setTelegramChatId("  ");
        dto.setEnabled(true);
        assertEquals(400, resource.save(dto).getStatus());
        dto.setEnabled(false);
        assertEquals(204, resource.save(dto).getStatus());
        dto.setEnabled(true);
        dto.setTelegramChatId(" 1234 ");
        assertEquals(204, resource.save(dto).getStatus());
        verify(userSettingsService).saveSettings(eq(user), argThat(s -> "1234".equals(s.getTelegramChatId())));
    }

    @Test
    public void mandatoryTelegramCannotBeDisabledByClearingChatId() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(adminSettingsService.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn("TELEGRAM");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.TELEGRAM)).thenReturn(true);
        when(userSettingsService.getSettings(user)).thenReturn(UserSettings.defaultSettings());
        UserSettingsDto dto = (UserSettingsDto) resource.get().getEntity();
        assertEquals("TELEGRAM", dto.getRequiredChannel());
        assertEquals(List.of("TELEGRAM"), dto.getChannels());
        assertEquals(400, resource.save(dto).getStatus());
        dto.setTelegramChatId("1234");
        assertEquals(204, resource.save(dto).getStatus());
        verify(userSettingsService).saveSettings(eq(user), argThat(s -> s.getChannels().isEmpty()));
    }

    @Test
    public void requiredMattermostAppliesToOldProfilesWhenChannelEnabled() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userSettingsService.getSettings(user)).thenReturn(UserSettings.builder().channels(List.of()).build());
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true, false);
        UserSettingsDto dto = (UserSettingsDto) resource.get().getEntity();
        assertEquals(List.of("MATTERMOST"), dto.getChannels());
        assertTrue(((UserSettingsDto) resource.get().getEntity()).getChannels().isEmpty());
    }

    @Test
    public void putKeepsOnlyAdditionalChannelsInPersonalSettings() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        assertEquals(204, resource.save(new UserSettingsDto(true, List.of("*"), List.of("EMAIL"), null, null)).getStatus());
        verify(userSettingsService).saveSettings(eq(user), argThat(s -> s.getChannels().equals(List.of(NotificationChannel.EMAIL))));
    }

    @Test
    public void getReturnsSettingsForLoggedInUser() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        UserSettings settings = UserSettings.defaultSettings();
        when(userSettingsService.getSettings(user)).thenReturn(settings);

        Response response = resource.get();

        assertEquals(200, response.getStatus());
        UserSettingsDto dto = (UserSettingsDto) response.getEntity();
        assertEquals(List.of("*"), dto.getProjects());
        assertEquals(List.of(), dto.getChannels());
    }

    @Test
    public void putReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);
        assertEquals(401, resource.save(new UserSettingsDto(true, List.of("*"), List.of(), null, null)).getStatus());
    }

    @Test
    public void putReturns400WhenBodyIsNull() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        assertEquals(400, resource.save(null).getStatus());
    }

    @Test
    public void putSavesSettingsAndReturns204() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        UserSettingsDto dto = new UserSettingsDto(false, List.of("PROJ"), List.of("EMAIL"), null, null);

        Response response = resource.save(dto);

        assertEquals(204, response.getStatus());
        verify(userSettingsService).saveSettings(eq(user), argThat(s ->
                !s.isEnabled() && s.getProjects().contains("PROJ")
                && s.getChannels().contains(NotificationChannel.EMAIL)
        ));
    }

    /**
     * Идентификатор Telegram пользователь вводит вручную. Ошибку формата нужно показать при сохранении
     * профиля до первой отправки.
     */
    @Test
    public void putReturns400WhenChatIdIsNotNumeric() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        UserSettingsDto dto = new UserSettingsDto(true, List.of("*"), List.of(), "@mychat", null);

        assertEquals(400, resource.save(dto).getStatus());
        verify(userSettingsService, never()).saveSettings(any(), any());
    }

    @Test
    public void putAcceptsNegativeChatIdOfGroupChat() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        UserSettingsDto dto = new UserSettingsDto(true, List.of("*"), List.of(), "-1001234567", null);

        assertEquals(204, resource.save(dto).getStatus());
    }

    /**
     * При хранении пустой список превратился бы в пустую строку. Поскольку при чтении это означает все
     * проекты, сервер должен отклонить неоднозначное значение.
     */
    @Test
    public void putReturns400WhenProjectListIsEmpty() {
        when(authContext.getLoggedInUser()).thenReturn(user);

        assertEquals(400, resource.save(
                new UserSettingsDto(true, List.of(), List.of("EMAIL"), null, null)).getStatus());
        verify(userSettingsService, never()).saveSettings(any(), any());
    }

    /**
     * В старом запросе поле проектов может отсутствовать. Отличаем этот случай от явного пустого списка
     * и проверяем подстановку всех проектов.
     */
    @Test
    public void putAcceptsMissingProjectList() {
        when(authContext.getLoggedInUser()).thenReturn(user);

        assertEquals(204, resource.save(
                new UserSettingsDto(true, null, List.of("EMAIL"), null, null)).getStatus());
        verify(userSettingsService).saveSettings(eq(user), argThat(s ->
                s.getProjects().contains("*")));
    }

    @Test
    public void putReturns400WhenTooManyProjects() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        List<String> projects = java.util.stream.IntStream.range(0, UserSettingsResource.MAX_PROJECTS + 1)
                .mapToObj(i -> "P" + i)
                .collect(java.util.stream.Collectors.toList());

        assertEquals(400, resource.save(
                new UserSettingsDto(true, projects, List.of(), null, null)).getStatus());
        verify(userSettingsService, never()).saveSettings(any(), any());
    }

    /**
     * Настройка наблюдения ещё не записана. Проверяем, что на новой установке пользователь не получит
     * подписку автоматически.
     */
    @Test
    public void getReportsWatchersDisabledWhenNotConfigured() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userSettingsService.getSettings(user)).thenReturn(UserSettings.defaultSettings());

        UserSettingsDto dto = (UserSettingsDto) resource.get().getEntity();

        assertFalse(dto.isWatchersEnabled());
    }

    @Test
    public void getReportsWatchersEnabledWhenAdminTurnedItOn() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(userSettingsService.getSettings(user)).thenReturn(UserSettings.defaultSettings());
        when(adminSettingsService.get(eq(ActionTemplates.WATCHERS_ENABLED_KEY), anyString())).thenReturn("true");

        UserSettingsDto dto = (UserSettingsDto) resource.get().getEntity();

        assertTrue(dto.isWatchersEnabled());
    }

    @Test
    public void putIgnoresUnknownChannelNames() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        UserSettingsDto dto = new UserSettingsDto(true, List.of("*"), List.of("UNKNOWN", "EMAIL"), null, null);

        resource.save(dto);

        verify(userSettingsService).saveSettings(eq(user), argThat(s ->
                s.getChannels().size() == 1
                && s.getChannels().contains(NotificationChannel.EMAIL)
        ));
    }

    /**
     * Число элементов само по себе не ограничивает размер записи. Проверяем формат каждого ключа до
     * сохранения общего списка.
     */
    @Test
    public void rejectsProjectKeyThatIsNotAProjectKey() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        UserSettingsDto dto = new UserSettingsDto();
        dto.setProjects(java.util.List.of("x".repeat(5000)));

        Response response = resource.save(dto);

        assertEquals(400, response.getStatus());
    }

    @Test
    public void acceptsNormalProjectKeys() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        UserSettingsDto dto = new UserSettingsDto();
        dto.setProjects(java.util.List.of("PROJ", "SD_2"));

        assertEquals(204, resource.save(dto).getStatus());
    }
    @Test
    public void saveRejectsNullChannelBeforeWritingSettings() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        UserSettingsDto dto = new UserSettingsDto();
        dto.setChannels(java.util.Arrays.asList("EMAIL", null));

        assertEquals(400, resource.save(dto).getStatus());
        verifyNoInteractions(userSettingsService);
    }

}
