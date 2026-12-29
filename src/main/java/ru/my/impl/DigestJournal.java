package ru.my.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.beehive.ClusterLockService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import net.java.ao.DBParam;
import net.java.ao.Query;
import ru.my.ao.DigestPartEntity;
import ru.my.ao.DigestRunEntity;
import ru.my.model.NotificationChannel;

import javax.inject.Inject;
import javax.inject.Named;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.Lock;
import java.util.stream.Collectors;

/** Общий для узлов журнал. Изменения выполняются под одной блокировкой планировщика. */
@Named
public class DigestJournal {
    public record Claim(DigestRunEntity run, boolean waiting) {}
    static final int MAX_ATTEMPTS = 6;
    private final ActiveObjects ao;
    private final ClusterLockService locks;

    @Inject
    public DigestJournal(@ComponentImport ActiveObjects ao, @ComponentImport ClusterLockService locks) {
        this.ao = ao;
        this.locks = locks;
    }

    public Lock lock() {
        return locks.getLockForName("ru.noname.atlassian.jira.in.digest.execution");
    }

    /** Повторный час при переходе на зимнее время относится к тому же локальному запуску. */
    public Claim begin(String ruleId, List<ZonedDateTime> due, Instant now) {
        var slot = due.get(due.size() - 1);
        String key = ruleId + ":" + slot.toLocalDateTime();
        return ao.executeInTransaction(() -> {
            var existing = ao.find(DigestRunEntity.class, Query.select().where("RUN_KEY = ?", key));
            var run = existing.length == 0 ? ao.create(DigestRunEntity.class,
                    new DBParam("RUN_KEY", key), new DBParam("RULE_ID", ruleId),
                    new DBParam("SCHEDULED_AT", Date.from(slot.toInstant())),
                    new DBParam("ATTEMPTS", 0), new DBParam("ERRORS", 0)) : existing[0];
            // Объединяем пропуски и регистрируем последний запуск в одной транзакции.
            for (int i = 0; i < due.size() - 1; i++) {
                supersede(ruleId, due.get(i), key, now);
            }
            if (existing.length != 0 && !ready(run, now)) {
                return new Claim(null, run.getAttempts() < MAX_ATTEMPTS && run.getNextAttempt() != null);
            }
            int attempt = run.getAttempts() + 1;
            run.setAttempts(attempt);
            run.setStartedAt(Date.from(now));
            run.setOutcome("RUNNING");
            // Срок повтора фиксируем до внешнего вызова на случай остановки JVM.
            run.setNextAttempt(Date.from(now.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).plusSeconds(60L << (attempt - 1))));
            run.save();
            return new Claim(run, false);
        });
    }

    /** Завершённые запуски сохраняют свой результат. Незавершённые передают подтверждения последнему. */
    private void supersede(String ruleId, ZonedDateTime slot, String latestKey, Instant now) {
        String key = ruleId + ":" + slot.toLocalDateTime();
        var rows = ao.find(DigestRunEntity.class, Query.select().where("RUN_KEY = ?", key));
        if (rows.length == 0) {
            ao.create(DigestRunEntity.class, new DBParam("RUN_KEY", key), new DBParam("RULE_ID", ruleId),
                    new DBParam("SCHEDULED_AT", Date.from(slot.toInstant())), new DBParam("STARTED_AT", Date.from(now)),
                    new DBParam("ATTEMPTS", 0), new DBParam("ERRORS", 0), new DBParam("OUTCOME", "SUPERSEDED"));
            return;
        }
        var previous = rows[0];
        if (previous.getNextAttempt() == null || previous.getAttempts() >= MAX_ATTEMPTS) return;
        for (var part : ao.find(DigestPartEntity.class, Query.select().where("RUN_KEY = ?", key))) {
            part.setRunKey(latestKey);
            part.save();
        }
        previous.setNextAttempt(null);
        previous.setOutcome("SUPERSEDED");
        previous.save();
    }

    public static boolean ready(DigestRunEntity run, Instant now) {
        return run.getAttempts() < MAX_ATTEMPTS && run.getNextAttempt() != null
                && !run.getNextAttempt().toInstant().isAfter(now);
    }

    public void finish(DigestRunEntity run, int errors, boolean interrupted) {
        boolean done = errors == 0 && !interrupted;
        boolean exhausted = run.getAttempts() >= MAX_ATTEMPTS;
        run.setErrors(errors);
        run.setOutcome(done ? "DONE" : exhausted ? "FAILED" : "RETRY");
        if (done || exhausted) run.setNextAttempt(null);
        run.save();
    }

    private record Target(String user, String channel) {}

    /** Ключи задач переживают переразбиение сводки после изменения прав или длины текста. */
    public static final class Progress {
        private final String runKey;
        private final ActiveObjects ao;
        private final Map<Target, Set<Long>> sent = new HashMap<>();

        Progress(ActiveObjects ao, String runKey) {
            this.ao = ao;
            this.runKey = runKey;
            for (var part : ao.find(DigestPartEntity.class, Query.select().where("RUN_KEY = ?", runKey))) {
                var target = new Target(part.getRecipientKey(), part.getChannel());
                var ids = sent.computeIfAbsent(target, ignored -> new HashSet<>());
                for (String id : part.getIssueIds().split(",")) ids.add(Long.valueOf(id));
            }
        }

        public boolean delivered(String user, NotificationChannel channel, long issueId) {
            return sent.getOrDefault(new Target(user, channel.name()), Set.of()).contains(issueId);
        }

        void confirm(String user, NotificationChannel channel, List<Long> ids) {
            String encoded = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
            ao.executeInTransaction(() -> {
                ao.create(DigestPartEntity.class, new DBParam("RUN_KEY", runKey),
                        new DBParam("RECIPIENT_KEY", user), new DBParam("CHANNEL", channel.name()),
                        new DBParam("ISSUE_IDS", encoded));
                return null;
            });
            sent.computeIfAbsent(new Target(user, channel.name()), ignored -> new HashSet<>()).addAll(ids);
        }
    }

    /**
     * Загружает подтверждения доставки для одного запуска рассылки.
     * Передайте результат сервисам доставки, чтобы при повторе они пропустили уже отправленные задачи.
     */
    public Progress progress(DigestRunEntity run) {
        return new Progress(ao, run.getRunKey());
    }

    /** Не передаём в REST получателей и ID задач. */
    public List<Map<String, Object>> history(String ruleId, Instant now) {
        var rows = ao.find(DigestRunEntity.class, Query.select()
                .where("RULE_ID = ? AND STARTED_AT >= ?", ruleId, Date.from(now.minus(Duration.ofDays(30))))
                .order("SCHEDULED_AT DESC"));
        List<Map<String, Object>> result = new ArrayList<>();
        for (var run : rows) {
            String status = run.getOutcome();
            if (run.getNextAttempt() != null && run.getAttempts() >= MAX_ATTEMPTS
                    && run.getNextAttempt().toInstant().isBefore(now)) {
                status = "FAILED";
            }
            result.add(Map.of("scheduled", run.getScheduledAt().getTime(), "started", run.getStartedAt().getTime(),
                    "attempts", run.getAttempts(), "errors", run.getErrors(), "status", status));
        }
        return result;
    }

    /** Удаляем ограниченную партию истории, включая журнал частей каждого запуска. */
    public void cleanup(Instant now, Instant since) {
        var expired = ao.find(DigestRunEntity.class, Query.select()
                .where("STARTED_AT < ? AND SCHEDULED_AT < ?", Date.from(now.minus(Duration.ofDays(30))), Date.from(since)).limit(50));
        for (var run : expired) {
            ao.executeInTransaction(() -> {
                ao.deleteWithSQL(DigestPartEntity.class, "RUN_KEY = ?", run.getRunKey());
                ao.delete(run);
                return null;
            });
        }
    }
}
