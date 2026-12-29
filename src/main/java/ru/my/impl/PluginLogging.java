package ru.my.impl;

import com.atlassian.event.api.EventPublisher;
import com.atlassian.jira.config.util.JiraHome;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Appender;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.RollingFileAppender;
import org.apache.logging.log4j.core.appender.rolling.DefaultRolloverStrategy;
import org.apache.logging.log4j.core.appender.rolling.SizeBasedTriggeringPolicy;
import org.apache.logging.log4j.core.config.AbstractConfiguration;
import org.apache.logging.log4j.core.config.Configuration;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.layout.PatternLayout;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.impl.email.EmailMessageFormatter;
import ru.my.impl.email.EmailNotificationSender;
import ru.my.impl.mattermost.MattermostClient;
import ru.my.impl.mattermost.MattermostMessageFormatter;
import ru.my.impl.mattermost.MattermostNotificationSender;
import ru.my.impl.telegram.TelegramClient;
import ru.my.impl.telegram.TelegramMessageFormatter;
import ru.my.impl.telegram.TelegramNotificationSender;
import ru.my.impl.telegram.TelegramPollingService;
import ru.my.model.LoggingSettings;
import ru.my.model.LoggingSettings.Area;
import ru.my.rest.UserSettingsResource;
import ru.my.servlet.AdminSettingsServlet;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.inject.Inject;
import javax.inject.Named;
import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Направляет сообщения плагина в отдельный файл через Log4j 2 в Jira. Настройки областей меняют
 * детализацию без перезапуска. Если файл недоступен, диагностика остаётся в общем журнале Jira.
 */
@Named
public class PluginLogging {

    private static final Logger log = LoggerFactory.getLogger(PluginLogging.class);

    /**
     * Подключаем обработчик к общему пакету классов плагина. Это позволяет собирать сообщения вложенных
     * пакетов в одном файле.
     */
    private static final String PLUGIN_LOGGER = "ru.my";
    private static final String APPENDER_NAME = "issue-notifier";
    /**
     * Используем обработчик из конфигурации Jira для записи предупреждений и ошибок в общий журнал. Его
     * имя задано в WEB-INF/classes/log4j2.xml.
     */
    private static final String JIRA_APPENDER = "filelog";

    private static final String PATTERN =
            "%d{yyyy-MM-dd HH:mm:ss,SSS} %-5p [%c{1}] %X{jira.username} %m%n";
    private static final String MAX_SIZE = "20 MB";
    private static final String KEEP_FILES = "5";

    private final JiraHome jiraHome;
    private final EventPublisher events;
    private final PluginLifecycleLog lifecycle = new PluginLifecycleLog(log);
    private boolean registered;

    /**
     * Подключает файловый журнал плагина и регистрацию событий его жизненного цикла.
     *
     * @param jiraHome каталог данных Jira для размещения файла журнала
     * @param events служба регистрации слушателей событий Jira
     */
    @Inject
    public PluginLogging(@ComponentImport JiraHome jiraHome, @ComponentImport EventPublisher events) {
        this.events = events;
        this.jiraHome = jiraHome;
        attach();
    }

    /**
     * Отмечает начало загрузки компонентов и подписывает обработчик журнала на события жизненного
     * цикла плагина.
     */
    @PostConstruct
    public void start() {
        lifecycle.starting();
        try {
            events.register(lifecycle);
            registered = true;
        } catch (RuntimeException e) {
            log.warn("Не удалось подписаться на события обновления Issue Notifier", e);
        }
    }

    /**
     * Применяет выбранные области при запуске плагина и после сохранения настроек. Общий режим {@link
     * Area#ALL} устанавливает DEBUG для всех областей. При его отключении выбранные области сохраняют
     * DEBUG, а остальные возвращаются к INFO.
     *
     * @param enabled области, для которых нужно включить уровень DEBUG
     */
    public void applyAreas(Set<Area> enabled) {
        try {
            applyLevels(context(), enabled);
            log.info("Логирование включено для: {}", enabled.isEmpty()
                    ? "важных событий и ошибок"
                    : enabled.stream().map(Area::label).collect(Collectors.joining(", ")));
        } catch (Exception | LinkageError e) {
            log.warn("Не удалось изменить уровни логирования: {}", e.toString());
        }
    }

