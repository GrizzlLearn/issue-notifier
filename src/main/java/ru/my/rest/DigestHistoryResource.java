package ru.my.rest;

import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.impl.DigestJournal;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.time.Instant;

/** История расписания без текста задач и персональных данных получателей. */
@Named
@Path("/admin/digest-history")
@Produces(MediaType.APPLICATION_JSON)
public class DigestHistoryResource {
    private final JiraAuthenticationContext auth;
    private final GlobalPermissionManager permissions;
    private final DigestJournal journal;

    @Inject
    public DigestHistoryResource(@ComponentImport JiraAuthenticationContext auth,
                                 @ComponentImport GlobalPermissionManager permissions, DigestJournal journal) {
        this.auth = auth;
        this.permissions = permissions;
        this.journal = journal;
    }

    @GET
    @Path("/{ruleId}")
    public Response history(@PathParam("ruleId") String ruleId) {
        var user = auth.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!permissions.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        return Response.ok(journal.history(ruleId, Instant.now())).header("Cache-Control", "no-store").build();
    }
}
