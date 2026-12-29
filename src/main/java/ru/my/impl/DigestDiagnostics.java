package ru.my.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.IssueManager;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import net.java.ao.Query;
import ru.my.ao.DigestCheckEntity;
import ru.my.ao.DigestFailureEntity;
import ru.my.ao.DigestPartEntity;
import ru.my.ao.DigestRunEntity;
import ru.my.model.NotificationChannel;

import javax.inject.Inject;
import javax.inject.Named;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Читает историю по идентификатору запуска. Ключи и тексты задач не входят в список доставок. */
@Named
public class DigestDiagnostics {
    private final ActiveObjects ao;
    private final IssueManager issues;
    private final PermissionManager permissions;
    private final DigestJournal journal;
    private final TaskDigestJob job;

    @Inject
    public DigestDiagnostics(@ComponentImport ActiveObjects ao, @ComponentImport IssueManager issues,
                             @ComponentImport PermissionManager permissions, DigestJournal journal, TaskDigestJob job) {
        this.ao = ao;
        this.issues = issues;
        this.permissions = permissions;
        this.journal = journal;
        this.job = job;
    }

    private DigestRunEntity find(String ruleId, int id) {
        var run = ao.get(DigestRunEntity.class, id);
        if (run == null || !ruleId.equals(run.getRuleId()) || run.getStartedAt() == null
                || run.getStartedAt().toInstant().isBefore(Instant.now().minus(Duration.ofDays(30)))) return null;
        return run;
    }

    /** Показывает подтверждённые части и ошибки. После успешного повтора исходная ошибка остаётся в истории. */
    public List<Map<String, Object>> deliveries(String ruleId, int id) {
        var run = find(ruleId, id);
        if (run == null) return null;
        var rows = new ArrayList<Map<String, Object>>();
        var sent = new HashMap<String, Set<Long>>();
        for (var part : ao.find(DigestPartEntity.class, Query.select().where("RUN_KEY = ?", run.getRunKey()))) {
            var ids = DigestJournal.parseIds(part.getIssueIds());
            sent.computeIfAbsent(part.getChannel() + ":" + part.getRecipientKey(),
                    ignored -> new HashSet<>()).addAll(ids);
            rows.add(Map.of("recipient", part.getRecipientKey(), "channel", part.getChannel(), "count", ids.size(),
                    "time", part.getSentAt() == null ? 0L : part.getSentAt().getTime(), "status", "SENT"));
        }
        for (var failure : ao.find(DigestFailureEntity.class, Query.select().where("RUN_KEY = ?", run.getRunKey()))) {
            var ids = DigestJournal.parseIds(failure.getIssueIds());
            ids.removeAll(sent.getOrDefault(failure.getChannel() + ":" + failure.getRecipientKey(), Set.of()));
            boolean unresolved = failure.getRecipientKey().startsWith("mm-name:");
            rows.add(Map.of("recipient", failure.getRecipientKey(), "channel", failure.getChannel(),
                    "count", ids.size(), "time", failure.getFailedAt().getTime(), "reason", failure.getReason(),
                    "status", ids.isEmpty() ? "RECOVERED" : "ERROR",
                    "failureId", !unresolved && !ids.isEmpty() && retryable(run) ? failure.getID() : 0));
        }
        rows.sort(Comparator.comparingLong(row -> -(long) row.get("time")));
        return rows;
    }

    /** Права проверяем сейчас, результат отбора читаем на момент попытки. Не пересчитываем прошлое. */
    public List<Map<String, Object>> explain(String ruleId, int id, String key, ApplicationUser admin) {
        var run = find(ruleId, id);
        if (run == null || key == null || key.isBlank() || key.length() > 255) return null;
        var issue = issues.getIssueByCurrentKey(key.trim().toUpperCase(Locale.ROOT));
        if (issue == null || !permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, admin)) return null;
        long issueId = issue.getId();
        var decisions = new LinkedHashMap<Integer, Map<String, Object>>();
        for (var check : ao.find(DigestCheckEntity.class, Query.select()
                .where("RUN_KEY = ? AND FIRST_ISSUE <= ? AND LAST_ISSUE >= ?", run.getRunKey(), issueId, issueId)
                .order("ATTEMPT DESC, ID ASC"))) {
            if (DigestJournal.parseIds(check.getIssueIds()).contains(issueId)) {
                var row = decisions.computeIfAbsent(check.getAttempt(), number -> new HashMap<>(Map.of(
                        "attempt", number, "time", check.getCheckedAt().getTime())));
                row.merge("decision", check.getDecision(), (first, next) -> first + " " + next);
            }
        }
        return List.copyOf(decisions.values());
    }

    private static boolean retryable(DigestRunEntity run) {
        return "FAILED".equals(run.getOutcome()) || "RETRY".equals(run.getOutcome());
    }

    /**
     * Блокировка общая с планировщиком. После её получения перечитываем подтверждения.
     * Ручная попытка не изменяет плановое время и число автоматических попыток.
     */
    public String retry(String ruleId, int id, int failureId, ApplicationUser admin) {
        var lock = journal.lock();
        if (!lock.tryLock()) return "Сейчас выполняется рассылка. Повторите позже.";
        try {
            var run = find(ruleId, id);
            var failure = ao.get(DigestFailureEntity.class, failureId);
            if (run == null || failure == null || !run.getRunKey().equals(failure.getRunKey())
                    || !retryable(run) || failure.getRecipientKey().startsWith("mm-name:"))
                return "Повтор недоступен. Обновите историю.";
            var progress = journal.retryProgress(run, failure);
            var channel = NotificationChannel.valueOf(failure.getChannel());
            var pending = new ArrayList<Issue>();
            for (long issueId : DigestJournal.parseIds(failure.getIssueIds())) {
                if (!progress.eligible(failure.getRecipientKey(), channel, issueId)) continue;
                var issue = issues.getIssueObject(issueId);
                if (issue == null) continue;
                if (!permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, admin))
                    return "Нет доступа ко всем задачам этой отправки.";
                pending.add(issue);
            }
            if (pending.isEmpty()) return "Нет доступных недоставленных задач.";
            int errors;
            try {
                errors = job.retry(failure, progress, pending, ruleId);
            } catch (RuntimeException e) {
                return "Повтор не завершён. Проверьте настройки и журнал плагина.";
            }
            if (errors > 0) return "Повтор завершился с ошибкой. Проверьте историю.";
            if (progress.confirmed() < pending.size())
                return "Часть задач или адресат больше не соответствуют настройкам. Проверьте историю.";
            return null;
        } finally {
            lock.unlock();
        }
    }
}
