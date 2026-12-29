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

public class DigestHistoryResourceTest {
    @Test
    public void onlyAdministratorsCanReadHistory() {
        var auth = mock(JiraAuthenticationContext.class);
        var permissions = mock(GlobalPermissionManager.class);
        var journal = mock(DigestJournal.class);
        var resource = new DigestHistoryResource(auth, permissions, journal);
        assertEquals(401, resource.history("rule").getStatus());
        var user = new MockApplicationUser("user");
        when(auth.getLoggedInUser()).thenReturn(user);
        assertEquals(403, resource.history("rule").getStatus());
        verifyNoInteractions(journal);
        when(permissions.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        assertEquals(200, resource.history("rule").getStatus());
        verify(journal).history(eq("rule"), any());
    }
}
