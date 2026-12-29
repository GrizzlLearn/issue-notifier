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

/**
 * Изолирует обращения к Jira Service Management. В Jira Software без JSM плагин может загружаться и
 * обрабатывать обычные задачи.
 */
@javax.inject.Named
public class JsmAccess {
    private static final Logger log = LoggerFactory.getLogger(JsmAccess.class);
    private static final ProjectTypeKey SERVICE_DESK = new ProjectTypeKey("service_desk");

    /**
     * Проверяет тип проекта задачи перед вызовом служб JSM.
     *
     * @param issue задача Jira, к которой относится событие
     * @return {@code true}, если задача относится к проекту обслуживания
     */
    static boolean isServiceDesk(Issue issue) {
        Project project = issue.getProjectObject();
        return project != null && isServiceDeskProject(project);
    }

    /**
     * Определяет доступность правил JSM по типу проекта Jira.
     *
     * @param project проект, для которого проверяются настройки
     * @return {@code true}, если это проект обслуживания
     */
    private static boolean isServiceDeskProject(Project project) {
        return SERVICE_DESK.equals(project.getProjectTypeKey());
    }

    /**
     * Проверяет доступ от имени получателя. Использует текущий тип комментария, поскольку до отправки
     * его могли сделать внутренним.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @param comment комментарий события для проверки доступа
     * @param internal ожидаемый признак внутренней заметки Service Desk
     * @return {@code true}, если получателю виден комментарий указанного типа
     */
    public boolean canRead(ApplicationUser user, Comment comment, boolean internal) {
        try {
            return Api.canRead(user, comment, internal);
        } catch (RuntimeException | LinkageError e) {
            log.debug("JSM не подтвердил доступ к комментарию {}: {}", comment.getId(), e.getClass().getSimpleName());
            throw new IllegalStateException("Не удалось проверить доступ JSM", e);
        }
    }

    /**
     * Строит ссылку на заявку с учётом доступа конкретного получателя. Если портал определить нельзя,
     * сохраняет ссылку Jira.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @param issue задача Jira, к которой относится событие
     * @param jiraUrl исходная ссылка на задачу Jira
     * @return ссылка на портал либо исходный адрес задачи
     */
    public String portalUrl(ApplicationUser user, Issue issue, String jiraUrl) {
        int path = jiraUrl == null ? -1 : jiraUrl.lastIndexOf("/browse/");
        if (path < 0) return jiraUrl;
        String prefix = portalPrefix(user, issue.getProjectObject(), jiraUrl.substring(0, path));
        return prefix == null ? jiraUrl : prefix + issue.getKey();
    }

    /**
     * Определяет адрес портала для проекта задачи. Ссылку можно предложить только получателю, которому
     * доступен этот портал.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @param project проект, для которого проверяются настройки
     * @param baseUrl базовый адрес Jira без пути к задаче
     * @return начало адреса заявки на портале или {@code null}, если портал недоступен
     */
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

    /**
     * Откладываем загрузку типов JSM до обращения к приложению. Иначе отсутствие необязательных пакетов
     * помешает запуску плагина.
     */
    private static final class Api {
        /**
         * Сопоставляет видимость, которую JSM вернул для получателя, с ожидаемым типом комментария.
         *
         * @param user пользователь Jira, для которого выполняется проверка
         * @param comment комментарий события для проверки доступа
         * @param internal ожидаемый признак внутренней заметки Service Desk
         * @return {@code true}, если адресату доступен комментарий указанного типа
         */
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

        /**
         * Запрашивает портал от имени адресата, чтобы учесть его доступ к проекту.
         *
         * @param user пользователь Jira, для которого выполняется проверка
         * @param project проект, для которого проверяются настройки
         * @return номер портала в JSM
         */
        private static int portalId(ApplicationUser user, Project project) {
            return withService(PortalService.class, service ->
                    service.getPortalForProject(user, project).getId());
        }

        /**
         * Получает необязательную службу JSM на время операции. Освобождает ссылку OSGi и при
         * исключении из вызова.
         *
         * @param <T> тип запрашиваемого сервиса JSM
         * @param <R> тип результата вызова сервиса
         * @param type интерфейс сервиса JSM в реестре OSGi
         * @param call операция, которую нужно выполнить до освобождения сервиса
         * @return результат операции с полученной службой
         */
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
