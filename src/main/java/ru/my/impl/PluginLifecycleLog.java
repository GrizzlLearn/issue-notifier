package ru.my.impl;

import com.atlassian.event.api.EventListener;
import com.atlassian.plugin.event.events.PluginContainerFailedEvent;
import com.atlassian.plugin.event.events.PluginDisablingEvent;
import com.atlassian.plugin.event.events.PluginEnabledEvent;
import com.atlassian.plugin.event.events.PluginEvent;
import com.atlassian.plugin.event.events.PluginInstalledEvent;
import com.atlassian.plugin.event.events.PluginUpgradedEvent;
import com.atlassian.plugin.event.events.PluginUpgradingEvent;
import org.slf4j.Logger;
import ru.my.impl.util.NotificationErrors;

import java.io.IOException;
import java.util.Properties;

/** Слушает события Jira только в течение жизни собственного файлового логгера. */
public final class PluginLifecycleLog {
    private static final String KEY = "ru.noname.atlassian.jira.in";
    private final Logger log;
    private final String version;

    public PluginLifecycleLog(Logger log) {
        this.log = log;
        this.version = readVersion();
    }

    private String readVersion() {
        try (var stream = PluginLifecycleLog.class.getResourceAsStream(
                "/META-INF/maven/ru.noname.atlassian.jira/in/pom.properties")) {
            if (stream != null) {
                Properties properties = new Properties();
                properties.load(stream);
                return properties.getProperty("version", "?");
            }
        } catch (IOException | RuntimeException e) {
            log.warn("Не удалось прочитать версию Issue Notifier: {}", e.getClass().getSimpleName());
        }
        return "?";
    }

    void starting() {
        log.info("Issue Notifier {}: запуск компонентов", version);
    }

    void stopping() {
        log.info("Issue Notifier {}: выгрузка компонентов, закрытие лога", version);
    }

    private void recordEvent(PluginEvent event, String message) {
        var plugin = event.getPlugin();
        if (!KEY.equals(plugin.getKey())) return;
        var info = plugin.getPluginInformation();
        String eventVersion = info == null ? null : info.getVersion();
        log.info("Issue Notifier {}: {}", eventVersion == null ? version : eventVersion, message);
    }

    @EventListener
    public void upgrading(PluginUpgradingEvent event) {
        recordEvent(event, "Jira начала обновление плагина");
    }

    @EventListener
    public void disabling(PluginDisablingEvent event) {
        recordEvent(event, "Jira отключает плагин");
    }

    @EventListener
    public void installed(PluginInstalledEvent event) {
        recordEvent(event, "Jira зарегистрировала установку плагина");
    }

    @EventListener
    public void upgraded(PluginUpgradedEvent event) {
        recordEvent(event, "Jira зарегистрировала обновление плагина");
    }

    @EventListener
    public void enabled(PluginEnabledEvent event) {
        recordEvent(event, "Jira включила плагин");
    }

    @EventListener
    public void failed(PluginContainerFailedEvent event) {
        if (KEY.equals(event.getPluginKey())) {
            log.error("Issue Notifier {}: ошибка запуска контейнера плагина: {}", version,
                    event.getCause() == null ? "причина неизвестна" : NotificationErrors.summarize(event.getCause()));
        }
    }
}
