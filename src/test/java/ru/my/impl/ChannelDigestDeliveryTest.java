package ru.my.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import org.junit.Test;
import ru.my.ao.DigestPartEntity;
import ru.my.api.AdminSettingsService;
import ru.my.impl.mattermost.MattermostClient;
import ru.my.model.DigestChannels;
import ru.my.model.DigestRule;
import ru.my.model.NotificationChannel;

import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.*;

public class ChannelDigestDeliveryTest {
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
        var ao = mock(ActiveObjects.class);
        when(ao.find(eq(DigestPartEntity.class), any(net.java.ao.Query.class))).thenReturn(new DigestPartEntity[0]);
        var progress = new DigestJournal.Progress(ao, "test");
        assertEquals(1, service.send(rule, rows, progress, () -> false));
        assertEquals(0, service.send(rule, rows, progress, () -> false));
        verify(client).sendMessage("id", "Daily: A\nB", config);
        verify(client, times(2)).sendMessage("bad", "Daily: A", config);
    }

    @Test
    public void disabledIntegrationDoesNotContactMattermost() {
        var client = mock(MattermostClient.class);
        new ChannelDigestDelivery(mock(AdminSettingsService.class), client)
                .send(new DigestRule(), Map.of(), null, () -> false);
        verifyNoInteractions(client);
    }
}
