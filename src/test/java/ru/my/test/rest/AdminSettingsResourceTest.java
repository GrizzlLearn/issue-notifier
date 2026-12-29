package ru.my.test.rest;

import ru.my.rest.AdminSettingsResource;
import ru.my.rest.ChannelTestDto;
import ru.my.rest.ProjectContextDto;
import ru.my.rest.ProjectContextResource;

import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.MockApplicationUser;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import ru.my.api.AdminSettingsService;
import ru.my.api.NotificationSender;
import ru.my.impl.NotificationSenderRegistry;
import ru.my.impl.UserAccess;
import ru.my.model.ActionTemplates;
import org.mockito.ArgumentCaptor;
import ru.my.model.ChannelKeys;
import ru.my.model.CommentTextMode;
import ru.my.model.NotificationAction;
import ru.my.model.NotificationChannel;
import ru.my.model.TestMessages;

import javax.ws.rs.core.Response;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Проверяет настройки как единое изменение. Для включения канала нужна проверка тех же параметров, а
 * для связанных шаблонов и лимитов важен результат применения всех правок вместе.
 */
@RunWith(MockitoJUnitRunner.class)
public class AdminSettingsResourceTest {

    @Mock private JiraAuthenticationContext authContext;
    @Mock private GlobalPermissionManager globalPermissionManager;
    @Mock private AdminSettingsService adminSettingsService;
    @Mock private NotificationSender telegramSender;
    @Mock private com.atlassian.jira.user.util.UserManager userManager;

    private AdminSettingsResource resource;
    private static final String TELEGRAM = "TELEGRAM";

    private final MockApplicationUser admin = new MockApplicationUser("admin");
    private final MockApplicationUser regular = new MockApplicationUser("jdoe");

