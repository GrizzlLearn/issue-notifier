package ru.my.test.rest;

import ru.my.rest.PickerItemDto;
import ru.my.rest.ProjectPickerResource;

import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.project.MockProject;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.project.ProjectManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.user.MockApplicationUser;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import javax.ws.rs.core.Response;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Проверяет поиск среди доступных пользователю проектов. Список для формы и разрешение сохранённых
 * ключей должны учитывать права текущего пользователя.
 */
@RunWith(MockitoJUnitRunner.class)
public class ProjectPickerResourceTest {

    @Mock private JiraAuthenticationContext authContext;
    @Mock private ProjectManager projectManager;
    @Mock private PermissionManager permissionManager;

    private ProjectPickerResource resource;
    private final MockApplicationUser user = new MockApplicationUser("jdoe");

    @Mock private ru.my.api.AdminSettingsService settings;

    @Before
    public void setUp() {
        org.mockito.Mockito.lenient().when(settings.get(ru.my.impl.UserAccess.KEY, "")).thenReturn("jdoe");
        resource = new ProjectPickerResource(authContext, projectManager, permissionManager, settings, org.mockito.Mockito.mock(com.atlassian.jira.security.GlobalPermissionManager.class));
    }

    @Test
    public void searchReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);

        assertEquals(401, resource.search("proj").getStatus());
        verify(permissionManager, never()).getProjects(any(), any(com.atlassian.jira.user.ApplicationUser.class));
    }

    @Test
    public void searchFiltersByKeyAndName() {
        loggedIn(project("PROJ", "Портал"), project("SD", "Служба поддержки"));

        assertEquals(List.of("SD"), keysOf(resource.search("поддержк")));
        assertEquals(List.of("PROJ"), keysOf(resource.search("proj")));
    }

    /**
     * При открытии списка поисковая строка ещё пуста. Показываем все доступные проекты, не расширяя
     * права пользователя.
     */
    @Test
    public void emptyQueryReturnsEverythingAvailable() {
        loggedIn(project("PROJ", "Портал"), project("SD", "Служба поддержки"));

        assertEquals(List.of("PROJ", "SD"), keysOf(resource.search(null)));
    }

    /**
     * Jira уже учитывает права при получении проектов. Проверяем, что ввод каждого символа не запускает
     * отдельную проверку для каждого проекта установки.
     */
    @Test
    public void asksJiraForAvailableProjectsOnly() {
        loggedIn(project("PROJ", "Портал"));

        resource.search("");

        verify(permissionManager).getProjects(ProjectPermissions.BROWSE_PROJECTS, user);
        verify(projectManager, never()).getProjectObjects();
    }

    @Test
    public void searchLimitsResults() {
        Project[] many = new Project[50];
        for (int i = 0; i < many.length; i++) {
            many[i] = project("P" + i, "Проект " + i);
        }
        loggedIn(many);

        @SuppressWarnings("unchecked")
        List<PickerItemDto> items = (List<PickerItemDto>) resource.search("").getEntity();
        assertEquals(20, items.size());
    }

    @Test
    public void resolveReturns404ForProjectWithoutPermission() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        Project project = project("PROJ", "Портал");
        when(projectManager.getProjectObjByKey("PROJ")).thenReturn(project);
        when(permissionManager.hasPermission(eq(ProjectPermissions.BROWSE_PROJECTS), eq(project), eq(user)))
                .thenReturn(false);

        assertEquals(404, resource.resolve("PROJ").getStatus());
    }

    @Test
    public void resolveReturnsLabelWithKey() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        Project project = project("PROJ", "Портал");
        when(projectManager.getProjectObjByKey("PROJ")).thenReturn(project);
        when(permissionManager.hasPermission(eq(ProjectPermissions.BROWSE_PROJECTS), eq(project), eq(user)))
                .thenReturn(true);

        PickerItemDto item = (PickerItemDto) resource.resolve("PROJ").getEntity();

        assertEquals("PROJ", item.getValue());
        assertTrue(item.getLabel().contains("Портал"));
        assertTrue(item.getLabel().contains("PROJ"));
    }

    @Test
    public void resolveReturns404WhenProjectDoesNotExist() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(projectManager.getProjectObjByKey("NOPE")).thenReturn(null);

        assertEquals(404, resource.resolve("NOPE").getStatus());
    }

    /**
     * Открывает пользователю доступ к заданному списку проектов для проверки поиска.
     *
     * @param projects ключи выбранных проектов
     */
    private void loggedIn(Project... projects) {
        when(authContext.getLoggedInUser()).thenReturn(user);
        lenient().when(permissionManager.getProjects(ProjectPermissions.BROWSE_PROJECTS, user))
                .thenReturn(List.of(projects));
    }

    /**
     * Создаёт проект для проверки доступности и отображения в справочнике Jira.
     *
     * @param key ключ проекта Jira
     * @param name название объекта в интерфейсе Jira
     * @return проект с заданным ключом и названием
     */
    private static Project project(String key, String name) {
        MockProject project = new MockProject(1L, key);
        project.setName(name);
        return project;
    }

    /**
     * Извлекает ключи из результатов поиска независимо от отображаемых подписей.
     *
     * @param response ответ REST, который проверяет тест
     * @return ключи проектов в порядке ответа
     */
    @SuppressWarnings("unchecked")
    private static List<String> keysOf(Response response) {
        return ((List<PickerItemDto>) response.getEntity()).stream()
                .map(PickerItemDto::getValue)
                .collect(java.util.stream.Collectors.toList());
    }
}
