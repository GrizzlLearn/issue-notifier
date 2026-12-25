package ru.my.impl;

import com.atlassian.jira.bc.issue.search.SearchService;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.comments.Comment;
import com.atlassian.jira.issue.comments.CommentManager;
import com.atlassian.jira.jql.parser.JqlQueryParser;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.project.ProjectManager;
import ru.my.model.DigestRule;
import com.atlassian.jira.issue.CustomFieldManager;
import com.atlassian.jira.issue.watchers.WatcherManager;
import ru.my.model.ProjectContexts;
import ru.my.model.ProjectContext;
import com.atlassian.jira.timezone.TimeZoneManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.web.bean.PagerFilter;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import com.atlassian.scheduler.JobRunner;
import com.atlassian.scheduler.JobRunnerRequest;
import com.atlassian.scheduler.JobRunnerResponse;
import com.atlassian.scheduler.SchedulerService;
import com.atlassian.scheduler.SchedulerServiceException;
import com.atlassian.scheduler.config.JobConfig;
import com.atlassian.scheduler.config.JobId;
import com.atlassian.scheduler.config.JobRunnerKey;
import com.atlassian.scheduler.config.RunMode;
import com.atlassian.scheduler.config.Schedule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.impl.util.NotificationErrors;


import javax.annotation.Nonnull;
import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.inject.Inject;
import javax.inject.Named;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Персональные списки задач. Каждое расписание выполняется на одной ноде Jira. */
@Named
public class TaskDigestJob implements JobRunner {
    private static final Logger log = LoggerFactory.getLogger(TaskDigestJob.class);
    private static final String PREFIX = "ru.noname.atlassian.jira.in.digest";
    private static final JobRunnerKey RUNNER = JobRunnerKey.of(PREFIX);
    private static final JobId JOB = JobId.of(PREFIX + ".rules");
    private final WatcherManager watchers;
    private final CustomFieldManager fields;
    private static final int PAGE_SIZE = 200;

    private final ProjectManager projects;
    private final SchedulerService scheduler;
    private final TimeZoneManager zones;
    private final SearchService search;
    private final JqlQueryParser parser;
    private final PermissionManager permissions;
    private final CommentManager comments;
    private final ApplicationProperties properties;
    private final AdminSettingsService settings;
    private final TaskDigestDelivery delivery;

    @Inject
    public TaskDigestJob(@ComponentImport SchedulerService scheduler, @ComponentImport TimeZoneManager zones,
                         @ComponentImport SearchService search, @ComponentImport JqlQueryParser parser,
                         @ComponentImport PermissionManager permissions, @ComponentImport CommentManager comments,
                         @ComponentImport ApplicationProperties properties, AdminSettingsService settings,
                         TaskDigestDelivery delivery, @ComponentImport ProjectManager projects,
                         @ComponentImport WatcherManager watchers, @ComponentImport CustomFieldManager fields) {
        this.watchers = watchers;
        this.fields = fields;
        this.projects = projects;
        this.scheduler = scheduler;
        this.zones = zones;
        this.search = search;
        this.parser = parser;
        this.permissions = permissions;
        this.comments = comments;
        this.properties = properties;
        this.settings = settings;
        this.delivery = delivery;
    }

    @PostConstruct
    public void start() throws SchedulerServiceException {
        scheduler.registerJobRunner(RUNNER, this);
        try {
            var config = JobConfig.forJobRunnerKey(RUNNER).withRunMode(RunMode.RUN_ONCE_PER_CLUSTER);
            scheduler.scheduleJob(JOB, config.withSchedule(Schedule.forCronExpression("0 * * * * ?")));
            for (String suffix : List.of(".daily", ".monthly")) {
                JobId old = JobId.of(PREFIX + suffix);
                if (scheduler.getJobDetails(old) != null) scheduler.unscheduleJob(old);
            }
        } catch (SchedulerServiceException e) {
            stop();
            throw e;
        }
    }

    @PreDestroy
    public void stop() {
        scheduler.unregisterJobRunner(RUNNER);
    }

    @Override
    public JobRunnerResponse runJob(@Nonnull JobRunnerRequest request) {
        try {
            if (UserAccess.disabled(settings)) return JobRunnerResponse.success();
            var now = request.getStartTime().toInstant().atZone(zones.getDefaultTimezone().toZoneId());
            var contexts = ProjectContexts.parse(settings.get(ProjectContexts.KEY, ""));
            int errors = 0;
            for (var context : contexts) {
                for (var rule : DigestRule.rules(context, action -> AdminSettingsService.actionEnabled(settings, action))) {
                    if (!rule.due(now)) continue;
                    if (request.isCancellationRequested()) return JobRunnerResponse.aborted("Остановлено");
                    errors += collect(request, rule, context, contexts);
                }
            }
            return errors == 0 ? JobRunnerResponse.success() : JobRunnerResponse.failed("Ошибок: " + errors);
        } catch (Exception e) {
            log.error("Ошибка рассылки: {}", NotificationErrors.summarize(e));
            return JobRunnerResponse.failed("Ошибка рассылки");
        }
    }

    private record RecipientLink(ApplicationUser user, String url) {}
    private record Digest(ApplicationUser user, List<String> rows) {}

