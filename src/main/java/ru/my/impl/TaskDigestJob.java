package ru.my.impl;

import com.atlassian.jira.bc.issue.search.SearchService;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.comments.Comment;
import com.atlassian.jira.issue.comments.CommentManager;
import com.atlassian.jira.issue.changehistory.ChangeHistoryManager;
import com.atlassian.jira.jql.parser.JqlQueryParser;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.project.Project;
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
import ru.my.ao.DigestFailureEntity;
import ru.my.api.AdminSettingsService;
import ru.my.impl.util.NotificationErrors;


import javax.annotation.Nonnull;
import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.inject.Inject;
import javax.inject.Named;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Личные списки задач и сводки для каналов Mattermost. Каждое расписание выполняется на одной ноде Jira. */
@Named
public class TaskDigestJob implements JobRunner {
    private static final Logger log = LoggerFactory.getLogger(TaskDigestJob.class);
    public static final String COVERAGE_START = "digest.coverageStart";
    public static final String LAST_RESULT = "digest.lastResult";
    private static final String PREFIX = "ru.noname.atlassian.jira.in.digest";
    private static final JobRunnerKey RUNNER = JobRunnerKey.of(PREFIX);
    private static final JobRunnerKey MANUAL = JobRunnerKey.of(PREFIX + ".manual");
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
    private final ChangeHistoryManager history;
    private final ApplicationProperties properties;
    private final AdminSettingsService settings;
    private final DigestJournal journal;
    private final TaskDigestDelivery delivery;
    private final JsmAccess jsm;
    private final ChannelDigestDelivery channels;

    @Inject
    public TaskDigestJob(@ComponentImport SchedulerService scheduler, @ComponentImport TimeZoneManager zones,
                         @ComponentImport SearchService search, @ComponentImport JqlQueryParser parser,
                         @ComponentImport PermissionManager permissions, @ComponentImport CommentManager comments,
                         @ComponentImport ApplicationProperties properties, AdminSettingsService settings,
                         TaskDigestDelivery delivery, @ComponentImport ProjectManager projects,
                         @ComponentImport WatcherManager watchers, @ComponentImport CustomFieldManager fields,
                         DigestJournal journal, JsmAccess jsm, ChannelDigestDelivery channels,
                         @ComponentImport ChangeHistoryManager history) {
        this.history = history;
        this.channels = channels;
        this.jsm = jsm;
        this.journal = journal;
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
            scheduler.registerJobRunner(MANUAL, this::runManual);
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
        scheduler.unregisterJobRunner(MANUAL);
        scheduler.unregisterJobRunner(RUNNER);
    }

    @Override
    public JobRunnerResponse runJob(@Nonnull JobRunnerRequest request) {
        var lock = journal.lock();
        if (!lock.tryLock()) return JobRunnerResponse.success();
        try {
            var now = request.getStartTime().toInstant().atZone(zones.getDefaultTimezone().toZoneId());
            // Первый запуск после установки не воспроизводит прошлые рассылки.
            String start = settings.get(COVERAGE_START, "");
            if (UserAccess.disabled(settings)) {
                if (start != null && !start.isBlank()) settings.set(COVERAGE_START, "");
                cleanup(now.toInstant(), now.toInstant());
                return JobRunnerResponse.success();
            }
            if (start == null || start.isBlank()) {
                start = Long.toString(now.truncatedTo(ChronoUnit.MINUTES).toInstant().toEpochMilli());
                settings.set(COVERAGE_START, start);
            }
            var since = Instant.ofEpochMilli(Long.parseLong(start));
            cleanup(now.toInstant(), since);
            Instant checkpoint = now.truncatedTo(ChronoUnit.MINUTES).toInstant();
            var contexts = ProjectContexts.parse(settings.get(ProjectContexts.KEY, ""));
            int executed = 0;
            int errors = 0;
            for (var context : contexts) {
                for (var rule : DigestRule.rules(context, action -> AdminSettingsService.actionEnabled(settings, action))) {
                    if (request.isCancellationRequested()) return JobRunnerResponse.aborted("Остановлено");
                    var due = slots(rule, now, since);
                    if (due.isEmpty()) continue;
                    var scheduled = due.get(due.size() - 1);
                    var claim = journal.begin(rule.id, due, now.toInstant());
                    if (claim.waiting() && scheduled.toInstant().isBefore(checkpoint)) {
                        checkpoint = scheduled.toInstant();
                    }
                    var run = claim.run();
                    if (run == null) continue;
                    executed++;
                    int failed;
                    try {
                        failed = collect(now, request::isCancellationRequested, rule, context, contexts, journal.progress(run));
                    } catch (RuntimeException e) {
                        failed = 1;
                        log.warn("{}: {}", rule.name, NotificationErrors.summarize(e));
                    }
                    journal.finish(run, failed, request.isCancellationRequested());
                    errors += failed;
                    if (run.getNextAttempt() != null && scheduled.toInstant().isBefore(checkpoint)) {
                        checkpoint = scheduled.toInstant();
                    }
                }
            }
            if (executed > 0) {
                String status = request.isCancellationRequested() ? "остановлено" : "ошибок " + errors;
                settings.set(LAST_RESULT, now.toOffsetDateTime() + " — правил " + executed + ", " + status);
                if (request.isCancellationRequested()) return JobRunnerResponse.aborted("Остановлено");
            }
            // Сдвигаем границу только после обхода всех правил, не перешагивая ожидающие повторы.
            if (!checkpoint.isBefore(since.plus(Duration.ofHours(1)))) {
                settings.setAllIfUnchanged(Map.of(COVERAGE_START, start),
                        Map.of(COVERAGE_START, Long.toString(checkpoint.toEpochMilli())));
            }
            return errors == 0 ? JobRunnerResponse.success() : JobRunnerResponse.failed("Ошибок: " + errors);
        } catch (Exception e) {
            log.error("Ошибка рассылки: {}", NotificationErrors.summarize(e));
            try {
                settings.set(LAST_RESULT, request.getStartTime().toInstant() + " — ошибка рассылки");
            } catch (RuntimeException unavailable) {
                log.warn("Не удалось сохранить результат рассылки");
            }
            return JobRunnerResponse.failed("Ошибка рассылки");
        } finally {
            lock.unlock();
        }
    }