    // Контекст Log4j принадлежит Jira. После изменения уровней оставляем контекст открытым для остальных
    // приложений.
    /**
     * Обновляет уровни журналов выбранных областей. Общий режим временно распространяет подробную
     * запись на все области.
     *
     * @param context контекст Log4j, предоставленный Jira
     * @param enabled области, для которых нужно включить уровень DEBUG
     */
    private static void applyLevels(LoggerContext context, Set<Area> enabled) {
        boolean all = enabled.contains(Area.ALL);
        Configuration configuration = context.getConfiguration();

        setLevel(configuration, PLUGIN_LOGGER, all ? Level.DEBUG : Level.INFO);
        for (Area area : Area.values()) {
            if (area == Area.ALL) {
                continue;
            }
            Level level = all || enabled.contains(area) ? Level.DEBUG : Level.INFO;
            for (String logger : loggers(area)) {
                setLevel(configuration, logger, level);
            }
        }
        context.updateLoggers();
    }

    /**
     * Привязываем области диагностики к классам. Тогда компилятор обнаружит устаревшую ссылку после
     * переименования класса.
     *
     * @param area область подробной диагностики
     * @return имена журналов классов и пакетов выбранной области
     */
    private static List<String> loggers(Area area) {
        return switch (area) {
            case CHANNELS -> names(MattermostClient.class, MattermostNotificationSender.class,
                    MattermostMessageFormatter.class, TelegramClient.class,
                    TelegramNotificationSender.class, TelegramMessageFormatter.class,
                    EmailNotificationSender.class, EmailMessageFormatter.class);
            case RECIPIENTS -> names(NotificationServiceImpl.class, IssueEventListener.class,
                    IssueRecipients.class, DelegationServiceImpl.class,
                    UserSettingsServiceImpl.class, CommentVisibility.class);
            case SCHEDULER -> names(TelegramPollingService.class, PersistentNotificationQueue.class);
            // Все классы пакета относятся к одной области диагностики. Настройка пакета охватит и новые
            // классы.
            case REST -> List.of(UserSettingsResource.class.getPackageName(),
                    AdminSettingsServlet.class.getPackageName());
            default -> List.of();
        };
    }

    /**
     * Получает имена журналов непосредственно из классов. Это сохраняет связь с настройками после
     * переименования класса.
     *
     * @param classes классы, объединённые одной настройкой журнала
     * @return полные имена классов для настройки Log4j
     */
    private static List<String> names(Class<?>... classes) {
        return Arrays.stream(classes).map(Class::getName).collect(Collectors.toList());
    }

    /**
     * Назначает уровень выбранному журналу. Если он наследует настройки родителя, создаёт собственный
     * {@code LoggerConfig}, чтобы не менять соседние области.
     *
     * @param configuration действующая конфигурация Log4j в Jira
     * @param logger имя класса или пакета для настройки уровня записи
     * @param level новый уровень детализации журнала
     */
    private static void setLevel(Configuration configuration, String logger, Level level) {
        LoggerConfig loggerConfig = configuration.getLoggerConfig(logger);
        if (logger.equals(loggerConfig.getName())) {
            loggerConfig.setLevel(level);
            return;
        }
        // Передаём запись до общего журнала ru.my. Там обработчик запишет её в файл и остановит
        // дальнейшую передачу.
        configuration.addLogger(logger, new LoggerConfig(logger, level, true));
    }

