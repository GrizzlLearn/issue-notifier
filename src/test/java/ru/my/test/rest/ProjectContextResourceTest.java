package ru.my.test.rest;

import ru.my.rest.ProjectContextDto;
import ru.my.rest.ProjectContextResource;

import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.MockApplicationUser;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import ru.my.api.AdminSettingsService;
import ru.my.model.NotificationAction;
import ru.my.model.ProjectContext;
import ru.my.model.ProjectContexts;

import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Различает перемещение и копирование правил. Перестановка сохраняет связь с историей, а копия или
 * повторная активация не должна создавать рассылки за прошлые периоды.
 */
@RunWith(MockitoJUnitRunner.class)
public class ProjectContextResourceTest {

    @Mock private JiraAuthenticationContext authContext;
    @Mock private GlobalPermissionManager globalPermissionManager;
    @Mock private AdminSettingsService adminSettingsService;

    private ProjectContextResource resource;
    private final MockApplicationUser admin = new MockApplicationUser("admin");
    private final MockApplicationUser regular = new MockApplicationUser("jdoe");

    @Test
    public void identitySurvivesReorderButCopiesAndReactivationStartNow() {
        var original = new ru.my.model.DigestRule();
        original.id = "stable";
        original.activeFrom = 10;
        var copy = new ru.my.model.DigestRule();
        copy.id = original.id;
        var retained = new ru.my.model.DigestRule();
        retained.id = original.id;
        retained.name = "renamed";
        var rules = List.of(retained, copy);
        ProjectContextResource.assignRuleIds(rules, new java.util.HashMap<>(Map.of("stable", original)), 20);
        assertEquals("stable", retained.id);
        assertEquals(10, retained.activeFrom);
        assertNotNull(copy.id);
        assertNotEquals(retained.id, copy.id);
        assertEquals(20, copy.activeFrom);
        var context = new ProjectContext("default", "", java.util.Set.of(), java.util.Set.of(),
                Map.of(), Map.of(), Map.of(), List.of(copy, retained));
        var parsed = ProjectContexts.parse(ProjectContexts.format(List.of(context))).get(0).digests();
        assertEquals("stable", parsed.get(1).id);
        assertEquals(copy.id, parsed.get(0).id);
        parsed.get(1).enabled = true;
        ProjectContextResource.assignRuleIds(parsed, new java.util.HashMap<>(Map.of("stable", original, copy.id, copy)), 30);
        assertEquals(30, parsed.get(1).activeFrom);
        assertEquals(20, parsed.get(0).activeFrom);
    }