    /** Проверяет черновик с текущими правами и настройками транспорта без записи в журнал. */
    public Map<String, Object> preview(ApplicationUser admin, List<ProjectContext> contexts, String contextId,
                                       DigestRule rule, String channelMap) {
        var context = contexts.stream().filter(c -> c.id().equals(contextId)).findFirst().orElseThrow();
        rule.enabled = true;
        var required = ru.my.model.NotificationChannel.required(settings.get(ru.my.model.NotificationChannel.REQUIRED_KEY, ""),
                settings::isChannelEnabled);
        String error = rule.error(required);
        if (error != null) throw new IllegalArgumentException(error);
        if (UserAccess.disabled(settings)) throw new IllegalArgumentException("Плагин отключён");
        var config = ru.my.model.DigestChannels.parse(Map.of(ru.my.model.DigestChannels.MAP, channelMap,
                ru.my.model.DigestChannels.LIMIT, String.valueOf(Integer.MAX_VALUE)));
        var preview = new DigestPreview(admin, config);
        int errors = collect(ZonedDateTime.now(zones.getDefaultTimezone().toZoneId()), () -> false,
                rule, context, contexts, new DigestJournal.Progress(preview));
        return preview.result(errors);
    }

    /** В планировщик передаются только ID и выбранные способы доставки. */
    public void enqueue(String id, boolean personal, boolean channelsEnabled, String version) {
        var lock = journal.lock();
        if (!lock.tryLock()) throw new IllegalStateException();
        try {
            var contexts = currentContexts(version);
            var rule = savedRule(contexts, id, personal, channelsEnabled);
            var run = journal.manual(rule.id, Instant.now());
            try {
                scheduler.scheduleJob(JobId.of(PREFIX + "." + run.getRunKey()), JobConfig.forJobRunnerKey(MANUAL)
                        .withRunMode(RunMode.RUN_ONCE_PER_CLUSTER).withSchedule(Schedule.runOnce(new java.util.Date()))
                        .withParameters(Map.of("run", run.getID(), "personal", personal, "channels", channelsEnabled,
                                "version", version)));
            } catch (SchedulerServiceException | RuntimeException e) {
                journal.finish(run, 1, false);
                throw new IllegalStateException(e);
            }
        } finally {
            lock.unlock();
        }
    }

    private List<ProjectContext> currentContexts(String version) {
        String raw = settings.get(ProjectContexts.KEY, "");
        if (UserAccess.disabled(settings) || !ProjectContexts.version(raw).equals(version))
            throw new IllegalStateException();
        return ProjectContexts.parse(raw);
    }

