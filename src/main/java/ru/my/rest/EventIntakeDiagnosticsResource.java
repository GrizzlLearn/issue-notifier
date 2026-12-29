package ru.my.rest;

import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.impl.EventIntakeDiagnostics;
import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;

/**
 * Показывает администратору результаты приёма событий на текущем узле Jira. Эти счётчики помогают
 * обнаружить ошибки до записи в очередь, когда в списке заданий ещё нечего искать.
 */
@Named
@Path("/admin/intake-diagnostics")
@Produces(MediaType.APPLICATION_JSON)
public class EventIntakeDiagnosticsResource {
    private final JiraAuthenticationContext auth;
    private final GlobalPermissionManager globals;
    private final EventIntakeDiagnostics diagnostics;

    /**
     * Предоставляет администратору доступ к локальным показателям приёма событий без чтения очереди.
     *
     * @param auth контекст текущего пользователя Jira
     * @param globals проверка глобальных прав Jira
     * @param diagnostics источник диагностических данных
     */
    @Inject
    public EventIntakeDiagnosticsResource(@ComponentImport JiraAuthenticationContext auth,
                                          @ComponentImport GlobalPermissionManager globals,
                                          EventIntakeDiagnostics diagnostics) {
        this.auth = auth;
        this.globals = globals;
        this.diagnostics = diagnostics;
    }

    /**
     * Проверяет права и читает локальные данные без запроса к очереди. Сбой хранилища не должен
     * закрыть доступ к счётчику приёма.
     *
     * @return снимок текущего узла либо ошибка доступа
     */
    @GET
    public Response get() {
        ApplicationUser user = auth.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!globals.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        return Response.ok(diagnostics.snapshot()).build();
    }
}
