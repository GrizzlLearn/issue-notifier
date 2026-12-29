package ru.my.test.servlet;

import ru.my.servlet.AdminSettingsServlet;

import com.atlassian.jira.config.ConstantsManager;
import com.atlassian.jira.issue.issuetype.IssueType;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.workflow.AssignableWorkflowScheme;
import com.atlassian.jira.workflow.JiraWorkflow;
import com.atlassian.jira.workflow.WorkflowManager;
import com.atlassian.jira.workflow.WorkflowSchemeManager;
import com.atlassian.jira.issue.CustomFieldManager;
import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.project.ProjectManager;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.MockApplicationUser;
import com.atlassian.plugin.Plugin;
import com.atlassian.plugin.osgi.bridge.external.PluginRetrievalService;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Set;
import java.util.Map;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Проверяет доступ к странице администрирования до построения HTML. Гостю нужен переход на страницу
 * входа, пользователю без полномочий нужен HTTP 403. Только администратор должен получить страницу
 * настроек.
 */
@RunWith(MockitoJUnitRunner.class)
public class AdminSettingsServletTest {

    @Mock private JiraAuthenticationContext authContext;
    @Mock private GlobalPermissionManager globalPermissionManager;
    @Mock private ProjectManager projectManager;
    @Mock private WorkflowManager workflows;
    @Mock private WorkflowSchemeManager schemes;
    @Mock private ConstantsManager constantsManager;
    @Mock private CustomFieldManager customFieldManager;
    @Mock private PluginRetrievalService pluginRetrievalService;
    @Mock private Plugin plugin;
    @Mock private HttpServletRequest request;
    @Mock private HttpServletResponse response;

    private AdminSettingsServlet servlet;
    private static final String PLUGIN_KEY = "ru.example.test-key";
    private final MockApplicationUser user = new MockApplicationUser("jdoe");
    private final StringWriter body = new StringWriter();

    @Before
    public void setUp() {
        when(pluginRetrievalService.getPlugin()).thenReturn(plugin);
        when(plugin.getKey()).thenReturn(PLUGIN_KEY);
        servlet = new AdminSettingsServlet(authContext, globalPermissionManager,
                projectManager, workflows, schemes, constantsManager, customFieldManager, pluginRetrievalService);
    }

    @Test
    public void redirectsToLoginWhenNotLoggedIn() throws IOException, javax.servlet.ServletException {
        when(authContext.getLoggedInUser()).thenReturn(null);
        when(request.getContextPath()).thenReturn("/jira");
        when(request.getRequestURI()).thenReturn("/jira/plugins/servlet/issue-notifier/admin");

        when(request.getMethod()).thenReturn("GET");
        servlet.service(request, response);

        verify(response).sendRedirect(contains("/jira/login.jsp"));
        verify(response, never()).getWriter();
    }

    @Test
    public void returns403ForNonAdmin() throws IOException, javax.servlet.ServletException {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(false);

        when(request.getMethod()).thenReturn("GET");
        servlet.service(request, response);

        verify(response).sendError(eq(HttpServletResponse.SC_FORBIDDEN), anyString());
        verify(response, never()).getWriter();
        verifyNoInteractions(projectManager);
    }

    @Test
    public void rendersPageForAdmin() throws IOException, javax.servlet.ServletException {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        when(request.getContextPath()).thenReturn("/jira");
        when(projectManager.getProjectObjects()).thenReturn(List.of());
        when(projectManager.getAllProjectCategories()).thenReturn(List.of());
        when(constantsManager.getStatuses()).thenReturn(List.of());
        when(customFieldManager.getCustomFieldObjects()).thenReturn(List.of());
        when(response.getWriter()).thenReturn(new PrintWriter(body));

        when(request.getMethod()).thenReturn("GET");
        servlet.service(request, response);

        String html = body.toString();
        assertTrue(html.contains("issue-notifier-admin-root"));
        assertTrue(html.contains("window.ISSUE_NOTIFIER_DATA"));
        assertTrue(html.contains("/download/resources/" + PLUGIN_KEY + ":admin-settings-resources"));
        assertTrue(html.contains("content=\"" + PLUGIN_KEY + ":issue-notifier-admin-link\""));
    }

    @Test
    public void projectStatusesFollowOnlyWorkflowsOfAvailableIssueTypes() {
        Project support = mock(Project.class);
        Project dev = mock(Project.class);
        IssueType task = mock(IssueType.class);
        IssueType bug = mock(IssueType.class);
        when(task.getId()).thenReturn("1");
        when(bug.getId()).thenReturn("2");
        when(support.getKey()).thenReturn("SUP");
        when(dev.getKey()).thenReturn("DEV");
        when(support.getIssueTypes()).thenReturn(List.of(task));
        when(dev.getIssueTypes()).thenReturn(List.of(task, bug));
        var scheme = mock(AssignableWorkflowScheme.class);
        when(schemes.getWorkflowSchemeObj(support)).thenReturn(scheme);
        when(schemes.getWorkflowSchemeObj(dev)).thenReturn(scheme);
        when(scheme.getActualWorkflow("1")).thenReturn("common");
        when(scheme.getActualWorkflow("2")).thenReturn("bugs");
        var common = mock(JiraWorkflow.class);
        var bugs = mock(JiraWorkflow.class);
        when(workflows.getWorkflow("common")).thenReturn(common);
        when(workflows.getWorkflow("bugs")).thenReturn(bugs);
        when(common.getLinkedStatusIds()).thenReturn(Set.of("11", "12"));
        when(bugs.getLinkedStatusIds()).thenReturn(Set.of("12", "13"));

        assertEquals(Map.of("SUP", Set.of("11", "12"), "DEV", Set.of("11", "12", "13")),
                servlet.projectStatuses(List.of(support, dev)));
        verify(workflows).getWorkflow("common");
    }
}
