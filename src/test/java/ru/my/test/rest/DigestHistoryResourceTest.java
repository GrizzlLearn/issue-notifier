package ru.my.test.rest;

import ru.my.rest.DigestHistoryResource;

import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.MockApplicationUser;
import org.junit.Test;
import ru.my.impl.DigestJournal;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

/**
 * Проверяет доступ к истории рассылок через REST. Обычная авторизация в Jira не должна давать доступ
 * к сведениям о запусках других пользователей.
 */
public class DigestHistoryResourceTest {
    @Test
    public void onlyAdministratorsCanReadHistory() {
        var auth = mock(JiraAuthenticationContext.class);
        var permissions = mock(GlobalPermissionManager.class);
        var journal = mock(DigestJournal.class);
        var diagnostics = mock(ru.my.impl.DigestDiagnostics.class);
        var job = mock(ru.my.impl.TaskDigestJob.class);
        var resource = new DigestHistoryResource(auth, permissions, journal, diagnostics, job);
        assertEquals(401, resource.history("rule").getStatus());
        var user = new MockApplicationUser("user");
        when(auth.getLoggedInUser()).thenReturn(user);
        assertEquals(403, resource.history("rule").getStatus());
        assertEquals(403, resource.deliveries("rule", 1).getStatus());
        assertEquals(403, resource.explain("rule", 1, "JRA-1").getStatus());
        assertEquals(403, resource.retry("rule", 1, 2).getStatus());
        assertEquals(403, resource.preview(null).getStatus());
        assertEquals(403, resource.launch("rule", true, false, null).getStatus());
        verifyNoInteractions(journal, diagnostics, job);
        when(permissions.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        assertEquals(200, resource.history("rule").getStatus());
        verify(journal).history(eq("rule"), any());
    }
}
