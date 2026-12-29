package ru.my.model;

import com.atlassian.jira.user.ApplicationUser;
import java.util.List;

/**
 * Передаёт сведения о частичном сбое между шагами рассылки. Список адресатов помогает сохранить
 * приоритет действий, даже если одна из отправок завершилась ошибкой.
 */
public class NotificationDeliveryException extends IllegalStateException {
    private final List<ApplicationUser> notifiedRecipients;

    private final List<ApplicationUser> reservedRecipients;

    /**
     * Объединяет ошибки отправки с результатами уже обработанных адресатов. Следующий шаг может
     * исключить их, сохранив приоритет уведомлений.
     *
     * @param failures ошибки, накопленные на предыдущих шагах обработки
     * @param notifiedRecipients адресаты, для которых подтверждена хотя бы одна отправка
     */
    public NotificationDeliveryException(List<Exception> failures, List<ApplicationUser> notifiedRecipients) {
        this(failures, notifiedRecipients, notifiedRecipients);
    }

    /**
     * Объединяет ошибки отправки с результатами уже обработанных адресатов. Следующий шаг может
     * исключить их, сохранив приоритет уведомлений.
     *
     * @param failures ошибки, накопленные на предыдущих шагах обработки
     * @param notifiedRecipients адресаты, для которых подтверждена хотя бы одна отправка
     * @param reservedRecipients адресаты, исключённые из последующих действий этого события
     */
    public NotificationDeliveryException(List<Exception> failures, List<ApplicationUser> notifiedRecipients,
                                         List<ApplicationUser> reservedRecipients) {
        super("Не все уведомления события отправлены");
        this.notifiedRecipients = List.copyOf(notifiedRecipients);
        this.reservedRecipients = List.copyOf(reservedRecipients);
        failures.forEach(this::addSuppressed);
    }

    /**
     * Учитывает и тех, кому приоритетное сообщение пока не доставлено. Иначе до повтора они получат ещё
     * и уведомление о другом действии.
     *
     * @return адресаты, которым нельзя отправлять менее приоритетное уведомление
     */
    public List<ApplicationUser> getReservedRecipients() {
        return reservedRecipients;
    }

    /**
     * Возвращает тех, кому удалось доставить сообщение хотя бы по одному каналу. Для исключения менее
     * приоритетного действия нужен полный список {@link #getReservedRecipients()}, включая неудачные
     * попытки.
     *
     * @return получатели с успешной отправкой хотя бы по одному каналу
     */
    public List<ApplicationUser> getNotifiedRecipients() {
        return notifiedRecipients;
    }
}
