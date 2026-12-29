package ru.my.rest;

import com.atlassian.crowd.embedded.api.CrowdService;
import com.atlassian.crowd.embedded.api.User;
import com.atlassian.crowd.search.EntityDescriptor;
import com.atlassian.crowd.search.builder.QueryBuilder;

import com.atlassian.activeobjects.external.ActiveObjects;
import ru.my.ao.UserNotificationSettingsEntity;
import ru.my.api.AdminSettingsService;
import ru.my.impl.UserAccess;
import com.atlassian.jira.bc.user.search.UserSearchParams;
import com.atlassian.jira.bc.user.search.UserSearchService;
import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.user.util.UserManager;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.GET;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Поиск/резолв пользователей для пикера делегирования.
 * <p>
 * Бэкенд отдаёт готовые {@code {value,label}} через {@link UserSearchService} —
 * тот же сервис, что используют нативные user-picker поля Jira. Фронтенд не ходит
 * в REST API самой Jira напрямую.
 */
@Named
@Path("/users")
@Produces(MediaType.APPLICATION_JSON)
public class UserPickerResource {

    private static final Logger log = LoggerFactory.getLogger(UserPickerResource.class);

    private static final int MAX_RESULTS = 20;
    private static final int DIRECTORY_LIMIT = 100;

    private final JiraAuthenticationContext authContext;
    private final GlobalPermissionManager globalPermissionManager;
    private final UserSearchService userSearchService;
    private final UserManager userManager;
    private final CrowdService crowdService;

    private final AdminSettingsService settings;
    private final ActiveObjects ao;

    /**
     * Подключает поиск и постраничное чтение каталога. Для проверки доступности Telegram
     * дополнительно нужны сохранённые номера чатов.
     *
     * @param authContext контекст текущего пользователя Jira
     * @param globalPermissionManager проверка глобальных прав Jira
     * @param userSearchService средство поиска доступных пользователей Jira
     * @param userManager служба поиска профилей Jira по ключу и логину
     * @param crowdService служба постраничного чтения каталога пользователей
     * @param settings общие настройки плагина
     * @param ao хранилище Active Objects текущей установки Jira
     */
    @Inject
    public UserPickerResource(
            @ComponentImport JiraAuthenticationContext authContext,
            @ComponentImport GlobalPermissionManager globalPermissionManager,
            @ComponentImport UserSearchService userSearchService,
            @ComponentImport UserManager userManager,
            @ComponentImport CrowdService crowdService,
            AdminSettingsService settings, @ComponentImport ActiveObjects ao) {
        this.crowdService = crowdService;
        this.ao = ao;
        this.settings = settings;
        this.authContext = authContext;
        this.globalPermissionManager = globalPermissionManager;
        this.userSearchService = userSearchService;
        this.userManager = userManager;
    }

    /**
     * Проверяет право на просмотр каталога до поиска активных пользователей Jira.
     *
     * @param query введённая часть имени или ключа
     * @return варианты выбора для формы либо ошибка доступа
     */
    @GET
    public Response search(@QueryParam("query") String query) {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!UserAccess.allows(settings, user)
                && !globalPermissionManager.hasPermission(com.atlassian.jira.permission.GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        // Вход в Jira сам по себе не даёт права просматривать каталог. До поиска проверяем право на
        // просмотр пользователей, в том числе для клиентов Service Desk.
        log.debug("{} ищет пользователей по запросу '{}'", user.getKey(), query);
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, user)) {
            return UserSettingsResource.forbidden();
        }

        UserSearchParams params = UserSearchParams.builder(MAX_RESULTS)
                .allowEmptyQuery(true)
                .includeActive(true)
                .includeInactive(false)
                .build();

        String q = query == null ? "" : query;
        List<PickerItemDto> results = userSearchService.findUsers(q, params).stream()
                .filter(u -> UserAccess.allows(settings, u))
                .map(u -> new PickerItemDto(u.getKey(), u.getDisplayName()))
                .collect(Collectors.toList());

