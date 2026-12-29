package ru.my.test.impl;

import ru.my.impl.DigestJournal;
import ru.my.impl.NotificationSenderRegistry;
import ru.my.impl.TaskDigestDelivery;
import ru.my.impl.TaskDigestJob;
import ru.my.impl.UserAccess;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.jira.user.MockApplicationUser;
import com.atlassian.sal.api.transaction.TransactionCallback;
import net.java.ao.DBParam;
import net.java.ao.Query;
import org.junit.Before;
import org.junit.Test;
import ru.my.ao.DigestPartEntity;
import ru.my.ao.DigestRunEntity;
import ru.my.api.AdminSettingsService;
import ru.my.api.NotificationSender;
import ru.my.api.UserSettingsService;
import ru.my.model.DigestRule;
import ru.my.model.UserSettings;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.*;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static ru.my.model.NotificationChannel.*;

/**
 * Проверяет восстановление рассылки по данным в базе. Следующая попытка должна учитывать
 * подтверждения прежнего узла, но не должна автоматически запускать ручную отправку.
 */
public class DigestJournalTest {
    private final ActiveObjects ao = mock(ActiveObjects.class);
    private final DigestJournal journal = new DigestJournal(ao, null);
    private final ZonedDateTime slot = ZonedDateTime.parse("2026-12-01T10:00:00+03:00");
    private final List<DigestPartEntity> parts = new ArrayList<>();

    @Before
    public void setup() {
        when(ao.executeInTransaction(any())).thenAnswer(call ->
                ((TransactionCallback<?>) call.getArgument(0)).doInTransaction());
        when(ao.find(eq(DigestPartEntity.class), any(Query.class)))
                .thenAnswer(call -> parts.toArray(DigestPartEntity[]::new));
        when(ao.create(eq(DigestPartEntity.class), any(DBParam[].class))).thenAnswer(call -> {
            DBParam[] params = (DBParam[]) call.getRawArguments()[1];
            Map<String, String> fields = new HashMap<>();
            for (var p : params) fields.put(p.getField(), p.getValue().toString());
            var part = mock(DigestPartEntity.class);
            when(part.getRecipientKey()).thenReturn(fields.get("RECIPIENT_KEY"));
            when(part.getChannel()).thenReturn(fields.get("CHANNEL"));
            when(part.getIssueIds()).thenReturn(fields.get("ISSUE_IDS"));
            parts.add(part);
            return part;
        });
    }

    @Test
    public void manualFailureIsAvailableForTargetedRetry() {
        var run = mock(DigestRunEntity.class);
        when(run.getRunKey()).thenReturn("manual:abc");
        when(run.getAttempts()).thenReturn(1);
        journal.finish(run, 1, false);
        verify(run).setOutcome("FAILED");
        verify(run).setNextAttempt(null);
    }

    @Test
    public void missedLaunchHasNoExpiryAndRespectsActivation() {
        var rule = new DigestRule();
        rule.enabled = true;
        rule.day = 1;
        Instant since = slot.minusMinutes(1).toInstant();
        assertTrue(TaskDigestJob.slots(rule, slot.minusMinutes(1), since).isEmpty());
        assertEquals(List.of(slot), TaskDigestJob.slots(rule, slot.plusMinutes(121), since));
        assertEquals(List.of(slot), TaskDigestJob.slots(rule, slot.plusDays(20), since));
        assertTrue(TaskDigestJob.slots(rule, slot.plusMinutes(1), slot.plusSeconds(5).toInstant()).isEmpty());
        rule.activeFrom = slot.toInstant().toEpochMilli() + 1;
        assertTrue(TaskDigestJob.slots(rule, slot.plusMinutes(1), since).isEmpty());
        rule.activeFrom = 0;
        rule.day = 0;
        assertEquals(List.of(slot, slot.plusDays(1), slot.plusDays(2)),
                TaskDigestJob.slots(rule, slot.plusDays(2).plusHours(4), since));
    }

