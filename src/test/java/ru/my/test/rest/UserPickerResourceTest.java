package ru.my.test.rest;

import ru.my.rest.UserPickerResource;

import com.atlassian.jira.bc.user.search.UserSearchService;
import com.atlassian.jira.bc.user.search.UserSearchParams;
import com.atlassian.jira.user.ApplicationUser;
import java.util.stream.IntStream;
import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.MockApplicationUser;
import com.atlassian.jira.user.util.UserManager;
import java.util.List;
import java.util.Map;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Проверяет выбор пользователей на нескольких страницах каталога. Для оценки доступности Telegram
 * нужны все активные адресаты из выбранной области, включая тех, кто не попал на первую страницу.
 */
@RunWith(MockitoJUnitRunner.class)
public class UserPickerResourceTest {

    @Mock private JiraAuthenticationContext authContext;
    @Mock private GlobalPermissionManager globalPermissionManager;
    @Mock private UserSearchService userSearchService;
    @Mock private UserManager userManager;
    @Mock private com.atlassian.crowd.embedded.api.CrowdService crowdService;
    @Mock private com.atlassian.activeobjects.external.ActiveObjects ao;

    private UserPickerResource resource;
    private final MockApplicationUser user = new MockApplicationUser("jdoe");

    @Mock private ru.my.api.AdminSettingsService settings;

    @Before
    public void setUp() {
        org.mockito.Mockito.lenient().when(settings.get(ru.my.impl.UserAccess.KEY, "")).thenReturn("jdoe");
        resource = new UserPickerResource(authContext, globalPermissionManager,
                userSearchService, userManager, crowdService, settings, ao);
    }

