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
    /** Ключ плагина из манифеста бандла — из него строятся URL web-resource'ов. */
    private final String pluginKey;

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

        // справочники страницы отдаём сразу в HTML — данные лежат в этом же
        // процессе Jira, ходить за ними из браузера незачем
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

    /** Только опубликованные процессы типов задач проекта. Общий workflow читаем один раз на запрос. */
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
