package ru.my.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.beehive.ClusterLockService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import net.java.ao.DBParam;
import net.java.ao.Query;
import org.slf4j.LoggerFactory;
import ru.my.ao.DigestPartEntity;
import ru.my.ao.DigestFailureEntity;
import ru.my.ao.DigestCheckEntity;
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

/**
 * Координирует запуски на всех узлах Jira. Планировщик и ручной повтор меняют журнал под одной
 * блокировкой, чтобы обе попытки видели одни и те же подтверждения.
 */
@Named
public class DigestJournal {
    public record Claim(DigestRunEntity run, boolean waiting) {}
    static final int MAX_ATTEMPTS = 6;
    private final ActiveObjects ao;
    private final ClusterLockService locks;

    /**
     * Подключает журнал к общему хранилищу и службе блокировок. Узлы должны согласовывать изменения
     * одного запуска через одну блокировку.
     *
     * @param ao хранилище Active Objects текущей установки Jira
     * @param locks служба кластерных блокировок Jira
     */
    @Inject
    public DigestJournal(@ComponentImport ActiveObjects ao, @ComponentImport ClusterLockService locks) {
        this.ao = ao;
        this.locks = locks;
    }

    /**
     * Согласует изменение журнала планировщиком и ручными запросами. Вызывающий код сам захватывает и
     * освобождает блокировку.
     *
     * @return общая блокировка выполнения рассылок в кластере
     */
    public Lock lock() {
        return locks.getLockForName("ru.noname.atlassian.jira.in.digest.execution");
    }

