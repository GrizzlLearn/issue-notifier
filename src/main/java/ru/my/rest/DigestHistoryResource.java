package ru.my.rest;

import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.impl.DigestDiagnostics;
import ru.my.impl.DigestJournal;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.time.Instant;
import java.util.Map;
import java.util.function.Function;

/**
 * Предоставляет историю рассылок администраторам Jira. Для проверки конкретной задачи дополнительно
 * требуется право на её просмотр.
 */
@Named
@Path("/admin/digest-history")
@Produces(MediaType.APPLICATION_JSON)
public class DigestHistoryResource {
    private final JiraAuthenticationContext auth;
    private final GlobalPermissionManager permissions;
    private final DigestJournal journal;
    private final DigestDiagnostics diagnostics;
    private final ru.my.impl.TaskDigestJob job;

    /**
     * Подключает историю, предпросмотр и запуск сводок. Права администратора проверяются до обращения
     * к данным задач.
     *
     * @param auth контекст текущего пользователя Jira
     * @param permissions проверка прав пользователя Jira
     * @param journal журнал запусков и подтверждений сводок
     * @param diagnostics служба чтения истории и адресных повторов
     * @param job планировщик сводок и ручных отправок
     */
    @Inject
    public DigestHistoryResource(@ComponentImport JiraAuthenticationContext auth,
                                 @ComponentImport GlobalPermissionManager permissions, DigestJournal journal,
                                 DigestDiagnostics diagnostics, ru.my.impl.TaskDigestJob job) {
        this.job = job;
        this.auth = auth;
        this.permissions = permissions;
        this.journal = journal;
        this.diagnostics = diagnostics;
    }

    /**
     * Проверяет глобальное право до выполнения операции с историей. Передаёт действующего
     * администратора для проверки отдельных задач.
     *
     * @param action операция, разрешённая администратору
     * @return ответ операции либо HTTP 401 или 403
     */
    private Response admin(Function<ApplicationUser, Response> action) {
        var user = auth.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!permissions.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        return action.apply(user);
    }

    /**
     * Различает отсутствие доступной записи и успешную выборку без элементов.
     *
     * @param data данные успешного ответа REST
     * @return ответ с данными либо HTTP 404 при недоступности записи
     */
    private Response result(Object data) {
        return (data == null ? Response.status(404).entity(Map.of("error", "Запуск или задача недоступны."))
                : Response.ok(data)).header("Cache-Control", "no-store").build();
    }

    /**
     * Принимает черновик только для предпросмотра. Реальная отправка использует сохранённое правило,
     * поэтому через этот запрос нельзя разослать произвольный текст.
     */
    public static final class Draft {
        @com.fasterxml.jackson.annotation.JsonProperty public java.util.List<ProjectContextDto> contexts;
        @com.fasterxml.jackson.annotation.JsonProperty public String contextId;
        @com.fasterxml.jackson.annotation.JsonProperty public ru.my.model.DigestRule rule;
        @com.fasterxml.jackson.annotation.JsonProperty public String channelMap = "{}";
    }

    /**
     * Проверяет полномочия администратора до поиска задач. Запрос без нужных прав не должен запускать
     * выборку от имени планировщика.
     *
     * @param draft контексты, правило и карта каналов из несохранённой формы
     * @return результат предпросмотра либо ответ с причиной отказа
     */
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Path("/preview")
    public Response preview(Draft draft) {
        return admin(user -> {
            try {
                return result(job.preview(user, draft.contexts.stream().map(ProjectContextDto::toModel).toList(),
                        draft.contextId, draft.rule, draft.channelMap));
            } catch (IllegalArgumentException e) {
                return Response.status(400).entity(Map.of("error", e.getMessage() == null
                        ? "Проверьте параметры рассылки" : e.getMessage())).build();
            } catch (RuntimeException e) {
                return Response.status(400).entity(Map.of("error", "Не удалось подготовить предпросмотр")).build();
            }
        });
    }

    /**
     * Связывает подтверждение запуска с версией открытой формы. Если правило изменилось, администратору
     * нужно проверить его заново.
     *
     * @param id идентификатор сохранённого правила рассылки
     * @param personal включать ли личные сообщения в ручную отправку
     * @param channels отправлять ли сводку в каналы Mattermost
     * @param tag версия настроек из заголовка {@code If-Match}
     * @return HTTP 202 при регистрации запуска или HTTP 409 при конфликте версии или состояния
     */
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Path("/{ruleId}/launch")
    public Response launch(@PathParam("ruleId") String id, @QueryParam("personal") boolean personal,
                           @QueryParam("channels") boolean channels, @javax.ws.rs.HeaderParam("If-Match") String tag) {
        return admin(user -> {
            try {
                job.enqueue(id, personal, channels, javax.ws.rs.core.EntityTag.valueOf(tag).getValue());
                return Response.accepted().build();
            } catch (RuntimeException e) {
                return Response.status(409).entity(Map.of("error",
                        "Запуск недоступен. Проверьте историю, обновите настройки и повторите попытку.")).build();
            }
        });
    }

    /**
     * Возвращает последние запуски правила без списка доставок. Адресатов загружаем отдельно для
     * выбранного запуска.
     *
     * @param ruleId постоянный идентификатор правила рассылки
     * @return история за последние 30 дней при наличии прав администратора
     */
    @GET
    @Path("/{ruleId}")
    public Response history(@PathParam("ruleId") String ruleId) {
        return admin(user -> result(journal.history(ruleId, Instant.now())));
    }

    /**
     * Загружает подробности одного запуска. Пока администратор просматривает общий список, данные
     * адресатов не требуются.
     *
     * @param ruleId постоянный идентификатор правила рассылки
     * @param runId идентификатор запуска выбранного правила
     * @return сведения о доставленных частях и ошибках выбранного запуска
     */
    @GET
    @Path("/{ruleId}/{runId}/deliveries")
    public Response deliveries(@PathParam("ruleId") String ruleId, @PathParam("runId") int runId) {
        return admin(user -> result(diagnostics.deliveries(ruleId, runId)));
    }

    /**
     * Ищет задачу по текущему ключу и читает сохранённое решение. Изменения задачи после запуска не
     * должны влиять на объяснение прошлого результата.
     *
     * @param ruleId постоянный идентификатор правила рассылки
     * @param runId идентификатор запуска выбранного правила
     * @param key текущий ключ проверяемой задачи
     * @return сохранённые решения по задаче при наличии права на её просмотр
     */
    @GET
    @Path("/{ruleId}/{runId}/explain")
    public Response explain(@PathParam("ruleId") String ruleId, @PathParam("runId") int runId,
                            @QueryParam("issue") String key) {
        return admin(user -> result(diagnostics.explain(ruleId, runId, key, user)));
    }

    /**
     * Запускает повтор по идентификатору ошибки. Адрес и текст определяет сервер, поэтому клиент не
     * может подменить получателя.
     *
     * @param ruleId постоянный идентификатор правила рассылки
     * @param runId идентификатор запуска выбранного правила
     * @param failureId идентификатор записи о неудачной доставке
     * @return ответ о завершении повтора либо причина отказа
     */
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Path("/{ruleId}/{runId}/retry/{failureId}")
    public Response retry(@PathParam("ruleId") String ruleId, @PathParam("runId") int runId,
                          @PathParam("failureId") int failureId) {
        return admin(user -> {
            String error = diagnostics.retry(ruleId, runId, failureId, user);
            return error == null ? Response.noContent().build()
                    : Response.status(409).entity(Map.of("error", error)).build();
        });
    }
}
