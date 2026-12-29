package ru.my.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.beehive.ClusterLockService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.executor.ThreadLocalDelegateExecutorFactory;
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
import net.java.ao.DBParam;
import net.java.ao.Query;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.ao.NotificationJobEntity;
import ru.my.impl.util.NotificationErrors;

import javax.annotation.Nonnull;
import javax.inject.Inject;
import javax.inject.Named;
import java.util.Date;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.Lock;
import java.util.function.BiConsumer;
import ru.my.model.DeliveryProgress;

/**
 * Очередь событий в AO с доставкой как минимум один раз. Падение после отправки,
 * но до удаления строки может дать повтор; ожидающие задания в памяти не хранятся.
 */
@Named
public class PersistentNotificationQueue implements JobRunner {
    private static final int MAX_FAILURES = 10;
    private static final int LOCK_STRIPES = 64;
    private static final Logger log = LoggerFactory.getLogger(PersistentNotificationQueue.class);
    private static final JobRunnerKey RUNNER = JobRunnerKey.of("ru.noname.atlassian.jira.in.notification-queue");
    private static final JobId JOB = JobId.of("ru.noname.atlassian.jira.in.notification-queue");
    private final ActiveObjects ao;
    private final SchedulerService scheduler;
    private final ClusterLockService locks;
    private final ExecutorService workers;
    private volatile BiConsumer<String, DeliveryProgress> handler;
    private volatile boolean stopped;

    // Планировщик остаётся кластерным. При простое пропускаем обращения к AO.
    private record Poll(long nextMillis, int delaySeconds) {}
    private final AtomicReference<Poll> poll = new AtomicReference<>(new Poll(0, 1));

    private void wake() {
        // Новый объект гарантирует, что завершение пустой выборки не затрёт сигнал enqueue.
        poll.set(new Poll(0, 1));
    }

    @Inject
    public PersistentNotificationQueue(@ComponentImport ActiveObjects ao,
                                       @ComponentImport SchedulerService scheduler,
                                       @ComponentImport ClusterLockService locks,
                                       @ComponentImport ThreadLocalDelegateExecutorFactory delegates) {
        this.ao = ao;
        this.scheduler = scheduler;
        this.locks = locks;
        AtomicInteger number = new AtomicInteger();
        this.workers = delegates.createExecutorService(new ThreadPoolExecutor(4, 4, 0L,
                TimeUnit.SECONDS, new SynchronousQueue<>(),
                task -> new Thread(task, "issue-notifier-durable-" + number.incrementAndGet()),
                new ThreadPoolExecutor.AbortPolicy()));
    }

    /** Синхронно фиксирует событие в БД до возврата в диспетчер Jira. */
    public void enqueue(String payload) {
        Objects.requireNonNull(payload, "payload");
        ao.executeInTransaction(() -> {
            ao.create(NotificationJobEntity.class, new DBParam("PAYLOAD", payload),
                    new DBParam("AVAILABLE_AT", new Date()), new DBParam("ATTEMPTS", 0));
            return null;
        });
        wake();
    }

    /** Устанавливает обработчик до регистрации scheduler; вызывается слушателем при старте. */
    public void start(BiConsumer<String, DeliveryProgress> handler) {
        this.handler = Objects.requireNonNull(handler, "handler");
        scheduler.registerJobRunner(RUNNER, this);
        try {
            scheduler.scheduleJob(JOB, JobConfig.forJobRunnerKey(RUNNER)
                    .withRunMode(RunMode.RUN_ONCE_PER_CLUSTER)
                    .withSchedule(Schedule.forInterval(1_000, new Date(System.currentTimeMillis() + 30_000))));
        } catch (SchedulerServiceException e) {
            scheduler.unregisterJobRunner(RUNNER);
            throw new IllegalStateException("Не удалось запланировать очередь уведомлений", e);
        }
    }

    @Override
    public JobRunnerResponse runJob(@Nonnull JobRunnerRequest request) {
        return pollAt(System.currentTimeMillis());
    }