    /** Ручной запуск может только сузить список способов доставки сохранённого правила. */
    private DigestRule savedRule(List<ProjectContext> contexts, String id, boolean personal, boolean channel) {
        for (var context : contexts) {
            for (var rule : DigestRule.rules(context, a -> AdminSettingsService.actionEnabled(settings, a))) {
                if (!rule.id.equals(id)) continue;
                if (!rule.enabled || (!personal && !channel) || (personal && !rule.personal)
                        || (channel && !rule.channelsEnabled)) throw new IllegalStateException();
                rule.personal = personal;
                rule.channelsEnabled = channel;
                return rule;
            }
        }
        throw new IllegalStateException();
    }

    /** Общая кластерная блокировка исключает пересечение с плановым запуском и адресным повтором. */
    private JobRunnerResponse runManual(JobRunnerRequest request) {
        var args = request.getJobConfig().getParameters();
        var lock = journal.lock();
        lock.lock();
        try {
            var run = journal.startManual((Integer) args.get("run"));
            if (run == null) return JobRunnerResponse.success();
            int errors = 1;
            try {
                var contexts = currentContexts((String) args.get("version"));
                var rule = savedRule(contexts, run.getRuleId(), (Boolean) args.get("personal"), (Boolean) args.get("channels"));
                var context = contexts.stream().filter(c -> DigestRule.rules(c, a -> true).stream()
                        .anyMatch(r -> rule.id.equals(r.id))).findFirst().orElseThrow();
                errors = collect(ZonedDateTime.now(zones.getDefaultTimezone().toZoneId()), request::isCancellationRequested,
                        rule, context, contexts, journal.progress(run));
            } catch (RuntimeException e) {
                log.warn("Ошибка ручного запуска: {}", NotificationErrors.summarize(e));
            } finally {
                journal.finish(run, errors, request.isCancellationRequested());
            }
            return errors == 0 ? JobRunnerResponse.success() : JobRunnerResponse.failed("Ошибка ручной рассылки");
        } finally {
            lock.unlock();
        }
    }

    private void cleanup(Instant now, Instant since) {
        try {
            journal.cleanup(now, since);
        } catch (RuntimeException e) {
            log.warn("Ошибка очистки журнала рассылок: {}", NotificationErrors.summarize(e));
        }
    }

    /** Перебираем календарные даты, чтобы длительный простой не требовал обхода каждой минуты. */
    public static List<ZonedDateTime> slots(DigestRule rule, ZonedDateTime now, Instant since) {
        if (!rule.enabled || rule.skipsWeekend(now)) return List.of();
        Instant from = Instant.ofEpochMilli(Math.max(rule.activeFrom, since.toEpochMilli()));
        var time = java.time.LocalTime.parse(rule.time);
        var result = new java.util.ArrayList<ZonedDateTime>();
        for (var day = from.atZone(now.getZone()).toLocalDate(); !day.isAfter(now.toLocalDate()); day = day.plusDays(1)) {
            var scheduled = day.atTime(time).atZone(now.getZone());
            if (!scheduled.toInstant().isBefore(from) && !scheduled.isAfter(now) && rule.due(scheduled)) {
                result.add(scheduled);
            }
        }
        return result;
    }

    private record RecipientLink(ApplicationUser user, boolean portal) {}
    private record Digest(ApplicationUser user, Map<Long, String> rows) {}

    /**
     * Проверяет принадлежность проектов контексту на момент запуска.
     * Сначала собирает задачи всех проектов, чтобы общий канал получил одну сводку.
     * При сбое Mattermost продолжает личную рассылку.
     *
     * @return число ошибок сбора и доставки для журнала запуска
     */
    private int collect(ZonedDateTime time, java.util.function.BooleanSupplier cancelled, DigestRule rule, ProjectContext context,
                        List<ProjectContext> contexts, DigestJournal.Progress progress) {
        int errors = 0;
        Map<String, Map<Long, String>> channelRows = new LinkedHashMap<>();
        Map<String, Digest> digests = new LinkedHashMap<>();
        for (var entry : rule.statuses.entrySet()) {
            if (cancelled.getAsBoolean()) return errors;
            if (entry.getValue().isEmpty()) continue;
            String key = entry.getKey();
            try {
                var project = projects.getProjectByCurrentKey(key);
                if (project == null) {
                    if (progress.preview != null) progress.preview.skipped(Set.of(), "Не найден проект " + key);
                    continue;
                }
                var category = project.getProjectCategoryObject();
                // Проект мог перейти в другой контекст после сохранения настроек.
                if (ProjectContexts.resolve(contexts, key, category == null ? null : category.getId()) != context) continue;
                errors += collectProject(time, cancelled, rule, project, entry.getValue(), digests, progress,
                        rule.channelsEnabled ? channelRows.computeIfAbsent(key, ignored -> new LinkedHashMap<>()) : null);
            } catch (Exception e) {
                errors++;
                log.warn("{}: ошибка проекта {}: {}", rule.name, key, NotificationErrors.summarize(e));
            }
        }
        if (!channelRows.isEmpty() && !cancelled.getAsBoolean()) {
            try {
                errors += channels.send(rule, channelRows, progress, cancelled);
            } catch (RuntimeException e) {
                errors++;
                log.warn("{}: ошибка каналов Mattermost: {}", rule.name, NotificationErrors.summarize(e));
            }
        }
        for (Digest digest : digests.values()) {
            if (cancelled.getAsBoolean()) return errors;
            try {
                if (UserAccess.disabled(settings)) break;
                errors += delivery.send(rule, digest.user, digest.rows, progress);
            } catch (RuntimeException e) {
                errors++;
                log.warn("{}: ошибка получателя: {}", rule.name, NotificationErrors.summarize(e));
            }
        }
        log.info("{}: контекст {}, получателей {}", rule.name, context.id(), digests.size());
        return errors;
    }

