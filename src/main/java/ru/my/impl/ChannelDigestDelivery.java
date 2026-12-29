package ru.my.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.impl.mattermost.MattermostClient;
import ru.my.impl.util.NotificationErrors;
import ru.my.model.ActionTemplates;
import ru.my.model.DigestChannels;
import ru.my.model.DigestRule;

import javax.inject.Inject;
import javax.inject.Named;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static ru.my.model.NotificationChannel.MATTERMOST;

/**
 * Группирует задачи по идентификатору канала Mattermost. Если два проекта ссылаются на один канал по
 * имени и по идентификатору, их задачи попадут в общую сводку.
 */
@Named
public class ChannelDigestDelivery {
    private static final Logger log = LoggerFactory.getLogger(ChannelDigestDelivery.class);
    private final AdminSettingsService admin;
    private final MattermostClient client;

    /**
     * Подключает публикацию сводок к Mattermost. Общие настройки определяют карту каналов и
     * доступность интеграции.
     *
     * @param admin служба общих настроек каналов
     * @param client клиент внешнего сервиса для поиска адресата и отправки
     */
    @Inject
    public ChannelDigestDelivery(AdminSettingsService admin, MattermostClient client) {
        this.admin = admin;
        this.client = client;
    }

    /**
     * Объединяет задачи разных проектов по ID канала и публикует одну сводку на канал.
     * При повторной попытке пропускает задачи, для которых журнал уже хранит подтверждение.
     * Ошибка отдельной публикации не прерывает обработку остальных каналов.
     *
     * @param rule правило с шаблоном сводки и способом выбора каналов
     * @param projects строки сводки по ключу проекта и ID задачи. Вызывающий код исключает защищённые задачи
     * @param progress журнал текущего запуска. Подтверждение записывается после успешной публикации
     * @param cancelled признак отмены, который проверяется перед каждой публикацией
     * @return сумма ошибок поиска каналов и ошибок публикации или подтверждения
     * @throws IllegalStateException если число уникальных каналов превышает сохранённый лимит
     */
    public int send(DigestRule rule, Map<String, Map<Long, String>> projects,
             DigestJournal.Progress progress, BooleanSupplier cancelled) {
        if (!admin.isChannelEnabled(MATTERMOST) || UserAccess.disabled(admin)) {
            projects.values().forEach(rows -> progress.skipped(rows.keySet(), "Отправка в Mattermost отключена"));
            return 0;
        }
        var config = progress.preview == null ? DigestChannels.parse(admin.snapshot()) : progress.preview.channels;
        var settings = client.configuration();
        Map<String, String> directory;
        try {
            directory = client.channelDirectory(settings);
        } catch (RuntimeException e) {
            projects.values().forEach(rows -> progress.skipped(rows.keySet(), "Не удалось получить каналы Mattermost"));
            throw e;
        }
        Map<String, Map<Long, String>> groups = new LinkedHashMap<>();
        Map<String, String> labels = new LinkedHashMap<>();
        int errors = 0;
        for (var project : projects.entrySet()) {
            var names = config.targets(rule, project.getKey());
            if (names.isEmpty()) {
                progress.skipped(project.getValue().keySet(), "Для проекта не указаны каналы Mattermost");
                log.warn("{}: нет каналов для проекта {}", rule.name, project.getKey());
            }
            for (String name : names) {
                String id = directory.get(name);
                if (id == null || id.isBlank()) {
                    progress.skipped(project.getValue().keySet(), "Не найден однозначный канал Mattermost");
                    progress.failure("mm-name:" + name, MATTERMOST, project.getValue().keySet(),
                            "Канал не найден или имя неоднозначно. Проверьте карту и доступ бота.");
                    log.warn("{}: канал {} не найден или имя неоднозначно", rule.name, name);
                    errors++;
                    continue;
                }
                labels.putIfAbsent(id, name);
                groups.computeIfAbsent(id, ignored -> new LinkedHashMap<>()).putAll(project.getValue());
            }
        }
        // Настройки сохраняются вместе с увеличенным лимитом. Защита от неполного снимка.
        if (groups.size() > config.limit()) throw new IllegalStateException("Превышен лимит каналов Mattermost");
        for (var group : groups.entrySet()) {
            if (cancelled.getAsBoolean() || UserAccess.disabled(admin) || !admin.isChannelEnabled(MATTERMOST)) break;
            String target = "mm-channel:" + group.getKey();
            if (!progress.accepts(target, MATTERMOST)) continue;
            try {
                var rows = group.getValue();
                rows.keySet().removeIf(id -> !progress.eligible(target, MATTERMOST, id));
                if (rows.isEmpty()) continue;
                String message = ActionTemplates.render(rule.channelTemplate, Map.of(
                        "digest", rule.name, "list_of_tasks", String.join("\n", rows.values())), MATTERMOST);
                if (progress.preview != null) {
                    progress.preview.add(target, labels.get(group.getKey()), MATTERMOST, "", message,
                            List.copyOf(rows.keySet()), MattermostClient.MESSAGE_LIMIT);
                    continue;
                }
                if (message.length() > MattermostClient.MESSAGE_LIMIT) throw new IllegalArgumentException("Сводка превышает 16000 символов");
                client.sendMessage(group.getKey(), message, settings);
                progress.confirm(target, MATTERMOST, List.copyOf(rows.keySet()));
            } catch (RuntimeException e) {
                errors++;
                progress.failure(target, MATTERMOST, group.getValue().keySet(), e instanceof IllegalArgumentException
                        ? "Проверьте размер сообщения" : "Ошибка публикации в Mattermost");
                log.warn("{}: ошибка отправки в {}: {}", rule.name, group.getKey(), NotificationErrors.summarize(e));
            }
        }
        return errors;
    }
}
