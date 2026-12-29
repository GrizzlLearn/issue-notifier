package ru.my.test.impl;

import ru.my.impl.UserSettingsServiceImpl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.jira.user.MockApplicationUser;
import net.java.ao.Query;
import com.atlassian.cache.memory.MemoryCacheManager;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import ru.my.ao.UserNotificationSettingsEntity;
import ru.my.model.NotificationChannel;
import ru.my.model.UserSettings;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Отличает первый вход без сохранённых настроек от ошибки чтения. После ошибки сервис должен снова
 * обратиться к базе, чтобы временный сбой не закрепил начальные значения в кеше.
 */
@RunWith(MockitoJUnitRunner.class)
public class UserSettingsServiceTest {

    @Mock
    private ActiveObjects ao;

    private UserSettingsServiceImpl service;

    @Before
    public void setUp() {
        service = new UserSettingsServiceImpl(ao, new MemoryCacheManager());
    }

    @Test
    public void returnsDefaultsWhenNoRecordExists() {
        when(ao.find(eq(UserNotificationSettingsEntity.class), any(Query.class)))
                .thenReturn(new UserNotificationSettingsEntity[0]);

        UserSettings result = service.getSettings(new MockApplicationUser("jdoe"));

        assertTrue(result.isEnabled());
        assertEquals(1, result.getProjects().size());
        assertEquals("*", result.getProjects().get(0));
        assertTrue(result.getChannels().isEmpty());
    }

    @Test
    public void readsPersistedSettings() {
        UserNotificationSettingsEntity entity = mock(UserNotificationSettingsEntity.class);
        when(entity.isEnabled()).thenReturn(false);
        when(entity.getProjectsRaw()).thenReturn("PROJ,TEST");
        when(entity.getChannelsRaw()).thenReturn("MATTERMOST,EMAIL");
        when(entity.getTelegramChatId()).thenReturn(null);
        when(ao.find(eq(UserNotificationSettingsEntity.class), any(Query.class)))
                .thenReturn(new UserNotificationSettingsEntity[]{entity});

        UserSettings result = service.getSettings(new MockApplicationUser("jdoe"));

        assertFalse(result.isEnabled());
        assertEquals(2, result.getProjects().size());
        assertTrue(result.getProjects().contains("PROJ"));
        assertTrue(result.getProjects().contains("TEST"));
        assertTrue(result.getChannels().contains(NotificationChannel.MATTERMOST));
        assertTrue(result.getChannels().contains(NotificationChannel.EMAIL));
    }

    @Test
    public void secondCallReturnsCachedResultWithoutHittingAO() {
        when(ao.find(eq(UserNotificationSettingsEntity.class), any(Query.class)))
                .thenReturn(new UserNotificationSettingsEntity[0]);

        MockApplicationUser user = new MockApplicationUser("jdoe");
        service.getSettings(user);
        service.getSettings(user);

        verify(ao, times(1)).find(eq(UserNotificationSettingsEntity.class), any(Query.class));
    }

    @Test
    public void saveInvalidatesCacheSoNextGetHitsAO() {
        when(ao.find(eq(UserNotificationSettingsEntity.class), any(Query.class)))
                .thenReturn(new UserNotificationSettingsEntity[0]);
        when(ao.executeInTransaction(any())).thenReturn(null);

        MockApplicationUser user = new MockApplicationUser("jdoe");
        service.getSettings(user);
        service.saveSettings(user, UserSettings.defaultSettings());
        service.getSettings(user);

        verify(ao, times(2)).find(eq(UserNotificationSettingsEntity.class), any(Query.class));
    }

    @Test
    public void handlesEmptyChannelsRaw() {
        UserNotificationSettingsEntity entity = mock(UserNotificationSettingsEntity.class);
        when(entity.isEnabled()).thenReturn(true);
        when(entity.getProjectsRaw()).thenReturn("*");
        when(entity.getChannelsRaw()).thenReturn("");
        when(ao.find(eq(UserNotificationSettingsEntity.class), any(Query.class)))
                .thenReturn(new UserNotificationSettingsEntity[]{entity});

        UserSettings result = service.getSettings(new MockApplicationUser("jdoe"));

        assertTrue(result.getChannels().isEmpty());
    }
    @Test
    public void aoFailurePropagatesAndNextAttemptReadsPersistedSettings() {
        UserNotificationSettingsEntity row = mock(UserNotificationSettingsEntity.class);
        when(row.isEnabled()).thenReturn(true);
        when(row.getChannelsRaw()).thenReturn("EMAIL");
        when(ao.find(eq(UserNotificationSettingsEntity.class), any(Query.class)))
                .thenThrow(new IllegalStateException("AO unavailable"))
                .thenReturn(new UserNotificationSettingsEntity[]{row});
        MockApplicationUser user = new MockApplicationUser("jdoe");

        assertThrows(com.atlassian.cache.CacheException.class, () -> service.getSettings(user));
        assertEquals(java.util.List.of(NotificationChannel.EMAIL), service.getSettings(user).getChannels());
        verify(ao, times(2)).find(eq(UserNotificationSettingsEntity.class), any(Query.class));
    }

}