    /**
     * Отбирает задачи проекта по статусам и дополнительным условиям.
     * Поиск выполняется без сессии пользователя. Для личного списка метод проверяет
     * право получателя на просмотр задачи. В канал попадают только задачи без уровня
     * безопасности. Права участников канала в Jira метод не проверяет.
     *
     * @param digests личные списки по ключу пользователя, общие для всех проектов правила
     * @param channelRows строки текущего проекта по ID задачи или {@code null}, если каналы выключены
     */
    private int collectProject(ZonedDateTime time, java.util.function.BooleanSupplier cancelled, DigestRule rule, Project project,
                               Set<String> statuses, Map<String, Digest> digests, DigestJournal.Progress progress,
                               Map<Long, String> channelRows) throws Exception {
        Long projectId = project.getId();
        if (channelRows == null && (!rule.personal || rule.recipients == null || rule.recipients.isBlank())) return 0;
        if (statuses.isEmpty() || statuses.stream().anyMatch(id -> !id.matches("[0-9]+"))) {
            throw new IllegalArgumentException("Проверьте статусы");
        }
        // Статус проверяем при обходе, чтобы зафиксировать и задачи вне выбранных статусов.
        var query = parser.parseQuery("project = " + projectId + " ORDER BY key ASC");
        String baseUrl = properties.getBaseUrl(UrlMode.CANONICAL);
        // Только на время обработки этого проекта. У разных получателей доступ к порталу различается.
        Map<String, String> portalLinks = new LinkedHashMap<>();
        var selection = new DigestSelection(rule, time, history, comments);
        int errors = 0;
        for (int offset = 0; ; offset += PAGE_SIZE) {
            if (cancelled.getAsBoolean()) return errors;
            // Поиск без сессии. Для личных списков проверяем права каждого получателя.
            var page = search.searchOverrideSecurity(null, query, new PagerFilter<>(offset, PAGE_SIZE));
            Map<String, List<Long>> decisions = new LinkedHashMap<>();
            for (Issue issue : page.getResults()) {
                if (!projectId.equals(issue.getProjectId())) continue;
                if (progress.preview != null && !permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS,
                        issue, progress.preview.admin)) continue;
                String reason;
                try {
                    reason = prepare(rule, selection, project, statuses, issue, digests, channelRows, baseUrl, portalLinks);
                } catch (RuntimeException e) {
                    errors++;
                    reason = "Ошибка проверки задачи";
                    log.warn("{}: пропущена задача {}: {}", rule.name, issue.getKey(), NotificationErrors.summarize(e));
                }
                if (progress.preview != null) progress.preview.checked(issue.getId(), issue.getKey(), reason);
                decisions.computeIfAbsent(reason, ignored -> new ArrayList<>()).add(issue.getId());
            }
            progress.checked(decisions);
            if (offset + PAGE_SIZE >= page.getTotal() || page.getResults().isEmpty()) break;
        }
        return errors;
    }

    /** Одна и та же проверка применяется при запуске по расписанию и при адресном повторе. */
    private String prepare(DigestRule rule, DigestSelection selection, Project project, Set<String> statuses,
                           Issue issue, Map<String, Digest> digests, Map<Long, String> channelRows,
                           String baseUrl, Map<String, String> portalLinks) {
        if (!statuses.contains(issue.getStatusId())) return "Статус задачи не входил в выбранные для проекта";
        String rejected = selection.rejection(issue);
        if (rejected != null) return rejected;
        String jiraUrl = baseUrl + "/browse/";
        var values = selection.fields(issue, rule.rowTemplate);
        // Участники канала могут не иметь доступа к защищённым задачам.
        String channelResult = "";
        if (channelRows != null) {
            if (issue.getSecurityLevelId() == null) {
                channelRows.put(issue.getId(), DigestSelection.row(rule.rowTemplate, values, jiraUrl));
                channelResult = "Задача отобрана для каналов.";
            } else {
                channelResult = "Каналы исключены из-за уровня безопасности.";
            }
        }
        if (!rule.personal) return channelResult;
        boolean included = false;
        // Один пользователь может быть автором и исполнителем. Портал имеет приоритет в рамках задачи.
        Map<String, RecipientLink> links = new LinkedHashMap<>();
        for (String source : rule.recipients.split(",")) {
            boolean portal = rule.usesPortal(source);
            for (ApplicationUser user : IssueRecipients.resolve(source, issue, watchers, fields)) {
                if (portal || !links.containsKey(user.getKey())) {
                    links.put(user.getKey(), new RecipientLink(user, portal));
                }
            }
        }
        for (RecipientLink link : links.values()) {
            ApplicationUser user = link.user();
            if (!UserAccess.allows(settings, user)
                    || !permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, user)) continue;
            String url = jiraUrl;
            if (link.portal()) {
                url = portalLinks.computeIfAbsent(user.getKey(), ignored -> {
                    String prefixUrl = jsm.portalPrefix(user, project, baseUrl);
                    return prefixUrl == null ? jiraUrl : prefixUrl;
                });
            }
            included = true;
            digests.computeIfAbsent(user.getKey(), k -> new Digest(user, new LinkedHashMap<>()))
                    .rows.put(issue.getId(), DigestSelection.row(rule.rowTemplate, values, url));
        }
        String personal = included ? "Задача отобрана для личной рассылки."
                : links.isEmpty() ? "Не найдены личные получатели." : "У получателей нет доступа к плагину или задаче.";
        return (personal + " " + channelResult).trim();
    }

    /** Повторяем только задачи из записи сбоя. Адресата и канал ограничивает журнал запуска. */
    int retry(DigestFailureEntity failure, DigestJournal.Progress progress, List<Issue> pending, String ruleId) {
        var contexts = ProjectContexts.parse(settings.get(ProjectContexts.KEY, ""));
        if (UserAccess.disabled(settings)) return 0;
        for (var context : contexts) {
            for (var rule : DigestRule.rules(context, action -> AdminSettingsService.actionEnabled(settings, action))) {
                if (!ruleId.equals(rule.id) || !rule.enabled) continue;
                var selection = new DigestSelection(rule, ZonedDateTime.now(zones.getDefaultTimezone().toZoneId()), history, comments);
                Map<String, Digest> digests = new LinkedHashMap<>();
                Map<String, Map<Long, String>> groups = new LinkedHashMap<>();
                boolean channel = failure.getRecipientKey().startsWith("mm-channel:");
                if (channel ? !rule.channelsEnabled : !rule.personal) return 0;
                String base = properties.getBaseUrl(UrlMode.CANONICAL);
                for (var issue : pending) {
                    var project = issue.getProjectObject();
                    if (project == null) continue;
                    var key = project.getKey();
                    var category = project.getProjectCategoryObject();
                    if (ProjectContexts.resolve(contexts, key, category == null ? null : category.getId()) != context) continue;
                    if (channel && issue.getSecurityLevelId() != null) continue;
                    prepare(rule, selection, project, rule.statuses.getOrDefault(key, Set.of()), issue,
                            digests, channel ? groups.computeIfAbsent(key, ignored -> new LinkedHashMap<>()) : null,
                            base, new LinkedHashMap<>());
                }
                if (channel) return groups.isEmpty() ? 0 : channels.send(rule, groups, progress, () -> false);
                var digest = digests.get(failure.getRecipientKey());
                return digest == null ? 0 : delivery.send(rule, digest.user, digest.rows, progress);
            }
        }
        return 0;
    }

    /** Считаем время создания собственного комментария, включая внутренние заметки. */
    public static boolean hasRecentComment(List<Comment> comments, String userKey, Instant now, int hours) {
        Instant from = now.minus(Duration.ofHours(hours));
        for (Comment comment : comments) {
            ApplicationUser author = comment.getAuthorApplicationUser();
            if (author == null || !userKey.equals(author.getKey())) continue;
            Instant created = comment.getCreated().toInstant();
            if (!created.isBefore(from) && !created.isAfter(now)) return true;
        }
        return false;
    }
}