    private int collect(JobRunnerRequest request, DigestRule rule, ProjectContext context,
                        List<ProjectContext> contexts) {
        int errors = 0;
        Map<String, Digest> digests = new LinkedHashMap<>();
        for (var entry : rule.statuses.entrySet()) {
            if (request.isCancellationRequested()) return errors;
            if (entry.getValue().isEmpty()) continue;
            String key = entry.getKey();
            try {
                var project = projects.getProjectByCurrentKey(key);
                if (project == null) continue;
                var category = project.getProjectCategoryObject();
                // Проект мог перейти в другой контекст после сохранения настроек.
                if (ProjectContexts.resolve(contexts, key, category == null ? null : category.getId()) != context) continue;
                errors += collectProject(request, rule, project.getId(), entry.getValue(),
                        rule.portalIds.get(key), digests);
            } catch (Exception e) {
                errors++;
                log.warn("{}: ошибка проекта {}: {}", rule.name, key, NotificationErrors.summarize(e));
            }
        }
        for (Digest digest : digests.values()) {
            if (request.isCancellationRequested()) return errors;
            try {
                if (UserAccess.disabled(settings)) break;
                errors += delivery.send(rule, digest.user, digest.rows);
            } catch (RuntimeException e) {
                errors++;
                log.warn("{}: ошибка получателя: {}", rule.name, NotificationErrors.summarize(e));
            }
        }
        log.info("{}: контекст {}, получателей {}", rule.name, context.id(), digests.size());
        return errors;
    }

    private int collectProject(JobRunnerRequest request, DigestRule rule, Long projectId,
                               Set<String> statuses, String portalId, Map<String, Digest> digests) throws Exception {
        if (rule.recipients == null || rule.recipients.isBlank()) return 0;
        if (statuses.isEmpty() || statuses.stream().anyMatch(id -> !id.matches("[0-9]+"))
                || (rule.needsPortal() && (portalId == null || !portalId.matches("[1-9][0-9]*")))) {
            throw new IllegalArgumentException("Проверьте статусы и ID портала");
        }
        String filter = "project = " + projectId + " AND status IN (" + String.join(",", statuses) + ")";
        if (rule.missingComment) filter += " AND assignee IS NOT EMPTY";
        else if ("reporter".equals(rule.recipients)) filter += " AND reporter IS NOT EMPTY";
        filter += " ORDER BY key ASC";
        var query = parser.parseQuery(filter);
        String baseUrl = properties.getBaseUrl(UrlMode.CANONICAL);
        String jiraUrl = baseUrl + "/browse/";
        String portalUrl = baseUrl + "/servicedesk/customer/portal/" + portalId + "/";
        String[] sources = rule.recipients.split(",");
        Instant now = request.getStartTime().toInstant();
        int errors = 0;
        for (int offset = 0; ; offset += PAGE_SIZE) {
            if (request.isCancellationRequested()) return errors;
            // Поиск без сессии. До включения каждой строки проверяем доступ самого получателя.
            var page = search.searchOverrideSecurity(null, query, new PagerFilter<>(offset, PAGE_SIZE));
            for (Issue issue : page.getResults()) {
                if (!projectId.equals(issue.getProjectId()) || !statuses.contains(issue.getStatusId())) continue;
                try {
                    if (rule.missingComment) {
                        var assignee = issue.getAssignee();
                        if (assignee == null || hasRecentComment(comments.getComments(issue), assignee.getKey(), now)) continue;
                    }
                    String prefix = issue.getKey() + " " + issue.getSummary().replaceAll("\\R", " ") + " — ";
                    // Один пользователь может быть автором и исполнителем. Портал имеет приоритет в рамках задачи.
                    Map<String, RecipientLink> links = new LinkedHashMap<>();
                    for (String source : sources) {
                        boolean portal = rule.usesPortal(source);
                        for (ApplicationUser user : IssueRecipients.resolve(source, issue, watchers, fields)) {
                            if (portal || !links.containsKey(user.getKey())) {
                                links.put(user.getKey(), new RecipientLink(user, portal ? portalUrl : jiraUrl));
                            }
                        }
                    }
                    for (RecipientLink link : links.values()) {
                        ApplicationUser user = link.user();
                        if (!UserAccess.allows(settings, user)
                                || !permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, user)) continue;
                        digests.computeIfAbsent(user.getKey(), k -> new Digest(user, new ArrayList<>())).rows.add(prefix + link.url() + issue.getKey());
                    }
                } catch (RuntimeException e) {
                    errors++;
                    log.warn("{}: пропущена задача {}: {}", rule.name, issue.getKey(), NotificationErrors.summarize(e));
                }
            }
            if (offset + PAGE_SIZE >= page.getTotal() || page.getResults().isEmpty()) break;
        }
        return errors;
    }

    /** Считаем время создания собственного комментария, включая внутренние заметки. */
    static boolean hasRecentComment(List<Comment> comments, String userKey, Instant now) {
        Instant from = now.minus(Duration.ofHours(24));
        for (Comment comment : comments) {
            ApplicationUser author = comment.getAuthorApplicationUser();
            if (author == null || !userKey.equals(author.getKey())) continue;
            Instant created = comment.getCreated().toInstant();
            if (!created.isBefore(from) && !created.isAfter(now)) return true;
        }
        return false;
    }
}