    /**
     * Подключает файловый журнал. Перед подключением освобождает файл, если предыдущий экземпляр
     * плагина остался в конфигурации логирования.
     */
    private void attach() {
        try {
            LoggerContext context = context();
            // Предыдущая загрузка могла завершиться без вызова destroy(). Снимаем оставшийся обработчик,
            // чтобы он не удерживал открытый файл.
            detach(context);
            Configuration configuration = context.getConfiguration();
            File file = new File(jiraHome.getLogDirectory(), LoggingSettings.LOG_FILE_NAME);

            RollingFileAppender fileAppender = RollingFileAppender.newBuilder()
                    .setName(APPENDER_NAME)
                    .withFileName(file.getAbsolutePath())
                    // При ротации индекс 1 получает последняя копия. Чем больше индекс, тем старше файл.
                    .withFilePattern(file.getAbsolutePath() + ".%i")
                    .withPolicy(SizeBasedTriggeringPolicy.createPolicy(MAX_SIZE))
                    .withStrategy(DefaultRolloverStrategy.newBuilder().withMax(KEEP_FILES).build())
                    .setLayout(PatternLayout.newBuilder().withPattern(PATTERN).build())
                    .setConfiguration(configuration)
                    .build();
            fileAppender.start();
            configuration.addAppender(fileAppender);

            LoggerConfig loggerConfig = configuration.getLoggerConfig(PLUGIN_LOGGER);
            if (!PLUGIN_LOGGER.equals(loggerConfig.getName())) {
                loggerConfig = new LoggerConfig(PLUGIN_LOGGER, Level.INFO, false);
                configuration.addLogger(PLUGIN_LOGGER, loggerConfig);
            }
            loggerConfig.setAdditive(false);
            loggerConfig.addAppender(fileAppender, null, null);

            // Дублируем в общий журнал Jira только предупреждения и ошибки. Подробная диагностика
            // остаётся в файле плагина.
            Appender jiraLog = configuration.getAppender(JIRA_APPENDER);
            if (jiraLog != null) {
                loggerConfig.addAppender(jiraLog, Level.WARN, null);
            }

            context.updateLoggers();
            log.info("Лог плагина: {}", file.getAbsolutePath());
        } catch (Exception | LinkageError e) {
            // Ошибка открытия файла не должна мешать запуску плагина. Сохраняем возможность диагностики
            // через общий журнал Jira.
            log.warn("Не удалось настроить отдельный файл лога, лог идёт в atlassian-jira.log: {}",
                    e.toString());
        }
    }

    /**
     * Освобождает файловый обработчик при выгрузке плагина. Иначе после каждого QuickReload прежний
     * обработчик продолжал бы удерживать файл.
     */
    @PreDestroy
    public void destroy() {
        lifecycle.stopping();
        try {
            if (registered) events.unregister(lifecycle);
        } catch (RuntimeException e) {
            log.warn("Не удалось отписаться от событий обновления Issue Notifier", e);
        }
        try {
            detach(context());
        } catch (Exception | LinkageError e) {
            log.warn("Не удалось снять appender плагина: {}", e.toString());
        }
    }

    /**
     * Отключает обработчик и закрывает файл. Повторный вызов безопасен, даже если при запуске файл
     * открыть не удалось.
     *
     * @param context контекст Log4j, предоставленный Jira
     */
    private void detach(LoggerContext context) {
        Configuration configuration = context.getConfiguration();
        LoggerConfig loggerConfig = configuration.getLoggerConfig(PLUGIN_LOGGER);
        if (PLUGIN_LOGGER.equals(loggerConfig.getName())) {
            loggerConfig.removeAppender(APPENDER_NAME);
        }
        Appender previous = configuration.getAppender(APPENDER_NAME);
        if (configuration instanceof AbstractConfiguration) {
            ((AbstractConfiguration) configuration).removeAppender(APPENDER_NAME);
        }
        if (previous != null) {
            previous.stop();
        }
        context.updateLoggers();
    }

    /**
     * Контекст берём через загрузчик самого {@code LogManager}, а не через
     * {@code getContext(false)}: селектор log4j выбирает контекст по загрузчику
     * вызывающего класса, а у OSGi-бандла он свой. Так мы гарантированно правим тот
     * же контекст, что и Jira (так же делает её собственный ViewLogging).
     *
     * @return контекст Log4j, которым управляет Jira
     */
    private static LoggerContext context() {
        return (LoggerContext) LogManager.getContext(LogManager.class.getClassLoader(), false);
    }
}
