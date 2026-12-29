package ru.my.test.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.beehive.ClusterLockService;
import org.junit.Test;
import ru.my.ao.DigestPartEntity;
import ru.my.ao.DigestRunEntity;
import ru.my.api.AdminSettingsService;
import ru.my.impl.ChannelDigestDelivery;
import ru.my.impl.DigestJournal;
import ru.my.impl.mattermost.MattermostClient;
import ru.my.model.DigestChannels;
import ru.my.model.DigestRule;
import ru.my.model.NotificationChannel;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

/**
 * Проверяет отправку сводок через {@link ChannelDigestDelivery}.
 * Тесты используют общий для попыток одного запуска журнал {@link DigestJournal.Progress}.
 * Клиент Mattermost и хранилище Active Objects заменены тестовыми объектами.
 */
public class ChannelDigestDeliveryTest {

    /**
     * Начинает отдельный сценарий доставки без подтверждений прошлых тестов.
     *
     * @return состояние нового запуска
     */
    private static DigestJournal.Progress newRunProgress() {
        var ao = mock(ActiveObjects.class);
        when(ao.find(eq(DigestPartEntity.class), any(net.java.ao.Query.class))).thenReturn(new DigestPartEntity[0]);
        var run = mock(DigestRunEntity.class);
        when(run.getRunKey()).thenReturn("test");
        return new DigestJournal(ao, mock(ClusterLockService.class)).progress(run);
    }

    /**
     * Канал указан по имени и ID в двух проектах. Он должен получить одну общую сводку.
     * Ошибка второго канала не мешает публикации. При повторе с тем же журналом
     * плагин отправляет сообщение только в канал, где произошёл сбой.
     */
    @Test
    public void mergesAliasesAndRetriesOnlyFailedChannel() {
        var admin = mock(AdminSettingsService.class);
        when(admin.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(admin.snapshot()).thenReturn(Map.of(DigestChannels.MAP,
                "{\"A\":[\"broken\",\"team\",\"id\"],\"B\":[\"id\"]}"));
        var client = mock(MattermostClient.class);
        var config = Map.of("url", "example");
        when(client.configuration()).thenReturn(config);
        when(client.channelDirectory(config)).thenReturn(Map.of("broken", "bad", "team", "id", "id", "id"));
        doThrow(new IllegalStateException()).doNothing().when(client).sendMessage("bad", "Daily: A", config);
        var service = new ChannelDigestDelivery(admin, client);
        var rule = new DigestRule();
        rule.name = "Daily";
        rule.channelsEnabled = true;
        rule.channelTemplate = "{digest}: {list_of_tasks}";
        var rows = new java.util.LinkedHashMap<String, Map<Long, String>>();
        rows.put("A", Map.of(1L, "A"));
        rows.put("B", Map.of(2L, "B"));
        var progress = newRunProgress();
        assertEquals(1, service.send(rule, rows, progress, () -> false));
        assertEquals(0, service.send(rule, rows, progress, () -> false));
        verify(client).sendMessage("id", "Daily: A\nB", config);
        verify(client, times(2)).sendMessage("bad", "Daily: A", config);
    }

    /**
     * Даже для шаблона без переменной {list_of_tasks} нужна хотя бы одна подходящая задача.
     * Две задачи дают одно сообщение. Повторная попытка после подтверждения доставки
     * не должна создавать вторую публикацию.
     */
    @Test
    public void plainTextIsSentOnceForMatchingTasksOnly() {
        var admin = mock(AdminSettingsService.class);
        when(admin.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(admin.snapshot()).thenReturn(Map.of());
        var client = mock(MattermostClient.class);
        var config = Map.of("url", "example");
        when(client.configuration()).thenReturn(config);
        when(client.channelDirectory(config)).thenReturn(Map.of("team", "id"));
        var rule = new DigestRule();
        rule.channelsEnabled = rule.manualChannels = true;
        rule.channelNames = java.util.List.of("team");
        rule.channelTemplate = "Проверьте задачи";
        var service = new ChannelDigestDelivery(admin, client);
        var progress = newRunProgress();
        assertEquals(0, service.send(rule, Map.of("A", Map.of()), progress, () -> false));
        verify(client, never()).sendMessage(anyString(), anyString(), anyMap());
        var rows = Map.of("A", Map.of(1L, "A-1", 2L, "A-2"));
        assertEquals(0, service.send(rule, rows, progress, () -> false));
        assertEquals(0, service.send(rule, rows, progress, () -> false));
        verify(client).sendMessage("id", rule.channelTemplate, config);
    }

    /**
     * При выключенной интеграции плагин не запрашивает у клиента настройки и список каналов.
     */
    @Test
    public void disabledIntegrationDoesNotContactMattermost() {
        var client = mock(MattermostClient.class);
        new ChannelDigestDelivery(mock(AdminSettingsService.class), client)
                .send(new DigestRule(), Map.of(), null, () -> false);
        verifyNoInteractions(client);
    }
}
