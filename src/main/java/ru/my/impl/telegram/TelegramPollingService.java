package ru.my.impl.telegram;

import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.scheduler.JobRunner;
import com.atlassian.scheduler.JobRunnerRequest;
import com.atlassian.scheduler.JobRunnerResponse;
import com.atlassian.scheduler.SchedulerService;
import com.atlassian.scheduler.SchedulerServiceException;
import com.atlassian.scheduler.config.JobConfig;
import com.atlassian.scheduler.config.JobId;
import com.atlassian.scheduler.config.JobRunnerKey;
import com.atlassian.scheduler.config.RunMode;
import com.atlassian.scheduler.config.Schedule;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.model.NotificationChannel;
import ru.my.model.ChannelKeys;
import java.util.Map;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import javax.inject.Inject;
import javax.inject.Named;
import java.util.Date;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.regex.Pattern;

/**
 * Опрашивает Telegram Bot API (getUpdates) каждые 5 секунд.
 * При получении команды /start отвечает пользователю его chat_id,
 * чтобы он мог вставить его в настройки Jira.
 * <p>
 * Задание кластерное ({@link RunMode#RUN_ONCE_PER_CLUSTER}): токен у бота один,
 * и {@code getUpdates} на нескольких нодах разобрал бы очередь между собой —
 * апдейт доставался бы случайной ноде, а у остальных offset уезжал бы вперёд,
 * и часть {@code /start} осталась бы без ответа. По той же причине offset хранится
 * в настройках, а не в памяти: задание может выполниться на любой ноде.
 */
@Named
public class TelegramPollingService implements JobRunner {

    private static final Logger log = LoggerFactory.getLogger(TelegramPollingService.class);

    private static final JobRunnerKey RUNNER_KEY = JobRunnerKey.of("ru.noname.atlassian.jira.in.telegram-polling");
    private static final JobId JOB_ID = JobId.of("ru.noname.atlassian.jira.in.telegram-polling");
    private static final long INTERVAL_MS = 5_000;

    /**
     * Даём Jira время загрузить Active Objects и настройки плагина. Первый опрос запускаем после этой
     * задержки.
     */
    private static final long INITIAL_DELAY_MS = 30_000;

    /**
     * Для каждого бота сохраняем отдельную позицию чтения. В ключ включаем публичный номер бота, чтобы
     * не записывать секретную часть токена.
     */
    public static final String OFFSET_KEY = "telegram.pollOffset";

    private static final Pattern START = Pattern.compile("/start(?:@[A-Za-z0-9_]+)?(?:\\s+.*)?", Pattern.DOTALL);

    private final TelegramClient client;
    private final AdminSettingsService adminSettings;
    private final SchedulerService schedulerService;

    /**
     * Подключает обработчик команд бота к кластерному планировщику. Позиция чтения хранится в общих
     * настройках.
     *
     * @param client клиент внешнего сервиса для поиска адресата и отправки
     * @param adminSettings общие настройки плагина и каналов доставки
     * @param schedulerService планировщик заданий Jira
     */
    @Inject
    public TelegramPollingService(TelegramClient client,
                                  AdminSettingsService adminSettings,
                                  @ComponentImport SchedulerService schedulerService) {
        this.client = client;
        this.adminSettings = adminSettings;
        this.schedulerService = schedulerService;
    }

    /**
     * Регистрирует обработчик на текущем узле. В каждом интервале только один узел кластера
     * запрашивает обновления Telegram.
     */
    @PostConstruct
    public void start() {
        schedulerService.registerJobRunner(RUNNER_KEY, this);
        try {
            schedulerService.scheduleJob(JOB_ID, JobConfig.forJobRunnerKey(RUNNER_KEY)
                    .withRunMode(RunMode.RUN_ONCE_PER_CLUSTER)
                    .withSchedule(Schedule.forInterval(
                            INTERVAL_MS, new Date(System.currentTimeMillis() + INITIAL_DELAY_MS))));
            log.info("Опрос Telegram запланирован: каждые {} мс, первый запуск через {} мс",
                    INTERVAL_MS, INITIAL_DELAY_MS);
        } catch (SchedulerServiceException e) {
            // Без расписания компонент не сможет получать команды. Сообщаем об ошибке инициализации
            // сразу при регистрации задания.
            // Расписание действует на весь кластер. При остановке этого узла оставляем задание остальным
            // узлам Jira.
            schedulerService.unregisterJobRunner(RUNNER_KEY);
            throw new IllegalStateException("Не удалось запланировать опрос Telegram", e);
        }
    }

