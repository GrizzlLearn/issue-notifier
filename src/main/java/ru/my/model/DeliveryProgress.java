package ru.my.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Учитывает подтверждения по действию, каналу и получателю в пределах одного события. Сначала сохраняет
 * подтверждение и только затем меняет состояние в памяти.
 */
public final class DeliveryProgress {
    private static final ObjectMapper JSON = new ObjectMapper();
    private Set<String> delivered = Set.of();
    private final Consumer<String> persist;

    public DeliveryProgress() { this(null, snapshot -> { }); }

    /**
     * Восстанавливает подтверждения одного события из очереди. Повреждённую запись нельзя считать
     * пустой, иначе обработчик заново отправит всё событие.
     *
     * @param raw сохранённый массив подтверждений или пустое значение для нового события
     * @param persist записывает полное состояние после каждой успешной отправки
     * @throws CorruptQueuedDataException если журнал или отдельное подтверждение невозможно прочитать
     */
    public DeliveryProgress(String raw, Consumer<String> persist) {
        this.persist = java.util.Objects.requireNonNull(persist, "persist");
        if (raw == null || raw.isBlank()) return;
        try {
            JsonNode data = JSON.readTree(raw);
            if (data == null || !data.isArray()) throw new IllegalArgumentException("Некорректный журнал доставок");
            Set<String> entries = new LinkedHashSet<>();
            for (JsonNode entry : data) {
                if (!entry.isTextual()) throw new IllegalArgumentException("Некорректная запись журнала доставок");
                JsonNode tuple = JSON.readTree(entry.textValue());
                if (tuple == null || !tuple.isArray() || tuple.size() != 3
                        || (!tuple.get(0).isNull() && !tuple.get(0).isTextual())
                        || !tuple.get(1).isTextual() || !tuple.get(2).isTextual()) {
                    throw new IllegalArgumentException("Некорректная запись журнала доставок");
                }
                if (!tuple.get(0).isNull()) NotificationAction.valueOf(tuple.get(0).textValue());
                NotificationChannel.valueOf(tuple.get(1).textValue());
                entries.add(entry.textValue());
            }
            delivered = Set.copyOf(entries);
        } catch (IOException | RuntimeException e) {
            throw new CorruptQueuedDataException("Не удалось прочитать журнал доставок", e);
        }
    }

    /**
     * Проверяет сохранённые подтверждения до формирования следующей отправки.
     *
     * @param action действие или {@code null} для уведомления об изменениях полей
     * @param channel канал, для которого выполняется операция
     * @param recipientKey постоянный ключ фактического получателя Jira
     * @return {@code true}, если журнал содержит подтверждение для указанного адресата и канала
     */
    public boolean delivered(NotificationAction action, NotificationChannel channel, String recipientKey) {
        return delivered.contains(key(action, channel, recipientKey));
    }

    /**
     * Фиксирует успешную отправку один раз для сочетания действия, канала и пользователя. Вызывайте
     * после возврата отправщика. Если запись завершится ошибкой, локальный набор останется прежним и
     * при восстановлении эта отправка не будет считаться подтверждённой.
     *
     * @param action действие или {@code null} для уведомления об изменениях полей
     * @param channel канал, для которого выполняется операция
     * @param recipientKey постоянный ключ фактического получателя Jira
     * @throws IllegalStateException если набор подтверждений не удалось преобразовать в JSON
     */
    public void record(NotificationAction action, NotificationChannel channel, String recipientKey) {
        String key = key(action, channel, recipientKey);
        if (delivered.contains(key)) return;
        Set<String> next = new LinkedHashSet<>(delivered);
        next.add(key);
        // При каждом подтверждении записываем весь набор в JSON. С ростом числа адресатов увеличиваются
        // и размер записи, и стоимость каждого обновления.
        try {
            persist.accept(JSON.writeValueAsString(next));
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось записать журнал доставок");
        }
        delivered = Set.copyOf(next);
    }

    /**
     * Кодирует три части ключа как массив JSON. Так символы внутри ключа пользователя не меняют
     * границы полей. Значение {@code null} на месте действия обозначает рассылку об изменённых полях.
     *
     * @param action действие или {@code null} для уведомления об изменениях полей
     * @param channel канал, для которого выполняется операция
     * @param recipientKey постоянный ключ фактического получателя Jira
     * @return строка JSON для сравнения с сохранёнными подтверждениями
     */
    private static String key(NotificationAction action, NotificationChannel channel, String recipientKey) {
        java.util.Objects.requireNonNull(channel, "channel");
        java.util.Objects.requireNonNull(recipientKey, "recipientKey");
        try {
            return JSON.writeValueAsString(new String[]{action == null ? null : action.name(), channel.name(), recipientKey});
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось составить ключ доставки");
        }
    }
}