    @Test
    public void runningOnAnotherNodeSkipsThisTick() {
        var lock = mock(java.util.concurrent.locks.Lock.class);
        var busy = mock(DigestJournal.class);
        when(busy.lock()).thenReturn(lock);
        when(lock.tryLock()).thenReturn(false);
        var job = new TaskDigestJob(null, null, null, null, null, null, null, null, null, null, null, null, busy, null, null, null);
        var request = mock(com.atlassian.scheduler.JobRunnerRequest.class);
        job.runJob(request);
        verifyNoInteractions(request);
        verify(lock, never()).unlock();
        verify(busy, never()).begin(anyString(), any(), any());
    }

    @Test
    public void lateFailureKeepsRetryEvenAfterLongOutage() {
        var run = mock(DigestRunEntity.class);
        var recovered = slot.plusDays(40).toInstant();
        when(run.getAttempts()).thenReturn(1);
        when(run.getScheduledAt()).thenReturn(Date.from(slot.toInstant()));
        when(run.getNextAttempt()).thenReturn(Date.from(recovered.plusSeconds(60)));
        journal.finish(run, 1, false);
        verify(run).setOutcome("RETRY");
        verify(run, never()).setNextAttempt(null);
        assertFalse(DigestJournal.ready(run, recovered));
        assertTrue(DigestJournal.ready(run, recovered.plusSeconds(60)));
    }

    @Test
    public void onlyLatestRunsAndInheritsUnfinishedParts() {
        var latest = mock(DigestRunEntity.class);
        var done = mock(DigestRunEntity.class);
        var partial = mock(DigestRunEntity.class);
        when(partial.getNextAttempt()).thenReturn(Date.from(slot.toInstant()));
        var part = mock(DigestPartEntity.class);
        parts.add(part);
        when(ao.find(eq(DigestRunEntity.class), any(Query.class))).thenReturn(
                new DigestRunEntity[0], new DigestRunEntity[]{done}, new DigestRunEntity[]{partial}, new DigestRunEntity[0]);
        when(ao.create(eq(DigestRunEntity.class), any(DBParam[].class))).thenReturn(latest);
        var due = List.of(slot, slot.plusDays(1), slot.plusDays(2), slot.plusDays(3));
        assertSame(latest, journal.begin("rule", due, slot.plusDays(3).toInstant()).run());
        verify(done, never()).save();
        verify(partial).setOutcome("SUPERSEDED");
        verify(partial).setNextAttempt(null);
        verify(part).setRunKey("rule:" + slot.plusDays(3).toLocalDateTime());
        verify(part).save();
        verify(latest).setOutcome("RUNNING");
        verify(ao, times(2)).create(eq(DigestRunEntity.class), any(DBParam[].class));
    }

    @Test
    public void repeatedTickAndCompletedRunCannotClaimAnotherAttempt() {
        var run = mock(DigestRunEntity.class);
        when(ao.find(eq(DigestRunEntity.class), any(Query.class))).thenReturn(new DigestRunEntity[]{run});
        when(run.getAttempts()).thenReturn(1);
        when(run.getScheduledAt()).thenReturn(Date.from(slot.toInstant()));
        when(run.getNextAttempt()).thenReturn(Date.from(slot.plusMinutes(1).toInstant()));
        assertTrue(journal.begin("rule", List.of(slot), slot.toInstant()).waiting());
        assertSame(run, journal.begin("rule", List.of(slot), slot.plusMinutes(1).toInstant()).run());
        verify(run).setAttempts(2);
        verify(run).setNextAttempt(Date.from(slot.plusMinutes(3).toInstant()));
        journal.finish(run, 0, false);
        verify(run).setOutcome("DONE");
        verify(run).setNextAttempt(null);
        when(run.getNextAttempt()).thenReturn(null);
        assertEquals(new DigestJournal.Claim(null, false), journal.begin("rule", List.of(slot), slot.plusMinutes(4).toInstant()));
    }

