package ru.my.test.impl;

import ru.my.impl.IssueEventListener;
import ru.my.impl.NotificationServiceImpl;
import ru.my.impl.PersistentNotificationQueue;
import ru.my.impl.PluginLifecycleLog;
import ru.my.impl.PluginLogging;

import com.atlassian.event.api.EventPublisher;
import com.atlassian.jira.config.util.JiraHome;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LoggerContext;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import ru.my.model.LoggingSettings;
import ru.my.model.LoggingSettings.Area;

import java.nio.file.Files;
import java.util.Set;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/**
 * Проверяет содержимое файла после записи сообщений разных уровней. При обычной настройке
 * администратор должен видеть результаты доставки и сбои без подробных отладочных данных.
 */
public class PluginLoggingTest {
    @Rule public TemporaryFolder home = new TemporaryFolder();

    @Test
    public void fileReceivesDeliveriesWarningsAndErrorsWithoutDebug() throws Exception {
        JiraHome jiraHome = mock(JiraHome.class);
        when(jiraHome.getLogDirectory()).thenReturn(home.getRoot());
        var file = home.getRoot().toPath().resolve(LoggingSettings.LOG_FILE_NAME);
        var context = (LoggerContext) LogManager.getContext(LogManager.class.getClassLoader(), false);
        var service = context.getLogger(NotificationServiceImpl.class.getName());
        var queue = context.getLogger(PersistentNotificationQueue.class.getName());
        var listener = context.getLogger(IssueEventListener.class.getName());
        EventPublisher events = mock(EventPublisher.class);
        PluginLogging logging = new PluginLogging(jiraHome, events);
        logging.start();
        try {
            logging.applyAreas(Set.of());
            service.info("delivery-ok");
            queue.warn("delivery-retry");
            listener.error("intake-error");
            service.debug("hidden-debug");
            logging.applyAreas(Set.of(Area.RECIPIENTS));
            service.debug("recipient-debug");
            queue.debug("hidden-queue");
            logging.applyAreas(Set.of(Area.SCHEDULER));
            queue.debug("queue-debug");
            service.debug("disabled-again");
            String content = Files.readString(file);
            assertTrue(content.contains("delivery-ok"));
            assertTrue(content.contains("delivery-retry"));
            assertTrue(content.contains("intake-error"));
            assertTrue(content.contains("recipient-debug"));
            assertTrue(content.contains("queue-debug"));
            assertFalse(content.contains("hidden-"));
            assertFalse(content.contains("disabled-again"));
        } finally {
            logging.destroy();
        }
        var listenerCapture = org.mockito.ArgumentCaptor.forClass(PluginLifecycleLog.class);
        verify(events).register(listenerCapture.capture());
        verify(events).unregister(listenerCapture.getValue());
    }
}