    /**
     * Снимает локальный обработчик опроса. Остальные узлы продолжают использовать общее
     * расписание.
     */
    @PreDestroy
    public void destroy() {
        // Расписание действует на весь кластер. При остановке этого узла оставляем задание остальным
        // узлам Jira.
        schedulerService.unregisterJobRunner(RUNNER_KEY);
        log.info("Опрос Telegram остановлен");
    }

    /**
     * Обрабатывает вызов планировщика Jira. Результат относится к текущему выполнению задания.
     *
     * @param request данные запроса
     * @return состояние выполнения для планировщика Jira
     */
    @Nullable
    @Override
    public JobRunnerResponse runJob(@Nonnull JobRunnerRequest request) {
        return pollOnce() ? JobRunnerResponse.success() : JobRunnerResponse.failed("Ошибка опроса Telegram");
    }

    /**
     * Читает новые команды одного бота и сохраняет позицию после обработки. Выключенный канал не
     * требует сетевого запроса.
     *
     * @return {@code true}, если опрос не требуется или завершился без ошибки
     */
    public boolean pollOnce() {
        // Отключение канала останавливает и обработку входящих команд. Даже на /start бот в этом режиме
        // не отвечает.
        if (!adminSettings.isChannelEnabled(NotificationChannel.TELEGRAM)) {
            log.debug("Опрос Telegram пропущен — канал выключен администратором");
            return true;
        }
        try {
            String token = adminSettings.get(ChannelKeys.TELEGRAM_BOT_TOKEN, "");
            if (token.isBlank()) return true;
            String botId = token.split(":", 2)[0];
            if (!botId.matches("[0-9]+")) {
                throw new TelegramClient.TelegramException("Некорректный идентификатор Telegram-бота");
            }
            String offsetKey = OFFSET_KEY + "." + botId;
            long offset = readOffset(offsetKey);
            long nextOffset = offset;
            JsonNode updates = TelegramClient.parseResponse(client.getUpdates(offset, token)).path("result");
            if (!updates.isArray()) {
                throw new TelegramClient.TelegramException("Некорректный ответ getUpdates: ожидается массив result");
            }
            // Для подтверждения нужен корректный номер обновления. Если перейти к следующему номеру,
            // Telegram сочтёт пропущенную запись обработанной.
            for (JsonNode update : updates) {
                JsonNode id = update.path("update_id");
                if ((!id.isInt() && !id.isLong())
                        || id.longValue() < 0 || id.longValue() == Long.MAX_VALUE) {
                    throw new TelegramClient.TelegramException("Некорректный update_id в ответе Telegram");
                }
            }
            for (JsonNode update : updates) {
                nextOffset = Math.max(nextOffset, update.path("update_id").longValue() + 1);
                JsonNode message = update.path("message");
                JsonNode text = message.path("text");
                if (!text.isTextual() || !START.matcher(text.textValue()).matches()) continue;
                JsonNode chat = message.path("chat").path("id");
                if (!chat.isInt() && !chat.isLong()) {
                    log.warn("Пропущен /start с некорректным chat.id");
                    continue;
                }
                String chatId = String.valueOf(chat.longValue());

                // Пользователь может заблокировать бота сразу после команды. Регистрируем ошибку ответа
                // и продолжаем чтение, иначе одна недоставленная реплика остановит обработку команд
                // остальных пользователей.
                try {
                    client.sendMessage(chatId,
                            "Ваш Telegram chat_id: <code>" + chatId + "</code>\n\n" +
                            "Скопируйте это число в настройки уведомлений Jira.",
                            Map.of(ChannelKeys.TELEGRAM_BOT_TOKEN, token));
                    log.debug("Ответили на /start в чате {}", chatId);
                } catch (Exception e) {
                    log.warn("Не удалось ответить на /start в чате {}: {}", chatId, e.getMessage());
                }
            }
            // Обновляем позицию только после продвижения по списку. Пустой опрос не требует записи в
            // базу.
            if (nextOffset != offset) {
                adminSettings.set(offsetKey, String.valueOf(nextOffset));
                log.debug("Опрос Telegram: offset {} → {}", offset, nextOffset);
            }
            return true;
        } catch (Exception e) {
            log.warn("Ошибка опроса Telegram getUpdates: {}", e.getClass().getSimpleName());
            return false;
        }
    }

    /**
     * Восстанавливает позицию чтения бота из общих настроек. Некорректное значение позволяет начать
     * чтение с доступных обновлений.
     *
     * @param offsetKey ключ позиции чтения для выбранного бота
     * @return неотрицательная позиция или ноль
     */
    private long readOffset(String offsetKey) {
        String raw = adminSettings.get(offsetKey, "0");
        try {
            long offset = Long.parseLong(raw.trim());
            return Math.max(0, offset);
        } catch (NumberFormatException e) {
            log.warn("Некорректный offset '{}' в настройках, начинаем с нуля", raw);
            return 0;
        }
    }
}