        return Response.ok(results).build();
    }

    /**
     * Учитываем изменения доступа из открытой формы. Администратор может выбрать получателя до
     * сохранения нового списка.
     *
     * @param access выбранная в форме область доступа к плагину
     * @return число активных пользователей без номера чата в выбранной области доступа
     */
    @javax.ws.rs.POST
    @javax.ws.rs.Consumes(MediaType.APPLICATION_JSON)
    @Path("/admin/telegram-coverage")
    public Response telegramCoverage(Map<String, String> access) {
        ApplicationUser current = authContext.getLoggedInUser();
        if (current == null) return UserSettingsResource.unauthorized();
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, current)
                || !globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, current)) {
            return UserSettingsResource.forbidden();
        }
        if (access == null) return UserSettingsResource.badRequest("Укажите список пользователей");
        var selected = Objects.toString(access.get(UserAccess.KEY), "").lines().collect(Collectors.toSet());
        boolean all = Boolean.parseBoolean(access.get(UserAccess.ALL));
        var configured = new java.util.HashSet<String>();
        for (var row : ao.find(UserNotificationSettingsEntity.class,
                net.java.ao.Query.select("ID, USER_KEY, TELEGRAM_CHAT_ID").where("TELEGRAM_CHAT_ID IS NOT NULL"))) {
            if (!Objects.toString(row.getTelegramChatId(), "").isBlank()) configured.add(row.getUserKey());
        }
        long missing = all ? countMissingChatIds(configured)
                : selected.stream().filter(key -> !configured.contains(key))
                        .map(userManager::getUserByKey).filter(Objects::nonNull)
                        .filter(ApplicationUser::isActive).count();
        return Response.ok(Map.of("missing", missing)).build();
    }

    // Поиск Jira ограничивает выдачу сотней записей. Для просмотра всего каталога запрашиваем страницы
    // Crowd.
    /**
     * Проверяет доступных пользователей, в том числе за пределами первой страницы каталога.
     *
     * @param configured параметры доступа для подсчёта пользователей без Chat ID
     * @return число активных пользователей без номера чата Telegram
     */
    private long countMissingChatIds(java.util.Set<String> configured) {
        var names = configured.stream().map(userManager::getUserByKey).filter(Objects::nonNull)
                .map(ApplicationUser::getName).collect(Collectors.toSet());
        int pageSize = 500;
        long missing = 0;
        for (int offset = 0; ; offset += pageSize) {
            var query = QueryBuilder.queryFor(User.class, EntityDescriptor.user())
                    .startingAt(offset).returningAtMost(pageSize);
            int size = 0;
            for (User user : crowdService.search(query)) {
                if (user.isActive() && !names.contains(user.getName())) missing++;
                size++;
            }
            if (size < pageSize) return missing;
        }
    }

    /**
     * Загружаем профили выбранных пользователей пакетами. Тогда форма покажет их имена независимо от
     * текущего поискового запроса.
     *
     * @param query введённая часть имени или ключа
     * @param keys ключи уже выбранных пользователей для загрузки профилей
     * @param offset число записей, которые нужно пропустить перед этой страницей
     * @return профили по указанным ключам либо страница результатов поиска
     */
    @GET
    @Path("/admin/directory")
    public Response directory(@QueryParam("query") String query, @QueryParam("key") List<String> keys,
                              @QueryParam("offset") int offset) {
        ApplicationUser current = authContext.getLoggedInUser();
        if (current == null) return UserSettingsResource.unauthorized();
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, current)
                || !globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, current)) {
            return UserSettingsResource.forbidden();
        }
        if (!keys.isEmpty()) {
            if (keys.size() > 30) return UserSettingsResource.badRequest("Не более 30 пользователей за запрос");
            return Response.ok(keys.stream().distinct().map(userManager::getUserByKey)
                    .filter(Objects::nonNull).filter(ApplicationUser::isActive)
                    .map(UserPickerResource::profile).toList()).build();
        }
        if (offset < 0 || offset >= DIRECTORY_LIMIT || offset % MAX_RESULTS != 0) {
            return UserSettingsResource.badRequest("Некорректное смещение");
        }
        // Запрашиваем одну дополнительную запись. По ней определяем, нужна ли следующая страница, без
        // подсчёта всего каталога.
        int end = offset + MAX_RESULTS;
        UserSearchParams params = UserSearchParams.builder(Math.min(end + 1, DIRECTORY_LIMIT))
                .allowEmptyQuery(true).includeActive(true).includeInactive(false).sorted(true).build();
        List<ApplicationUser> matches = userSearchService.findUsers(Objects.toString(query, "").trim(), params);
        return Response.ok(Map.of("items", matches.stream().filter(ApplicationUser::isActive).skip(offset).limit(MAX_RESULTS)
                .map(UserPickerResource::profile).toList(),
                "more", end < DIRECTORY_LIMIT && matches.size() > end,
                "atLimit", matches.size() >= DIRECTORY_LIMIT)).build();
    }

    /**
     * Связывает сохраняемый ключ пользователя с именами, которые администратор видит в списке.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @return данные пользователя для строки каталога
     */
    private static Map<String, String> profile(ApplicationUser user) {
        return Map.of("value", user.getKey(), "label", Objects.toString(user.getDisplayName(), user.getName()),
                "username", user.getName());
    }

    /**
     * Резолв одного ключа в имя. Право «Browse users» проверяется так же, как в
     * {@link #search}: иначе перебор ключей отдавал бы имена всех пользователей
     * тому, кому поиск по ним закрыт.
     *
     * @param key ключ пользователя Jira
     * @return сведения о доступном пользователе или ответ об отсутствии доступа или записи
     */
    @GET
    @Path("/{key}")
    public Response resolve(@PathParam("key") String key) {
        ApplicationUser current = authContext.getLoggedInUser();
        if (current == null) return UserSettingsResource.unauthorized();
        if (!UserAccess.allows(settings, current)
                && !globalPermissionManager.hasPermission(com.atlassian.jira.permission.GlobalPermissionKey.ADMINISTER, current)) return UserSettingsResource.forbidden();
        log.debug("{} запросил пользователя {}", current.getKey(), key);
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.USER_PICKER, current)) {
            return UserSettingsResource.forbidden();
        }

        ApplicationUser target = userManager.getUserByKey(key);
        if (target == null) {
            return UserSettingsResource.notFound("Пользователь не найден: " + key);
        }
        return Response.ok(new PickerItemDto(target.getKey(), target.getDisplayName())).build();
    }
}
