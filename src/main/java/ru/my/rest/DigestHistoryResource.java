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

/** История рассылок доступна администраторам Jira. Проверка задачи требует права на её просмотр. */
@Named
@Path("/admin/digest-history")
@Produces(MediaType.APPLICATION_JSON)
public class DigestHistoryResource {
    private final JiraAuthenticationContext auth;
    private final GlobalPermissionManager permissions;
    private final DigestJournal journal;
    private final DigestDiagnostics diagnostics;
    private final ru.my.impl.TaskDigestJob job;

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

    private Response admin(Function<ApplicationUser, Response> action) {
        var user = auth.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!permissions.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        return action.apply(user);
    }

    private Response result(Object data) {
        return (data == null ? Response.status(404).entity(Map.of("error", "Запуск или задача недоступны."))
                : Response.ok(data)).header("Cache-Control", "no-store").build();
    }

    /** Черновик используется только при просмотре. Ручная отправка не принимает произвольный текст. */
    public static final class Draft {
        @com.fasterxml.jackson.annotation.JsonProperty public java.util.List<ProjectContextDto> contexts;
        @com.fasterxml.jackson.annotation.JsonProperty public String contextId;
        @com.fasterxml.jackson.annotation.JsonProperty public ru.my.model.DigestRule rule;
        @com.fasterxml.jackson.annotation.JsonProperty public String channelMap = "{}";
    }

    /** Проверяет доступ администратора до поиска задач в Jira. */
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

    /** Подтверждение относится к версии контекстов, загруженной администратором. */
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

    /** Возвращает последние запуски правила без подробностей доставки. */
    @GET
    @Path("/{ruleId}")
    public Response history(@PathParam("ruleId") String ruleId) {
        return admin(user -> result(journal.history(ruleId, Instant.now())));
    }

    /** Загружает адресатов только при открытии конкретного запуска. */
    @GET
    @Path("/{ruleId}/{runId}/deliveries")
    public Response deliveries(@PathParam("ruleId") String ruleId, @PathParam("runId") int runId) {
        return admin(user -> result(diagnostics.deliveries(ruleId, runId)));
    }

    /** Возвращает сохранённые результаты проверки по текущему ключу задачи. */
    @GET
    @Path("/{ruleId}/{runId}/explain")
    public Response explain(@PathParam("ruleId") String ruleId, @PathParam("runId") int runId,
                            @QueryParam("issue") String key) {
        return admin(user -> result(diagnostics.explain(ruleId, runId, key, user)));
    }

    /** В запросе нет произвольных адресов доставки и текста сообщения. */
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
