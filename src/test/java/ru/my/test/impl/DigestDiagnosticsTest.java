package ru.my.test.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.beehive.ClusterLockService;
import com.atlassian.jira.issue.IssueManager;
import com.atlassian.jira.issue.MutableIssue;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import com.atlassian.sal.api.transaction.TransactionCallback;
import net.java.ao.Query;
import org.junit.Before;
import org.junit.Test;
import ru.my.ao.DigestCheckEntity;
import ru.my.ao.DigestFailureEntity;
import ru.my.ao.DigestPartEntity;
import ru.my.ao.DigestRunEntity;
import ru.my.api.AdminSettingsService;
import ru.my.impl.ChannelDigestDelivery;
import ru.my.impl.DigestDiagnostics;
import ru.my.impl.DigestJournal;
import ru.my.impl.TaskDigestJob;
import ru.my.impl.mattermost.MattermostClient;
import ru.my.model.DigestRule;
import ru.my.model.NotificationChannel;
import ru.my.model.ProjectContext;
import ru.my.model.ProjectContexts;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Проверяет границы доступа, исторические решения и повтор через реальный сервис доставки. */
public class DigestDiagnosticsTest {
    private final ActiveObjects ao = mock(ActiveObjects.class);
    private final IssueManager issues = mock(IssueManager.class);
    private final PermissionManager permissions = mock(PermissionManager.class);
    private final ApplicationUser admin = mock(ApplicationUser.class);
    private final MutableIssue issue = mock(MutableIssue.class);
    private final DigestRunEntity run = mock(DigestRunEntity.class);
    private final DigestFailureEntity failure = mock(DigestFailureEntity.class);
    private final MattermostClient client = mock(MattermostClient.class);
    private DigestDiagnostics diagnostics;