    @Before
    public void setUp() {
        resource = new ProjectContextResource(authContext, globalPermissionManager, adminSettingsService);
        when(adminSettingsService.get(ProjectContexts.KEY, "")).thenReturn("");
        when(adminSettingsService.snapshot()).thenAnswer(call ->
                Map.of(ProjectContexts.KEY, adminSettingsService.get(ProjectContexts.KEY, "")));
        when(adminSettingsService.setAllIfUnchanged(anyMap(), anyMap())).thenReturn(true);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, admin)).thenReturn(true);
    }

    /**
     * Передаёт форму в ресурс с версией настроек для проверки совместимости и конфликтов.
     *
     * @param body содержимое запроса
     * @return ответ на сохранение контекстов
     */
    private Response save(List<ProjectContextDto> body) {
        Response current = resource.get();
        Object tag = current.getMetadata().getFirst("ETag");
        return resource.save(body, tag == null ? null : tag.toString());
    }

    /**
     * Готовит данные редактируемой карточки до преобразования в модель.
     *
     * @param id идентификатор записи
     * @param name название объекта в интерфейсе Jira
     * @param projects ключи выбранных проектов
     * @param categories идентификаторы категорий проектов
     * @return представление контекста для запроса
     */
    private static ProjectContextDto dto(String id, String name, List<String> projects, List<String> categories) {
        ProjectContextDto dto = new ProjectContextDto();
        dto.setId(id);
        dto.setName(name);
        dto.setProjects(projects);
        dto.setCategories(categories);
        return dto;
    }

    /**
     * Читает результат последней записи, чтобы проверить его независимо от ответа REST.
     *
     * @return сохранённые данные контекстов
     */
    private List<ProjectContext> saved() {
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> value = ArgumentCaptor.forClass(Map.class);
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), value.capture());
        return ProjectContexts.parse(value.getValue().get(ProjectContexts.KEY));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void oldTemplatesBecomeIndependentAndClearingDoesNotRestoreGlobalText() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        String key = ru.my.model.ActionTemplates.subjectKey(NotificationAction.MENTION);
        var first = dto("abcdef12", "Разработка", List.of("DEV"), List.of());
        String raw = ProjectContexts.format(List.of(first.toModel(), ProjectContexts.emptyDefault()));
        org.mockito.Mockito.doReturn(Map.of(ProjectContexts.KEY, raw, key, "shared"))
                .when(adminSettingsService).snapshot();
        List<ProjectContextDto> contexts = (List<ProjectContextDto>) resource.get().getEntity();
        assertEquals("shared", contexts.get(0).getTemplates().get(key));
        contexts.get(0).setTemplates(Map.of());
        assertEquals("shared", contexts.get(1).getTemplates().get(key));
        var added = dto(null, "Поддержка", List.of("HELP"), List.of());
        added.setTemplates(Map.of(key, "  own subject  "));
        contexts.add(added);
        assertEquals(200, save(contexts).getStatus());
        var persisted = saved();
        assertEquals("", persisted.get(0).template(key, k -> "shared"));
        assertEquals("  own subject  ", persisted.get(1).templates().get(key));
        assertEquals("shared", persisted.get(2).templates().get(key));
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

    /**
     * В новой установке нет пользовательских контекстов. Встроенный раздел всё равно должен позволять
     * настроить правила для остальных проектов.
     */
    @Test
    public void getReturnsDefaultContextOnEmptySettings() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.get(ProjectContexts.KEY, "")).thenReturn("");

        Response response = resource.get();

        assertEquals(200, response.getStatus());
        @SuppressWarnings("unchecked")
        List<ProjectContextDto> body = (List<ProjectContextDto>) response.getEntity();
        assertEquals(1, body.size());
        assertEquals(ProjectContexts.DEFAULT_ID, body.get(0).getId());
    }

    @Test
    public void putReturns403ForNonAdmin() {
        when(authContext.getLoggedInUser()).thenReturn(regular);
        assertEquals(403, save(List.of()).getStatus());
        verify(adminSettingsService, never()).setAllIfUnchanged(anyMap(), anyMap());
    }

    @Test
    public void putReturns400WhenBodyIsNull() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(400, save(null).getStatus());
    }

    @Test
    public void putAssignsIdToNewContext() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        assertEquals(200, save(List.of(
                dto(null, "Категория А", List.of("HELP"), List.of()))).getStatus());

        List<ProjectContext> contexts = saved();
        assertEquals(2, contexts.size());
        assertTrue("id выдаёт сервер", contexts.get(0).id().matches("[0-9a-f]{8}"));
        assertEquals("Категория А", contexts.get(0).name());
        assertTrue(contexts.get(1).isDefault());
    }

    /**
     * Идентификатор связывает контекст с его настройками. Правка существующей записи не должна создавать
     * новый контекст.
     */
    @Test
    public void putKeepsExistingId() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        save(List.of(dto("a1b2c3d4", "Портал", List.of("HELP"), List.of())));

        assertEquals("a1b2c3d4", saved().get(0).id());
    }

    @Test
    public void putReturns400WhenNameIsEmpty() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        assertEquals(400, save(List.of(dto(null, "  ", List.of("HELP"), List.of()))).getStatus());
        verify(adminSettingsService, never()).setAllIfUnchanged(anyMap(), anyMap());
    }

    @Test
    public void putReturns400WhenNameIsTooLong() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        String name = "и".repeat(ProjectContextResource.MAX_NAME + 1);

        assertEquals(400, save(List.of(dto(null, name, List.of(), List.of()))).getStatus());
    }

    @Test
    public void putReturns400WhenProjectIsInTwoContexts() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = save(List.of(
                dto(null, "Первый", List.of("HELP"), List.of()),
                dto(null, "Второй", List.of("HELP"), List.of())));

        assertEquals(400, response.getStatus());
        verify(adminSettingsService, never()).setAllIfUnchanged(anyMap(), anyMap());
    }

    @Test
    public void putReturns400WhenCategoryIsInTwoContexts() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = save(List.of(
                dto(null, "Первый", List.of(), List.of("10000")),
                dto(null, "Второй", List.of(), List.of("10000"))));

        assertEquals(400, response.getStatus());
    }

    @Test
    public void putReturns400WhenTooManyContexts() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        List<ProjectContextDto> body = new ArrayList<>();
        for (int i = 0; i <= ProjectContextResource.MAX_CONTEXTS; i++) {
            body.add(dto(null, "Контекст " + i, List.of("P" + i), List.of()));
        }

        assertEquals(400, save(body).getStatus());
    }

    @Test
    public void putReturns400ForUnknownAction() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        ProjectContextDto dto = dto(null, "Контекст", List.of("HELP"), List.of());
        dto.setActions(Map.of("mentoin", new ProjectContextDto.ActionDto(true, "")));

        assertEquals(400, save(List.of(dto)).getStatus());
    }

    @Test
    public void putSavesActionSettings() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        ProjectContextDto dto = dto(null, "Портал", List.of("HELP"), List.of());
        dto.setActions(Map.of(NotificationAction.CLOSED.key(),
                new ProjectContextDto.ActionDto(true, "reporter,assignee")));
        dto.setClosedStatuses(Map.of("HELP", List.of("10001")));

        save(List.of(dto));

        ProjectContext context = saved().get(0);
        assertTrue(context.isEnabled(NotificationAction.CLOSED));
        assertEquals("reporter,assignee", context.recipients(NotificationAction.CLOSED));
        assertTrue(context.isClosing("HELP", "10001"));
    }

    /**
     * Клиент не передал встроенный раздел. Сервер должен сохранить его настройки при обновлении других
     * контекстов.
     */
    @Test
    public void putKeepsStoredDefaultContextWhenItIsAbsentFromBody() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        String stored = ProjectContexts.format(List.of(new ProjectContext(
                ProjectContexts.DEFAULT_ID, "Остальные проекты", java.util.Set.of(), java.util.Set.of(),
                Map.of(NotificationAction.MENTION.key(), new ProjectContext.ActionSetting(true, "")),
                Map.of())));

        org.mockito.Mockito.doReturn(Map.of(ProjectContexts.KEY, stored,
                "mattermost.enabled", "true",
                ru.my.model.ActionTemplates.templateKey(NotificationAction.MENTION, ru.my.model.NotificationChannel.MATTERMOST), "main",
                ru.my.model.ActionTemplates.templateKeyNoText(NotificationAction.MENTION, ru.my.model.NotificationChannel.MATTERMOST), "short")).when(adminSettingsService).snapshot();
        assertEquals(200, save(List.of(dto(null, "Портал", List.of("HELP"), List.of()))).getStatus());

        ProjectContext defaultContext = ProjectContexts.byId(saved(), ProjectContexts.DEFAULT_ID);
        assertNotNull(defaultContext);
        assertTrue(defaultContext.isEnabled(NotificationAction.MENTION));
    }

    @Test
    public void putSavesDefaultContextSettingsFromBody() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        ProjectContextDto dto = dto(ProjectContexts.DEFAULT_ID, "Остальные проекты", List.of(), List.of());
        dto.setActions(Map.of(NotificationAction.ASSIGNED.key(),
                new ProjectContextDto.ActionDto(true, "")));

        save(List.of(dto));

        ProjectContext defaultContext = ProjectContexts.byId(saved(), ProjectContexts.DEFAULT_ID);
        assertNotNull(defaultContext);
        assertTrue(defaultContext.isEnabled(NotificationAction.ASSIGNED));
    }

    @Test
    public void putReturns400WhenDefaultContextIsListedTwice() {
        when(authContext.getLoggedInUser()).thenReturn(admin);

        Response response = save(List.of(
                dto(ProjectContexts.DEFAULT_ID, "Остальные", List.of(), List.of()),
                dto(ProjectContexts.DEFAULT_ID, "Остальные", List.of(), List.of())));

        assertEquals(400, response.getStatus());
    }
    @Test
    public void putRequiresIfMatchWithoutWriting() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        assertEquals(428, resource.save(List.of(), null).getStatus());
        assertEquals(428, resource.save(List.of(), " ").getStatus());
        verify(adminSettingsService, never()).setAllIfUnchanged(anyMap(), anyMap());
    }

    @Test
    public void staleTagCannotOverwriteUpdatedContexts() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        String oldTag = resource.get().getMetadata().getFirst("ETag").toString();
        when(adminSettingsService.get(ProjectContexts.KEY, "")).thenReturn("[]");
        assertEquals(409, resource.save(List.of(), oldTag).getStatus());
        verify(adminSettingsService, never()).setAllIfUnchanged(anyMap(), anyMap());
    }

    @Test
    public void concurrentChangeDuringSaveReturnsConflict() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        when(adminSettingsService.setAllIfUnchanged(anyMap(), anyMap())).thenReturn(false);
        assertEquals(409, save(List.of()).getStatus());
    }

    @Test
    public void successfulSaveReturnsCanonicalBodyAndTag() {
        when(authContext.getLoggedInUser()).thenReturn(admin);
        Response response = save(List.of(dto(null, "Portal", List.of("HELP"), List.of())));
        assertEquals(200, response.getStatus());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> value = ArgumentCaptor.forClass(Map.class);
        verify(adminSettingsService).setAllIfUnchanged(anyMap(), value.capture());
        when(adminSettingsService.get(ProjectContexts.KEY, "")).thenReturn(value.getValue().get(ProjectContexts.KEY));
        Response loaded = resource.get();
        assertEquals(loaded.getMetadata().getFirst("ETag"), response.getMetadata().getFirst("ETag"));
        assertTrue(response.getEntity() instanceof List<?>);
        List<?> body = (List<?>) response.getEntity();
        assertEquals(2, body.size());
        assertTrue(body.get(0) instanceof ProjectContextDto);
        ProjectContextDto savedDto = (ProjectContextDto) body.get(0);
        assertEquals(ProjectContexts.parse(value.getValue().get(ProjectContexts.KEY)).get(0).id(), savedDto.getId());
        assertEquals("Portal", savedDto.getName());
    }

}
