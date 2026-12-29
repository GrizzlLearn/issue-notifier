package ru.my.rest;

import ru.my.api.AdminSettingsService;
import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import ru.my.impl.UserAccess;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.project.ProjectManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Поиск/резолв проектов для пикера в пользовательских настройках.
 * <p>
 * Бэкенд отдаёт готовые {@code {value,label}} — фронтенд не ходит в REST API самой Jira
 * напрямую. {@link ProjectManager#getProjectObjects()} уже кэшируется Jira внутри,
 * поэтому отдельный кэш с периодическим обновлением на стороне плагина не нужен.
 * <p>
 * Зовётся с вкладки «Наблюдение» в модальном окне пользователя — там выбираются
 * проекты, по которым приходят уведомления об изменениях наблюдаемых задач.
 * Вкладки нет, пока администратор не включил эту рассылку
 * ({@link ru.my.model.ActionTemplates#WATCHERS_ENABLED_KEY}), так что эндпоинт
 * может месяцами не вызываться — это нормально. Админ-страница здесь не при чём:
 * она берёт справочник проектов из {@link ru.my.servlet.AdminPageData}, а не из REST.
 */
@Named
@Path("/projects")
@Produces(MediaType.APPLICATION_JSON)
public class ProjectPickerResource {

    private static final Logger log = LoggerFactory.getLogger(ProjectPickerResource.class);

    private static final int MAX_RESULTS = 20;

    private final JiraAuthenticationContext authContext;
    private final ProjectManager projectManager;
    private final PermissionManager permissionManager;

    private final AdminSettingsService settings;

    private final GlobalPermissionManager permissions;

    /**
     * Подключает поиск проектов от имени текущего пользователя. Результаты ограничены правами Jira и
     * доступом к плагину.
     *
     * @param authContext контекст текущего пользователя Jira
     * @param projectManager справочник проектов Jira
     * @param permissionManager проверка прав пользователя Jira
     * @param settings общие настройки плагина
     * @param permissions проверка прав пользователя Jira
     */
    @Inject
    public ProjectPickerResource(
            @ComponentImport JiraAuthenticationContext authContext,
            @ComponentImport ProjectManager projectManager,
            @ComponentImport PermissionManager permissionManager,
            AdminSettingsService settings,
            @ComponentImport GlobalPermissionManager permissions) {
        this.permissions = permissions;
        this.settings = settings;
        this.authContext = authContext;
        this.projectManager = projectManager;
        this.permissionManager = permissionManager;
    }

    /**
     * Фильтрует доступные текущему пользователю проекты. Пустая строка позволяет открыть список до
     * начала ввода.
     *
     * @param query введённая часть имени или ключа
     * @return варианты выбора с ключами и названиями или ошибка доступа
     */
    @GET
    public Response search(@QueryParam("query") String query) {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!UserAccess.allows(settings, user)
                && !permissions.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();

        log.debug("{} ищет проекты по запросу '{}'", user.getKey(), query);
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        // Jira сразу возвращает доступные пользователю проекты. Избегаем отдельной проверки прав по
        // каждому проекту при каждом изменении поисковой строки.
        List<PickerItemDto> results = permissionManager
                .getProjects(ProjectPermissions.BROWSE_PROJECTS, user).stream()
                .filter(p -> q.isEmpty()
                        || p.getKey().toLowerCase(Locale.ROOT).contains(q)
                        || p.getName().toLowerCase(Locale.ROOT).contains(q))
                .sorted(Comparator.comparing(Project::getName, String.CASE_INSENSITIVE_ORDER))
                .limit(MAX_RESULTS)
                .map(p -> new PickerItemDto(p.getKey(), p.getName() + " (" + p.getKey() + ")"))
                .collect(Collectors.toList());

        return Response.ok(results).build();
    }

    /**
     * Загружает подпись ранее выбранного проекта с проверкой текущего доступа.
     *
     * @param key ключ проекта для восстановления подписи
     * @return элемент списка либо ответ об отсутствии проекта или прав
     */
    @GET
    @Path("/{key}")
    public Response resolve(@PathParam("key") String key) {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!UserAccess.allows(settings, user)
                && !permissions.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();

        log.debug("{} запросил проект {}", user.getKey(), key);
        Project project = projectManager.getProjectObjByKey(key);
        if (project == null || !permissionManager.hasPermission(ProjectPermissions.BROWSE_PROJECTS, project, user)) {
            return UserSettingsResource.notFound("Проект не найден: " + key);
        }
        return Response.ok(new PickerItemDto(project.getKey(), project.getName() + " (" + project.getKey() + ")")).build();
    }
}