    @Before
    public void setup() {
        var locks = mock(ClusterLockService.class);
        var lock = mock(com.atlassian.beehive.ClusterLock.class);
        when(locks.getLockForName(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        var journal = new DigestJournal(ao, locks);
        var settings = mock(AdminSettingsService.class);
        when(settings.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        var rule = new DigestRule();
        rule.id = "rule";
        rule.enabled = rule.channelsEnabled = rule.manualChannels = true;
        rule.personal = false;
        rule.channelNames = List.of("one", "two");
        rule.statuses = Map.of("JRA", Set.of("1"));
        var context = new ProjectContext("default", "", Set.of(), Set.of(), Map.of(), Map.of(), Map.of(), List.of(rule));
        when(settings.get(ProjectContexts.KEY, "")).thenReturn(ProjectContexts.format(List.of(context)));
        when(client.channelDirectory(anyMap())).thenReturn(Map.of("one", "abc", "two", "xyz"));
        var properties = mock(ApplicationProperties.class);
        when(properties.getBaseUrl(UrlMode.CANONICAL)).thenReturn("https://jira");
        var zones = mock(com.atlassian.jira.timezone.TimeZoneManager.class);
        when(zones.getDefaultTimezone()).thenReturn(java.util.TimeZone.getTimeZone("UTC"));
        var job = new TaskDigestJob(null, zones, null, null, permissions, null, properties, settings,
                null, null, null, null, journal, null, new ChannelDigestDelivery(settings, client), null);
        diagnostics = new DigestDiagnostics(ao, issues, permissions, journal, job);
        when(ao.executeInTransaction(any())).thenAnswer(c -> ((TransactionCallback<?>) c.getArgument(0)).doInTransaction());
        when(ao.get(DigestRunEntity.class, 1)).thenReturn(run);
        when(run.getStartedAt()).thenReturn(new Date());
        when(run.getRuleId()).thenReturn("rule");
        when(run.getRunKey()).thenReturn("key");
        when(run.getOutcome()).thenReturn("FAILED");
        when(ao.get(DigestFailureEntity.class, 2)).thenReturn(failure);
        when(failure.getRunKey()).thenReturn("key");
        when(failure.getChannel()).thenReturn("MATTERMOST");
        when(failure.getRecipientKey()).thenReturn("mm-channel:abc");
        when(failure.getIssueIds()).thenReturn("3,4");
        when(failure.getID()).thenReturn(2);
        when(failure.getFailedAt()).thenReturn(new Date());
        when(failure.getReason()).thenReturn("Ошибка публикации");
        var sent = mock(DigestPartEntity.class);
        when(sent.getChannel()).thenReturn("MATTERMOST");
        when(sent.getRecipientKey()).thenReturn("mm-channel:abc");
        when(sent.getIssueIds()).thenReturn("3");
        when(ao.find(eq(DigestPartEntity.class), any(Query.class))).thenReturn(new DigestPartEntity[]{sent});
        when(ao.find(eq(DigestFailureEntity.class), any(Query.class))).thenReturn(new DigestFailureEntity[]{failure});
        when(issues.getIssueObject(4L)).thenReturn(issue);
        when(issues.getIssueByCurrentKey("JRA-4")).thenReturn(issue);
        var project = mock(Project.class);
        when(project.getKey()).thenReturn("JRA");
        when(issue.getProjectObject()).thenReturn(project);
        when(issue.getId()).thenReturn(4L);
        when(issue.getKey()).thenReturn("JRA-4");
        when(issue.getSummary()).thenReturn("Задача");
        when(issue.getStatusId()).thenReturn("1");
        when(issue.getSecurityLevelId()).thenReturn(null);
        when(permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, admin)).thenReturn(true);
    }

    /** Проверяем конкретный канал и отсутствие запроса к уже подтверждённой задаче. */
    @Test
    public void retryOnlyPendingTaskAndOriginalChannel() {
        assertNull(diagnostics.retry("rule", 1, 2, admin));
        verify(issues, never()).getIssueObject(3L);
        verify(client).sendMessage(eq("abc"), eq("JRA-4 Задача — https://jira/browse/JRA-4"), anyMap());
        verify(client, never()).sendMessage(eq("xyz"), anyString(), anyMap());
    }

    /** Если Jira не вернула проект, повтор пропускает задачу до обращения к Mattermost. */
    @Test
    public void retrySkipsIssueWithoutProject() {
        when(issue.getProjectObject()).thenReturn(null);
        assertEquals("Часть задач или адресат больше не соответствуют настройкам. Проверьте историю.",
                diagnostics.retry("rule", 1, 2, admin));
        verifyNoInteractions(client);
    }

    /** После смены статуса или уровня безопасности прежняя выборка не разрешает публикацию. */
    @Test
    public void retryRechecksSelectionAndSecurity() {
        when(issue.getStatusId()).thenReturn("2");
        assertNotNull(diagnostics.retry("rule", 1, 2, admin));
        when(issue.getStatusId()).thenReturn("1");
        when(issue.getSecurityLevelId()).thenReturn(5L);
        assertNotNull(diagnostics.retry("rule", 1, 2, admin));
        verify(client, never()).sendMessage(anyString(), anyString(), anyMap());
    }

    /** Чужой запуск, истёкший срок хранения и потеря прав исключают повтор. */
    @Test
    public void rejectsMismatchedAndExpiredRuns() {
        assertNotNull(diagnostics.retry("other", 1, 2, admin));
        when(failure.getRunKey()).thenReturn("other");
        assertNotNull(diagnostics.retry("rule", 1, 2, admin));
        when(failure.getRunKey()).thenReturn("key");
        when(permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, admin)).thenReturn(false);
        assertNotNull(diagnostics.retry("rule", 1, 2, admin));
        assertNull(diagnostics.explain("rule", 1, "JRA-4", admin));
        when(run.getStartedAt()).thenReturn(new Date(0));
        assertNull(diagnostics.deliveries("rule", 1));
        verifyNoInteractions(client);
    }

    /** В деталях нет текста задачи и её идентификатора. Повтор доступен только для остатка. */
    @Test
    public void detailsSubtractConfirmedTasks() {
        var rows = diagnostics.deliveries("rule", 1);
        assertEquals(2, rows.size());
        assertEquals(1, rows.get(0).get("count"));
        assertEquals(2, rows.get(0).get("failureId"));
        assertFalse(rows.get(0).containsKey("issueIds"));
        when(failure.getIssueIds()).thenReturn("3");
        var resolved = diagnostics.deliveries("rule", 1).get(0);
        assertEquals("RECOVERED", resolved.get("status"));
        assertEquals(0, resolved.get("failureId"));
    }

    /** Текущий статус подходит, но в момент запуска задача была исключена. */
    @Test
    public void explainsStoredDecisionOnly() {
        var check = mock(DigestCheckEntity.class);
        when(check.getIssueIds()).thenReturn("4,5");
        when(check.getCheckedAt()).thenReturn(new Date());
        when(check.getDecision()).thenReturn("Статус не подходил");
        when(ao.find(eq(DigestCheckEntity.class), any(Query.class))).thenReturn(new DigestCheckEntity[]{check});
        var result = diagnostics.explain("rule", 1, "jra-4", admin);
        assertEquals("Статус не подходил", result.get(0).get("decision"));
        verify(issue, never()).getStatusId();
    }
}
