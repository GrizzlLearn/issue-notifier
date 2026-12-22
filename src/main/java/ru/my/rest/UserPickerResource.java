package ru.my.rest;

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

    private final AdminSettingsService settings;

    @Inject
    public UserPickerResource(
            @ComponentImport JiraAuthenticationContext authContext,
            @ComponentImport GlobalPermissionManager globalPermissionManager,
            @ComponentImport UserSearchService userSearchService,
            @ComponentImport UserManager userManager,
            AdminSettingsService settings) {
        this.settings = settings;
        this.authContext = authContext;
        this.globalPermissionManager = globalPermissionManager;
        this.userSearchService = userSearchService;
        this.userManager = userManager;
    }

    @GET
    public Response search(@QueryParam("query") String query) {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!UserAccess.allows(settings, user)
                && !globalPermissionManager.hasPermission(com.atlassian.jira.permission.GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        // без этой проверки поиск отдавал бы ключи и имена всех активных
        // пользователей любому авторизованному, включая клиентов Service Desk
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
                .map(u -> new PickerItemDto(u.getKey(), u.getDisplayName()))
                .collect(Collectors.toList());

        return Response.ok(results).build();
    }

    /** Админка загружает выбранных пользователей пакетами, отдельно от результатов поиска. */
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
        // Поиск идёт по всему каталогу. Запасная запись показывает, нужна ли следующая страница.
        int end = offset + MAX_RESULTS;
        UserSearchParams params = UserSearchParams.builder(Math.min(end + 1, DIRECTORY_LIMIT))
                .allowEmptyQuery(true).includeActive(true).includeInactive(false).sorted(true).build();
        List<ApplicationUser> matches = userSearchService.findUsers(Objects.toString(query, "").trim(), params);
        return Response.ok(Map.of("items", matches.stream().filter(ApplicationUser::isActive).skip(offset).limit(MAX_RESULTS)
                .map(UserPickerResource::profile).toList(),
                "more", end < DIRECTORY_LIMIT && matches.size() > end,
                "atLimit", matches.size() >= DIRECTORY_LIMIT)).build();
    }

    private static Map<String, String> profile(ApplicationUser user) {
        return Map.of("value", user.getKey(), "label", Objects.toString(user.getDisplayName(), user.getName()),
                "username", user.getName());
    }

    /**
     * Резолв одного ключа в имя. Право «Browse users» проверяется так же, как в
     * {@link #search}: иначе перебор ключей отдавал бы имена всех пользователей
     * тому, кому поиск по ним закрыт.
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
