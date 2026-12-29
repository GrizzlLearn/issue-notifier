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

/**
 * Связывает регистрацию слушателя с работой файлового журнала. После выгрузки плагина слушатель больше
 * не должен получать события Jira.
 */
public final class PluginLifecycleLog {
    private static final String KEY = "ru.noname.atlassian.jira.in";
    private final Logger log;
    private final String version;

    /**
     * Определяет версию загруженного экземпляра для сообщений об установке и обновлении.
     *
     * @param log журнал событий плагина
     */
    public PluginLifecycleLog(Logger log) {
        this.log = log;
        this.version = readVersion();
    }

    /**
     * Получает версию экземпляра плагина для сообщений о его загрузке и остановке.
     *
     * @return обозначение версии для журнала
     */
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

    /**
     * Записывает версию плагина в начале загрузки компонентов. По этой отметке можно найти начало
     * запуска после обновления.
     */
    void starting() {
        log.info("Issue Notifier {}: запуск компонентов", version);
    }

    /**
     * Отмечает начало выгрузки компонентов до закрытия журнала. По этой записи можно определить,
     * началась ли штатная остановка плагина.
     */
    void stopping() {
        log.info("Issue Notifier {}: выгрузка компонентов, закрытие лога", version);
    }

    /**
     * Отбирает события собственного плагина. Сообщения о других приложениях Jira не должны появляться
     * в его файле.
     *
     * @param event событие Jira, поступившее слушателю
     * @param message текст сообщения
     */
    private void recordEvent(PluginEvent event, String message) {
        var plugin = event.getPlugin();
        if (!KEY.equals(plugin.getKey())) return;
        var info = plugin.getPluginInformation();
        String eventVersion = info == null ? null : info.getVersion();
        log.info("Issue Notifier {}: {}", eventVersion == null ? version : eventVersion, message);
    }

    /**
     * Отмечает начало обновления, пока старая версия ещё может получать события Jira.
     *
     * @param event событие Jira, поступившее слушателю
     */
    @EventListener
    public void upgrading(PluginUpgradingEvent event) {
        recordEvent(event, "Jira начала обновление плагина");
    }

    /**
     * Записывает отключение экземпляра до выгрузки его компонентов.
     *
     * @param event событие Jira, поступившее слушателю
     */
    @EventListener
    public void disabling(PluginDisablingEvent event) {
        recordEvent(event, "Jira отключает плагин");
    }

    /**
     * Фиксирует событие установки приложения для последующего сравнения версий.
     *
     * @param event событие Jira, поступившее слушателю
     */
    @EventListener
    public void installed(PluginInstalledEvent event) {
        recordEvent(event, "Jira зарегистрировала установку плагина");
    }

    /**
     * Записывает подтверждение обновления от Jira. Эта запись отличает обновление от обычного
     * перезапуска.
     *
     * @param event событие Jira, поступившее слушателю
     */
    @EventListener
    public void upgraded(PluginUpgradedEvent event) {
        recordEvent(event, "Jira зарегистрировала обновление плагина");
    }

    /**
     * Записывает версию, которую Jira включила после регистрации компонентов.
     *
     * @param event событие Jira, поступившее слушателю
     */
    @EventListener
    public void enabled(PluginEnabledEvent event) {
        recordEvent(event, "Jira включила плагин");
    }

    /**
     * Регистрирует неудачную загрузку плагина с безопасным описанием причины.
     *
     * @param event событие Jira, поступившее слушателю
     */
    @EventListener
    public void failed(PluginContainerFailedEvent event) {
        if (KEY.equals(event.getPluginKey())) {
            log.error("Issue Notifier {}: ошибка запуска контейнера плагина: {}", version,
                    event.getCause() == null ? "причина неизвестна" : NotificationErrors.summarize(event.getCause()));
        }
    }
}
