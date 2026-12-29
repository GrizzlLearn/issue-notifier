package ru.my.rest;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.comments.Comment;
import com.atlassian.jira.issue.comments.CommentManager;
import com.atlassian.jira.issue.comments.CommentPermissionManager;
import com.atlassian.jira.issue.IssueManager;
import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import net.java.ao.Query;
import ru.my.ao.NotificationJobEntity;
import ru.my.model.QueuedIssueEvent;
import ru.my.model.DiffResult;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.PathParam;
import ru.my.impl.PersistentNotificationQueue;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * Возвращает доступные администратору записи очереди по страницам. Для просмотра данных события
 * дополнительно нужны права на задачу и комментарий.
 */
@Named
@Path("/admin/failed-notifications")
@Produces(MediaType.APPLICATION_JSON)
public class FailedNotificationsResource {
    private static final int PAGE_SIZE = 50;
    private final ActiveObjects ao;
    private final PersistentNotificationQueue queue;
    private final JiraAuthenticationContext auth;
    private final GlobalPermissionManager globals;
    private final IssueManager issues;
    private final PermissionManager permissions;
    private final ApplicationProperties properties;
    private final CommentManager comments;
    private final CommentPermissionManager commentPermissions;

    /**
     * Подключает просмотр очереди и ручную обработку заданий. Права на содержимое проверяются по
     * актуальным задачам и комментариям Jira.
     *
     * @param ao хранилище Active Objects текущей установки Jira
     * @param auth контекст текущего пользователя Jira
     * @param globals проверка глобальных прав Jira
     * @param issues служба загрузки задач Jira
     * @param permissions проверка прав пользователя Jira
     * @param properties хранилище признаков видимости комментариев JSM
     * @param comments служба чтения комментариев Jira
     * @param commentPermissions проверка доступа к комментариям с ограничением по группе или роли
     * @param queue очередь событий с сохранением подтверждений
     */
    @Inject
    public FailedNotificationsResource(@ComponentImport ActiveObjects ao,
                                      @ComponentImport JiraAuthenticationContext auth,
                                      @ComponentImport GlobalPermissionManager globals,
                                      @ComponentImport IssueManager issues,
                                      @ComponentImport PermissionManager permissions,
                                      @ComponentImport ApplicationProperties properties,
                                      @ComponentImport CommentManager comments,
                                      @ComponentImport CommentPermissionManager commentPermissions,
                                      PersistentNotificationQueue queue) {
        this.queue = queue;
        this.ao = ao;
        this.auth = auth;
        this.globals = globals;
        this.issues = issues;
        this.permissions = permissions;
        this.properties = properties;
        this.comments = comments;
        this.commentPermissions = commentPermissions;
    }

    /**
     * Запрашивает страницу заданий с неудачными попытками. Для полной очереди предусмотрен отдельный
     * маршрут.
     *
     * @param beforeId исключающая верхняя граница идентификаторов или {@code null} для первой
     *     страницы
     * @return доступные записи с ошибками и граница продолжения либо ошибка запроса
     */
    @GET
    public Response get(@QueryParam("beforeId") String beforeId) {
        return list(beforeId, false);
    }

    /**
     * Включает в выдачу свежие задания, отложенные повторы и карантин. Ограничения видимости
     * действуют для каждой записи.
     *
     * @param beforeId исключающая верхняя граница идентификаторов или {@code null} для первой
     *     страницы
     * @return страница всей очереди с границей продолжения или ошибка запроса
     */
    @GET
    @Path("/queue")
    public Response queuePage(@QueryParam("beforeId") String beforeId) {
        return list(beforeId, true);
    }

    /**
     * Проверяет права после отбора очередной порции записей. Даже у пустой страницы может остаться
     * граница продолжения.
     *
     * @param beforeId исключающая верхняя граница идентификаторов или {@code null} для первой
     *     страницы
     * @param allJobs включать ли задания, у которых ещё не было ошибок
     * @return доступные записи и идентификатор следующей страницы либо ошибка запроса
     */
    private Response list(String beforeId, boolean allJobs) {
        ApplicationUser user = auth.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!globals.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        Integer cursor = null;
        if (beforeId != null) {
            try {
                cursor = Integer.valueOf(beforeId);
                if (cursor <= 0) throw new NumberFormatException();
            } catch (NumberFormatException e) {
                return UserSettingsResource.badRequest("beforeId должен быть положительным целым числом");
            }
        }
        Query query = Query.select();
        if (allJobs) {
            if (cursor != null) query.where("ID < ?", cursor);
        } else {
            if (cursor == null) query.where("ATTEMPTS > ?", 0);
            else query.where("ATTEMPTS > ? AND ID < ?", 0, cursor);
        }
        query.order("ID DESC").limit(PAGE_SIZE + 1);
        NotificationJobEntity[] rows = ao.find(NotificationJobEntity.class, query);
        List<FailedNotificationDto> items = new ArrayList<>();
        int scanned = Math.min(rows.length, PAGE_SIZE);
        for (int i = 0; i < scanned; i++) {
            FailedNotificationDto item = describe(rows[i], user);
            if (item != null) items.add(item);
        }
        Integer next = rows.length > PAGE_SIZE ? rows[PAGE_SIZE - 1].getID() : null;
        return Response.ok(new FailedNotificationDto.Page(items, next)).build();
    }