    @Test
    public void telegramCoverageIncludesLaterDirectoryPages() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, user)).thenReturn(true);
        when(ao.find(org.mockito.Mockito.eq(ru.my.ao.UserNotificationSettingsEntity.class), any(net.java.ao.Query.class)))
                .thenReturn(new ru.my.ao.UserNotificationSettingsEntity[0]);
        var active = org.mockito.Mockito.mock(com.atlassian.crowd.embedded.api.User.class);
        when(active.isActive()).thenReturn(true);
        when(active.getName()).thenReturn("active");
        var inactive = org.mockito.Mockito.mock(com.atlassian.crowd.embedded.api.User.class);
        when(crowdService.<com.atlassian.crowd.embedded.api.User>search(any())).thenAnswer(call -> {
            com.atlassian.crowd.embedded.api.Query<?> query = call.getArgument(0);
            if (query.getStartIndex() == 0) return java.util.Collections.nCopies(query.getMaxResults(), active);
            assertEquals(500, query.getStartIndex());
            return List.of(active, inactive);
        });
        assertEquals(Map.of("missing", 501L), resource.telegramCoverage(
                Map.of(ru.my.impl.UserAccess.ALL, "true")).getEntity());
    }

    @Test
    public void telegramCoverageCountsOnlyActiveSelectedUsersWithoutChatId() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, user)).thenReturn(true);
        when(userManager.getUserByKey("second")).thenReturn(new MockApplicationUser("second"));
        when(userManager.getUserByKey("inactive")).thenReturn(org.mockito.Mockito.mock(ApplicationUser.class));
        var row = org.mockito.Mockito.mock(ru.my.ao.UserNotificationSettingsEntity.class);
        when(row.getUserKey()).thenReturn("jdoe");
        when(row.getTelegramChatId()).thenReturn("123");
        when(ao.find(org.mockito.Mockito.eq(ru.my.ao.UserNotificationSettingsEntity.class), any(net.java.ao.Query.class)))
                .thenReturn(new ru.my.ao.UserNotificationSettingsEntity[]{row});
        assertEquals(Map.of("missing", 1L), resource.telegramCoverage(
                Map.of(ru.my.impl.UserAccess.KEY, "jdoe\nsecond\ninactive")).getEntity());
    }

    @Test
    public void directoryOmitsInactiveUsersFromBothColumns() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, user)).thenReturn(true);
        ApplicationUser inactive = org.mockito.Mockito.mock(ApplicationUser.class);
        when(inactive.isActive()).thenReturn(false);
        when(userManager.getUserByKey("inactive")).thenReturn(inactive);
        when(userSearchService.findUsers(anyString(), any(UserSearchParams.class))).thenAnswer(call -> {
            UserSearchParams params = call.getArgument(1);
            assertFalse(params.includeInactive());
            return List.of(inactive);
        });
        assertEquals(List.of(), resource.directory("", List.of("inactive"), 0).getEntity());
        Map<?, ?> result = (Map<?, ?>) resource.directory("inactive", List.of(), 0).getEntity();
        assertEquals(List.of(), result.get("items"));
    }

    @Test
    public void directoryPagesThroughFirstHundredAndSearchesEntireDirectory() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, user)).thenReturn(true);
        when(userSearchService.findUsers(anyString(), any(UserSearchParams.class))).thenAnswer(call -> {
            if ("team999".equals(call.getArgument(0))) return List.of(new MockApplicationUser("team999"));
            UserSearchParams params = call.getArgument(1);
            return IntStream.range(0, Math.min(1000, params.getMaxResults()))
                    .<ApplicationUser>mapToObj(i -> new MockApplicationUser("team" + i)).toList();
        });
        for (int offset : List.of(0, 20, 40, 60, 80)) {
            Map<?, ?> page = (Map<?, ?>) resource.directory("team", List.of(), offset).getEntity();
            List<?> items = (List<?>) page.get("items");
            assertEquals(20, items.size());
            assertEquals("team" + offset, ((Map<?, ?>) items.get(0)).get("username"));
            assertEquals(offset < 80, page.get("more"));
            assertEquals(offset == 80, page.get("atLimit"));
        }
        assertEquals(400, resource.directory("", List.of(), 100).getStatus());
        Map<?, ?> found = (Map<?, ?>) resource.directory("team999", List.of(), 0).getEntity();
        assertEquals("team999", ((Map<?, ?>) ((List<?>) found.get("items")).get(0)).get("username"));
        assertEquals(false, found.get("more"));
    }

    @Test
    public void directoryRequiresBothPermissions() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        assertEquals(403, resource.directory("", List.of("key"), 20).getStatus());
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        assertEquals(403, resource.directory("", List.of("key"), 20).getStatus());
        verify(userManager, never()).getUserByKey(anyString());
    }

    @Test
    public void directorySeparatesLoginFromDisplayName() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)).thenReturn(true);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, user)).thenReturn(true);
        var target = new MockApplicationUser("alice", "Алиса", "alice@example.org");
        when(userManager.getUserByKey("alice")).thenReturn(target);
        assertEquals(List.of(Map.of("value", "alice", "label", "Алиса", "username", "alice")),
                resource.directory("", List.of("alice", "deleted"), 20).getEntity());
    }

    @Test
    public void searchReturns401WhenNotLoggedIn() {
        when(authContext.getLoggedInUser()).thenReturn(null);
        assertEquals(401, resource.search("ан").getStatus());
    }

    /**
     * Проверяет право на просмотр каталога до поиска. Даже вошедшему в Jira пользователю нельзя
     * показывать имена и ключи сотрудников без этого права.
     */
    @Test
    public void searchReturns403WithoutUserPickerPermission() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, user))
                .thenReturn(false);

        assertEquals(403, resource.search("ан").getStatus());
        verify(userSearchService, never()).findUsers(anyString(), any());
    }

    @Test
    public void resolveReturns403WithoutUserPickerPermission() {
        when(authContext.getLoggedInUser()).thenReturn(user);
        when(globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, user))
                .thenReturn(false);

        assertEquals(403, resource.resolve("JIRAUSER10100").getStatus());
        verify(userManager, never()).getUserByKey(anyString());
    }
}