    /**
     * Ключ запуска зависит от местного времени Jira. При переводе часов назад повторная минута
     * соответствует уже зарегистрированному запуску.
     *
     * @param ruleId постоянный идентификатор правила рассылки
     * @param due непустой список плановых запусков от самого раннего к последнему
     * @param now момент, относительно которого выполняется проверка
     * @return запись для обработки либо признак ожидания следующей попытки без выдачи записи
     */
    public Claim begin(String ruleId, List<ZonedDateTime> due, Instant now) {
        var slot = due.get(due.size() - 1);
        String key = ruleId + ":" + slot.toLocalDateTime();
        return ao.executeInTransaction(() -> {
            var existing = ao.find(DigestRunEntity.class, Query.select().where("RUN_KEY = ?", key));
            var run = existing.length == 0 ? ao.create(DigestRunEntity.class,
                    new DBParam("RUN_KEY", key), new DBParam("RULE_ID", ruleId),
                    new DBParam("SCHEDULED_AT", Date.from(slot.toInstant())),
                    new DBParam("ATTEMPTS", 0), new DBParam("ERRORS", 0)) : existing[0];
            // Объединяем пропуски и регистрируем последнюю плановую минуту в одной транзакции. При сбое
            // следующий узел сможет заново обработать весь интервал.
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
            // Записываем время следующей попытки до отправки. Если процесс остановится во время запроса,
            // другой узел будет знать, когда можно продолжить.
            run.setNextAttempt(Date.from(now.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).plusSeconds(60L << (attempt - 1))));
            run.save();
            return new Claim(run, false);
        });
    }

    /**
     * Сохраняет итог завершённых запусков. Для незавершённых переносит подтверждения в последнюю сводку,
     * чтобы не повторять доставленные части.
     *
     * @param ruleId постоянный идентификатор правила рассылки
     * @param slot плановая минута пропущенного запуска
     * @param latestKey ключ запуска, который объединяет пропущенные сводки
     * @param now момент, относительно которого выполняется проверка
     */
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

    /**
     * Регистрирует ручной запуск под общей блокировкой. У него нет плановой минуты, поэтому планировщик
     * не должен автоматически повторять такую отправку.
     *
     * @param id идентификатор правила, которое администратор запускает вручную
     * @param now момент, относительно которого выполняется проверка
     * @return новый ручной запуск в состоянии {@code QUEUED}
     * @throws IllegalStateException если ручной запуск этого правила уже ожидает обработки
     */
    DigestRunEntity manual(String id, Instant now) {
        var pending = ao.find(DigestRunEntity.class, Query.select().where(
                "RULE_ID = ? AND OUTCOME = ?", id, "QUEUED"));
        if (pending.length != 0) throw new IllegalStateException();
        return ao.create(DigestRunEntity.class, new DBParam("RUN_KEY", "manual:" + java.util.UUID.randomUUID()),
                new DBParam("RULE_ID", id), new DBParam("STARTED_AT", Date.from(now)),
                new DBParam("SCHEDULED_AT", Date.from(now)), new DBParam("OUTCOME", "QUEUED"),
                new DBParam("ATTEMPTS", 0), new DBParam("ERRORS", 0));
    }

    /**
     * Планировщик может повторно вызвать одноразовое задание. Перед отправкой проверяем, можно ли ещё
     * обработать этот запуск.
     *
     * @param id номер зарегистрированного запуска
     * @return начатый запуск или {@code null}, если заявка уже обработана либо удалена
     */
    DigestRunEntity startManual(int id) {
        var run = ao.get(DigestRunEntity.class, id);
        if (run == null || !"QUEUED".equals(run.getOutcome())) return null;
        run.setStartedAt(new Date());
        run.setAttempts(1);
        run.setOutcome("RUNNING");
        run.save();
        return run;
    }

    /**
     * Распознаёт ручной запуск по выделенному префиксу ключа. Для него автоматическое продолжение не
     * планируется.
     *
     * @param run запись запуска сводки в журнале
     * @return {@code true}, если ключ принадлежит ручному запуску
     */
    private static boolean manual(DigestRunEntity run) {
        return run.getRunKey() != null && run.getRunKey().startsWith("manual:");
    }

    /**
     * Проверяет, наступило ли время автоматического повтора. Отсутствие следующей даты завершает цикл
     * даже при оставшемся запасе попыток.
     *
     * @param run запись запуска сводки в журнале
     * @param now момент, относительно которого выполняется проверка
     * @return {@code true}, если наступил срок повтора и остались попытки
     */
    public static boolean ready(DigestRunEntity run, Instant now) {
        return run.getAttempts() < MAX_ATTEMPTS && run.getNextAttempt() != null
                && !run.getNextAttempt().toInstant().isAfter(now);
    }

    /**
     * Фиксирует результат попытки. Прерванный обход нельзя считать успешным даже при нулевом числе
     * ошибок. Для планового запуска сохраняем назначенный срок повтора, пока не исчерпан лимит.
     * Ручной запуск автоматически не повторяется.
     *
     * @param run запись запуска сводки в журнале
     * @param errors число ошибок текущей попытки
     * @param interrupted был ли обход задач остановлен до завершения
     */
    public void finish(DigestRunEntity run, int errors, boolean interrupted) {
        boolean done = errors == 0 && !interrupted;
        boolean exhausted = manual(run) || run.getAttempts() >= MAX_ATTEMPTS;
        run.setErrors(errors);
        run.setOutcome(done ? "DONE" : exhausted ? "FAILED" : "RETRY");
        if (done || exhausted) run.setNextAttempt(null);
        run.save();
    }

    private record Target(String user, String channel) {}

    /**
     * Учитывает доставку каждой задачи для пары «адресат и канал». Номера частей для этого непригодны.
     * При изменении прав или длины текста границы частей сдвигаются.
     */
    public static final class Progress {
        private final String runKey;
        private final ActiveObjects ao;
        private final Map<Target, Set<Long>> sent = new HashMap<>();

        private final int attempt;
        private final Date started;
        private final Target only;
        private final Set<Long> pending;
        private int confirmed;

        final DigestPreview preview;

        /**
         * Создаёт отдельный набор подтверждений для предпросмотра. Он не зависит от прошлых отправок и
         * не создаёт запись запуска.
         *
         * @param preview накопитель сообщений для просмотра без отправки
         */
        Progress(DigestPreview preview) {
            this.preview = preview;
            ao = null;
            runKey = null;
            started = null;
            attempt = 0;
            only = null;
            pending = Set.of();
        }

        /**
         * Восстанавливает подтверждения по частям сводки. Для адресного повтора дополнительно
         * ограничивает выборку задач записью ошибки.
         *
         * @param ao хранилище Active Objects текущей установки Jira
         * @param run запись запуска сводки в журнале
         * @param failure запись неудачной отправки или {@code null} для полной попытки
         */
        Progress(ActiveObjects ao, DigestRunEntity run, DigestFailureEntity failure) {
            preview = null;
            String runKey = run.getRunKey();
            attempt = run.getAttempts();
            started = run.getStartedAt();
            only = failure == null ? null : new Target(failure.getRecipientKey(), failure.getChannel());
            pending = failure == null ? Set.of() : parseIds(failure.getIssueIds());
            this.ao = ao;
            this.runKey = runKey;
            for (var part : ao.find(DigestPartEntity.class, Query.select().where("RUN_KEY = ?", runKey))) {
                var target = new Target(part.getRecipientKey(), part.getChannel());
                var ids = sent.computeIfAbsent(target, ignored -> new HashSet<>());
                for (String id : part.getIssueIds().split(",")) ids.add(Long.valueOf(id));
            }
        }

        /**
         * Ограничивает повтор данными из записи ошибки. Клиент выбирает сбой, а адресата, канал и список
         * задач определяет сервер.
         *
         * @param user ключ получателя либо идентификатор канала публикации
         * @param channel канал, для которого выполняется операция
         * @return {@code true}, если адресат и канал входят в область этой попытки
         */
        boolean accepts(String user, NotificationChannel channel) {
            return only == null || only.equals(new Target(user, channel.name()));
        }

        /**
         * Сначала применяет ограничения адресного повтора. Затем исключает задачи, уже доставленные в
         * этот канал конкретному получателю.
         *
         * @param user ключ получателя либо идентификатор канала публикации
         * @param channel канал, для которого выполняется операция
         * @param issueId числовой идентификатор задачи Jira
         * @return {@code true}, если задачу можно включить в очередную часть
         */
        boolean eligible(String user, NotificationChannel channel, long issueId) {
            return accepts(user, channel) && (only == null || pending.contains(issueId))
                    && !delivered(user, channel, issueId);
        }

        /**
         * Позволяет отличить успешную отправку от попытки, для которой после проверки не осталось
         * задач.
         *
         * @return число подтверждений текущей попытки
         */
        int confirmed() { return confirmed; }

        /**
         * Уточняет причину пропуска после выбора адресата. На этапе поиска задач сведения о конкретном
         * получателе ещё недоступны.
         *
         * @param ids идентификаторы задач этой части сводки
         * @param reason пояснение для истории проверки задачи или доставки
         */
        void skipped(Set<Long> ids, String reason) {
            if (preview != null) preview.skipped(ids, reason);
            else if (!ids.isEmpty()) checked(Map.of(reason, List.copyOf(ids)));
        }

        /**
         * Объединяет задачи с одинаковым результатом проверки в пределах страницы. Так журнал сохраняет
         * идентификаторы задач без отдельной записи для каждой из них.
         *
         * @param decisions идентификаторы задач, сгруппированные по результату проверки
         */
        void checked(Map<String, List<Long>> decisions) {
            if (preview != null || only != null || decisions.isEmpty()) return;
            try {
                ao.executeInTransaction(() -> {
                    decisions.forEach((reason, ids) -> {
                        var bounds = ids.stream().mapToLong(Long::longValue).summaryStatistics();
                        ao.create(DigestCheckEntity.class, new DBParam("RUN_KEY", runKey),
                                new DBParam("ATTEMPT", attempt), new DBParam("CHECKED_AT", started),
                                new DBParam("FIRST_ISSUE", bounds.getMin()), new DBParam("LAST_ISSUE", bounds.getMax()),
                                new DBParam("DECISION", reason), new DBParam("ISSUE_IDS",
                                        ids.stream().map(String::valueOf).collect(Collectors.joining(","))));
                    });
                    return null;
                });
            } catch (RuntimeException e) {
                // Запись диагностики может завершиться ошибкой независимо от отправки. Продолжаем
                // обработку, чтобы остальные адресаты получили свои сообщения.
                LoggerFactory.getLogger(DigestJournal.class).warn("Не удалось записать диагностику рассылки: {}",
                        e.getClass().getSimpleName());
            }
        }

        /**
         * Проверяет сохранённые подтверждения до формирования следующей отправки.
         *
         * @param user ключ получателя либо идентификатор канала публикации
         * @param channel канал, для которого выполняется операция
         * @param issueId числовой идентификатор задачи Jira
         * @return {@code true}, если журнал содержит подтверждение для указанного адресата и канала
         */
        public boolean delivered(String user, NotificationChannel channel, long issueId) {
            return sent.getOrDefault(new Target(user, channel.name()), Set.of()).contains(issueId);
        }

        /**
         * Записывает задачи, для которых нет подтверждения. Если часть сводки уже доставлена, при
         * повторе нужно отправить только остаток.
         *
         * @param user ключ получателя либо идентификатор канала публикации
         * @param channel канал, для которого выполняется операция
         * @param ids идентификаторы задач этой части сводки
         * @param reason пояснение для истории проверки задачи или доставки
         */
        void failure(String user, NotificationChannel channel, Set<Long> ids, String reason) {
            if (preview != null) {
                preview.skipped(ids, reason);
                return;
            }
            String pending = ids.stream().filter(id -> eligible(user, channel, id))
                    .map(String::valueOf).collect(Collectors.joining(","));
            if (pending.isEmpty()) return;
            try {
                ao.executeInTransaction(() -> {
                    ao.create(DigestFailureEntity.class, new DBParam("RUN_KEY", runKey),
                            new DBParam("RECIPIENT_KEY", user), new DBParam("CHANNEL", channel.name()),
                            new DBParam("ISSUE_IDS", pending), new DBParam("FAILED_AT", new Date()),
                            new DBParam("REASON", reason));
                    return null;
                });
            } catch (RuntimeException e) {
                // Запись диагностики может завершиться ошибкой независимо от отправки. Продолжаем
                // обработку, чтобы остальные адресаты получили свои сообщения.
                LoggerFactory.getLogger(DigestJournal.class).warn("Не удалось записать диагностику рассылки: {}",
                        e.getClass().getSimpleName());
            }
        }

        /**
         * Связывает подтверждение с задачами доставленной части. При изменении размера сообщения их
         * можно будет исключить из нового разбиения.
         *
         * @param user ключ получателя либо идентификатор канала публикации
         * @param channel канал, для которого выполняется операция
         * @param ids идентификаторы задач этой части сводки
         */
        void confirm(String user, NotificationChannel channel, List<Long> ids) {
            String encoded = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
            ao.executeInTransaction(() -> {
                ao.create(DigestPartEntity.class, new DBParam("RUN_KEY", runKey),
                        new DBParam("RECIPIENT_KEY", user), new DBParam("CHANNEL", channel.name()),
                        new DBParam("ISSUE_IDS", encoded), new DBParam("SENT_AT", new Date()));
                return null;
            });
            confirmed += ids.size();
            sent.computeIfAbsent(new Target(user, channel.name()), ignored -> new HashSet<>()).addAll(ids);
        }
    }

    /**
     * Загружает подтверждения доставки для одного запуска рассылки.
     * Передайте результат сервисам доставки, чтобы при повторе они пропустили уже отправленные задачи.
     *
     * @param run запись запуска сводки в журнале
     * @return подтверждения по адресатам и каналам выбранного запуска
     */
    public Progress progress(DigestRunEntity run) {
        return new Progress(ao, run, null);
    }

    /**
     * Загружает прежние подтверждения и ограничивает повтор выбранной записью ошибки.
     *
     * @param run запись запуска сводки в журнале
     * @param failure запись для ограничения повтора конкретным адресатом
     * @return состояние доставки для одного адресата и канала
     */
    Progress retryProgress(DigestRunEntity run, DigestFailureEntity failure) {
        return new Progress(ao, run, failure);
    }

    /**
     * Восстанавливает состав части сообщения из журнала. Повторяющиеся номера обозначают одну и ту же
     * задачу.
     *
     * @param ids идентификаторы задач через запятую
     * @return множество числовых идентификаторов задач
     */
    static Set<Long> parseIds(String ids) {
        return java.util.Arrays.stream(ids.split(",")).map(Long::valueOf).collect(Collectors.toSet());
    }

    /**
     * Возвращает общие результаты запусков без адресатов и идентификаторов задач. Подробности
     * загружаются отдельно для выбранного запуска.
     *
     * @param ruleId постоянный идентификатор правила рассылки
     * @param now момент, относительно которого выполняется проверка
     * @return запуски правила за последние 30 дней по времени начала последней попытки
     */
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
            result.add(Map.of("manual", manual(run), "id", run.getID(), "scheduled", run.getScheduledAt().getTime(), "started", run.getStartedAt().getTime(),
                    "attempts", run.getAttempts(), "errors", run.getErrors(), "status", status));
        }
        return result;
    }

    /**
     * Удаляет старые запуски вместе с записями об их частях. Ограничение размера партии позволяет
     * очищать историю постепенно.
     *
     * @param now момент, относительно которого выполняется проверка
     * @param since нижняя граница проверяемого периода
     */
    public void cleanup(Instant now, Instant since) {
        var expired = ao.find(DigestRunEntity.class, Query.select()
                .where("STARTED_AT < ? AND SCHEDULED_AT < ?", Date.from(now.minus(Duration.ofDays(30))), Date.from(since)).limit(50));
        for (var run : expired) {
            ao.executeInTransaction(() -> {
                ao.deleteWithSQL(DigestPartEntity.class, "RUN_KEY = ?", run.getRunKey());
                ao.deleteWithSQL(DigestFailureEntity.class, "RUN_KEY = ?", run.getRunKey());
                ao.deleteWithSQL(DigestCheckEntity.class, "RUN_KEY = ?", run.getRunKey());
                ao.delete(run);
                return null;
            });
        }
    }
}
