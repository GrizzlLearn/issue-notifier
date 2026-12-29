package ru.my.impl;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.changehistory.ChangeHistoryManager;
import com.atlassian.jira.issue.comments.CommentManager;
import ru.my.model.DigestRule;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import com.atlassian.jira.user.ApplicationUser;
import ru.my.model.ActionTemplates;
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

    private final ZonedDateTime time;
    private final ChangeHistoryManager history;

    /**
     * Фиксирует время для всех проверок запуска. Каждое включённое условие использует собственный
     * период относительно этого времени.
     *
     * @param rule параметры рассылки для текущего запуска
     * @param time время запуска в часовом поясе Jira
     * @param history история переходов задачи между статусами
     * @param comments служба чтения комментариев Jira
     */
    DigestSelection(DigestRule rule, ZonedDateTime time, ChangeHistoryManager history, CommentManager comments) {
        this.time = time;
        this.history = history;
        Instant now = time.toInstant();
        var today = time.toLocalDate();
        any = rule.matchAny;
        if (rule.overdue) filters.put("Задача не просрочена", issue -> {
            var due = issue.getDueDate();
            return due != null && due.toLocalDateTime().toLocalDate().isBefore(today);
        });
        if (rule.dueToday) filters.put("Срок исполнения не сегодня", issue -> {
            var due = issue.getDueDate();
            return due != null && due.toLocalDateTime().toLocalDate().equals(today);
        });
        if (rule.dueSoon) filters.put("Срок вне периода от сегодня до " + today.plusDays(rule.dueDays), issue -> {
            var due = issue.getDueDate();
            if (due == null) return false;
            var date = due.toLocalDateTime().toLocalDate();
            return !date.isBefore(today) && !date.isAfter(today.plusDays(rule.dueDays));
        });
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

    /**
     * Читает данные для строки сводки. Историю статусов запрашивает только при наличии
     * соответствующего параметра в шаблоне. Отсутствующие значения заменяет прочерками.
     *
     * @param issue задача Jira, к которой относится событие
     * @param template шаблон одной строки списка задач
     * @return значения полей для строки задачи, с прочерками вместо отсутствующих данных
     */
    Map<String, String> fields(Issue issue, String template) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("key", issue.getKey());
        values.put("summary", issue.getSummary());
        if (template.contains("{status}") && issue.getStatus() != null) values.put("status", issue.getStatus().getName());
        if (template.contains("{assignee}")) values.put("assignee", name(issue.getAssignee()));
        if (template.contains("{reporter}")) values.put("reporter", name(issue.getReporter()));
        if (template.contains("{priority}") && issue.getPriority() != null) values.put("priority", issue.getPriority().getName());
        if (template.contains("{project}") && issue.getProjectObject() != null) values.put("project", issue.getProjectObject().getName());
        if (template.contains("{duedate}")) {
            var due = issue.getDueDate();
            if (due != null) values.put("duedate", due.toLocalDateTime().format(DateTimeFormatter.ofPattern("dd.MM.yyyy")));
        }
        if (template.contains("{updated}")) {
            var updated = issue.getUpdated();
            if (updated != null) values.put("updated", updated.toInstant().atZone(time.getZone())
                    .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")));
        }
        if (template.contains("{days_in_status}") && issue.getCreated() != null) {
            var start = history.getChangeItemsForField(issue, "status").stream()
                    .map(change -> change.getCreated().toInstant()).max(Instant::compareTo).orElse(issue.getCreated().toInstant());
            values.put("days_in_status", Long.toString(Math.max(0, Duration.between(start, time).toDays())));
        }
        for (String key : java.util.List.of("status", "priority", "project", "duedate", "updated", "days_in_status"))
            values.putIfAbsent(key, "—");
        return values;
    }

    /**
     * Для задачи без исполнителя сохраняет место поля в строке сводки.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @return отображаемое имя или прочерк при отсутствии пользователя
     */
    private static String name(ApplicationUser user) {
        return user == null ? "—" : user.getDisplayName();
    }

    /**
     * Выбираем ссылку для конкретного адресата. Участники одной рассылки могут иметь разные права
     * доступа к порталу.
     *
     * @param template шаблон одной строки списка задач
     * @param values изменяемая карта параметров задачи, в которую метод добавит ссылку
     * @param prefix начало ссылки на задачу для выбранного адресата
     * @return одна строка со ссылкой для получателя или прочерк для пустого результата
     */
    static String row(String template, Map<String, String> values, String prefix) {
        values.put("url", prefix + values.get("key"));
        String row = ActionTemplates.renderPlain(template, values).replaceAll("\\R", " ");
        return row.isBlank() ? "—" : row;
    }

    /**
     * Для связки «И» достаточно одного невыполненного условия. При связке «ИЛИ» отклоняем задачу только
     * после проверки всех вариантов.
     *
     * @param issue задача Jira, к которой относится событие
     * @return причина исключения или {@code null}, если задача прошла отбор
     */
    String rejection(Issue issue) {
        for (var entry : filters.entrySet()) {
            if (entry.getValue().test(issue)) {
                if (any) return null;
            } else if (!any) return entry.getKey();
        }
        return any && !filters.isEmpty() ? String.join(". ", filters.keySet()) : null;
    }
}
