package ru.my.model;

import com.atlassian.jira.user.ApplicationUser;
import java.util.List;

/** Ошибка части доставок с получателями, которым уже ушло приоритетное сообщение. */
public class NotificationDeliveryException extends IllegalStateException {
    private final List<ApplicationUser> notifiedRecipients;

    private final List<ApplicationUser> reservedRecipients;

    public NotificationDeliveryException(List<Exception> failures, List<ApplicationUser> notifiedRecipients) {
        this(failures, notifiedRecipients, notifiedRecipients);
    }

    public NotificationDeliveryException(List<Exception> failures, List<ApplicationUser> notifiedRecipients,
                                         List<ApplicationUser> reservedRecipients) {
        super("Не все уведомления события отправлены");
        this.notifiedRecipients = List.copyOf(notifiedRecipients);
        this.reservedRecipients = List.copyOf(reservedRecipients);
        failures.forEach(this::addSuppressed);
    }

    /** Включает адресатов с неудачной попыткой, чтобы исключить дублирующее действие. */
    public List<ApplicationUser> getReservedRecipients() {
        return reservedRecipients;
    }

    public List<ApplicationUser> getNotifiedRecipients() {
        return notifiedRecipients;
    }
}
