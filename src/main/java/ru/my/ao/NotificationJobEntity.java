package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.Indexed;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

import java.util.Date;

/**
 * Сохраняет событие до завершения обработки. Если узел остановится, другой обработчик сможет продолжить
 * рассылку по сохранённым данным.
 */
@Table("NOTIFICATION_JOB")
public interface NotificationJobEntity extends Entity {
    /**
     * Возвращает снимок события Jira в формате JSON для восстановления обработки.
     *
     * @return снимок события Jira в формате JSON для восстановления обработки
     */
    @NotNull
    @StringLength(StringLength.UNLIMITED)
    String getPayload();
    /**
     * Задаёт снимок события Jira в формате JSON для восстановления обработки. Обработчик
     * восстанавливает событие при повторе или перезапуске узла.
     *
     * @param payload снимок события Jira в формате JSON для восстановления обработки
     */
    void setPayload(String payload);

    /**
     * Возвращает ближайшее время автоматической попытки.
     *
     * @return ближайшее время автоматической попытки
     */
    @NotNull
    @Indexed
    Date getAvailableAt();
    /**
     * Задаёт ближайшее время автоматической попытки. До этого момента обработчик пропускает запись
     * при обходе очереди.
     *
     * @param availableAt ближайшее время автоматической попытки
     */
    void setAvailableAt(Date availableAt);

    /**
     * Возвращает краткую причину последнего сбоя для администратора. Исходный текст исключения может
     * содержать данные задачи или секреты, поэтому его сюда не записывают.
     *
     * @return безопасное описание последней ошибки или {@code null} при отсутствии данных
     */
    @StringLength(StringLength.UNLIMITED)
    String getLastError();
    /**
     * Задаёт описание предыдущего сбоя без содержимого задачи.
     *
     * @param lastError описание предыдущего сбоя без содержимого задачи
     */
    void setLastError(String lastError);

    /**
     * Возвращает время последней ошибки. Значение {@code null} возможно и у старых записей, для которых
     * очередь ещё не собирала диагностику.
     *
     * @return время последнего сбоя или {@code null}, если оно неизвестно
     */
    Date getLastFailedAt();
    /**
     * Задаёт время последней ошибки или {@code null} до первого сбоя.
     *
     * @param lastFailedAt время последней ошибки или {@code null} до первого сбоя
     */
    void setLastFailedAt(Date lastFailedAt);

    /**
     * Хранит подтверждения доставки в формате JSON. При повторе очередь пропускает подтверждённые
     * отправки. До первого подтверждения поле может содержать {@code null}.
     *
     * @return массив подтверждений в формате JSON или {@code null} до первой записи
     */
    @StringLength(StringLength.UNLIMITED)
    String getDeliveredRaw();
    /**
     * Задаёт журнал подтверждений в формате JSON для исключения повторных отправок. При повторе
     * обработчик пропускает адресатов с сохранённым подтверждением.
     *
     * @param deliveredRaw журнал подтверждений в формате JSON для исключения повторных отправок
     */
    void setDeliveredRaw(String deliveredRaw);

    /**
     * Указывает, когда обработчик перевёл событие в карантин. Значение {@code null} оставляет событие в
     * обычной очереди, в том числе после обновления плагина.
     *
     * @return время помещения в карантин или {@code null} для обычной очереди
     */
    Date getQuarantinedAt();
    /**
     * Задаёт время помещения в карантин или {@code null} для обычной очереди. Пока поле заполнено,
     * автоматическая обработка записи приостановлена.
     *
     * @param value время помещения в карантин или {@code null} для обычной очереди
     */
    void setQuarantinedAt(Date value);

    /**
     * Фиксирует запрос администратора на повтор. Пока запрос не завершён, планировщик может восстановить
     * его после перезапуска узла.
     *
     * @return время принятия ручного запроса или {@code null}, если запрос не ожидает обработки
     */
    @Indexed
    Date getRetryRequestedAt();
    /**
     * Задаёт время запроса повтора или {@code null} после завершения заявки.
     *
     * @param value время запроса повтора или {@code null} после завершения заявки
     */
    void setRetryRequestedAt(Date value);

    /**
     * Возвращает число попыток, включая первую.
     *
     * @return число попыток, включая первую
     */
    int getAttempts();
    /**
     * Задаёт число попыток, включая первую.
     *
     * @param attempts число попыток, включая первую
     */
    void setAttempts(int attempts);
}
