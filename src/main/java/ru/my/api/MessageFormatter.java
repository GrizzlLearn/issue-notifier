package ru.my.api;

import com.atlassian.jira.issue.Issue;
import ru.my.model.DiffResult;
import ru.my.model.NotificationChannel;

/**
 * Преобразует {@link DiffResult} в сообщение для одного канала. Отправщик получает готовый текст с
 * разметкой, которую понимает этот канал.
 */
public interface MessageFormatter {

    /**
     * Формирует текст уведомления.
     *
     * @param issue задача, в которой произошли изменения
     * @param diff  список изменённых полей
     * @return готовая строка для отправки через соответствующий {@link NotificationSender}
     */
    String format(Issue issue, DiffResult diff);

    /**
     * Указывает канал форматирования. По нему {@link ru.my.impl.NotificationServiceImpl} подбирает
     * форматирование для выбранного способа доставки.
     *
     * @return канал, для которого подготовлена разметка
     */
    NotificationChannel channel();
}
