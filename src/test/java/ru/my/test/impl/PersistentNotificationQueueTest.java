package ru.my.test.impl;

import ru.my.impl.PersistentNotificationQueue;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.beehive.ClusterLock;
import com.atlassian.beehive.ClusterLockService;
import com.atlassian.sal.api.executor.ThreadLocalDelegateExecutorFactory;
import com.atlassian.sal.api.transaction.TransactionCallback;
import com.atlassian.scheduler.JobRunnerRequest;
import com.atlassian.scheduler.SchedulerService;
import net.java.ao.Query;
import org.junit.Before;
import org.junit.Test;
import ru.my.ao.NotificationJobEntity;

import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.BiConsumer;
import ru.my.model.DeliveryProgress;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Различает приём сообщения внешним сервисом и запись подтверждения в Jira. После перезапуска
 * доступны только сохранённые подтверждения. Отдельные сценарии проверяют, что два обработчика не
 * выполняют одно задание одновременно и что карантин останавливает автоматические попытки.
 */
public class PersistentNotificationQueueTest {
    private final ActiveObjects ao = mock(ActiveObjects.class);
    private final SchedulerService scheduler = mock(SchedulerService.class);
    private final ClusterLockService locks = mock(ClusterLockService.class);
    private final ClusterLock lock = mock(ClusterLock.class);
    private final ThreadLocalDelegateExecutorFactory delegates = mock(ThreadLocalDelegateExecutorFactory.class);
    private final ExecutorService executor = mock(ExecutorService.class);
    private final NotificationJobEntity row = mock(NotificationJobEntity.class);
    private interface EventHandler extends BiConsumer<String, DeliveryProgress> {}

    private final EventHandler handler = mock(EventHandler.class);
    private final JobRunnerRequest request = mock(JobRunnerRequest.class);
    private PersistentNotificationQueue queue;

    @Before
    public void setup() throws Exception {
        when(delegates.createExecutorService(any())).thenReturn(executor);
        when(executor.awaitTermination(anyLong(), any())).thenReturn(true);
        doAnswer(call -> { ((Runnable) call.getArgument(0)).run(); return null; }).when(executor).execute(any());
        when(locks.getLockForName(anyString())).thenReturn(lock);
        when(lock.tryLock()).thenReturn(true);
        var pending = new java.util.concurrent.atomic.AtomicReference<Date>();
        when(row.getRetryRequestedAt()).thenAnswer(call -> pending.get());
        doAnswer(call -> { pending.set(call.getArgument(0)); return null; }).when(row).setRetryRequestedAt(any());
        when(row.getID()).thenReturn(1);
        when(row.getPayload()).thenReturn("event");
        when(row.getAvailableAt()).thenReturn(new Date(0));
        when(ao.find(eq(NotificationJobEntity.class), any(Query.class)))
                .thenReturn(new NotificationJobEntity[]{row});
        when(ao.executeInTransaction(any())).thenAnswer(call ->
                ((TransactionCallback<?>) call.getArgument(0)).doInTransaction());
        queue = new PersistentNotificationQueue(ao, scheduler, locks, delegates);
        queue.start(handler);
    }

    @Test
    public void successfulProcessingDeletesPersistentJob() {
        queue.runJob(request);
        verify(handler).accept(eq("event"), any(DeliveryProgress.class));
        verify(ao).delete(row);
        verify(lock).unlock();
    }

    @Test
    public void rejectionLeavesJobForNextPoll() {
        doThrow(new RejectedExecutionException()).when(executor).execute(any());
        queue.runJob(request);
        verifyNoInteractions(handler);
        verify(ao, never()).delete(any(NotificationJobEntity.class));
    }

