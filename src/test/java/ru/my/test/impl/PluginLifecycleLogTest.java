package ru.my.test.impl;

import ru.my.impl.PluginLifecycleLog;

import com.atlassian.plugin.Plugin;
import com.atlassian.plugin.PluginInformation;
import com.atlassian.plugin.event.events.PluginContainerFailedEvent;
import com.atlassian.plugin.event.events.PluginDisablingEvent;
import com.atlassian.plugin.event.events.PluginEnabledEvent;
import com.atlassian.plugin.event.events.PluginInstalledEvent;
import com.atlassian.plugin.event.events.PluginUpgradedEvent;
import com.atlassian.plugin.event.events.PluginUpgradingEvent;
import org.junit.Test;
import org.slf4j.Logger;

import static org.mockito.Mockito.*;

/**
 * Проверяет, какую версию плагина администратор увидит при смене экземпляров. При обновлении важны
 * обе записи, поскольку версия выключенного экземпляра может отличаться от версии установленного.
 */
public class PluginLifecycleLogTest {
    private static final String KEY = "ru.noname.atlassian.jira.in";
    private final Logger log = mock(Logger.class);
    private final PluginLifecycleLog listener = new PluginLifecycleLog(log);

    /**
     * Подставляет версию экземпляра, который указан в событии загрузки Jira.
     *
     * @param version ожидаемая версия сохранённых контекстов
     * @return тестовое описание плагина с заданной версией
     */
    private Plugin plugin(String version) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getKey()).thenReturn(KEY);
        var info = new PluginInformation();
        info.setVersion(version);
        when(plugin.getPluginInformation()).thenReturn(info);
        return plugin;
    }

    @Test
    public void upgradeUsesVersionsReportedByJira() {
        listener.upgrading(new PluginUpgradingEvent(plugin("1.0.92")));
        listener.upgraded(new PluginUpgradedEvent(plugin("1.0.93")));
        verify(log).info("Issue Notifier {}: {}", "1.0.92", "Jira начала обновление плагина");
        verify(log).info("Issue Notifier {}: {}", "1.0.93", "Jira зарегистрировала обновление плагина");
    }

    @Test
    public void logsInstalledVersion() {
        listener.installed(new PluginInstalledEvent(plugin("1.0.93")));
        verify(log).info("Issue Notifier {}: {}", "1.0.93", "Jira зарегистрировала установку плагина");
    }

    @Test
    public void logsDisablingVersion() {
        listener.disabling(new PluginDisablingEvent(plugin("1.0.92")));
        verify(log).info("Issue Notifier {}: {}", "1.0.92", "Jira отключает плагин");
    }

    @Test
    public void ordinaryEnableIsNotReportedAsUpgrade() {
        listener.enabled(new PluginEnabledEvent(plugin("1.0.92")));
        verify(log).info("Issue Notifier {}: {}", "1.0.92", "Jira включила плагин");
        verifyNoMoreInteractions(log);
    }

    @Test
    public void ignoresOtherPlugins() {
        Plugin other = mock(Plugin.class);
        when(other.getKey()).thenReturn("some.other.plugin");
        listener.upgrading(new PluginUpgradingEvent(other));
        listener.enabled(new PluginEnabledEvent(other));
        listener.failed(new PluginContainerFailedEvent(this, other.getKey(), new IllegalStateException()));
        verifyNoInteractions(log);
    }

    @Test
    public void reportsContainerFailureWithoutExceptionMessage() {
        listener.failed(new PluginContainerFailedEvent(this, KEY, new IllegalStateException("secret")));
        verify(log).error(contains("ошибка запуска контейнера"), anyString(),
                argThat((String reason) -> reason.contains("IllegalStateException") && !reason.contains("secret")));
    }
}