    @Before
    public void setUp() {
        lenient().when(telegramSender.channel()).thenReturn(NotificationChannel.TELEGRAM);
        resource = new AdminSettingsResource(authContext, globalPermissionManager, adminSettingsService,
                userManager, new NotificationSenderRegistry(List.of(telegramSender)));
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, admin)).thenReturn(true);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, regular)).thenReturn(false);
        when(adminSettingsService.get(anyString(), anyString())).thenReturn("");
        org.mockito.Mockito.lenient().when(adminSettingsService.get(ru.my.impl.UserAccess.KEY, "")).thenReturn("admin\njdoe");
        when(adminSettingsService.snapshot()).thenAnswer(call -> {
            java.util.Map<String, String> values = new java.util.HashMap<>();
            for (String key : AdminSettingsResource.KNOWN_KEYS) {
                String value = adminSettingsService.get(key, AdminSettingsResource.BOOLEAN_KEYS.contains(key) ? "false" : "");
                if (!value.isBlank()) values.put(key, value);
            }
            for (NotificationChannel channel : NotificationChannel.values()) {
                String key = AdminSettingsResource.testedKey(channel);
                values.put(key, adminSettingsService.get(key, ""));
            }
            return values;
        });
        when(adminSettingsService.setAllIfUnchanged(anyMap(), anyMap())).thenReturn(true);
    }

    /**
     * Два проекта используют шесть разных каналов, один из них общий.
     * Плагин должен сохранить карту и увеличенный лимит за одну операцию.
     */
    @Test
    public void raisesLimitInSameUpdateAsChannelMap() {
        var updates = new java.util.HashMap<String, String>();
        updates.put("digest.channelMap", """
                {"A":["a","b","c"],"B":["c","d","e","f"]}
                """);
        var saved = Map.of("contexts", """
                [{"id":"default","digests":[{"name":"Test","channelsEnabled":true,
                "personal":false,"enabled":true,"statuses":{"A":["1"],"B":["2"]}}]}]
                """);
        when(adminSettingsService.setAllIfUnchanged(anyMap(), anyMap())).thenReturn(true);
        assertEquals(204, AdminSettingsResource.storeValidated(adminSettingsService, saved, updates).getStatus());
        assertEquals("6", updates.get("digest.channelLimit"));
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), eq(updates));
    }

    @Test
    public void mentionRequiresBothTemplatesInSameSave() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get("mattermost.enabled", "false")).thenReturn("true");
        var resourceContexts = new ProjectContextResource(authContext, globalPermissionManager, adminSettingsService);
        String tag = resourceContexts.get().getMetadata().getFirst("ETag").toString();
        var context = new ProjectContextDto();
        context.setId(ru.my.model.ProjectContexts.DEFAULT_ID);
        context.setActions(Map.of("mention", new ProjectContextDto.ActionDto(true, "")));
        var request = new AdminSettingsResource.Configuration();
        request.contexts = List.of(context);
        String main = ActionTemplates.templateKey(NotificationAction.MENTION, NotificationChannel.MATTERMOST);
        String shortKey = ActionTemplates.templateKeyNoText(NotificationAction.MENTION, NotificationChannel.MATTERMOST);
        request.settings = Map.of();
        assertEquals(400, resource.configure(request, tag).getStatus());
        context.setTemplates(Map.of(main, "main"));
        assertEquals(400, resource.configure(request, tag).getStatus());
        verify(adminSettingsService, never()).setAllIfUnchanged(anyMap(), anyMap());
        context.setTemplates(Map.of(main, "{bad}", shortKey, "short"));
        assertEquals(400, resource.configure(request, tag).getStatus());
        context.setTemplates(Map.of(main, "{issueKey}", shortKey, "short"));
        Response result = resource.configure(request, tag);
        assertEquals(String.valueOf(result.getEntity()), 200, result.getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(v ->
                ru.my.model.ProjectContexts.parse(v.get(ru.my.model.ProjectContexts.KEY)).get(0).templates().equals(context.getTemplates())));
    }


    @Test
    public void mandatoryChannelMustBeKnownAndEnabled() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        String key = NotificationChannel.REQUIRED_KEY;
        assertEquals(400, resource.set(Map.of(key, "INVALID")).getStatus());
        assertEquals(400, resource.set(Map.of(key, "EMAIL")).getStatus());
        when(adminSettingsService.get("email.enabled", "false")).thenReturn("true");
        assertEquals(204, resource.set(Map.of(key, "EMAIL")).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(m -> "EMAIL".equals(m.get(key))));
        when(adminSettingsService.get(key, "")).thenReturn("EMAIL");
        assertEquals(400, resource.set(Map.of("email.enabled", "false")).getStatus());
        when(adminSettingsService.get("mattermost.enabled", "false")).thenReturn("true");
        assertEquals(204, resource.set(Map.of("email.enabled", "false", key, "MATTERMOST")).getStatus());
    }

    @Test
    public void getReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);
        assertEquals(401, resource.get().getStatus());
    }

    @Test
    public void getReturns403ForNonAdmin() {
        when(authContext.getLoggedInUser()).thenReturn(regular);
        assertEquals(403, resource.get().getStatus());
    }

    @Test
    public void getReturnsAllKnownKeysForAdmin() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = resource.get();

        assertEquals(200, response.getStatus());
        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) response.getEntity();
        assertEquals(AdminSettingsResource.KNOWN_KEYS.size(), body.size());
        for (String key : AdminSettingsResource.KNOWN_KEYS) {
            assertTrue("Ключ отсутствует в ответе: " + key, body.containsKey(key));
        }
    }

    @Test
    public void getReturnsEmptyStringForSecretRegardlessOfStoredValue() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get(ChannelKeys.MATTERMOST_TOKEN, "")).thenReturn("real-token");

        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) resource.get().getEntity();

        assertEquals("", body.get(ChannelKeys.MATTERMOST_TOKEN));
    }

    @Test
    public void getReturnsIsTrueWhenSecretIsSet() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get(ChannelKeys.MATTERMOST_TOKEN, "")).thenReturn("real-token");

        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) resource.get().getEntity();

        assertEquals("true", body.get(ChannelKeys.MATTERMOST_TOKEN + AdminSettingsResource.IS_SET_SUFFIX));
    }

    @Test
    public void getReturnsTrueForBothIsSetKeysWhenBothSecretsAreSet() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get(ChannelKeys.MATTERMOST_TOKEN, "")).thenReturn("mm-token");
        when(adminSettingsService.get(ChannelKeys.TELEGRAM_BOT_TOKEN, "")).thenReturn("tg-token");

        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) resource.get().getEntity();

        assertEquals("true", body.get(ChannelKeys.MATTERMOST_TOKEN + AdminSettingsResource.IS_SET_SUFFIX));
        assertEquals("true", body.get(ChannelKeys.TELEGRAM_BOT_TOKEN + AdminSettingsResource.IS_SET_SUFFIX));
        assertEquals("", body.get(ChannelKeys.MATTERMOST_TOKEN));
        assertEquals("", body.get(ChannelKeys.TELEGRAM_BOT_TOKEN));
    }

    @Test
    public void getReturnsIsFalseWhenSecretIsNotSet() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get(ChannelKeys.TELEGRAM_BOT_TOKEN, "")).thenReturn("");

        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) resource.get().getEntity();

        assertEquals("false", body.get(ChannelKeys.TELEGRAM_BOT_TOKEN + AdminSettingsResource.IS_SET_SUFFIX));
        assertEquals("", body.get(ChannelKeys.TELEGRAM_BOT_TOKEN));
    }

    @Test
    public void getReturnsBotIdAsPlainText() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get(ChannelKeys.MATTERMOST_BOT_ID, "")).thenReturn("bot-abc-123");

        @SuppressWarnings("unchecked")
        Map<String, String> body = (Map<String, String>) resource.get().getEntity();

        assertEquals("bot-abc-123", body.get(ChannelKeys.MATTERMOST_BOT_ID));
    }


    @Test
    public void putReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);
        assertEquals(401, resource.set(Map.of("email.enabled", "true")).getStatus());
    }

    @Test
    public void putReturns403ForNonAdmin() {
        when(authContext.getLoggedInUser()).thenReturn(regular);
        assertEquals(403, resource.set(Map.of("email.enabled", "true")).getStatus());
    }

    @Test
    public void putReturns400WhenBodyIsEmpty() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(400, resource.set(null).getStatus());
        assertEquals(400, resource.set(Map.of()).getStatus());
    }

    @Test
    public void putSavesKnownKeysAndReturns204() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = resource.set(Map.of(
                "email.enabled", "false",
                ChannelKeys.MATTERMOST_TOKEN, "secret123"
        ));

        assertEquals(204, response.getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get("email.enabled"), "false")));
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get(ChannelKeys.MATTERMOST_TOKEN), "secret123")));
    }

    @Test
    public void putReturns400ForInvalidBooleanValue() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        assertEquals(400, resource.set(Map.of("email.enabled", "yes")).getStatus());
        assertEquals(400, resource.set(Map.of("mattermost.enabled", "1")).getStatus());
    }

    @Test
    public void putAcceptsValidBooleanValues() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        assertEquals(204, resource.set(Map.of(ActionTemplates.WATCHERS_ENABLED_KEY, "true")).getStatus());
        assertEquals(204, resource.set(Map.of("mattermost.enabled", "false")).getStatus());
    }

    /**
     * Входящий запрос включает ранее отключённый канал. Без успешной проверки этих параметров сервер
     * должен отклонить изменение.
     */
    @Test
    public void putRejectsEnablingChannelWithoutTest() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = resource.set(Map.of("telegram.enabled", "true"));

        assertEquals(400, response.getStatus());
        verify(adminSettingsService, never()).set(eq("telegram.enabled"), anyString());
    }

    /**
     * Сохраняем те же параметры, с которыми прошла пробная отправка. Повторять проверку перед включением
     * канала не требуется.
     */
    @Test
    public void putEnablesChannelAfterSuccessfulTest() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get(ChannelKeys.TELEGRAM_BOT_TOKEN, "")).thenReturn("123:ABC");
        rememberTest();

        assertEquals(204, resource.set(Map.of("telegram.enabled", "true")).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get("telegram.enabled"), "true")));
    }

    /**
     * Между проверкой и сохранением токен изменился. Предыдущий отпечаток не должен разрешать включение
     * новой конфигурации.
     */
    @Test
    public void putRejectsEnablingWithConfigThatWasNotTested() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get(ChannelKeys.TELEGRAM_BOT_TOKEN, "")).thenReturn("123:ABC");
        rememberTest();

        Response response = resource.set(Map.of(
                "telegram.enabled", "true",
                ChannelKeys.TELEGRAM_BOT_TOKEN, "другой:токен"));

        assertEquals(400, response.getStatus());
        verify(adminSettingsService, never()).set(eq("telegram.enabled"), anyString());
    }

    /**
     * Канал уже включён в сохранённых настройках. Проверка перехода во включённое состояние не должна
     * блокировать обычную правку домена.
     */
    @Test
    public void putAllowsEditingAlreadyEnabledChannel() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get("mattermost.enabled", "false")).thenReturn("true");

        Response response = resource.set(Map.of(
                "mattermost.enabled", "true",
                ChannelKeys.MATTERMOST_DOMAIN, "https://mm.example.com"));

        assertEquals(204, response.getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get(ChannelKeys.MATTERMOST_DOMAIN), "https://mm.example.com")));
    }

    /**
     * Кеш не принимает null в качестве значения. Проверяем отказ до записи, чтобы следующая попытка
     * чтения не завершилась ошибкой.
     */
    @Test
    public void putReturns400ForNullValue() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        Map<String, String> body = new java.util.LinkedHashMap<>();
        body.put(ChannelKeys.MATTERMOST_DOMAIN, null);

        assertEquals(400, resource.set(body).getStatus());
        verify(adminSettingsService, never()).set(anyString(), any());
    }

    @Test
    public void putIgnoresUnknownKeys() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.set(Map.of("unknown.key", "value", "email.enabled", "false"));

        verify(adminSettingsService, never()).set(eq("unknown.key"), any());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get("email.enabled"), "false")));
    }

    @Test
    public void putDoesNotOverwriteSecretWithBlankValue() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.set(Map.of(ChannelKeys.MATTERMOST_TOKEN, "", "email.enabled", "false"));

        verify(adminSettingsService, never()).set(eq(ChannelKeys.MATTERMOST_TOKEN), any());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get("email.enabled"), "false")));
    }

    @Test
    public void putSavesSecretWhenNewValueProvided() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.set(Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123456:ABC-DEF"));

        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get(ChannelKeys.TELEGRAM_BOT_TOKEN), "123456:ABC-DEF")));
    }

    @Test
    public void putIgnoresIsSetKeys() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.set(Map.of(ChannelKeys.MATTERMOST_TOKEN + AdminSettingsResource.IS_SET_SUFFIX, "true"));

        verify(adminSettingsService, never()).set(anyString(), anyString());
    }

    @Test
    public void putIgnoresIsSetKeyButSavesOtherKeysInSameRequest() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.set(Map.of(
                ChannelKeys.MATTERMOST_TOKEN + AdminSettingsResource.IS_SET_SUFFIX, "true",
                "email.enabled", "false"
        ));

        verify(adminSettingsService, never()).set(eq(ChannelKeys.MATTERMOST_TOKEN + AdminSettingsResource.IS_SET_SUFFIX), any());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get("email.enabled"), "false")));
    }

    @Test
    public void putAllowsClearingNonSecretFieldWithEmptyString() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.set(Map.of(ChannelKeys.MATTERMOST_DOMAIN, ""));

        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get(ChannelKeys.MATTERMOST_DOMAIN), "")));
    }


    @Test
    public void rejectsGlobalTemplateWrites() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        String key = ActionTemplates.templateKey(NotificationAction.MENTION, NotificationChannel.TELEGRAM);
        assertEquals(400, resource.set(Map.of(key, "{issueKey}")).getStatus());
        verify(adminSettingsService, never()).setAllIfUnchanged(anyMap(), anyMap());
    }


    /**
     * Для нового переключателя в базе может отсутствовать строка. Сервер должен вернуть форме допустимое
     * значение, которое можно передать обратно при сохранении.
     */
    @Test
    public void getAsksFalseAsDefaultForBooleanKeys() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.get();

        verify(adminSettingsService).get("mattermost.enabled", "false");
        verify(adminSettingsService).get(ActionTemplates.WATCHERS_ENABLED_KEY, "false");
        verify(adminSettingsService).get(ChannelKeys.MATTERMOST_DOMAIN, "");
    }

    /**
     * Старая форма может отправить пустую строку вместо значения переключателя. Пропускаем такой ключ,
     * чтобы сохранить совместимость при обновлении плагина.
     */
    @Test
    public void putIgnoresBlankBooleanInsteadOfRejecting() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        String enabledKey = "mattermost.enabled";

        Map<String, String> body = new java.util.LinkedHashMap<>();
        body.put(enabledKey, "");
        body.put(ChannelKeys.MATTERMOST_DOMAIN, "https://mm.example.com");

        Response response = resource.set(body);

        assertEquals(204, response.getStatus());
        verify(adminSettingsService, never()).set(eq(enabledKey), anyString());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get(ChannelKeys.MATTERMOST_DOMAIN), "https://mm.example.com")));
    }

    /**
     * Клиент строит адрес запроса из сохранённого домена. Проверяем отказ при сохранении, чтобы ошибка
     * не обнаружилась только во время рассылки.
     */
    @Test
    public void putReturns400WhenMattermostDomainIsNotAbsoluteUrl() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(400, resource.set(Map.of(ChannelKeys.MATTERMOST_DOMAIN, "mm.example.com")).getStatus());
        assertEquals(400, resource.set(Map.of(ChannelKeys.MATTERMOST_DOMAIN, "https://mm example.com")).getStatus());
    }

    @Test
    public void putAcceptsAbsoluteMattermostDomain() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(204, resource.set(Map.of(ChannelKeys.MATTERMOST_DOMAIN, "https://mm.example.com")).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get(ChannelKeys.MATTERMOST_DOMAIN), "https://mm.example.com")));
    }

    @Test
    public void stripsTrailingSlashesBeforeSavingServerUrl() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(204, resource.set(Map.of(ChannelKeys.MATTERMOST_DOMAIN, "https://mm.example.com/")).getStatus());
        assertEquals(204, resource.set(Map.of(ChannelKeys.MATTERMOST_DOMAIN, " http://host:8065/chat// ")).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values ->
                "https://mm.example.com".equals(values.get(ChannelKeys.MATTERMOST_DOMAIN))));
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values ->
                "http://host:8065/chat".equals(values.get(ChannelKeys.MATTERMOST_DOMAIN))));
        assertEquals(400, resource.set(Map.of(ChannelKeys.MATTERMOST_DOMAIN, "/")).getStatus());
    }


    @Test
    public void testReturns403ForNonAdmin() {
        when(authContext.getLoggedInUser()).thenReturn(regular);
        assertEquals(403, resource.test(request(TELEGRAM, Map.of())).getStatus());
        verify(telegramSender, never()).sendTest(any(), anyString(), anyMap());
    }

    @Test
    public void testReturns400ForUnknownChannel() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(400, resource.test(request("ICQ", Map.of())).getStatus());
    }

    /**
     * Известный канал может остаться без зарегистрированного отправщика. Проверяем, что администратор
     * получит объяснение вместо внутренней ошибки сервера.
     */
    @Test
    public void testReturns400WhenChannelHasNoSender() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(400, resource.test(request("MATTERMOST", Map.of())).getStatus());
    }

    @Test
    public void testSendsMessageToRequestingAdmin() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = resource.test(request("TELEGRAM",
                Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC")));

        assertEquals(200, response.getStatus());
        verify(telegramSender).sendTest(eq(admin), eq(TestMessages.forChannel(NotificationChannel.TELEGRAM, admin.getDisplayName())),
                argThat(settings -> "123:ABC".equals(settings.get(ChannelKeys.TELEGRAM_BOT_TOKEN)) && !settings.containsKey("какой-то.мусор")));
    }

    /**
     * Проверяем параметры подключения до их сохранения. В базе должен измениться только отпечаток
     * успешной проверки.
     */
    @Test
    public void testSavesOnlyTestedMarker() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.test(request(TELEGRAM, Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC")));

        verify(adminSettingsService, never()).set(eq(ChannelKeys.TELEGRAM_BOT_TOKEN), anyString());
        verify(adminSettingsService, never()).set(eq("telegram.enabled"), anyString());
        verify(adminSettingsService).set(
                eq(AdminSettingsResource.testedKey(NotificationChannel.TELEGRAM)), anyString());
    }

    /**
     * Лишние поля запроса не относятся к проверке канала. Отправщик должен получить только разрешённые
     * параметры подключения.
     */
    @Test
    public void testPassesOnlyKnownKeysToSender() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Map<String, String> form = new java.util.LinkedHashMap<>();
        form.put(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC");
        form.put("какой-то.мусор", "значение");
        form.put(ChannelKeys.TELEGRAM_BOT_USERNAME, "   ");

        resource.test(request(TELEGRAM, form));

        verify(telegramSender).sendTest(eq(admin), eq(TestMessages.forChannel(NotificationChannel.TELEGRAM, admin.getDisplayName())),
                argThat(settings -> "123:ABC".equals(settings.get(ChannelKeys.TELEGRAM_BOT_TOKEN)) && !settings.containsKey("какой-то.мусор")));
    }

    @Test
    public void testSendsToChosenJiraUser() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        MockApplicationUser target = new MockApplicationUser("jdoe");
        when(userManager.getUserByName("jdoe")).thenReturn(target);

        Response response = resource.test(request(Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC"), "user", "jdoe"));

        assertEquals(200, response.getStatus());
        verify(telegramSender).sendTest(eq(target), anyString(), anyMap());
    }

    /**
     * Администратор может указать ключ пользователя вместо логина. Проверяем поиск по ключу, когда по
     * логину совпадений нет.
     */
    @Test
    public void testFindsJiraUserByKeyWhenNameDoesNotMatch() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        MockApplicationUser target = new MockApplicationUser("jdoe");
        when(userManager.getUserByName("JIRAUSER10100")).thenReturn(null);
        when(userManager.getUserByKey("JIRAUSER10100")).thenReturn(target);

        assertEquals(200, resource.test(request(Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC"), "user", "JIRAUSER10100")).getStatus());
        verify(telegramSender).sendTest(eq(target), anyString(), anyMap());
    }

    @Test
    public void testReturns400WhenJiraUserNotFound() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = resource.test(request(Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC"), "user", "нет-такого"));

        assertEquals(400, response.getStatus());
        verify(telegramSender, never()).sendTest(any(), anyString(), anyMap());
    }

    @Test
    public void testTelegramByExplicitChatId() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(400, resource.test(request(Map.of(), "chatId", "@bad")).getStatus());
        assertEquals(200, resource.test(request(Map.of(), "chatId", " -12345 ")).getStatus());
        verify(telegramSender).sendTestTo(eq("-12345"), anyString(), anyMap());
    }

    @Test
    public void testSendsToPlainEmailAddress() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = resource.test(request(Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC"), "email", "qa@example.com"));

        assertEquals(200, response.getStatus());
        verify(telegramSender).sendTestTo(eq("qa@example.com"), anyString(), anyMap());
    }

    @Test
    public void testReturns400ForMalformedEmail() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = resource.test(request(Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC"), "email", "куда-то"));

        assertEquals(400, response.getStatus());
        verify(telegramSender, never()).sendTestTo(anyString(), anyString(), anyMap());
    }

    /**
     * Не каждый канал принимает произвольный адрес. При неподдерживаемом способе проверки сервер должен
     * сообщить причину отказа администратору.
     */
    @Test
    public void testReturns400WhenChannelCannotSendToAddress() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        doThrow(new UnsupportedOperationException("Канал TELEGRAM умеет проверку только на пользователя Jira"))
                .when(telegramSender).sendTestTo(anyString(), anyString(), anyMap());

        Response response = resource.test(request(Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC"), "email", "qa@example.com"));

        assertEquals(400, response.getStatus());
        assertEquals("Канал TELEGRAM умеет проверку только на пользователя Jira",
                ((Map<?, ?>) response.getEntity()).get("error"));
    }

    @Test
    public void testReturns400ForUnknownRecipientType() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        assertEquals(400, resource.test(request(Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, "123:ABC"), "всем", "")).getStatus());
    }

    /**
     * Пробное письмо должно отличаться от уведомления о задаче. Проверяем и тему в списке входящих, и
     * содержимое самого письма.
     */
    @Test
    public void emailTestUsesItsOwnLetter() {
        String letter = TestMessages.forChannel(NotificationChannel.EMAIL, "Иван");

        assertTrue(letter.contains("Иван"));
        assertTrue(letter.contains("проверочное письмо"));
        assertTrue(letter.startsWith("<html><body"));
        assertTrue(letter.endsWith("</body></html>"));
    }

    /**
     * Каналы поддерживают разные правила разметки. Проверяем выбор формата для Markdown, HTML Telegram и
     * почтового клиента.
     */
    @Test
    public void testMessageMarkupMatchesChannel() {
        assertTrue(TestMessages.forChannel(NotificationChannel.MATTERMOST, "Иван")
                .startsWith("**Issue Notifier"));
        assertTrue(TestMessages.forChannel(NotificationChannel.TELEGRAM, "Иван")
                .startsWith("<b>Issue Notifier"));
        assertTrue(TestMessages.forChannel(NotificationChannel.EMAIL, "Иван")
                .startsWith("<html><body"));
    }

    /**
     * В имени администратора есть угловая скобка. Telegram должен получить её как текст внутри
     * сообщения, а не как начало тега.
     */
    @Test
    public void telegramTestEscapesInitiatorName() {
        assertTrue(TestMessages.forChannel(NotificationChannel.TELEGRAM, "<Иван>")
                .contains("&lt;Иван&gt;"));
        assertTrue(TestMessages.forChannel(NotificationChannel.MATTERMOST, "<Иван>")
                .contains("<Иван>"));
    }

    /**
     * Сбой внешнего канала допустим при проверке настроек. Форма должна получить объяснение в
     * предусмотренном для неё формате ответа.
     */
    @Test
    public void testReturns400WithChannelErrorMessage() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        doThrow(new IllegalStateException("Токен не подошёл"))
                .when(telegramSender).sendTest(any(), anyString(), anyMap());

        Response response = resource.test(request(TELEGRAM, Map.of()));

        assertEquals(400, response.getStatus());
        assertEquals("Токен не подошёл", ((Map<?, ?>) response.getEntity()).get("error"));
    }

    @Test
    public void defaultsDisableOptionalFeatures() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Map<?, ?> settings = (Map<?, ?>) resource.get().getEntity();
        assertEquals("false", settings.get(AdminSettingsService.DELEGATION_ENABLED_KEY));
        for (String action : List.of("assigned", "closed", "commentAdded")) {
            assertEquals("false", settings.get("features." + action));
        }
        assertFalse(settings.containsKey("features.mention"));
        assertEquals("false", settings.get(ActionTemplates.WATCHERS_ENABLED_KEY));
    }

    @Test
    public void testingDefaultsToProdAndValidatesOptions() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        Map<?, ?> settings = (Map<?, ?>) resource.get().getEntity();
        assertEquals("prod", settings.get("testing.environment"));
        assertEquals("false", settings.get("testing.selfMention"));
        assertEquals("false", settings.get("testing.stripPrefix"));
        assertEquals("stg", settings.get("testing.prefix"));
        assertEquals(400, resource.set(Map.of("testing.environment", "unknown")).getStatus());
        assertEquals(400, resource.set(Map.of("testing.prefix", "@")).getStatus());
        assertEquals(400, resource.set(Map.of("testing.selfMention", "yes")).getStatus());
        Map<String, String> stage = Map.of("testing.environment", "stage", "testing.selfMention", "true",
                "testing.prefix", "stg.", "testing.stripPrefix", "true");
        assertEquals(204, resource.set(stage).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), eq(stage));
    }

    @Test
    public void putDisablesDelegation() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        String key = AdminSettingsService.DELEGATION_ENABLED_KEY;
        assertEquals(400, resource.set(Map.of(key, "invalid")).getStatus());
        assertEquals(204, resource.set(Map.of(key, "false")).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> "false".equals(values.get(key))));
    }

    @Test
    public void putSavesWatchersEnabled() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        assertEquals(204, resource.set(Map.of(ActionTemplates.WATCHERS_ENABLED_KEY, "true")).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get(ActionTemplates.WATCHERS_ENABLED_KEY), "true")));
    }

    /**
     * Прежний ключ задавал обратный смысл переключателя. Проверяем, что запрос старого клиента не
     * изменит текущую настройку.
     */
    @Test
    public void putIgnoresLegacyWatchersDisabledKey() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        resource.set(Map.of("watchers.disabled", "true"));

        verify(adminSettingsService, never()).set(eq("watchers.disabled"), any());
    }


    @Test
    public void putRejectsUnknownCommentTextMode() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(400, resource.set(Map.of(CommentTextMode.KEY, "иногда")).getStatus());
    }

    @Test
    public void putAcceptsKnownCommentTextMode() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(204, resource.set(Map.of(CommentTextMode.KEY, "shown")).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), argThat(values -> java.util.Objects.equals(values.get(CommentTextMode.KEY), "shown")));
    }

    @Test
    public void defaultCommentModeIsUserChoice() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        @SuppressWarnings("unchecked")
        Map<String, String> settings = (Map<String, String>) resource.get().getEntity();

        assertEquals(CommentTextMode.USER.key(), settings.get(CommentTextMode.KEY));
    }

    /**
     * Для проверки включения нужен отпечаток фактической конфигурации. Получаем его через пробную
     * отправку, чтобы тест не дублировал алгоритм ресурса.
     */
    private void rememberTest() {
        String key = AdminSettingsResource.testedKey(NotificationChannel.TELEGRAM);
        resource.test(request(TELEGRAM, Map.of()));
        ArgumentCaptor<String> marker = ArgumentCaptor.forClass(String.class);
        verify(adminSettingsService).set(eq(key), marker.capture());
        when(adminSettingsService.get(key, "")).thenReturn(marker.getValue());
    }

    /**
     * Собирает параметры пробной отправки без изменения сохранённых настроек канала.
     *
     * @param settings общие настройки плагина
     * @param recipientType способ адресации проверочного сообщения
     * @param recipient фактический получатель сообщения
     * @return тело запроса для проверки канала
     */
    private static ChannelTestDto request(Map<String, String> settings,
                                         String recipientType, String recipient) {
        ChannelTestDto dto = request(TELEGRAM, settings);
        dto.setRecipientType(recipientType);
        dto.setRecipient(recipient);
        return dto;
    }

    /**
     * Собирает параметры пробной отправки без изменения сохранённых настроек канала.
     *
     * @param channel канал, для которого выполняется операция
     * @param settings общие настройки плагина
     * @return тело запроса для проверки канала
     */
    private static ChannelTestDto request(String channel, Map<String, String> settings) {
        ChannelTestDto dto = new ChannelTestDto();
        dto.setChannel(channel);
        dto.setSettings(settings);
        return dto;
    }

    @Test
    public void staleUserListCannotReenableAccessEvenWithCombinedContextSave() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        doReturn(Map.of(UserAccess.DISABLED, "true", UserAccess.ALL, "false", UserAccess.KEY, "alice"))
                .when(adminSettingsService).snapshot();
        var request = new AdminSettingsResource.Configuration();
        request.contexts = List.of();
        request.settings = Map.of(UserAccess.DISABLED, "false", UserAccess.KEY, "alice\nbob",
                "expected.access.all", "false", "expected.access.disabled", "false", "expected.access.userKeys", "alice");
        assertEquals(409, resource.set(request.settings).getStatus());
        assertEquals(409, resource.configure(request, "current").getStatus());
        verify(adminSettingsService, never()).setAllIfUnchanged(anyMap(), anyMap());
    }

    @Test
    public void firstInstallIsOffButExistingAccessIsPreserved() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        doReturn(Map.of(), Map.of(UserAccess.ALL, "true"), Map.of(UserAccess.KEY, "jdoe"))
                .when(adminSettingsService).snapshot();
        assertEquals("true", ((Map<?, ?>) resource.get().getEntity()).get(UserAccess.DISABLED));
        assertEquals("false", ((Map<?, ?>) resource.get().getEntity()).get(UserAccess.DISABLED));
        assertEquals("false", ((Map<?, ?>) resource.get().getEntity()).get(UserAccess.DISABLED));
        assertEquals(409, resource.set(Map.of(UserAccess.DISABLED, "true")).getStatus());
        assertEquals(409, resource.set(Map.of(UserAccess.KEY, "alice", "expected.access.all", "false",
                "expected.access.disabled", "true", "expected.access.userKeys", "")).getStatus());
        assertEquals(204, resource.set(Map.of(UserAccess.DISABLED, "true", "expected.access.all", "false",
                "expected.access.disabled", "false", "expected.access.userKeys", "jdoe")).getStatus());
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), eq(Map.of(UserAccess.DISABLED, "true")));
        assertEquals(400, resource.set(Map.of(UserAccess.DISABLED, "invalid")).getStatus());
    }
}