    @Test
    public void stopsAfterSixAttemptsAndRemovesExpiredHistoryWithParts() {
        var run = mock(DigestRunEntity.class);
        when(run.getRunKey()).thenReturn("key");
        when(run.getAttempts()).thenReturn(6);
        journal.finish(run, 1, false);
        verify(run).setOutcome("FAILED");
        verify(run).setNextAttempt(null);
        assertFalse(DigestJournal.ready(run, slot.toInstant()));
        when(ao.find(eq(DigestRunEntity.class), any(Query.class))).thenReturn(new DigestRunEntity[]{run});
        journal.cleanup(slot.toInstant(), slot.toInstant());
        verify(ao).deleteWithSQL(DigestPartEntity.class, "RUN_KEY = ?", "key");
        verify(ao).deleteWithSQL(ru.my.ao.DigestCheckEntity.class, "RUN_KEY = ?", "key");
        verify(ao).deleteWithSQL(ru.my.ao.DigestFailureEntity.class, "RUN_KEY = ?", "key");
        verify(ao).delete(run);
    }

    /**
     * Сохраняем только задачи без подтверждения. Другой узел восстанавливает состояние из журнала и
     * продолжает отправку с оставшихся задач.
     */
    @Test
    public void secondPartFailsAndAnotherWorkerRestoresConfirmedIssueIds() {
        var admin = mock(AdminSettingsService.class);
        var users = mock(UserSettingsService.class);
        var sender = mock(NotificationSender.class);
        var user = new MockApplicationUser("alice");
        when(sender.channel()).thenReturn(TELEGRAM);
        when(admin.get(UserAccess.ALL, "false")).thenReturn("true");
        when(admin.get(REQUIRED_KEY, "")).thenReturn("TELEGRAM");
        when(admin.isChannelEnabled(TELEGRAM)).thenReturn(true);
        when(users.getSettings(user)).thenReturn(UserSettings.defaultSettings());
        var rule = new DigestRule();
        rule.name = "report";
        rule.templates = Map.of("TELEGRAM", "{list_of_tasks}");
        var service = new TaskDigestDelivery(admin, users, new NotificationSenderRegistry(List.of(sender)));
        var rows = new LinkedHashMap<Long, String>();
        rows.put(1L, "a".repeat(3000));
        rows.put(2L, "b".repeat(3000));
        rows.put(3L, "c".repeat(3000));
        doThrow(new IllegalStateException("offline")).doNothing()
                .when(sender).send(user, "report", rows.get(2L));
        var run = mock(DigestRunEntity.class);
        when(run.getRunKey()).thenReturn("key");
        assertEquals(1, service.send(rule, user, rows, journal.progress(run)));
        assertEquals(1, parts.size());
        var params = org.mockito.ArgumentCaptor.forClass(DBParam[].class);
        verify(ao).create(eq(ru.my.ao.DigestFailureEntity.class), params.capture());
        var fields = new HashMap<String, Object>();
        for (var param : params.getValue()) fields.put(param.getField(), param.getValue());
        assertEquals("2,3", fields.get("ISSUE_IDS"));
        assertEquals("TELEGRAM", fields.get("CHANNEL"));
        assertEquals(user.getKey(), fields.get("RECIPIENT_KEY"));
        assertFalse(fields.containsValue("offline"));
        var restored = journal.progress(run);
        assertTrue(restored.delivered(user.getKey(), TELEGRAM, 1L));
        assertFalse(restored.delivered(user.getKey(), EMAIL, 1L));
        assertFalse(restored.delivered("other", TELEGRAM, 1L));
        rows.put(1L, "changed");
        assertEquals(0, service.send(rule, user, rows, restored));
        verify(sender, never()).send(eq(user), anyString(), contains("changed"));
        verify(sender, times(2)).send(user, "report", rows.get(2L));
        verify(sender).send(user, "report", rows.get(3L));
        assertEquals(3, parts.size());
        assertEquals(0, service.send(rule, user, rows, journal.progress(run)));
        assertEquals(3, parts.size());
    }
}
