package ru.my.servlet;

import com.atlassian.jira.config.ConstantsManager;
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

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;

import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Проверяет охрану админ-страницы: без логина — редирект, без прав администратора —
 * 403, и только администратору отдаётся HTML со справочниками.
 */
@RunWith(MockitoJUnitRunner.class)
public class AdminSettingsServletTest {

    @Mock private JiraAuthenticationContext authContext;
    @Mock private GlobalPermissionManager globalPermissionManager;
    @Mock private ProjectManager projectManager;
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
                projectManager, constantsManager, customFieldManager, pluginRetrievalService);
    }

    @Test
    public void redirectsToLoginWhenNotLoggedIn() throws IOException {
        when(authContext.getLoggedInUser()).thenReturn(null);
        when(request.getContextPath()).thenReturn("/jira");
        when(request.getRequestURI()).thenReturn("/jira/plugins/servlet/issue-notifier/admin");

        servlet.doGet(request, response);

        verify(response).sendRedirect(contains("/jira/login.jsp"));
        verify(response, never()).getWriter();
    }

    @Test
    public void returns403ForNonAdmin() throws IOException {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(false);

        servlet.doGet(request, response);

        verify(response).sendError(eq(HttpServletResponse.SC_FORBIDDEN), anyString());
        verify(response, never()).getWriter();
        verifyNoInteractions(projectManager);
    }

    @Test
    public void rendersPageForAdmin() throws IOException {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        when(request.getContextPath()).thenReturn("/jira");
        when(projectManager.getProjectObjects()).thenReturn(List.of());
        when(projectManager.getAllProjectCategories()).thenReturn(List.of());
        when(constantsManager.getStatuses()).thenReturn(List.of());
        when(customFieldManager.getCustomFieldObjects()).thenReturn(List.of());
        when(response.getWriter()).thenReturn(new PrintWriter(body));

        servlet.doGet(request, response);

        String html = body.toString();
        assertTrue(html.contains("issue-notifier-admin-root"));
        assertTrue(html.contains("window.ISSUE_NOTIFIER_DATA"));
        assertTrue(html.contains("/download/resources/" + PLUGIN_KEY + ":admin-settings-resources"));
        assertTrue(html.contains("content=\"" + PLUGIN_KEY + ":issue-notifier-admin-link\""));
    }
}
