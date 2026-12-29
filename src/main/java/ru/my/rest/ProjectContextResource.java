package ru.my.rest;

import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.api.AdminSettingsService;
import ru.my.model.NotificationAction;
import ru.my.model.DigestRule;
import ru.my.model.ProjectContext;
import ru.my.model.ActionTemplates;
import ru.my.model.ProjectContexts;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.HeaderParam;
import javax.ws.rs.core.EntityTag;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Контексты проектов для админ-страницы: {@code GET} и {@code PUT}
 * {@code /rest/issue-notifier/1/admin/contexts}.
 * <p>
 * Список правится целиком одним PUT, без отдельных POST и DELETE на контекст:
 * все контексты лежат в одном ключе настроек, поэтому запись списка и так
 * атомарна, а клиенту не приходится собирать идентификаторы самому.
 * GET возвращает ETag; PUT требует его в If-Match и отклоняет устаревший список.
 * Встроенный контекст «Остальные проекты» удалить нельзя — если его нет в теле
 * запроса, он сохраняется с прежними настройками.
 */
@Named
@Path("/admin/contexts")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class ProjectContextResource {

    private static final Logger log = LoggerFactory.getLogger(ProjectContextResource.class);

    public static final int MAX_NAME = 100;

    public static final int MAX_CONTEXTS = 50;

    private final JiraAuthenticationContext authContext;
    private final GlobalPermissionManager globalPermissionManager;
    private final AdminSettingsService adminSettingsService;

    /**
     * Подключает форму контекстов к общим настройкам. Для чтения и записи проверяет права
     * администратора.
     *
     * @param authContext контекст текущего пользователя Jira
     * @param globalPermissionManager проверка глобальных прав Jira
     * @param adminSettingsService общие настройки плагина и каналов доставки
     */
    @Inject
    public ProjectContextResource(
            @ComponentImport JiraAuthenticationContext authContext,
            @ComponentImport GlobalPermissionManager globalPermissionManager,
            AdminSettingsService adminSettingsService) {
        this.authContext = authContext;
        this.globalPermissionManager = globalPermissionManager;
        this.adminSettingsService = adminSettingsService;
    }

    /**
     * Загружает контексты вместе с версией. При следующем сохранении клиент должен вернуть эту версию
     * в заголовке запроса.
     *
     * @return список с ETag или ошибка доступа
     */
    @GET
    public Response get() {
        Response denied = requireAdmin();
        if (denied != null) return denied;

        log.debug("Запрошены контексты проектов");
        List<ProjectContextDto> body = new ArrayList<>();
        Map<String, String> snapshot = adminSettingsService.snapshot();
        String raw = snapshot.getOrDefault(ProjectContexts.KEY, "");
        Map<String, String> previous = previousTemplates(snapshot);
        for (ProjectContext context : ProjectContexts.parse(raw)) {
            ProjectContextDto dto = ProjectContextDto.from(context);
            if (dto.getTemplates() == null) dto.setTemplates(new java.util.LinkedHashMap<>(previous));
            dto.digests = ru.my.model.DigestRule.rules(context,
                    action -> "true".equals(snapshot.get("features." + action.key())));
            dto.getActions().remove(NotificationAction.DAILY_REMINDER.key());
            dto.getActions().remove(NotificationAction.MONTHLY_SUMMARY.key());
            body.add(dto);
        }
        return Response.ok(body).tag(etag(raw)).build();
    }

    /**
     * Извлекает общие тексты из прежнего формата настроек. Они нужны для контекстов без собственной
     * карты шаблонов.
     *
     * @param snapshot снимок сохранённых значений
     * @return тексты и темы писем по ключам шаблонов
     */
    private static Map<String, String> previousTemplates(Map<String, String> snapshot) {
        Map<String, String> templates = new java.util.LinkedHashMap<>();
        snapshot.forEach((key, value) -> {
            if (ActionTemplates.actionOfTemplateKey(key) != null && !value.isBlank()) templates.put(key, value);
        });
        return templates;
    }

    /**
     * Сохраняет список контекстов отдельно от остальных параметров формы. Перед записью проверяет
     * версию, которую клиент получил при чтении.
     *
     * @param body полный список контекстов из формы
     * @param ifMatch версия контекстов из заголовка {@code If-Match}
     * @return новый список с ETag или причина отказа
     */
    @PUT
    public Response save(List<ProjectContextDto> body, @HeaderParam("If-Match") String ifMatch) {
        Response denied = requireAdmin();
        if (denied != null) return denied;
        return saveWithSettings(adminSettingsService, body, ifMatch, adminSettingsService.snapshot(),
                new java.util.LinkedHashMap<>());
    }

    /**
     * Проверяет весь список, назначает идентификаторы и записывает параметры в одной транзакции.
     * Изменение проверенных данных другим узлом отменяет запись.
     *
     * @param service служба чтения и записи общих настроек
     * @param body полный список контекстов из формы
     * @param ifMatch версия контекстов из заголовка {@code If-Match}
     * @param snapshot снимок сохранённых значений
     * @param updates изменения общих настроек из формы
     * @return контексты с обновлённым ETag либо ошибка версии или проверки
     */
    static Response saveWithSettings(AdminSettingsService service, List<ProjectContextDto> body, String ifMatch,
                                     Map<String, String> snapshot, Map<String, String> updates) {
        if (ifMatch == null || ifMatch.isBlank()) {
            return Response.status(428).entity(Map.of("error", "Для сохранения нужен заголовок If-Match")).build();
        }
        String raw = snapshot.getOrDefault(ProjectContexts.KEY, "");
        if (!etag(raw).toString().equals(ifMatch)) return conflict();
        log.debug("Сохранение контекстов проектов: {}", body == null ? "тело не задано" : body.size());
        if (body == null) return UserSettingsResource.badRequest("Тело запроса не задано");
        if (body.size() > MAX_CONTEXTS) {
            return UserSettingsResource.badRequest("Слишком много контекстов: не больше " + MAX_CONTEXTS);
        }

        List<ProjectContext> existing = ProjectContexts.parse(raw);
        Map<String, String> previous = previousTemplates(snapshot);
        List<ProjectContext> incoming = new ArrayList<>();
        ProjectContext defaultContext = null;
        Set<String> ids = new HashSet<>();
        Set<String> seenProjects = new HashSet<>();
        Set<String> seenCategories = new HashSet<>();

        for (ProjectContextDto dto : body) {
            if (dto == null) return UserSettingsResource.badRequest("Пустой контекст в списке");

            if (dto.getTemplates() == null) {
                var old = ProjectContexts.byId(existing, dto.getId());
                dto.setTemplates(old == null ? Map.of() : old.templates() == null ? previous : old.templates());
            }
            for (var entry : dto.getTemplates().entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null || ActionTemplates.actionOfTemplateKey(entry.getKey()) == null) {
                    return UserSettingsResource.badRequest("Недопустимый шаблон в контексте " + dto.getName());
                }
                Response error = AdminSettingsResource.validateTemplate(entry.getKey(), entry.getValue());
                if (error != null) return error;
            }
            if (dto.digests != null && dto.digests.stream().anyMatch(java.util.Objects::isNull))
                return UserSettingsResource.badRequest("Пустое правило рассылки");
            if (dto.digests != null) {
                var old = ProjectContexts.byId(existing, dto.getId());
                Map<String, DigestRule> previousRules = new java.util.HashMap<>();
                if (old != null) {
                    for (var rule : DigestRule.rules(old, action -> "true".equals(snapshot.get("features." + action.key())))) {
                        previousRules.put(rule.id, rule);
                    }
                }
                assignRuleIds(dto.digests, previousRules, System.currentTimeMillis());
            }
            ProjectContext context = dto.toModel();
            if (context.isDefault()) {
                if (defaultContext != null) {
                    return UserSettingsResource.badRequest("Контекст «Остальные проекты» указан дважды");
                }
                defaultContext = context;
            }

            Response invalid = validate(context);
            if (invalid != null) return invalid;

            // Новый контекст получает идентификатор на сервере. Существующему сохраняем прежний, чтобы
            // правка названия не нарушила связь с правилами.
            String id = context.isDefault() ? ProjectContexts.DEFAULT_ID : resolveId(context.id());
            if (!ids.add(id)) {
                return UserSettingsResource.badRequest("Контекст повторяется: " + id);
            }

            // Один проект нельзя явно назначить двум контекстам. Для категорий действует та же проверка,
            // иначе результат зависел бы от порядка записей.
            for (String project : context.projects()) {
                if (!seenProjects.add(project)) {
                    return UserSettingsResource.badRequest(
                            "Проект " + project + " указан в двух контекстах");
                }
            }
            for (String category : context.categories()) {
                if (!seenCategories.add(category)) {
                    return UserSettingsResource.badRequest(
                            "Категория проектов указана в двух контекстах");
                }
            }

            if (!context.isDefault()) {
                incoming.add(withId(context, id));
            }
        }

        // Клиент может не прислать встроенный контекст. Сохраняем его правила, чтобы частичная форма не
        // обнулила настройки остальных проектов.
        if (defaultContext == null) {
            defaultContext = ProjectContexts.resolve(existing, null, null);
            if (defaultContext.templates() == null) {
                var dto = ProjectContextDto.from(defaultContext);
                dto.setTemplates(previous);
                defaultContext = dto.toModel();
            }
        }
        incoming.add(defaultContext);

        String updated = ProjectContexts.format(incoming);
        updates.put(ProjectContexts.KEY, updated);
        Response result = AdminSettingsResource.storeValidated(service, snapshot, updates);
        if (result.getStatus() != 204) return result;
        List<ProjectContextDto> saved = new ArrayList<>();
        for (ProjectContext context : incoming) saved.add(ProjectContextDto.from(context));
        return Response.ok(saved).tag(etag(updated)).build();
    }

    /**
     * Проверяет название контекста, известные действия и формат закрывающих статусов.
     *
     * @param context настройки контекста проекта
     * @return ответ об ошибке или {@code null}, если данные допустимы
     */
    private static Response validate(ProjectContext context) {
        String name = context.name().trim();
        if (!context.isDefault() && name.isEmpty()) {
            return UserSettingsResource.badRequest("У контекста не задано название");
        }
        if (name.length() > MAX_NAME) {
            return UserSettingsResource.badRequest("Название длиннее " + MAX_NAME + " символов");
        }
        for (String key : context.actionKeys()) {
            if (NotificationAction.byKey(key) == null) {
                return UserSettingsResource.badRequest("Неизвестное действие: " + key);
            }
        }
        for (NotificationAction action : List.of(NotificationAction.DAILY_REMINDER, NotificationAction.MONTHLY_SUMMARY)) {
            var setting = context.action(action);
            if (setting == null) continue;
            for (var entry : setting.statuses().entrySet()) {
                if (entry.getValue().stream().anyMatch(id -> !id.matches("[0-9]+"))) {
                    return UserSettingsResource.badRequest("Некорректный ID статуса для " + entry.getKey());
                }
            }
        }
        // Список источников получателей разбирается при отправке. Неизвестный источник пропускается,
        // поэтому сохранение контекста само по себе не подтверждает наличие подходящих адресатов.
        return null;
    }

    /**
     * Сохраняет идентификатор при редактировании и создаёт случайный для нового контекста. Двум
     * администраторам на разных узлах не требуется общий счётчик.
     *
     * @param incoming идентификатор контекста из формы
     * @return сохранённый идентификатор контекста или новый идентификатор для добавляемой записи
     */
    private static String resolveId(String incoming) {
        return ID.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString().substring(0, 8);
    }

    private static final java.util.regex.Pattern ID = java.util.regex.Pattern.compile("[0-9a-f]{8}");

    /**
     * Подставляет постоянный идентификатор без изменения правил проекта.
     *
     * @param context настройки контекста проекта
     * @param id постоянный идентификатор для сохраняемого контекста
     * @return исходный контекст при совпадении идентификатора или его копия с новым ключом
     */
    private static ProjectContext withId(ProjectContext context, String id) {
        if (id.equals(context.id())) {
            return context;
        }
        Map<String, ProjectContext.ActionSetting> actions = new java.util.LinkedHashMap<>();
        for (NotificationAction action : NotificationAction.values()) {
            ProjectContext.ActionSetting setting = context.action(action);
            if (setting != null) {
                actions.put(action.key(), setting);
            }
        }
        return new ProjectContext(id, context.name(), context.projects(), context.categories(),
                actions, context.closedStatuses(), context.templates(), context.digests(),
                context.separateJsm(), context.selfAssignment());
    }

    /**
     * Отсчитываем расписание от момента активации. Новое, скопированное или заново включённое правило не
     * должно создавать сообщения за предыдущий период.
     *
     * @param rules правила из сохраняемого контекста
     * @param previous правила до изменения формы
     * @param now момент активации новых или изменённых правил
     */
    public static void assignRuleIds(List<DigestRule> rules, Map<String, DigestRule> previous, long now) {
        for (var rule : rules) {
            var old = rule.id == null ? null : previous.remove(rule.id);
            rule.id = old == null ? UUID.randomUUID().toString() : old.id;
            boolean unchanged = old != null && old.enabled == rule.enabled && old.day == rule.day
                    && old.weekdaysOnly == rule.weekdaysOnly && old.weekday == rule.weekday && java.util.Objects.equals(old.time, rule.time);
            rule.activeFrom = unchanged ? old.activeFrom : now;
        }
    }

    /**
     * Связывает заголовок ответа с сохранённой версией контекстов.
     *
     * @param raw сериализованный список контекстов
     * @return метка версии для проверки последующей записи
     */
    private static EntityTag etag(String raw) {
        return new EntityTag(ProjectContexts.version(raw));
    }

    /**
     * Сообщает о более поздней правке, чтобы клиент сохранил черновик до обновления формы.
     *
     * @return ответ HTTP 409
     */
    private static Response conflict() {
        return Response.status(409).entity(Map.of("error",
                "Контексты уже изменены. Обновите страницу перед сохранением")).build();
    }

    /**
     * Проверяет вход в Jira и права администратора до чтения конфигурации.
     *
     * @return ответ об отказе либо {@code null}, если проверка пройдена
     */
    private Response requireAdmin() {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)) {
            return UserSettingsResource.forbidden();
        }
        return null;
    }
}
