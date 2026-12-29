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

    @Inject
    public DigestHistoryResource(@ComponentImport JiraAuthenticationContext auth,
                                 @ComponentImport GlobalPermissionManager permissions, DigestJournal journal,
                                 DigestDiagnostics diagnostics) {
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