    @Test
    public void failureRetainsJobAndSchedulesRetryWithoutPersistingExceptionText() {
        doThrow(new IllegalStateException("private body")).when(handler).accept(anyString(), any(DeliveryProgress.class));
        long before = System.currentTimeMillis();
        queue.runJob(request);
        verify(row).setAttempts(1);
        verify(row).setLastError("Ошибка обработки (IllegalStateException)");
        var failedAt = org.mockito.ArgumentCaptor.forClass(Date.class);
        verify(row).setLastFailedAt(failedAt.capture());
        assertTrue(failedAt.getValue().getTime() >= before);
        var available = org.mockito.ArgumentCaptor.forClass(Date.class);
        verify(row).setAvailableAt(available.capture());
        assertTrue(available.getValue().getTime() >= before + 2_000);
        verify(row).save();
        verify(ao, never()).delete(any(NotificationJobEntity.class));
    }

    @Test
    public void newInstanceProcessesPendingRowsFromSameDatabase() {
        queue.stop();
        var restarted = new PersistentNotificationQueue(ao, scheduler, locks, delegates);
        restarted.start(handler);
        restarted.runJob(request);
        verify(handler).accept(eq("event"), any(DeliveryProgress.class));
        verify(ao).delete(row);
        verify(scheduler, never()).unscheduleJob(any());
    }

    @Test
    public void anotherRunnerHoldingLockPreventsDuplicateProcessing() {
        when(lock.tryLock()).thenReturn(false);
        queue.runJob(request);
        verifyNoInteractions(handler);
        verify(ao, never()).delete(any(NotificationJobEntity.class));
        verify(lock, never()).unlock();
    }

    @Test
    public void interruptionAfterHandlerDoesNotAcknowledgeJob() {
        doAnswer(call -> { Thread.currentThread().interrupt(); return null; }).when(handler).accept(anyString(), any(DeliveryProgress.class));
        try {
            queue.runJob(request);
            verify(ao, never()).delete(any(NotificationJobEntity.class));
            verify(row, never()).save();
        } finally {
            assertTrue("Handler interruption must be preserved", Thread.interrupted());
        }
    }

    @Test
    public void stopKeepsSharedScheduleAndPendingRows() {
        queue.stop();
        verify(executor).shutdown();
        verify(scheduler).unregisterJobRunner(any());
        verify(scheduler, never()).unscheduleJob(any());
        verify(ao, never()).delete(any(NotificationJobEntity.class));
    }
    @Test
    public void enqueuePersistsPayloadBeforeReturning() {
        queue.enqueue("snapshot");
        verify(ao).executeInTransaction(any());
        verify(ao).create(eq(NotificationJobEntity.class),
                argThat(param -> param.getField().equals("PAYLOAD") && param.getValue().equals("snapshot")),
                argThat(param -> param.getField().equals("AVAILABLE_AT") && param.getValue() instanceof Date),
                argThat(param -> param.getField().equals("ATTEMPTS") && param.getValue().equals(0)));
    }

    @Test
    public void emptyQueueMakesNoWrites() {
        when(ao.find(eq(NotificationJobEntity.class), any(Query.class)))
                .thenReturn(new NotificationJobEntity[0]);
        queue.runJob(request);
        verify(ao, never()).executeInTransaction(any());
        verify(executor, never()).execute(any());
    }

    @Test
    public void legacyJobAboveLimitIsQuarantinedWithoutAnotherDelivery() {
        when(row.getAttempts()).thenReturn(11);
        queue.runJob(request);
        verify(row).setQuarantinedAt(any(Date.class));
        verify(row).save();
        verify(handler, never()).accept(anyString(), any(DeliveryProgress.class));
    }

    @Test
    public void ninthFailureCapsDelay() {
        when(row.getAttempts()).thenReturn(8);
        doThrow(new IllegalStateException()).when(handler).accept(anyString(), any(DeliveryProgress.class));
        long before = System.currentTimeMillis();
        queue.runJob(request);
        verify(row).setAttempts(9);
        var available = org.mockito.ArgumentCaptor.forClass(Date.class);
        verify(row).setAvailableAt(available.capture());
        assertTrue(available.getValue().getTime() >= before + 300_000);
        assertTrue(available.getValue().getTime() <= System.currentTimeMillis() + 300_000);
    }

