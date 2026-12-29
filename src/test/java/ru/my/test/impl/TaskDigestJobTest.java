package ru.my.test.impl;

import ru.my.impl.ChannelDigestDelivery;
import ru.my.impl.DigestJournal;
import ru.my.impl.JsmAccess;
import ru.my.impl.NotificationSenderRegistry;
import ru.my.impl.TaskDigestDelivery;
import ru.my.impl.TaskDigestJob;
import ru.my.impl.UserAccess;

import com.atlassian.jira.bc.issue.search.SearchService;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.comments.Comment;
import com.atlassian.jira.issue.comments.CommentManager;
import com.atlassian.jira.issue.search.SearchResults;
import com.atlassian.jira.jql.parser.JqlQueryParser;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.project.ProjectManager;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import com.atlassian.scheduler.JobRunnerRequest;
import com.atlassian.jira.timezone.TimeZoneManager;
import ru.my.model.DigestRule;
import org.junit.Test;
import com.atlassian.jira.issue.changehistory.ChangeHistoryManager;
import com.atlassian.jira.issue.history.ChangeItemBean;
import java.sql.Timestamp;
import ru.my.api.AdminSettingsService;
import ru.my.api.NotificationSender;
import ru.my.api.UserSettingsService;
import ru.my.model.UserSettings;
import ru.my.model.NotificationChannel;
import ru.my.model.NotificationAction;
import ru.my.model.ProjectContext;
import ru.my.model.ProjectContexts;
import ru.my.rest.ProjectContextDto;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static ru.my.model.NotificationAction.*;

/**
 * Проверяет путь от расписания и отбора задач до готового сообщения. Для предпросмотра важен тот же
 * результат отбора, но без отправки и записи в журнал запусков.
 */
public class TaskDigestJobTest {
    private final AdminSettingsService settings = mock(AdminSettingsService.class);
    private java.time.Duration delay = java.time.Duration.ZERO;
    private final Instant now = Instant.parse("2026-12-01T07:00:00Z");
    private final ApplicationUser user = mock(ApplicationUser.class);
    private final ChangeHistoryManager history = mock(ChangeHistoryManager.class);
    private final CommentManager comments = mock(CommentManager.class);
    private final ChannelDigestDelivery channels = mock(ChannelDigestDelivery.class);
    private final TaskDigestDelivery delivery = mock(TaskDigestDelivery.class);
    private final PermissionManager permissions = mock(PermissionManager.class);
    private final SearchService search = mock(SearchService.class);
    private final JsmAccess jsm = spy(new JsmAccess());
    private final Project project = mock(Project.class);
    private final JqlQueryParser parser = mock(JqlQueryParser.class);

    private final Map<String, String> storedChecks = new java.util.HashMap<>();

    /**
     * Изолирует подтверждения текущей проверки от других запусков теста.
     *
     * @return журнал доставки тестовой сводки
     */
    private DigestJournal.Progress progress() {
        var ao = mock(com.atlassian.activeobjects.external.ActiveObjects.class);
        when(ao.find(eq(ru.my.ao.DigestPartEntity.class), any(net.java.ao.Query.class)))
                .thenReturn(new ru.my.ao.DigestPartEntity[0]);
        when(ao.executeInTransaction(any())).thenAnswer(call ->
                ((com.atlassian.sal.api.transaction.TransactionCallback<?>) call.getArgument(0)).doInTransaction());
        when(ao.create(eq(ru.my.ao.DigestCheckEntity.class), any(net.java.ao.DBParam[].class))).thenAnswer(call -> {
            var fields = new java.util.HashMap<String, Object>();
            for (var field : (net.java.ao.DBParam[]) call.getRawArguments()[1]) {
                fields.put(field.getField(), field.getValue());
            }
            storedChecks.put(fields.get("ISSUE_IDS").toString(), fields.get("DECISION").toString());
            return mock(ru.my.ao.DigestCheckEntity.class);
        });
        var run = mock(ru.my.ao.DigestRunEntity.class);
        when(run.getRunKey()).thenReturn("test");
        return new DigestJournal(ao, null).progress(run);
    }

