package ru.my.servlet;

import com.atlassian.jira.config.ConstantsManager;
import com.atlassian.jira.issue.CustomFieldManager;
import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.project.ProjectManager;
import com.atlassian.jira.workflow.WorkflowManager;
import com.atlassian.jira.workflow.WorkflowSchemeManager;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.osgi.bridge.external.PluginRetrievalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;

import javax.inject.Inject;
import javax.inject.Named;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Подготавливает страницу настроек для администратора Jira. Сначала проверяет полномочия, затем
 * подключает ресурсы и передаёт интерфейсу справочники проектов, полей и действий.
 */
@Named
public class AdminSettingsServlet extends HttpServlet {

    private static final Logger log = LoggerFactory.getLogger(AdminSettingsServlet.class);

    private final JiraAuthenticationContext authContext;
    private final GlobalPermissionManager globalPermissionManager;
    private final ProjectManager projectManager;
    private final WorkflowManager workflows;
    private final WorkflowSchemeManager schemes;
    private final ConstantsManager constantsManager;
    private final CustomFieldManager customFieldManager;
    /**
     * Получаем ключ плагина из манифеста. Он нужен для полных адресов ресурсов, которые Jira
     * зарегистрировала при установке.
     */
    private final String pluginKey;

    /**
     * Подключает проверку прав и источники справочников. Сведения о процессах нужны для выбора
     * статусов конкретного проекта.
     *
     * @param authContext контекст текущего пользователя Jira
     * @param globalPermissionManager проверка глобальных прав Jira
     * @param projectManager справочник проектов Jira
     * @param workflows каталог рабочих процессов Jira
     * @param schemes схемы рабочих процессов проектов
     * @param constantsManager справочник статусов Jira
     * @param customFieldManager справочник пользовательских полей Jira
     * @param pluginRetrievalService доступ к установленному экземпляру плагина
     */
    @Inject
    public AdminSettingsServlet(
            @ComponentImport JiraAuthenticationContext authContext,
            @ComponentImport GlobalPermissionManager globalPermissionManager,
            @ComponentImport ProjectManager projectManager,
            @ComponentImport WorkflowManager workflows,
            @ComponentImport WorkflowSchemeManager schemes,
            @ComponentImport ConstantsManager constantsManager,
            @ComponentImport CustomFieldManager customFieldManager,
            @ComponentImport PluginRetrievalService pluginRetrievalService) {
        this.authContext = authContext;
        this.globalPermissionManager = globalPermissionManager;
        this.projectManager = projectManager;
        this.workflows = workflows;
        this.schemes = schemes;
        this.constantsManager = constantsManager;
        this.customFieldManager = customFieldManager;
        this.pluginKey = pluginRetrievalService.getPlugin().getKey();
    }

    /**
     * Проверяет права до построения страницы. Для гостя выполняет переход ко входу, для пользователя
     * без полномочий возвращает HTTP 403.
     *
     * @param req запрос страницы настроек
     * @param resp ответ со страницей, перенаправлением или ошибкой доступа
     * @throws IOException если не удалось записать ответ HTTP
     */
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) {
            resp.sendRedirect(req.getContextPath() + "/login.jsp?os_destination="
                    + URLEncoder.encode(req.getRequestURI(), StandardCharsets.UTF_8));
            return;
        }
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)) {
            resp.sendError(HttpServletResponse.SC_FORBIDDEN, "Требуются права администратора Jira");
            return;
        }

        log.debug("{} открыл админ-страницу плагина", user.getKey());

        // Включаем справочники в начальную страницу. Сервлет уже имеет доступ к данным Jira, поэтому
        // браузеру не нужен дополнительный запрос.
        var projects = projectManager.getProjectObjects();
        String pageData = AdminPageData.toJson(
                projects,
                constantsManager.getStatuses(),
                customFieldManager.getCustomFieldObjects(),
                projectManager.getAllProjectCategories(), projectStatuses(projects));

        String pluginResourceBase = req.getContextPath()
                + "/download/resources/" + pluginKey + ":admin-settings-resources";

        resp.setContentType("text/html;charset=UTF-8");
        PrintWriter out = resp.getWriter();
        out.println("<!DOCTYPE html>");
        out.println("<html>");
        out.println("<head>");
        out.println("  <title>Issue Notifier — Admin Settings</title>");
        out.println("  <meta name=\"decorator\" content=\"atl.admin\">");
        out.println("  <meta name=\"admin.active.section\" content=\"admin_plugins_menu\">");
        out.println("  <meta name=\"admin.active.tab\" content=\""
                + pluginKey + ":issue-notifier-admin-link\">");
        out.println("  <link rel=\"stylesheet\" href=\"" + pluginResourceBase + "/admin-settings.css\">");
        out.println("</head>");
        out.println("<body>");
        out.println("  <div id=\"issue-notifier-admin-root\"></div>");
        out.println("  " + AdminPageData.embed(pageData));
        out.println("  <script src=\"" + req.getContextPath() + "/download/resources/"
                + pluginKey + ":notifier-react/notifier-react.js\"></script>");
        out.println("  <script src=\"" + pluginResourceBase + "/admin-settings.js\"></script>");
        out.println("</body>");
        out.println("</html>");
    }

    /**
     * Отбираем опубликованные процессы для типов задач проекта. Если процесс используется несколькими
     * типами, читаем его один раз за запрос.
     *
     * @param projects проекты Jira, для которых нужно собрать статусы
     * @return идентификаторы статусов опубликованных рабочих процессов по ключам проектов
     */
    public Map<String, Set<String>> projectStatuses(Collection<Project> projects) {
        Map<String, Set<String>> result = new HashMap<>();
        Map<String, Set<String>> byWorkflow = new HashMap<>();
        for (Project project : projects) {
            Set<String> ids = new TreeSet<>();
            try {
                var scheme = schemes.getWorkflowSchemeObj(project);
                for (var type : project.getIssueTypes()) {
                    String name = scheme.getActualWorkflow(type.getId());
                    ids.addAll(byWorkflow.computeIfAbsent(name, key -> workflows.getWorkflow(key).getLinkedStatusIds()));
                }
                result.put(project.getKey(), ids);
            } catch (RuntimeException e) {
                log.warn("Не удалось получить статусы workflow проекта {}", project.getKey(), e);
            }
        }
        return result;
    }
}