    @Test
    public void gracefulStopAcknowledgesAlreadyRunningSuccessfulHandler() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        var stopping = new java.util.concurrent.CountDownLatch(1);
        doAnswer(call -> {
            entered.countDown();
            assertTrue(release.await(5, java.util.concurrent.TimeUnit.SECONDS));
            return null;
        }).when(handler).accept(eq("event"), any(DeliveryProgress.class));
        doAnswer(call -> { stopping.countDown(); return null; }).when(executor).shutdown();
        try (var threads = new TestExecutor(2)) {
            var processing = threads.submit(() -> queue.runJob(request));
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            var stop = threads.submit(queue::stop);
            assertTrue(stopping.await(5, java.util.concurrent.TimeUnit.SECONDS));
            release.countDown();
            processing.get(5, java.util.concurrent.TimeUnit.SECONDS);
            stop.get(5, java.util.concurrent.TimeUnit.SECONDS);
            verify(ao).delete(row);
        } finally {
            release.countDown();
        }
    }

    @Test
    public void jobLocksUseBoundedStripesInsteadOfGrowingWithEventIds() {
        when(row.getID()).thenReturn(65);
        queue.runJob(request);
        verify(locks).getLockForName("ru.noname.atlassian.jira.in.notification-stripe.1");
    }

    @Test
    public void saturatedRealPoolKeepsEveryJobUntilItCanBeProcessed() throws Exception {
        ActiveObjects database = mock(ActiveObjects.class);
        ThreadLocalDelegateExecutorFactory realDelegates = mock(ThreadLocalDelegateExecutorFactory.class);
        when(realDelegates.createExecutorService(any())).thenAnswer(call -> call.getArgument(0));
        var pending = new java.util.concurrent.ConcurrentSkipListMap<Integer, NotificationJobEntity>();
        for (int id = 1; id <= 16; id++) {
            NotificationJobEntity job = mock(NotificationJobEntity.class);
            when(job.getID()).thenReturn(id);
            when(job.getPayload()).thenReturn("job-" + id);
            when(job.getAvailableAt()).thenReturn(new Date(0));
            pending.put(id, job);
        }
        when(database.find(eq(NotificationJobEntity.class), any(Query.class))).thenAnswer(call -> {
            Query query = call.getArgument(1);
            if ("ID = ?".equals(query.getWhereClause())) {
                NotificationJobEntity job = pending.get(((Number) query.getWhereParams()[0]).intValue());
                return job == null ? new NotificationJobEntity[0] : new NotificationJobEntity[]{job};
            }
            return pending.values().stream().limit(query.getLimit()).toArray(NotificationJobEntity[]::new);
        });
        when(database.executeInTransaction(any())).thenAnswer(call ->
                ((TransactionCallback<?>) call.getArgument(0)).doInTransaction());
        var completed = new java.util.concurrent.Semaphore(0);
        doAnswer(call -> {
            net.java.ao.RawEntity<?>[] deleted = (net.java.ao.RawEntity<?>[]) call.getRawArguments()[0];
            for (net.java.ao.RawEntity<?> job : deleted) {
                assertNotNull(pending.remove(((NotificationJobEntity) job).getID()));
                completed.release();
            }
            return null;
        }).when(database).delete(any(net.java.ao.RawEntity[].class));
        var busy = new java.util.concurrent.CountDownLatch(4);
        var release = new java.util.concurrent.CountDownLatch(1);
        var realLocks = mock(ClusterLockService.class);
        var stripes = new java.util.concurrent.ConcurrentHashMap<String, ClusterLock>();
        when(realLocks.getLockForName(anyString())).thenAnswer(call -> stripes.computeIfAbsent(call.getArgument(0), name -> {
            var delegate = new java.util.concurrent.locks.ReentrantLock();
            ClusterLock stripe = mock(ClusterLock.class);
            when(stripe.tryLock()).thenAnswer(attempt -> delegate.tryLock());
            doAnswer(unlock -> { delegate.unlock(); return null; }).when(stripe).unlock();
            return stripe;
        }));
        var actual = new PersistentNotificationQueue(database, scheduler, realLocks, realDelegates);
        var delivered = java.util.concurrent.ConcurrentHashMap.<String>newKeySet();
        actual.start((payload, progress) -> {
            busy.countDown();
            try {
                if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS)) throw new IllegalStateException("test timeout");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
            assertTrue(delivered.add(payload));
        });
        try {
            actual.runJob(request);
            assertTrue(busy.await(5, java.util.concurrent.TimeUnit.SECONDS));
            for (int poll = 0; poll < 5; poll++) actual.runJob(request);
            assertEquals(16, pending.size());
            verify(database, never()).delete(any(net.java.ao.RawEntity[].class));
            release.countDown();
            long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
            int acknowledged = 0;
            while (acknowledged < 16 && System.nanoTime() < deadline) {
                actual.runJob(request);
                if (completed.tryAcquire(100, java.util.concurrent.TimeUnit.MILLISECONDS)) acknowledged++;
            }
            assertEquals("delivered=" + delivered + ", db=" + pending.keySet() + ", calls=" + mockingDetails(database).getInvocations(), 16, acknowledged);
            assertTrue(pending.isEmpty());
            assertEquals(16, delivered.size());
        } finally {
            release.countDown();
            actual.stop();
        }
    }

    @Test
    public void partialCheckpointSurvivesFailureAndQueueRestart() {
        var raw = new java.util.concurrent.atomic.AtomicReference<String>();
        when(row.getDeliveredRaw()).thenAnswer(call -> raw.get());
        doAnswer(call -> { raw.set(call.getArgument(0)); return null; }).when(row).setDeliveredRaw(any());
        doAnswer(call -> {
            DeliveryProgress progress = call.getArgument(1);
            progress.record(null, ru.my.model.NotificationChannel.EMAIL, "user-a");
            throw new IllegalStateException("second delivery failed");
        }).when(handler).accept(anyString(), any(DeliveryProgress.class));
        queue.runJob(request);
        assertNotNull(raw.get());
        verify(ao, never()).delete(any(NotificationJobEntity.class));
        queue.stop();
        var restarted = new PersistentNotificationQueue(ao, scheduler, locks, delegates);
        restarted.start((payload, progress) -> assertTrue(progress.delivered(null,
                ru.my.model.NotificationChannel.EMAIL, "user-a")));
        restarted.runJob(request);
        verify(ao).delete(row);
    }

    @Test
    public void failedCheckpointRestoresOldProxyLedgerBeforeSavingRetry() {
        var raw = new java.util.concurrent.atomic.AtomicReference<String>();
        DeliveryProgress seed = new DeliveryProgress(null, raw::set);
        seed.record(null, ru.my.model.NotificationChannel.EMAIL, "already-delivered");
        String previous = raw.get();
        when(row.getDeliveredRaw()).thenAnswer(call -> raw.get());
        doAnswer(call -> { raw.set(call.getArgument(0)); return null; }).when(row).setDeliveredRaw(any());
        doThrow(new IllegalStateException("checkpoint failed")).doNothing().when(row).save();
        doAnswer(call -> {
            DeliveryProgress progress = call.getArgument(1);
            progress.record(null, ru.my.model.NotificationChannel.EMAIL, "user-b");
            return null;
        }).when(handler).accept(anyString(), any(DeliveryProgress.class));
        queue.runJob(request);
        assertEquals(previous, raw.get());
        verify(row).setAttempts(1);
        verify(ao, never()).delete(any(NotificationJobEntity.class));
        assertFalse(new DeliveryProgress(raw.get(), snapshot -> fail()).delivered(null,
                ru.my.model.NotificationChannel.EMAIL, "user-b"));
    }

    @Test
    public void manualRetryRunsBeforeDeadlineAndPreservesLedgerAndAttempts() {
        when(row.getAttempts()).thenReturn(3);
        when(row.getAvailableAt()).thenReturn(new Date(System.currentTimeMillis() + 60000));
        var raw = new java.util.concurrent.atomic.AtomicReference<String>();
        new DeliveryProgress(null, raw::set).record(null, ru.my.model.NotificationChannel.EMAIL, "alice");
        when(row.getDeliveredRaw()).thenReturn(raw.get());
        assertEquals(PersistentNotificationQueue.RetryResult.SCHEDULED, queue.retryNow(1, job -> true));
        verify(handler).accept(eq("event"), argThat(progress ->
                progress.delivered(null, ru.my.model.NotificationChannel.EMAIL, "alice")));
        verify(row, never()).setAttempts(anyInt());
        verify(row, never()).setDeliveredRaw(any());
        verify(ao).delete(row);
    }

    @Test
    public void manualRunImmediatelyProcessesFreshJob() {
        assertEquals(PersistentNotificationQueue.RetryResult.SCHEDULED, queue.retryNow(1, job -> true));
        verify(handler).accept(eq("event"), any());
        verify(ao).delete(row);
    }

    @Test
    public void manualRunSkipsJobAlreadyAttemptedByScheduler() {
        when(row.getAttempts()).thenReturn(1, 2);
        queue.retryNow(1, job -> true);
        verifyNoInteractions(handler);
        verify(row).save();
    }

    @Test
    public void manualRetryRejectsBusyHiddenAndMissingJobs() {
        when(lock.tryLock()).thenReturn(false);
        assertEquals(PersistentNotificationQueue.RetryResult.BUSY, queue.retryNow(1, job -> true));
        when(lock.tryLock()).thenReturn(true);
        assertEquals(PersistentNotificationQueue.RetryResult.NOT_FOUND, queue.retryNow(1, job -> false));
        doThrow(new RejectedExecutionException()).when(executor).execute(any());
        assertEquals(PersistentNotificationQueue.RetryResult.SCHEDULED, queue.retryNow(1, job -> true));
        assertEquals(PersistentNotificationQueue.RetryResult.BUSY, queue.retryNow(1, job -> true));
        when(ao.find(eq(NotificationJobEntity.class), any(Query.class))).thenReturn(new NotificationJobEntity[0]);
        assertEquals(PersistentNotificationQueue.RetryResult.NOT_FOUND, queue.retryNow(1, job -> true));
        verify(row).save();
        verifyNoInteractions(handler);
    }

    @Test
    public void retryAfterCheckpointFailureDuplicatesUnconfirmedExternalSend() {
        var raw = new java.util.concurrent.atomic.AtomicReference<String>();
        when(row.getDeliveredRaw()).thenAnswer(call -> raw.get());
        doAnswer(call -> { raw.set(call.getArgument(0)); return null; }).when(row).setDeliveredRaw(any());
        doThrow(new IllegalStateException("database unavailable")).doNothing().when(row).save();
        var sends = new java.util.concurrent.atomic.AtomicInteger();
        queue.start((payload, progress) -> {
            if (!progress.delivered(null, ru.my.model.NotificationChannel.EMAIL, "user")) {
                // Счётчик имитирует уже принятое внешним сервисом сообщение. Следующая операция записи
                // подтверждения завершится ошибкой, поэтому при повторе счётчик увеличится второй раз.
                sends.incrementAndGet();
                progress.record(null, ru.my.model.NotificationChannel.EMAIL, "user");
            }
        });
        queue.runJob(request);
        assertEquals(1, sends.get());
        assertNull(raw.get());
        queue.runJob(request);
        assertEquals(2, sends.get());
        verify(ao).delete(row);
    }

    @Test
    public void partialChannelFailureRetriesOnlyUnconfirmedChannelAfterRestart() {
        var raw = new java.util.concurrent.atomic.AtomicReference<String>();
        when(row.getDeliveredRaw()).thenAnswer(call -> raw.get());
        doAnswer(call -> { raw.set(call.getArgument(0)); return null; }).when(row).setDeliveredRaw(any());
        var email = new java.util.concurrent.atomic.AtomicInteger();
        var telegram = new java.util.concurrent.atomic.AtomicInteger();
        BiConsumer<String, DeliveryProgress> delivery = (payload, progress) -> {
            if (!progress.delivered(null, ru.my.model.NotificationChannel.EMAIL, "user")) {
                email.incrementAndGet();
                progress.record(null, ru.my.model.NotificationChannel.EMAIL, "user");
            }
            if (!progress.delivered(null, ru.my.model.NotificationChannel.TELEGRAM, "user")) {
                if (telegram.incrementAndGet() == 1) throw new IllegalStateException("channel unavailable");
                progress.record(null, ru.my.model.NotificationChannel.TELEGRAM, "user");
            }
        };
        queue.start(delivery);
        queue.runJob(request);
        queue.stop();
        var restarted = new PersistentNotificationQueue(ao, scheduler, locks, delegates);
        restarted.start(delivery);
        restarted.runJob(request);
        assertEquals(1, email.get());
        assertEquals(2, telegram.get());
        verify(ao).delete(row);
    }

    @Test
    public void twoRunnersShareLockDuringDelivery() throws Exception {
        var mutex = new java.util.concurrent.locks.ReentrantLock();
        when(lock.tryLock()).thenAnswer(call -> mutex.tryLock());
        doAnswer(call -> { mutex.unlock(); return null; }).when(lock).unlock();
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        doAnswer(call -> {
            entered.countDown();
            assertTrue(release.await(5, java.util.concurrent.TimeUnit.SECONDS));
            return null;
        }).when(handler).accept(anyString(), any(DeliveryProgress.class));
        var other = new PersistentNotificationQueue(ao, scheduler, locks, delegates);
        other.start(handler);
        try (var thread = new TestExecutor(1)) {
            var first = thread.submit(() -> queue.runJob(request));
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            other.runJob(request);
            assertEquals(PersistentNotificationQueue.RetryResult.BUSY, other.retryNow(1, job -> true));
            verify(handler, times(1)).accept(anyString(), any(DeliveryProgress.class));
            release.countDown();
            first.get(5, java.util.concurrent.TimeUnit.SECONDS);
            verify(ao, times(1)).delete(row);
        } finally {
            release.countDown();
        }
    }

    @Test
    public void corruptLedgerIsQuarantinedWithoutCallingHandler() {
        when(row.getDeliveredRaw()).thenReturn("not json");
        queue.runJob(request);
        verify(row).setQuarantinedAt(any(Date.class));
        verifyNoInteractions(handler);
        verify(ao, never()).delete(any(NotificationJobEntity.class));
    }

    @Test
    public void quarantinedEventCannotRunOrRetryButCanBeExplicitlyDiscarded() {
        when(row.getQuarantinedAt()).thenReturn(new Date());
        when(row.getAttempts()).thenReturn(1);
        queue.runJob(request);
        verifyNoInteractions(handler);
        assertEquals(PersistentNotificationQueue.RetryResult.NOT_FOUND, queue.retryNow(1, job -> true));
        assertEquals(PersistentNotificationQueue.RetryResult.NOT_FOUND, queue.discard(1, job -> false));
        verify(ao, never()).delete(any(NotificationJobEntity.class));
        assertEquals(PersistentNotificationQueue.RetryResult.SCHEDULED, queue.discard(1, job -> true));
        verify(ao).delete(row);
    }

    @Test
    public void ordinaryInvalidArgumentFromChannelStillRetries() {
        doThrow(new IllegalArgumentException("configuration")).when(handler).accept(anyString(), any(DeliveryProgress.class));
        queue.runJob(request);
        verify(row).setAttempts(1);
        verify(row, never()).setQuarantinedAt(any());
    }

    @Test
    public void idlePollBacksOffAndLocalEnqueueWakesRunner() {
        when(ao.find(eq(NotificationJobEntity.class), any(Query.class))).thenReturn(new NotificationJobEntity[0]);
        for (int second = 0; second < 34; second++) queue.pollAt(second * 1000L);
        // Пустые опросы увеличивают паузу вдвое до предела в десять секунд. Поэтому после старта запросы
        // ожидаются на второй, шестой, четырнадцатой и двадцать четвёртой секундах.
        verify(ao, times(5)).find(eq(NotificationJobEntity.class), any(Query.class));
        queue.enqueue("new");
        queue.pollAt(33500);
        verify(ao, times(6)).find(eq(NotificationJobEntity.class), any(Query.class));
    }

    @Test
    public void tenthFailureQuarantinesWithOriginalReason() {
        when(row.getAttempts()).thenReturn(9);
        doThrow(new IllegalStateException("private")).when(handler).accept(anyString(), any());
        queue.runJob(request);
        verify(row).setAttempts(10);
        verify(row).setQuarantinedAt(any(Date.class));
        verify(row).setLastError("Ошибка обработки (IllegalStateException)");
        verify(row, never()).setDeliveredRaw(any());
    }

    @Test
    public void ninthFailureStillRetries() {
        when(row.getAttempts()).thenReturn(8);
        doThrow(new IllegalStateException()).when(handler).accept(anyString(), any());
        queue.runJob(request);
        verify(row).setAttempts(9);
        verify(row, never()).setQuarantinedAt(any());
    }

    @Test
    public void acceptedQuarantineRetrySurvivesLockContentionAndRestart() {
        when(row.getAttempts()).thenReturn(10);
        when(row.getQuarantinedAt()).thenReturn(new Date());
        String payload = new ru.my.model.QueuedIssueEvent(1L, null, 2L, false, null, null, false,
                new ru.my.model.DiffResult(java.util.List.of())).encode();
        when(row.getPayload()).thenReturn(payload);
        when(lock.tryLock()).thenReturn(true, false, true);
        assertEquals(PersistentNotificationQueue.RetryResult.SCHEDULED, queue.retryNow(1, job -> true));
        verifyNoInteractions(handler);
        assertNotNull(row.getRetryRequestedAt());
        queue.stop();
        queue = new PersistentNotificationQueue(ao, scheduler, locks, delegates);
        queue.start(handler);
        queue.runJob(request);
        verify(handler).accept(eq(payload), any());
        verify(ao).delete(row);
    }

    @Test
    public void missingChatIdStopsAutomaticRetriesUnlessAnotherChannelFailed() {
        var missing = new ru.my.impl.telegram.TelegramNotificationSender.MissingChatId("private");
        var failure = new IllegalStateException("delivery");
        failure.addSuppressed(missing);
        doThrow(failure).when(handler).accept(anyString(), any());
        queue.runJob(request);
        verify(row).setQuarantinedAt(any(Date.class));
        verify(row).setLastError(contains("Telegram Chat ID"));
        failure.addSuppressed(new IllegalStateException("network"));
        assertFalse(ru.my.impl.util.NotificationErrors.onlyMissingChatId(failure));
    }

    @Test
    public void onlyManualDeliveryMayRunAfterRetryLimit() {
        when(row.getAttempts()).thenReturn(10);
        when(row.getQuarantinedAt()).thenReturn(new Date());
        String payload = new ru.my.model.QueuedIssueEvent(1L, null, 2L, false, null, null, false,
                new ru.my.model.DiffResult(java.util.List.of())).encode();
        when(row.getPayload()).thenReturn(payload);
        queue.runJob(request);
        verifyNoInteractions(handler);
        assertEquals(PersistentNotificationQueue.RetryResult.SCHEDULED, queue.retryNow(1, job -> true));
        verify(handler).accept(eq(payload), any());
        verify(ao).delete(row);
    }

    @Test
    public void retryLimitDoesNotPermitCorruptDeliveryLedger() {
        when(row.getAttempts()).thenReturn(10);
        when(row.getQuarantinedAt()).thenReturn(new Date());
        when(row.getDeliveredRaw()).thenReturn("broken");
        assertEquals(PersistentNotificationQueue.RetryResult.NOT_FOUND, queue.retryNow(1, job -> true));
        verifyNoInteractions(handler);
    }
}
