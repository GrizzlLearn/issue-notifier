package ru.my.api;

import com.atlassian.jira.user.ApplicationUser;
import ru.my.model.NotificationChannel;

import java.util.Map;

/**
 * Доставляет готовое сообщение по одному каналу. Разметку и экранирование значений выполняет {@link
 * MessageFormatter} до вызова отправщика.
 */
public interface NotificationSender {

    /**
     * Отправляет сообщение пользователю.
     * В случае ошибки бросает unchecked-исключение — его перехватывает
     * {@link ru.my.impl.NotificationServiceImpl}, чтобы сбой одного канала
     * не блокировал доставку по остальным. «Некуда доставить» (нет email,
     * не задан chat_id, пользователя нет в мессенджере) — тоже ошибка: иначе
     * вызывающий считает получателя уведомлённым, хотя не ушло ничего.
     *
     * @param recipient получатель
     * @param message   готовый текст сообщения (уже отформатированный под канал)
     */
    void send(ApplicationUser recipient, String message);

    /**
     * Отправляет сообщение с темой письма. Каналы без отдельного поля для темы передают только тело
     * сообщения.
     *
     * @param recipient фактический получатель сообщения
     * @param subject тема письма; {@code null} или пусто — канал решает сам
     * @param message текст сообщения
     */
    default void send(ApplicationUser recipient, String subject, String message) {
        send(recipient, message);
    }

    /**
     * Проверочная отправка с админ-страницы: значения настроек канала берутся из
     * {@code settings} (несохранённая форма), а чего там нет — из сохранённых настроек.
     * Ничего не сохраняет. Бросает unchecked-исключение с текстом для администратора.
     *
     * @param recipient получатель — администратор, нажавший «Проверить»
     * @param message   текст проверочного сообщения
     * @param settings  значения полей канала с формы; пустые значения игнорируются
     */
    void sendTest(ApplicationUser recipient, String message, Map<String, String> settings);

    /**
     * Проверочная отправка по адресу без сохранения в профиле Jira.
     *
     * @param email адрес почты для Email и Mattermost либо числовой Chat ID для Telegram
     * @param message  текст проверочного сообщения
     * @param settings значения полей канала с формы
     */
    default void sendTestTo(String email, String message, Map<String, String> settings) {
        throw new UnsupportedOperationException(
                "Канал " + channel() + " умеет проверку только на пользователя Jira");
    }

    /**
     * Указывает канал доставки. По нему {@link ru.my.impl.NotificationServiceImpl} выбирает отправщика
     * для готового сообщения.
     *
     * @return канал, через который отправщик доставляет сообщение
     */
    NotificationChannel channel();
}
