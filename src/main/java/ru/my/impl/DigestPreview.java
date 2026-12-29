package ru.my.impl;

import com.atlassian.jira.user.ApplicationUser;
import ru.my.model.DigestChannels;
import ru.my.model.NotificationChannel;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Собирает готовые сообщения в памяти запроса. Администратор видит результат форматирования без отправки
 * и без изменения истории запусков.
 */
final class DigestPreview {
    final ApplicationUser admin;
    final DigestChannels channels;
    private final Map<Long, String> keys = new LinkedHashMap<>();
    private final Map<Long, String> reasons = new LinkedHashMap<>();
    private final Set<Long> included = new HashSet<>();
    private final List<Map<String, Object>> messages = new ArrayList<>();
    private final Set<String> warnings = new java.util.LinkedHashSet<>();
    private final Set<String> recipients = new HashSet<>();
    private final Set<String> destinations = new HashSet<>();
    private int size;

    /**
     * Собирает результаты для просмотра администратором. Подготовленные сообщения остаются в пределах
     * запроса.
     *
     * @param admin администратор, от имени которого проверяется доступ к задачам
     * @param channels выбранные способы доставки в предпросмотре
     */
    DigestPreview(ApplicationUser admin, DigestChannels channels) {
        this.admin = admin;
        this.channels = channels;
    }

    /**
     * Запоминает решение по задаче для пояснений под предпросмотром. История реального запуска не
     * меняется.
     *
     * @param id идентификатор проверенной задачи
     * @param key ключ задачи для отображения в предпросмотре
     * @param reason причина пропуска или ошибки без текста задачи
     */
    void checked(Long id, String key, String reason) {
        keys.put(id, key);
        reasons.put(id, reason);
    }

    /**
     * Добавляет причину, которая стала известна после первоначального отбора задач.
     *
     * @param ids идентификаторы задач этой части сводки
     * @param reason причина пропуска или ошибки без текста задачи
     */
    void skipped(Set<Long> ids, String reason) {
        warnings.add(reason);
        ids.forEach(id -> reasons.put(id, reason));
    }

    /**
     * Счётчик показывает число разных задач. Если у задачи несколько адресатов, учитываем её только при
     * первом добавлении.
     *
     * @param target идентификатор адресата или канала публикации
     * @param label подпись, которую увидит пользователь
     * @param channel канал, для которого выполняется операция
     * @param title заголовок сообщения
     * @param text исходный текст сообщения
     * @param ids идентификаторы задач этой части сводки
     * @param limit предельная длина текста в единицах UTF-16
     */
    void add(String target, String label, NotificationChannel channel, String title,
             String text, List<Long> ids, int limit) {
        included.addAll(ids);
        if (target.startsWith("mm-channel:")) destinations.add(target);
        else recipients.add(target);
        if (text.length() > limit) warnings.add("Превышен лимит сообщения для " + label);
        if (messages.size() >= 500 || text.length() > 2_000_000 - size) {
            warnings.add("Показана только часть сообщений из-за размера предпросмотра.");
            return;
        }
        size += text.length();
        messages.add(Map.of("target", target, "label", label, "channel", channel.name(),
                "title", title, "text", text, "count", ids.size(), "limit", limit));
    }

    /**
     * Объединяет готовые сообщения и пояснения к ним в ответ предпросмотра.
     *
     * @param errors число ошибок текущей попытки
     * @return содержимое предпросмотра со счётчиками и причинами пропусков
     */
    Map<String, Object> result(int errors) {
        if (errors > 0) warnings.add("Не удалось подготовить часть сообщений. Проверьте настройки и доступ к каналам.");
        var excluded = new ArrayList<Map<String, String>>();
        keys.forEach((id, key) -> {
            if (!included.contains(id) && excluded.size() < 500)
                excluded.add(Map.of("key", key, "reason", reasons.get(id)));
        });
        return Map.of("total", keys.size(), "selected", included.size(), "messages", messages,
                "recipients", recipients.size(), "channels", destinations.size(),
                "excluded", excluded, "warnings", warnings);
    }
}
