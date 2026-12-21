package ru.my.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.NotificationSender;
import ru.my.model.NotificationChannel;

import javax.inject.Inject;
import javax.inject.Named;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Список отправителей собирает Spring. REST-контейнер Jira получает готовый реестр. */
@Named
public class NotificationSenderRegistry {
    private static final Logger log = LoggerFactory.getLogger(NotificationSenderRegistry.class);

    private final Map<NotificationChannel, NotificationSender> byChannel;

    @Inject
    public NotificationSenderRegistry(List<NotificationSender> senders) {
        Map<NotificationChannel, NotificationSender> map = new EnumMap<>(NotificationChannel.class);
        for (NotificationSender s : senders) {
            NotificationSender prev = map.put(s.channel(), s);
            if (prev != null) {
                log.warn("Конфликт отправщиков для канала {}: {} перезаписан {}",
                        s.channel(), prev.getClass().getSimpleName(), s.getClass().getSimpleName());
            }
        }
        byChannel = Map.copyOf(map);
    }

    public Map<NotificationChannel, NotificationSender> byChannel() {
        return byChannel;
    }
}
