package ru.my.impl;

import com.atlassian.jira.user.ApplicationUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.api.UserSettingsService;
import ru.my.impl.util.NotificationErrors;
import ru.my.model.ActionTemplates;
import ru.my.model.DigestRule;
import ru.my.model.NotificationChannel;

import javax.inject.Inject;
import javax.inject.Named;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Персональная сводка передаётся только владельцу списка, без делегирования. */
@Named
public class TaskDigestDelivery {
    private static final Logger log = LoggerFactory.getLogger(TaskDigestDelivery.class);
    private final AdminSettingsService admin;
    private final UserSettingsService users;
    private final NotificationSenderRegistry senders;

    @Inject
    public TaskDigestDelivery(AdminSettingsService admin, UserSettingsService users, NotificationSenderRegistry senders) {
        this.admin = admin;
        this.users = users;
        this.senders = senders;
    }

    /** Возвращает число неудачных отправок, независимо обрабатывая каждый канал. */
    public int send(DigestRule rule, ApplicationUser user, Map<Long, String> rows, DigestJournal.Progress progress) {
        if (!UserAccess.allows(admin, user)) return 0;
        var settings = users.getSettings(user);
        var channels = EnumSet.noneOf(NotificationChannel.class);
        if (settings.isEnabled()) channels.addAll(settings.getChannels());
        var required = NotificationChannel.required(admin.get(NotificationChannel.REQUIRED_KEY, ""), admin::isChannelEnabled);
        if (required != null) channels.add(required);
        channels.removeIf(channel -> !admin.isChannelEnabled(channel)
                || rule.templates.getOrDefault(channel.name(), "").isBlank());
        if (channels.isEmpty()) {
            progress.skipped(rows.keySet(), "Для личного получателя нет включённого канала с шаблоном");
            return 0;
        }
        Map<String, String> values = new HashMap<>();
        NotificationServiceImpl.putUserFields(values, "recipient", user);
        values.put("user", values.get("recipient"));
        int errors = 0;
        for (var channel : channels) {
            try {
                if (!progress.accepts(user.getKey(), channel)) continue;
                String body = rule.templates.getOrDefault(channel.name(), "");
                String subject = rule.subject;
                values.put("list_of_tasks", "");
                String title = subject.isBlank() ? rule.name
                        : ActionTemplates.renderPlain(subject, values).replaceAll("\\R", " ");
                int limit = switch (channel) {
                    case EMAIL -> Integer.MAX_VALUE;
                    case TELEGRAM -> 4096;
                    case MATTERMOST -> 16000;
                };

                int fixed = ActionTemplates.render(body, values, channel).length();
                int repeats = body.split("\\{list_of_tasks}", -1).length - 1;
                int available = (limit - fixed) / Math.max(1, repeats);
                StringBuilder list = new StringBuilder();
                int used = 0;
                List<Long> ids = new java.util.ArrayList<>();
                for (var entry : rows.entrySet()) {
                    if (!progress.eligible(user.getKey(), channel, entry.getKey())) continue;
                    String row = entry.getValue();
                    int length = ActionTemplates.render("{row}", Map.of("row", row), channel).length();
                    if (length > available) throw new IllegalArgumentException("Шаблон и задача превышают лимит канала");
                    if (!list.isEmpty() && used + 1 + length > available) {
                        publish(progress, user, channel, title, render(channel, body, values, list), List.copyOf(ids), limit);
                        ids.clear();
                        list.setLength(0);
                        used = 0;
                    }
                    if (!list.isEmpty()) {
                        list.append('\n');
                        used++;
                    }
                    ids.add(entry.getKey());
                    list.append(row);
                    used += length;
                }
                if (!list.isEmpty()) {
                    publish(progress, user, channel, title, render(channel, body, values, list), List.copyOf(ids), limit);
                }
            } catch (RuntimeException e) {
                errors++;
                progress.failure(user.getKey(), channel, rows.keySet(), e instanceof IllegalArgumentException
                        ? "Проверьте шаблон и размер сообщения" : "Ошибка личной отправки");
                log.warn("{}: ошибка отправки через {}: {}", rule.name, channel, NotificationErrors.summarize(e));
            }
        }
        return errors;
    }

    /** Перехватывает готовую часть перед обращением к транспорту. */
    private void publish(DigestJournal.Progress progress, ApplicationUser user, NotificationChannel channel,
                         String title, String message, List<Long> ids, int limit) {
        if (progress.preview != null) {
            progress.preview.add(user.getKey(), user.getDisplayName() == null ? user.getKey() : user.getDisplayName(),
                    channel, channel == NotificationChannel.EMAIL ? title : "", message, ids, limit);
            return;
        }
        senders.byChannel().get(channel).send(user, title, message);
        progress.confirm(user.getKey(), channel, ids);
    }

    private static String render(NotificationChannel channel, String body,
                                 Map<String, String> values, StringBuilder list) {
        values.put("list_of_tasks", list.toString());
        String message = ActionTemplates.render(body, values, channel);
        return channel == NotificationChannel.EMAIL ? message.replace("\n", "<br>") : message;
    }
}