    public JobRunnerResponse pollAt(long nowMillis) {
        Poll current = poll.get();
        if (stopped || handler == null || nowMillis < current.nextMillis()) return JobRunnerResponse.success();
        try {
            NotificationJobEntity[] ready = ao.find(NotificationJobEntity.class,
                    Query.select().where("(AVAILABLE_AT <= ? AND QUARANTINED_AT IS NULL) OR RETRY_REQUESTED_AT IS NOT NULL",
                            new Date()).order("ID ASC").limit(16));
            if (ready.length == 0) {
                int delay = Math.min(10, current.delaySeconds() * 2);
                poll.compareAndSet(current, new Poll(nowMillis + delay * 1000L, delay));
                return JobRunnerResponse.success();
            }
            wake();
            for (NotificationJobEntity row : ready) {
                int id = row.getID();
                try {
                    workers.execute(() -> process(id, null));
                } catch (RejectedExecutionException e) {
                    break; // Строка остаётся в БД до следующего опроса.
                }
            }
            return JobRunnerResponse.success();
        } catch (RuntimeException e) {
            log.warn("Не удалось прочитать очередь уведомлений ({})", e.getClass().getSimpleName());
            return JobRunnerResponse.failed("Не удалось прочитать очередь уведомлений");
        }
    }

    public enum RetryResult { SCHEDULED, BUSY, NOT_FOUND }

    /** Удаление только карантинной записи под блокировкой обработчика. */
    public RetryResult discard(int id, java.util.function.Predicate<NotificationJobEntity> visible) {
        Lock lock = jobLock(id);
        if (!lock.tryLock()) return RetryResult.BUSY;
        try {
            return ao.executeInTransaction(() -> {
                NotificationJobEntity[] rows = ao.find(NotificationJobEntity.class, Query.select().where("ID = ?", id));
                if (rows.length == 0 || rows[0].getQuarantinedAt() == null || !visible.test(rows[0])) return RetryResult.NOT_FOUND;
                ao.delete(rows[0]);
                return RetryResult.SCHEDULED;
            });
        } finally { lock.unlock(); }
    }

