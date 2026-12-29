package ru.my.impl;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.changehistory.ChangeHistoryManager;
import com.atlassian.jira.issue.comments.CommentManager;
import ru.my.model.DigestRule;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Одна проверка одновременно определяет результат отбора и причину для журнала.
 * Порог времени одинаков для всех задач запуска. До чтения истории проверяем поля задачи.
 */
final class DigestSelection {
    private final Map<String, Predicate<Issue>> filters = new LinkedHashMap<>();
    private final boolean any;

    DigestSelection(DigestRule rule, Instant now, ChangeHistoryManager history, CommentManager comments) {
        any = rule.matchAny;
        if (rule.unassigned) filters.put("Есть исполнитель", issue -> issue.getAssignee() == null);
        if (rule.noDueDate) filters.put("Указан срок исполнения", issue -> issue.getDueDate() == null);
        if (rule.inactive) {
            var threshold = now.minus(Duration.ofHours(rule.inactiveHours));
            filters.put("Задача обновлялась за последние " + rule.inactiveHours + " ч", issue -> {
                var updated = issue.getUpdated();
                if (updated == null) updated = issue.getCreated();
                return updated != null && !updated.toInstant().isAfter(threshold);
            });
        }
        if (rule.staleStatus) {
            var threshold = now.minus(Duration.ofHours(rule.statusHours));
            filters.put("Задача в текущем статусе менее " + rule.statusHours + " ч", issue -> {
                if (issue.getCreated() == null || issue.getCreated().toInstant().isAfter(threshold)) return false;
                return history.getChangeItemsForField(issue, "status").stream()
                        .noneMatch(change -> change.getCreated().toInstant().isAfter(threshold));
            });
        }
        if (rule.missingComment) filters.put("Нет исполнителя или он оставил комментарий за последние "
                + rule.commentHours + " ч", issue -> {
            var assignee = issue.getAssignee();
            return assignee != null && !TaskDigestJob.hasRecentComment(comments.getComments(issue),
                    assignee.getKey(), now, rule.commentHours);
        });
    }

    /** Для И достаточно первой причины. При ИЛИ отказ означает, что не выполнено ни одно условие. */
    String rejection(Issue issue) {
        for (var entry : filters.entrySet()) {
            if (entry.getValue().test(issue)) {
                if (any) return null;
            } else if (!any) return entry.getKey();
        }
        return any && !filters.isEmpty() ? String.join(". ", filters.keySet()) : null;
    }
}
