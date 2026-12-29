package ru.my.impl;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.comments.Comment;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.project.type.ProjectTypeKey;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.servicedesk.api.comment.ServiceDeskCommentService;
import com.atlassian.servicedesk.api.portal.PortalService;
import org.osgi.framework.FrameworkUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.function.Function;

/** Необязательные сервисы JSM. Отсутствие приложения не мешает загрузке плагина в Jira Software. */
@javax.inject.Named
public class JsmAccess {
    private static final Logger log = LoggerFactory.getLogger(JsmAccess.class);
    private static final ProjectTypeKey SERVICE_DESK = new ProjectTypeKey("service_desk");

    static boolean isServiceDesk(Issue issue) {
        Project project = issue.getProjectObject();
        return project != null && isServiceDeskProject(project);
    }

    private static boolean isServiceDeskProject(Project project) {
        return SERVICE_DESK.equals(project.getProjectTypeKey());
    }

    /** Проверяем видимость от имени получателя, включая актуальный тип комментария. */
    public boolean canRead(ApplicationUser user, Comment comment, boolean internal) {
        try {
            return Api.canRead(user, comment, internal);
        } catch (RuntimeException | LinkageError e) {
            log.debug("JSM не подтвердил доступ к комментарию {}: {}", comment.getId(), e.getClass().getSimpleName());
            throw new IllegalStateException("Не удалось проверить доступ JSM", e);
        }
    }

    public String portalUrl(ApplicationUser user, Issue issue, String jiraUrl) {
        int path = jiraUrl == null ? -1 : jiraUrl.lastIndexOf("/browse/");
        if (path < 0) return jiraUrl;
        String prefix = portalPrefix(user, issue.getProjectObject(), jiraUrl.substring(0, path));
        return prefix == null ? jiraUrl : prefix + issue.getKey();
    }

    /** Адрес портала зависит от проекта и доступности JSM для получателя. */
    public String portalPrefix(ApplicationUser user, Project project, String baseUrl) {
        if (project == null || !isServiceDeskProject(project)) return null;
        try {
            int id = Api.portalId(user, project);
            if (id > 0) return baseUrl + "/servicedesk/customer/portal/" + id + "/";
        } catch (RuntimeException | LinkageError e) {
            log.debug("Портал проекта {} недоступен: {}", project.getKey(), e.getClass().getSimpleName());
        }
        return null;
    }

    /** Типы из необязательных пакетов связываются только при обращении к JSM. */
    private static final class Api {
        private static boolean canRead(ApplicationUser user, Comment comment, boolean internal) {
            return withService(ServiceDeskCommentService.class, service -> {
                try {
                    var visible = service.getServiceDeskCommentById(user, comment.getId());
                    return visible.isPublic() != internal;
                } catch (com.atlassian.servicedesk.api.ForbiddenException
                         | com.atlassian.servicedesk.api.AuthorizationException
                         | com.atlassian.servicedesk.api.NoSuchEntityException denied) {
                    return false;
                }
            });
        }

        private static int portalId(ApplicationUser user, Project project) {
            return withService(PortalService.class, service ->
                    service.getPortalForProject(user, project).getId());
        }

        private static <T, R> R withService(Class<T> type, Function<T, R> call) {
            var bundle = FrameworkUtil.getBundle(JsmAccess.class);
            if (bundle == null) throw new IllegalStateException("Нет OSGi-контекста");
            var context = bundle.getBundleContext();
            var ref = context.getServiceReference(type);
            if (ref == null) throw new IllegalStateException("Сервис JSM недоступен");
            T service = context.getService(ref);
            if (service == null) throw new IllegalStateException("Сервис JSM отключён");
            try {
                return call.apply(service);
            } finally {
                context.ungetService(ref);
            }
        }
    }
}