    /**
     * Задаёт возраст комментария относительно фиксированного времени. Проверка границы периода не
     * зависит от скорости теста.
     *
     * @param key ключ автора комментария
     * @param age возраст комментария в секундах
     * @return комментарий указанного автора
     */
    private Comment comment(String key, long age) {
        Comment comment = mock(Comment.class);
        ApplicationUser author = mock(ApplicationUser.class);
        when(author.getKey()).thenReturn(key);
        when(comment.getAuthorApplicationUser()).thenReturn(author);
        when(comment.getCreated()).thenReturn(Date.from(now.minusSeconds(age)));
        return comment;
    }

    @Test
    public void onlyOwnCommentsInWindowCount() {
        assertTrue(TaskDigestJob.hasRecentComment(List.of(comment("a", 86400)), "a", now, 24));
        assertTrue(TaskDigestJob.hasRecentComment(List.of(comment("a", 36 * 3600)), "a", now, 48));
        assertFalse(TaskDigestJob.hasRecentComment(List.of(comment("a", 13 * 3600)), "a", now, 12));
        assertFalse(TaskDigestJob.hasRecentComment(
                List.of(comment("b", 20), comment("a", 86401), comment("a", -1)), "a", now, 24));
    }

    /**
     * Задаёт видимость задачи отдельно от соответствия статусу. Так можно отличить отказ в доступе от
     * решения фильтра.
     *
     * @param key ключ задачи Jira
     * @param visible доступна ли задача пользователю
     * @return задача с заданным ключом и доступом получателя
     */
    private Issue issue(String key, boolean visible) {
        Issue issue = mock(Issue.class);
        when(issue.getProjectId()).thenReturn(123L);
        when(issue.getSecurityLevelId()).thenReturn(null);
        when(issue.getKey()).thenReturn(key);
        when(issue.getId()).thenReturn(Long.parseLong(key.substring(4)));
        when(issue.getStatusId()).thenReturn("11");
        when(issue.getSummary()).thenReturn("Тема");
        when(permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, user)).thenReturn(visible);
        return issue;
    }

    /**
     * Запускает сценарий на подготовленном наборе задач. Подменяет ответы поиска и проверку
     * принадлежности проекта контексту.
     *
     * @param action действие, для которого формируется уведомление
     * @param issues задачи, которые вернёт поиск Jira
     * @param moved перенесён ли проект в другой контекст
     * @throws Exception если подготовка данных или выполнение рассылки прерывается исключением
     */
    private void run(NotificationAction action, List<Issue> issues, boolean moved) throws Exception {
        run(action, issues, moved, null);
    }

    /**
     * Запускает сценарий на подготовленном наборе задач. Подменяет ответы поиска и проверку
     * принадлежности проекта контексту.
     *
     * @param action действие, для которого формируется уведомление
     * @param issues задачи, которые вернёт поиск Jira
     * @param moved перенесён ли проект в другой контекст
     * @param custom правило рассылки или {@code null} для исходной конфигурации
     * @throws Exception если подготовка данных или выполнение рассылки прерывается исключением
     */
    private void run(NotificationAction action, List<Issue> issues, boolean moved, DigestRule custom) throws Exception {
        var projects = mock(ProjectManager.class);
        var software = mock(Project.class);
        when(projects.getProjectByCurrentKey("DEV")).thenReturn(software);
        when(software.getId()).thenReturn(456L);
        doReturn("https://jira/servicedesk/customer/portal/98/").when(jsm)
                .portalPrefix(user, project, "https://jira");
        var properties = mock(ApplicationProperties.class);
        var request = mock(JobRunnerRequest.class);
        when(projects.getProjectByCurrentKey("ABC")).thenReturn(project);
        when(project.getId()).thenReturn(123L);
        when(properties.getBaseUrl(UrlMode.CANONICAL)).thenReturn("https://jira");
        when(user.isActive()).thenReturn(true);
        when(user.getKey()).thenReturn("a");
        when(settings.get(UserAccess.ALL, "false")).thenReturn("true");
        when(settings.get("features." + action.key(), "false")).thenReturn("true");
        var rule = new ProjectContext.ActionSetting(true, "", Map.of("ABC", Set.of("11")), Map.of("ABC", "42"));
        var context = new ProjectContext("default", "", Set.of(), Set.of(), Map.of(action.key(), rule), Map.of());
        if (custom != null) {
            context = new ProjectContext("default", "", Set.of(), Set.of(), Map.of(), Map.of(), Map.of(), List.of(custom));
        }
        var other = new ProjectContext("abcd1234", "Other", Set.of("ABC"), Set.of(), Map.of(), Map.of());
        var saved = ProjectContextDto.from(context).toModel();
        when(settings.get(ProjectContexts.KEY, "")).thenReturn(ProjectContexts.format(
                moved ? List.of(other, saved) : List.of(saved)));
        when(settings.get(TaskDigestJob.COVERAGE_START, "")).thenReturn(Long.toString(now.minusSeconds(60).toEpochMilli()));
        when(request.getStartTime()).thenReturn(Date.from(now.plus(delay)));
        var zones = mock(TimeZoneManager.class);
        when(zones.getDefaultTimezone()).thenReturn(java.util.TimeZone.getTimeZone("Europe/Moscow"));
        when(search.searchOverrideSecurity(isNull(), any(), any())).thenReturn(new SearchResults<>(issues, issues.size(), 0, 200));
        DigestJournal journal = mock(DigestJournal.class);
        when(journal.lock()).thenReturn(new java.util.concurrent.locks.ReentrantLock());
        when(journal.begin(anyString(), any(), any())).thenReturn(new DigestJournal.Claim(mock(ru.my.ao.DigestRunEntity.class), false));
        var progress = progress();
        when(journal.progress(any())).thenReturn(progress);
        new TaskDigestJob(null, zones, search, parser, permissions, comments, properties, settings, delivery, projects, null, null, journal, jsm, channels, history)
                .runJob(request);
    }

    /**
     * Сравниваем причины исключения с набором отправленных задач. В истории должна быть видна и задача,
     * которую исключили из-за статуса.
     *
     * @throws Exception если подготовка данных или выполнение рассылки прерывается исключением
     */
    @Test
    public void recordsSelectionForTheScheduledAttempt() throws Exception {
        var rule = channelRule();
        rule.unassigned = true;
        var excluded = issue("ABC-1", true);
        when(excluded.getStatusId()).thenReturn("99");
        var assigned = issue("ABC-2", true);
        when(assigned.getAssignee()).thenReturn(user);
        run(MONTHLY_SUMMARY, List.of(excluded, assigned, issue("ABC-3", true)), false, rule);
        assertEquals("Статус задачи не входил в выбранные для проекта", storedChecks.get("1"));
        assertEquals("Есть исполнитель", storedChecks.get("2"));
        assertEquals("Задача отобрана для каналов.", storedChecks.get("3"));
    }

    @Test
    public void dueRangeAndRowFormatSurviveStorage() throws Exception {
        var rule = channelRule();
        rule.dueSoon = true;
        rule.dueDays = 2;
        rule.rowTemplate = "{key} · {duedate} · {assignee} · {days_in_status}";
        var tasks = List.of(issue("ABC-1", true), issue("ABC-2", true), issue("ABC-3", true),
                issue("ABC-4", true), issue("ABC-5", true));
        for (int i = 0; i < 4; i++) {
            when(tasks.get(i).getDueDate()).thenReturn(Timestamp.valueOf(java.time.LocalDate.of(2026, 12, 1)
                    .plusDays(new int[]{-1, 0, 2, 3}[i]).atStartOfDay()));
            when(tasks.get(i).getCreated()).thenReturn(Timestamp.from(now.minusSeconds(86400)));
        }
        run(MONTHLY_SUMMARY, tasks, false, rule);
        verify(channels).send(any(), eq(Map.of("ABC", Map.of(
                2L, "ABC-2 · 01.12.2026 · — · 1", 3L, "ABC-3 · 03.12.2026 · — · 1"))), any(), any());
    }

    @Test
    public void dateFiltersRespectMatchAny() throws Exception {
        var rule = channelRule();
        rule.name = "Сроки";
        rule.overdue = rule.dueToday = true;
        assertNotNull(rule.error(null));
        rule.matchAny = true;
        assertNull(rule.error(null));
        var late = issue("ABC-1", true);
        var today = issue("ABC-2", true);
        when(late.getDueDate()).thenReturn(Timestamp.valueOf("2026-11-30 00:00:00"));
        when(today.getDueDate()).thenReturn(Timestamp.valueOf("2026-12-01 00:00:00"));
        run(MONTHLY_SUMMARY, List.of(late, today, issue("ABC-3", true)), false, rule);
        assertTrue(storedChecks.containsKey("1,2"));
        assertTrue(storedChecks.containsKey("3"));
    }

    /**
     * Пропуск выходных ограничивает ежедневный запуск. Если администратор выбрал конкретный день недели,
     * суббота и воскресенье остаются допустимыми.
     */
    @Test
    public void dailySkipsWeekendsOnly() {
        var rule = channelRule();
        rule.weekdaysOnly = true;
        var saturday = java.time.ZonedDateTime.parse("2026-12-05T10:00+03:00");
        assertTrue(TaskDigestJob.slots(rule, saturday.plusDays(1), saturday.toInstant()).isEmpty());
        assertEquals(List.of(saturday.plusDays(2)), TaskDigestJob.slots(rule, saturday.plusDays(2), saturday.toInstant()));
        rule.weekday = 6;
        assertTrue(rule.due(saturday));
    }

    /**
     * Предпросмотр работает с несохранённым правилом. Проверяем, что он не отправляет сообщения, не
     * записывает историю и не раскрывает недоступные данные.
     *
     * @throws Exception если подготовка данных или выполнение рассылки прерывается исключением
     */
    @Test
    public void previewChecksAdminAndStopsBeforeTransport() throws Exception {
        var zones = mock(TimeZoneManager.class);
        when(zones.getDefaultTimezone()).thenReturn(java.util.TimeZone.getTimeZone("UTC"));
        var projects = mock(ProjectManager.class);
        when(projects.getProjectByCurrentKey("ABC")).thenReturn(project);
        when(project.getId()).thenReturn(123L);
        var properties = mock(ApplicationProperties.class);
        when(properties.getBaseUrl(UrlMode.CANONICAL)).thenReturn("https://jira");
        var issues = List.of(issue("ABC-1", true), issue("ABC-2", false));
        when(search.searchOverrideSecurity(isNull(), any(), any())).thenReturn(new SearchResults<>(issues, 2, 0, 200));
        when(settings.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        var client = mock(ru.my.impl.mattermost.MattermostClient.class);
        when(client.channelDirectory(any())).thenReturn(Map.of("jira_alerts", "id"));
        var journal = mock(DigestJournal.class);
        var job = new TaskDigestJob(null, zones, search, parser, permissions, comments, properties, settings,
                delivery, projects, null, null, journal, jsm, new ChannelDigestDelivery(settings, client), history);
        var rule = channelRule();
        rule.name = "Тест";
        rule.rowTemplate = "{key}";
        var result = job.preview(user, ProjectContexts.parse(""), "default", rule, "{\"ABC\":[\"jira_alerts\"]}");
        assertEquals(1, result.get("total"));
        assertEquals(1, result.get("selected"));
        assertTrue(result.get("messages").toString().contains("ABC-1"));
        assertFalse(result.toString().contains("ABC-2"));
        verify(client, never()).sendMessage(any(), any(), any());
        verifyNoInteractions(journal, delivery);

        rule.channelTemplate = "a".repeat(16001);
        var oversized = job.preview(user, ProjectContexts.parse(""), "default", rule, "{\"ABC\":[\"jira_alerts\"]}");
        assertTrue(oversized.get("warnings").toString().contains("Превышен лимит"));
        verify(client, never()).sendMessage(any(), any(), any());
    }

    @Test
    public void previewSplitsPersonalMessagesWithoutSending() throws Exception {
        var zones = mock(TimeZoneManager.class);
        when(zones.getDefaultTimezone()).thenReturn(java.util.TimeZone.getTimeZone("UTC"));
        var projects = mock(ProjectManager.class);
        when(projects.getProjectByCurrentKey("ABC")).thenReturn(project);
        when(project.getId()).thenReturn(123L);
        var issues = List.of(issue("ABC-1", true), issue("ABC-2", true));
        for (var task : issues) {
            when(task.getAssignee()).thenReturn(user);
            when(task.getSummary()).thenReturn("a".repeat(3000));
        }
        when(user.isActive()).thenReturn(true);
        when(user.getKey()).thenReturn("user");
        when(settings.get(UserAccess.ALL, "false")).thenReturn("true");
        when(search.searchOverrideSecurity(isNull(), any(), any())).thenReturn(new SearchResults<>(issues, 2, 0, 200));
        when(settings.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn("TELEGRAM");
        when(settings.isChannelEnabled(NotificationChannel.TELEGRAM)).thenReturn(true);
        var sender = mock(NotificationSender.class);
        when(sender.channel()).thenReturn(NotificationChannel.TELEGRAM);
        var users = mock(UserSettingsService.class);
        when(users.getSettings(user)).thenReturn(UserSettings.defaultSettings());
        var service = new TaskDigestDelivery(settings, users, new NotificationSenderRegistry(List.of(sender)));
        var job = new TaskDigestJob(null, zones, search, parser, permissions, comments, mock(ApplicationProperties.class),
                settings, service, projects, null, null, null, jsm, channels, history);
        var rule = new DigestRule();
        rule.name = "Тест";
        rule.statuses = Map.of("ABC", Set.of("11"));
        rule.templates = Map.of("TELEGRAM", "{list_of_tasks}");
        var result = job.preview(user, ProjectContexts.parse(""), "default", rule, "{}");
        assertEquals(2, ((List<?>) result.get("messages")).size());
        assertEquals(1, result.get("recipients"));
        verify(sender, never()).send(any(), any(), any());
        verifyNoInteractions(channels);
    }

    /**
     * Запуск из формы обращается к сохранённому правилу. Отдельная ручная отправка не должна сдвигать
     * его расписание.
     *
     * @throws Exception если подготовка данных или выполнение рассылки прерывается исключением
     */
    @Test
    public void manualLaunchRejectsStaleVersionAndCannotEnablePersonalDelivery() throws Exception {
        var scheduler = mock(com.atlassian.scheduler.SchedulerService.class);
        var zones = mock(TimeZoneManager.class);
        when(zones.getDefaultTimezone()).thenReturn(java.util.TimeZone.getTimeZone("UTC"));
        var rule = channelRule();
        rule.id = "abc";
        var context = new ProjectContext("default", "", Set.of(), Set.of(), Map.of(), Map.of(), Map.of(), List.of(rule));
        String raw = ProjectContexts.format(List.of(context));
        when(settings.get(ProjectContexts.KEY, "")).thenReturn(raw);
        var ao = mock(com.atlassian.activeobjects.external.ActiveObjects.class);
        var locks = mock(com.atlassian.beehive.ClusterLockService.class);
        var lock = mock(com.atlassian.beehive.ClusterLock.class);
        when(locks.getLockForName(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        var journal = new DigestJournal(ao, locks);
        var job = new TaskDigestJob(scheduler, zones, search, parser, permissions, comments, null, settings,
                delivery, mock(ProjectManager.class), null, null, journal, jsm, channels, history);
        String version = ProjectContexts.version(raw);
        assertThrows(IllegalStateException.class, () -> job.enqueue("abc", false, true, "old"));
        assertThrows(IllegalStateException.class, () -> job.enqueue("abc", true, true, version));
        verifyNoInteractions(ao, scheduler);
        var run = mock(ru.my.ao.DigestRunEntity.class);
        when(run.getID()).thenReturn(7);
        when(run.getRuleId()).thenReturn("abc");
        when(run.getRunKey()).thenReturn("manual:test");
        when(run.getOutcome()).thenReturn("QUEUED", "DONE");
        when(ao.find(eq(ru.my.ao.DigestRunEntity.class), any(net.java.ao.Query.class)))
                .thenReturn(new ru.my.ao.DigestRunEntity[0]);
        when(ao.find(eq(ru.my.ao.DigestPartEntity.class), any(net.java.ao.Query.class)))
                .thenReturn(new ru.my.ao.DigestPartEntity[0]);
        when(ao.create(eq(ru.my.ao.DigestRunEntity.class), any(net.java.ao.DBParam[].class))).thenReturn(run);
        when(ao.get(ru.my.ao.DigestRunEntity.class, 7)).thenReturn(run);
        job.start();
        var runners = org.mockito.ArgumentCaptor.forClass(com.atlassian.scheduler.JobRunner.class);
        verify(scheduler, times(2)).registerJobRunner(any(), runners.capture());
        clearInvocations(scheduler);
        job.enqueue("abc", false, true, version);
        var config = org.mockito.ArgumentCaptor.forClass(com.atlassian.scheduler.config.JobConfig.class);
        verify(scheduler).scheduleJob(any(), config.capture());
        var request = mock(JobRunnerRequest.class);
        when(request.getJobConfig()).thenReturn(config.getValue());
        runners.getValue().runJob(request);
        runners.getValue().runJob(request);
        verify(run).setOutcome("DONE");
        verify(settings, never()).set(anyString(), anyString());
        verifyNoInteractions(delivery);
    }

    /**
     * Ограничивает тест отправкой в канал Mattermost. Личная доставка не должна влиять на этот
     * сценарий.
     *
     * @return правило для проверки публикации в канал
     */
    private DigestRule channelRule() {
        var rule = new DigestRule();
        rule.enabled = rule.channelsEnabled = true;
        rule.personal = false;
        rule.statuses = Map.of("ABC", Set.of("11"));
        return rule;
    }

    /**
     * Задача на границе обоих периодов проходит отбор. Недавнее обновление, переход
     * или создание исключает задачу. Если проверка обновления уже исключила задачу,
     * планировщик не запрашивает историю статусов.
     *
     * @throws Exception если подготовка данных или выполнение рассылки прерывается исключением
     */
    @Test
    public void inactivityAndStatusUseIndependentInclusiveThresholds() throws Exception {
        var rule = channelRule();
        rule.inactive = rule.staleStatus = true;
        rule.inactiveHours = 12;
        rule.statusHours = 48;
        var tasks = List.of(issue("ABC-1", true), issue("ABC-2", true), issue("ABC-3", true), issue("ABC-4", true));
        for (var task : tasks) {
            when(task.getCreated()).thenReturn(Timestamp.from(now.minusSeconds(48 * 3600)));
            when(task.getUpdated()).thenReturn(Timestamp.from(now.minusSeconds(12 * 3600)));
        }
        when(tasks.get(1).getUpdated()).thenReturn(Timestamp.from(now.minusSeconds(60)));
        var transition = mock(ChangeItemBean.class);
        when(transition.getCreated()).thenReturn(Timestamp.from(now.minusSeconds(24 * 3600)));
        when(history.getChangeItemsForField(tasks.get(2), "status")).thenReturn(List.of(transition));
        when(tasks.get(3).getCreated()).thenReturn(Timestamp.from(now.minusSeconds(20 * 3600)));
        run(MONTHLY_SUMMARY, tasks, false, rule);
        verify(channels).send(any(), eq(Map.of("ABC", Map.of(
                1L, "ABC-1 Тема — https://jira/browse/ABC-1"))), any(), any());
        verify(history, never()).getChangeItemsForField(tasks.get(1), "status");
    }

    /**
     * В режиме ИЛИ запрос Jira должен сохранить задачи без исполнителя.
     * Если срок не задан, условие уже выполнено и читать комментарии не требуется.
     *
     * @throws Exception если подготовка данных или выполнение рассылки прерывается исключением
     */
    @Test
    public void anyConditionKeepsUnassignedTasksAndTasksWithoutDueDate() throws Exception {
        var rule = channelRule();
        rule.matchAny = rule.missingComment = rule.unassigned = rule.noDueDate = true;
        var first = issue("ABC-1", true);
        when(first.getDueDate()).thenReturn(Timestamp.from(now));
        var second = issue("ABC-2", true);
        when(second.getAssignee()).thenReturn(user);
        var third = issue("ABC-3", true);
        when(third.getAssignee()).thenReturn(user);
        when(third.getDueDate()).thenReturn(Timestamp.from(now));
        var recent = comment("a", 60);
        when(comments.getComments(third)).thenReturn(List.of(recent));
        run(MONTHLY_SUMMARY, List.of(first, second, third), false, rule);
        verify(parser).parseQuery("project = 123 ORDER BY key ASC");
        verify(channels).send(any(), eq(Map.of("ABC", Map.of(
                1L, "ABC-1 Тема — https://jira/browse/ABC-1",
                2L, "ABC-2 Тема — https://jira/browse/ABC-2"))), any(), any());
        verify(comments, never()).getComments(second);
    }

    /**
     * При отправке только в канал планировщик исключает задачи с уровнем безопасности
     * и не вызывает сервис личной доставки.
     *
     * @throws Exception если подготовка данных или выполнение рассылки прерывается исключением
     */
    @Test
    public void channelOnlySkipsSecuredIssuesWithoutResolvingPersonalRecipients() throws Exception {
        var rule = new DigestRule();
        rule.enabled = rule.channelsEnabled = true;
        rule.personal = false;
        rule.recipients = "";
        rule.statuses = Map.of("ABC", Set.of("11"));
        var secured = issue("ABC-2", true);
        when(secured.getSecurityLevelId()).thenReturn(123L);
        run(MONTHLY_SUMMARY, List.of(issue("ABC-1", true), secured), false, rule);
        verify(channels).send(any(), eq(Map.of("ABC", Map.of(
                1L, "ABC-1 Тема — https://jira/browse/ABC-1"))), any(), any());
        verifyNoInteractions(delivery);
    }

    @Test
    public void threeMissedDaysProduceOneQueryAndOneDigest() throws Exception {
        delay = java.time.Duration.ofDays(2).plusHours(5);
        var task = issue("ABC-1", true);
        when(task.getAssignee()).thenReturn(user);
        run(DAILY_REMINDER, List.of(task), false);
        verify(search).searchOverrideSecurity(isNull(), any(), any());
        verify(delivery).send(any(), eq(user), eq(Map.of(1L, "ABC-1 Тема — https://jira/browse/ABC-1")), any());
        verifyNoMoreInteractions(delivery);
    }

    @Test
    public void delayedLaunchRechecksCurrentPermissions() throws Exception {
        delay = java.time.Duration.ofMinutes(121);
        var visible = issue("ABC-1", true);
        var hidden = issue("ABC-2", false);
        when(visible.getReporter()).thenReturn(user);
        when(hidden.getReporter()).thenReturn(user);
        run(MONTHLY_SUMMARY, List.of(visible, hidden), false);
        verify(delivery).send(any(), eq(user),
                eq(Map.of(1L, "ABC-1 Тема — https://jira/servicedesk/customer/portal/98/ABC-1")), any());
        verifyNoMoreInteractions(delivery);
    }

    @Test
    public void dailyGroupsByAssigneeAndChecksPermissionAndAuthor() throws Exception {
        var issues = List.of(issue("ABC-1", true), issue("ABC-2", true), issue("ABC-3", true), issue("ABC-4", false));
        issues.forEach(issue -> when(issue.getAssignee()).thenReturn(user));
        var own = comment("a", 60);
        var other = comment("b", 60);
        when(comments.getComments(issues.get(0))).thenReturn(List.of(own));
        when(comments.getComments(issues.get(1))).thenReturn(List.of(other));
        run(DAILY_REMINDER, issues, false);
        verify(delivery).send(any(), eq(user), eq(Map.of(
                2L, "ABC-2 Тема — https://jira/browse/ABC-2", 3L, "ABC-3 Тема — https://jira/browse/ABC-3")), any());
        verify(settings).set(eq(TaskDigestJob.LAST_RESULT), contains("правил 1, ошибок 0"));
        verifyNoMoreInteractions(delivery);
    }

    @Test
    public void monthlyUsesReporterAndResolvedPortalWithoutDateFilter() throws Exception {
        Issue issue = issue("ABC-8", true);
        when(issue.getReporter()).thenReturn(user);
        run(MONTHLY_SUMMARY, List.of(issue), false);
        verify(parser).parseQuery("project = 123 ORDER BY key ASC");
        verify(delivery).send(any(), eq(user),
                eq(Map.of(8L, "ABC-8 Тема — https://jira/servicedesk/customer/portal/98/ABC-8")), any());
        verifyNoInteractions(comments);
    }

    @Test
    public void mixedProjectsResolveLinksIndependentlyWithoutManualPortalIds() throws Exception {
        var service = issue("ABC-1", true);
        var software = issue("DEV-2", true);
        when(software.getProjectId()).thenReturn(456L);
        when(service.getReporter()).thenReturn(user);
        when(software.getReporter()).thenReturn(user);
        var rule = new DigestRule();
        rule.enabled = true;
        rule.recipients = "reporter";
        rule.portalRecipients = Set.of("reporter");
        rule.statuses = Map.of("ABC", Set.of("11"), "DEV", Set.of("11"));
        run(MONTHLY_SUMMARY, List.of(service, software), false, rule);
        verify(delivery).send(any(), eq(user), eq(Map.of(
                1L, "ABC-1 Тема — https://jira/servicedesk/customer/portal/98/ABC-1",
                2L, "DEV-2 Тема — https://jira/browse/DEV-2")), any());
    }

    @Test
    public void oldContextDoesNotSendAfterMove() throws Exception {
        run(DAILY_REMINDER, List.of(), true);
        verifyNoInteractions(parser, delivery);
    }

    @Test
    public void telegramSplitsAtTaskBoundaryAndEscapesUserInput() {
        var admin = mock(AdminSettingsService.class);
        var users = mock(UserSettingsService.class);
        var sender = mock(NotificationSender.class);
        var channel = NotificationChannel.TELEGRAM;
        when(sender.channel()).thenReturn(channel);
        when(admin.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn(channel.name());
        when(admin.isChannelEnabled(channel)).thenReturn(true);
        when(users.getSettings(user)).thenReturn(UserSettings.defaultSettings());
        when(user.getDisplayName()).thenReturn("A&B");
        var rule = new DigestRule();
        rule.name = MONTHLY_SUMMARY.title();
        rule.templates = Map.of(channel.name(), "{user}\n{list_of_tasks}");
        var service = new TaskDigestDelivery(admin, users, new NotificationSenderRegistry(List.of(sender)));
        String first = "a".repeat(3000);
        String second = "<b>" + "x".repeat(1500);
        when(user.isActive()).thenReturn(true);
        when(user.getKey()).thenReturn("a");
        when(admin.get(UserAccess.ALL, "false")).thenReturn("true");
        var rows = new java.util.LinkedHashMap<Long, String>();
        rows.put(1L, first);
        rows.put(2L, second);
        assertEquals(0, service.send(rule, user, rows, progress()));
        verify(sender).send(user, MONTHLY_SUMMARY.title(), "A&amp;B\n" + first);
        verify(sender).send(user, MONTHLY_SUMMARY.title(), "A&amp;B\n&lt;b&gt;" + "x".repeat(1500));
    }

    @Test
    public void customMonthlyRuleChecksAssigneeButSendsPortalLinkToReporterOnce() throws Exception {
        var first = issue("ABC-1", true);
        var second = issue("ABC-2", true);
        var assignee = mock(ApplicationUser.class);
        when(assignee.getKey()).thenReturn("b");
        for (Issue issue : List.of(first, second)) {
            when(issue.getAssignee()).thenReturn(assignee);
            when(issue.getReporter()).thenReturn(user);
            when(issue.getCreator()).thenReturn(user);
        }
        var own = comment("b", 36 * 3600);
        var reporterComment = comment("a", 30);
        when(comments.getComments(first)).thenReturn(List.of(own));
        when(comments.getComments(second)).thenReturn(List.of(reporterComment));
        var custom = new DigestRule();
        custom.name = "Проверка";
        custom.day = 1;
        custom.enabled = true;
        custom.missingComment = true;
        custom.commentHours = 48;
        custom.portal = true;
        custom.recipients = "reporter,creator";
        custom.statuses = Map.of("ABC", Set.of("11"));
        custom.portalIds = Map.of("ABC", "57");
        custom.templates = Map.of("EMAIL", "{list_of_tasks}");
        run(DAILY_REMINDER, List.of(first, second), false, custom);
        verify(delivery).send(argThat(rule -> rule.name.equals("Проверка")), eq(user),
                eq(Map.of(2L, "ABC-2 Тема — https://jira/servicedesk/customer/portal/98/ABC-2")), any());
        verifyNoMoreInteractions(delivery);
    }

    @Test
    public void linkDependsOnRolePerIssueAndPortalWinsForOverlappingRoles() throws Exception {
        var colleague = mock(ApplicationUser.class);
        when(colleague.getKey()).thenReturn("b");
        when(colleague.isActive()).thenReturn(true);
        var first = issue("ABC-1", true);
        var second = issue("ABC-2", true);
        when(first.getReporter()).thenReturn(user);
        when(first.getAssignee()).thenReturn(colleague);
        when(permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, first, colleague)).thenReturn(true);
        when(second.getReporter()).thenReturn(user);
        when(second.getAssignee()).thenReturn(user);
        var third = issue("ABC-3", true);
        when(third.getAssignee()).thenReturn(user);
        var rule = new DigestRule();
        rule.enabled = true;
        rule.recipients = "reporter,assignee";
        rule.portalRecipients = Set.of("reporter");
        rule.statuses = Map.of("ABC", Set.of("11"));
        rule.portalIds = Map.of("ABC", "57");
        run(DAILY_REMINDER, List.of(first, second, third), false, rule);
        verify(delivery).send(any(), eq(user), eq(Map.of(
                1L, "ABC-1 Тема — https://jira/servicedesk/customer/portal/98/ABC-1",
                2L, "ABC-2 Тема — https://jira/servicedesk/customer/portal/98/ABC-2",
                3L, "ABC-3 Тема — https://jira/browse/ABC-3")), any());
        verify(jsm, times(1)).portalPrefix(user, project, "https://jira");
        verify(delivery).send(any(), eq(colleague), eq(Map.of(1L, "ABC-1 Тема — https://jira/browse/ABC-1")), any());
        verifyNoMoreInteractions(delivery);
    }
}
