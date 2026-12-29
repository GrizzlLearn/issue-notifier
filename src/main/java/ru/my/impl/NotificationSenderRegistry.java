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

/**
 * Передаёт REST-ресурсам отправителей, которые собрал Spring. Ресурс выбирает канал из готового реестра
 * без повторного поиска компонентов.
 */
@Named
public class NotificationSenderRegistry {
    private static final Logger log = LoggerFactory.getLogger(NotificationSenderRegistry.class);

    private final Map<NotificationChannel, NotificationSender> byChannel;

    /**
     * Собирает отправителей по каналу при запуске плагина. Если канал зарегистрирован повторно,
     * сообщает о конфликте через журнал.
     *
     * @param senders доступные отправщики уведомлений
     */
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

    /**
     * Предоставляет зарегистрированных отправщиков для выбора по каналу без повторного обхода
     * компонентов.
     *
     * @return соответствие каналов их отправщикам
     */
    public Map<NotificationChannel, NotificationSender> byChannel() {
        return byChannel;
    }
}