    /** Из карантина допускается только ручная попытка с читаемым журналом. */
    public static boolean retryableQuarantine(NotificationJobEntity row) {
        if (row.getQuarantinedAt() == null) return false;
        try {
            new DeliveryProgress(row.getDeliveredRaw(), ignored -> {});
            return ru.my.model.QueuedIssueEvent.decode(row.getPayload()).issueId() != null;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    /** Запуск из админки идёт в тот же пул, без ожидания следующего опроса. */
    public RetryResult retryNow(int id, java.util.function.Predicate<NotificationJobEntity> visible) {
        if (stopped || handler == null) return RetryResult.BUSY;
        Lock lock = jobLock(id);
        if (!lock.tryLock()) return RetryResult.BUSY;
        int attempts;
        try {
            NotificationJobEntity[] rows = ao.find(NotificationJobEntity.class, Query.select().where("ID = ?", id));
            if (rows.length == 0 || !visible.test(rows[0])
                    || (rows[0].getQuarantinedAt() != null && !retryableQuarantine(rows[0]))) {
                return RetryResult.NOT_FOUND;
            }
            NotificationJobEntity row = rows[0];
            if (row.getRetryRequestedAt() != null) return RetryResult.BUSY;
            attempts = row.getAttempts();
            // До HTTP 202 фиксируем запрос под той же блокировкой, что и обработку.
            ao.executeInTransaction(() -> {
                row.setRetryRequestedAt(new Date());
                row.save();
                return null;
            });
            wake();
        } finally {
            lock.unlock();
        }
        try {
            workers.execute(() -> process(id, attempts));
        } catch (RejectedExecutionException busy) {
            // Следующий опрос подберёт заявку, в том числе после перезапуска узла.
        }
        return RetryResult.SCHEDULED;
    }

    private Lock jobLock(int id) {
        return locks.getLockForName("ru.noname.atlassian.jira.in.notification-stripe." + Math.floorMod(id, LOCK_STRIPES));
    }

    private void process(int id, Integer manualAttempts) {
        Lock lock = jobLock(id);
        if (!lock.tryLock()) return;
        try {
            if (stopped || Thread.currentThread().isInterrupted()) return;
            NotificationJobEntity[] rows = ao.find(NotificationJobEntity.class,
                    Query.select().where("ID = ?", id));
            if (rows.length == 0) return;
            NotificationJobEntity row = rows[0];
            boolean manual = row.getRetryRequestedAt() != null;
            if (manualAttempts != null && (!manual || row.getAttempts() != manualAttempts)) return;
            if (row.getQuarantinedAt() != null && (!manual || !retryableQuarantine(row))) return;
            if (!manual && row.getAvailableAt().after(new Date())) return;
            // Задания из версий без ограничения повторов могут уже исчерпать лимит.
            if (!manual && row.getAttempts() >= MAX_FAILURES) {
                ao.executeInTransaction(() -> {
                    row.setQuarantinedAt(new Date());
                    row.save();
                    return null;
                });
                return;
            }
            try {
                String deliveredRaw = row.getDeliveredRaw();
                DeliveryProgress progress = new DeliveryProgress(deliveredRaw, snapshot -> {
                    if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
                    String previous = row.getDeliveredRaw();
                    try {
                        ao.executeInTransaction(() -> {
                            row.setDeliveredRaw(snapshot);
                            row.save();
                            return null;
                        });
                    } catch (RuntimeException failure) {
                        // AO proxy может сохранить dirty-поле после rollback: retry не должен подтвердить доставку.
                        row.setDeliveredRaw(previous);
                        throw failure;
                    }
                });
                log.debug("Задание уведомлений {}: начало обработки, предыдущих попыток {}", id, row.getAttempts());
                handler.accept(row.getPayload(), progress);
                if (Thread.currentThread().isInterrupted()) return;
                ao.executeInTransaction(() -> {
                    ao.delete(row);
                    return null;
                });
                log.debug("Задание уведомлений {} обработано", id);
            } catch (RuntimeException e) {
                if (stopped || Thread.currentThread().isInterrupted()) return;
                int attempts = row.getAttempts() == Integer.MAX_VALUE ? Integer.MAX_VALUE : row.getAttempts() + 1;
                boolean corrupt = e instanceof ru.my.model.CorruptQueuedDataException;
                boolean quarantine = corrupt || attempts >= MAX_FAILURES || row.getQuarantinedAt() != null
                        || NotificationErrors.onlyMissingChatId(e);
                String reason = corrupt ? "Некорректные сохранённые данные: событие помещено в карантин"
                        : NotificationErrors.summarize(e);
                long delaySeconds = Math.min(300, 1L << Math.min(9, attempts));
                ao.executeInTransaction(() -> {
                    if (manual) row.setRetryRequestedAt(null);
                    if (quarantine) row.setQuarantinedAt(new Date());
                    row.setAttempts(attempts);
                    row.setLastError(reason);
                    row.setLastFailedAt(new Date());
                    row.setAvailableAt(new Date(System.currentTimeMillis() + delaySeconds * 1_000));
                    row.save();
                    return null;
                });
                if (quarantine) {
                    log.error("Задание уведомлений {} в карантине после {} ошибок: {}", id, attempts, reason);
                } else {
                    wake();
                    log.warn("Задание уведомлений {}: попытка {}, повтор через {} с. Причина: {}",
                            id, attempts, delaySeconds, reason);
                }
            }
        } catch (RuntimeException e) {
            log.warn("Задание уведомлений {} осталось в очереди ({})", id, e.getClass().getSimpleName());
        } finally {
            lock.unlock();
        }
    }

    /** Останавливает только локальные потоки; общее расписание и строки AO сохраняются. */
    public void stop() {
        stopped = true;
        scheduler.unregisterJobRunner(RUNNER);
        workers.shutdown();
        try {
            if (!workers.awaitTermination(10, TimeUnit.SECONDS)) workers.shutdownNow();
        } catch (InterruptedException e) {
            workers.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
