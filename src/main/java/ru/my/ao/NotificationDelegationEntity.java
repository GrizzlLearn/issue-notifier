package ru.my.ao;

import net.java.ao.Entity;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.Table;
import net.java.ao.schema.Unique;

import java.util.Date;

/**
 * Хранит список делегатов и общий срок делегирования. Уникальный ключ владельца не позволяет создать два
 * независимых списка для одного пользователя.
 */
@Table("NOTIF_DELEGATION")
public interface NotificationDelegationEntity extends Entity {

    /**
     * Указывает, чьи уведомления нужно перенаправить. По этому ключу сервис ищет делегатов до выбора
     * каналов доставки.
     *
     * @return ключ владельца делегирования
     */
    @Unique
    @NotNull
    @SuppressWarnings("unused") // Active Objects определяет свойство по сигнатуре метода.
    String getFromUserKey();
    /**
     * Задаёт ключ владельца делегирования.
     *
     * @param fromUserKey ключ владельца делегирования
     */
    @SuppressWarnings("unused") // Active Objects определяет свойство по сигнатуре метода.
    void setFromUserKey(String fromUserKey);

    /**
     * Хранит ключи делегатов через запятую. При отправке сервис находит пользователей по ключам и
     * проверяет, кто из них ещё активен.
     *
     * @return ключи делегатов через запятую
     */
    String getToUserKey();
    /**
     * Задаёт ключи замещающих пользователей через запятую.
     *
     * @param toUserKey ключи замещающих пользователей через запятую
     */
    void setToUserKey(String toUserKey);

    /**
     * Задаёт срок действия для всего списка. После этой даты сервис игнорирует запись. Значение {@code
     * null} разрешает делегирование без ограничения срока.
     *
     * @return дата окончания или {@code null} для бессрочного правила
     */
    Date getActiveUntil();
    /**
     * Задаёт срок делегирования или {@code null} для бессрочного правила. После этого срока сервис
     * перестаёт добавлять делегатов к получателям.
     *
     * @param activeUntil срок делегирования или {@code null} для бессрочного правила
     */
    void setActiveUntil(Date activeUntil);
}