    /**
     * Регистрирует ручную попытку под блокировкой задания. Результат HTTP описывает приём заявки, а
     * доставка выполняется отдельно.
     *
     * @param id положительный номер задания очереди
     * @return HTTP 202 при приёме, HTTP 409 при занятости либо ошибка доступа или ввода
     */
    @POST
    @Path("/{id}/retry")
    public Response retry(@PathParam("id") int id) {
        ApplicationUser user = auth.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!globals.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        if (id <= 0) return UserSettingsResource.badRequest("id должен быть положительным целым числом");
        // Скрываем недоступное событие так же, как отсутствующее. По ответу нельзя установить,
        // существует ли закрытый комментарий.
        java.util.function.Predicate<NotificationJobEntity> visible = row -> {
            FailedNotificationDto item = describe(row, user);
            return item != null && item.issueId != null;
        };
        var result = queue.retryNow(id, visible);
        if (result == PersistentNotificationQueue.RetryResult.NOT_FOUND) {
            return Response.status(404).entity(java.util.Map.of("error", "Задание уже обработано или недоступно. Обновите список.")).build();
        }
        if (result == PersistentNotificationQueue.RetryResult.BUSY) {
            return Response.status(409).entity(java.util.Map.of("error", "Очередь занята обработкой. Обновите список и попробуйте снова.")).build();
        }
        return Response.status(202).build();
    }

    /**
     * Удаляет только запись карантина после повторной проверки доступа. Дальнейшая доставка по этой
     * записи станет невозможной.
     *
     * @param id положительный номер задания очереди
     * @return HTTP 204 при удалении, HTTP 409 при занятости либо ошибка доступа или ввода
     */
    @POST
    @Path("/{id}/discard")
    public Response discard(@PathParam("id") int id) {
        ApplicationUser user = auth.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!globals.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        if (id <= 0) return UserSettingsResource.badRequest("Некорректный id");
        var result = queue.discard(id, row -> describe(row, user) != null);
        if (result == PersistentNotificationQueue.RetryResult.NOT_FOUND) return Response.status(404).build();
        if (result == PersistentNotificationQueue.RetryResult.BUSY) return Response.status(409).entity(java.util.Map.of("error", "Очередь занята обработкой")).build();
        return Response.noContent().build();
    }

    /**
     * Сверяет событие с доступной пользователю задачей и текущим комментарием. Скрывает недоступные
     * сведения.
     *
     * @param row запись очереди на момент проверки
     * @param user пользователь Jira, для которого выполняется проверка
     * @return представление задания или {@code null}, если запись нужно скрыть
     */
    private FailedNotificationDto describe(NotificationJobEntity row, ApplicationUser user) {
        QueuedIssueEvent event;
        try {
            event = QueuedIssueEvent.decode(row.getPayload());
            if (event.issueId() == null) throw new IllegalArgumentException();
        } catch (RuntimeException malformed) {
            FailedNotificationDto item = basic(row);
            item.event = "Некорректное событие";
            item.context = "Метаданные события недоступны";
            item.error = "Не удалось прочитать сохранённое событие";
            return item;
        }
        Issue issue = issues.getIssueObject(event.issueId());
        if (issue == null || !permissions.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, user)) return null;
        String preview = null;
        if (event.hasComment() && event.commentId() != null) {
            Comment comment = comments.getCommentById(event.commentId());
            if (comment == null || !commentPermissions.hasBrowsePermission(user, comment)) return null;
            preview = commentPreview(comment.getBody());
        }
        FailedNotificationDto item = basic(row);
        item.retryableQuarantine = PersistentNotificationQueue.retryableQuarantine(row);
        item.commentPreview = preview;
        item.issueId = issue.getId();
        item.issueKey = issue.getKey();
        item.issueUrl = properties.getBaseUrl(UrlMode.CANONICAL) + "/browse/" + issue.getKey();
        item.event = event.hasComment() ? "Комментарий" : "Изменение задачи";
        List<String> details = new ArrayList<>();
        if (event.hasComment()) details.add("Комментарий №" + event.commentId());
        for (DiffResult.FieldChange change : event.diff().getChanges()) {
            if ("assignee".equalsIgnoreCase(change.fieldName())) details.add("Изменение исполнителя");
            else if ("status".equalsIgnoreCase(change.fieldName())) details.add("Изменение статуса");
            else details.add("Поле: " + change.fieldName());
        }
        item.context = String.join("; ", details);
        if (item.attempts > 0) item.error = row.getLastError() == null ? "Подробности появятся после следующей попытки" : row.getLastError();
        return item;
    }

    /**
     * Сокращает текст по кодовым точкам Unicode и оставляет место для многоточия.
     *
     * @param body текущий текст комментария из Jira
     * @return до 300 символов либо {@code null} для пустого комментария
     */
    private static String commentPreview(String body) {
        if (body == null || body.isBlank()) return null;
        final int limit = 300;
        if (body.codePointCount(0, body.length()) <= limit) return body;
        return body.substring(0, body.offsetByCodePoints(0, limit - 1)) + "…";
    }

    /**
     * Читает состояние очереди независимо от возможности разобрать исходное событие.
     *
     * @param row запись очереди на момент проверки
     * @return служебные сведения о задании без данных задачи
     */
    private static FailedNotificationDto basic(NotificationJobEntity row) {
        FailedNotificationDto item = new FailedNotificationDto();
        item.id = row.getID();
        item.retryPending = row.getRetryRequestedAt() != null;
        item.quarantinedAt = millis(row.getQuarantinedAt());
        item.attempts = row.getAttempts();
        item.lastFailedAt = millis(row.getLastFailedAt());
        item.nextAttemptAt = row.getQuarantinedAt() == null ? millis(row.getAvailableAt()) : null;
        return item;
    }

    /**
     * Преобразует дату для клиента, сохраняя различие между неизвестным временем и началом эпохи.
     *
     * @param value дата события или {@code null}, если она неизвестна
     * @return миллисекунды с начала эпохи Unix или {@code null} для отсутствующей даты
     */
    private static Long millis(Date value) {
        return value == null ? null : value.getTime();
    }
}
