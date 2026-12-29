package ru.my.api;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.user.ApplicationUser;
import ru.my.model.CommentScope;
import ru.my.model.DeliveryProgress;
import ru.my.model.DiffResult;
import ru.my.model.NotificationAction;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Рассылает уведомления о действиях и об изменениях полей. Для одного события вызывающий код передаёт
 * между шагами получателей и подтверждения доставки, чтобы избежать повторных сообщений.
 */
public interface NotificationService {

    /**
     * Обрабатывает изменение задачи: находит наблюдателей, применяет фильтры
     * и делегирование, отправляет уведомления по выбранным каналам.
     * <p>
     * Если {@code diff} пуст — выходит досрочно без обращения к БД.
     *
     * @param issue  изменённая задача
     * @param author пользователь, инициировавший изменение; может быть null
     * @param diff   распарсенный набор изменений
     */
    default void processEvent(Issue issue, ApplicationUser author, DiffResult diff) {
        processEvent(issue, author, diff, List.of());
    }

    /**
     * Пропускает получателей, которым уже отправили сообщение о действии. Это правило действует и при
     * повторной обработке того же события.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param diff изменения полей на момент события
     * @param exclude получатели, которых нужно пропустить
     */
    default void processEvent(Issue issue, ApplicationUser author, DiffResult diff,
                              Collection<ApplicationUser> exclude) {
        processEvent(issue, author, diff, exclude, new DeliveryProgress());
    }

    /**
     * Рассылает изменения полей с учётом подтверждений из очереди. Передавайте один экземпляр {@code
     * progress} всем шагам обработки события.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param diff изменения полей на момент события
     * @param exclude адресаты более приоритетного уведомления в этом событии
     * @param progress подтверждения и ограничения текущей попытки доставки
     */
    void processEvent(Issue issue, ApplicationUser author, DiffResult diff,
                      Collection<ApplicationUser> exclude, DeliveryProgress progress);

    /**
     * Рассылает сообщение о действии по правилам проекта. Для упоминаний нужен явный список адресатов.
     * Если он пуст, рассылка прекращается. Для остальных действий сервис может взять получателей из
     * контекста. Личный фильтр проектов ограничивает только уведомления об изменениях полей.
     *
     * @param issue задача, в которой произошло действие
     * @param author инициатор действия или {@code null}, если он неизвестен
     * @param action действие, для которого сервис выбирает правила и шаблон
     * @param recipients явные адресаты либо пустой список или {@code null} при их отсутствии
     * @param placeholders значения для подстановки по именам без фигурных скобок
     * @return список получателей, для которых сервис учёл успешную доставку
     */
    default List<ApplicationUser> processAction(Issue issue, ApplicationUser author, NotificationAction action,
                                                List<ApplicationUser> recipients, Map<String, String> placeholders) {
        return processAction(issue, author, action, recipients, placeholders, List.of());
    }

    /**
     * Исключает получателей предыдущего уведомления. Например, если исполнитель уже получил упоминание,
     * второе сообщение о новом комментарии ему не требуется.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param action действие, для которого формируется уведомление
     * @param recipients исходные получатели до делегирования
     * @param placeholders значения для подстановки по именам параметров без фигурных скобок
     * @param exclude получатели, которых нужно пропустить
     * @return адресаты успешных отправок или пустой список, если отправок не было
     */
    default List<ApplicationUser> processAction(Issue issue, ApplicationUser author, NotificationAction action,
                                                List<ApplicationUser> recipients, Map<String, String> placeholders,
                                                Collection<ApplicationUser> exclude) {
        return processAction(issue, author, action, recipients, placeholders, exclude, CommentScope.NONE);
    }

    /**
     * Проверяет доступ каждого адресата к комментарию. Для внутренней заметки Service Desk сервис
     * отключает делегирование, поскольку у коллеги может не быть прав агента.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param action действие, для которого формируется уведомление
     * @param recipients исходные получатели до делегирования
     * @param placeholders значения для подстановки по именам параметров без фигурных скобок
     * @param exclude адресаты более приоритетного уведомления в этом событии
     * @param scope ограничения комментария; {@link CommentScope#NONE} — событие не про комментарий
     * @return адресаты успешных отправок или пустой список, если отправок не было
     */
    default List<ApplicationUser> processAction(Issue issue, ApplicationUser author, NotificationAction action,
                                                List<ApplicationUser> recipients, Map<String, String> placeholders,
                                                Collection<ApplicationUser> exclude, CommentScope scope) {
        return processAction(issue, author, action, recipients, placeholders, exclude, scope, new DeliveryProgress());
    }

    /**
     * Учитывает подтверждения по каждому каналу и адресату. При частичном сбое повторная попытка
     * пропускает уже выполненные отправки.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param action действие, для которого формируется уведомление
     * @param recipients исходные получатели до делегирования
     * @param placeholders значения для подстановки по именам параметров без фигурных скобок
     * @param exclude адресаты более приоритетного уведомления в этом событии
     * @param scope ограничения комментария на момент события
     * @param progress подтверждения и ограничения текущей попытки доставки
     * @return адресаты успешных отправок или пустой список, если отправок не было
     */
    List<ApplicationUser> processAction(Issue issue, ApplicationUser author, NotificationAction action,
                                        List<ApplicationUser> recipients, Map<String, String> placeholders,
                                        Collection<ApplicationUser> exclude, CommentScope scope, DeliveryProgress progress);
}
