package ru.my.rest;

import ru.my.impl.UserAccess;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.user.util.UserManager;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.api.AdminSettingsService;
import ru.my.api.DelegationService;
import ru.my.model.DelegationInfo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.*;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Управляет списком делегатов текущего пользователя и общим сроком замещения. При сохранении
 * проверяет доступность сотрудников, а доступ к каждой задаче проверяется позднее при отправке.
 */
@Named
@Path("/user/delegation")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class UserDelegationResource {

    private static final Logger log = LoggerFactory.getLogger(UserDelegationResource.class);

    private final JiraAuthenticationContext authContext;
    private final DelegationService delegationService;
    private final AdminSettingsService settings;
    private final UserManager userManager;

    /**
     * Подключает правила делегирования текущего пользователя. Каталог Jira нужен для проверки
     * выбранных коллег перед сохранением.
     *
     * @param authContext контекст текущего пользователя Jira
     * @param userManager служба поиска профилей Jira по ключу и логину
     * @param delegationService служба выбора получателей на время замещения
     * @param settings общие настройки плагина
     */
    @Inject
    public UserDelegationResource(
            @ComponentImport JiraAuthenticationContext authContext,
            @ComponentImport UserManager userManager,
            DelegationService delegationService, AdminSettingsService settings) {
        this.settings = settings;
        this.authContext = authContext;
        this.userManager = userManager;
        this.delegationService = delegationService;
    }

    /**
     * Читает правило текущего пользователя. При общем запрете на делегирование скрывает выбор,
     * сохраняя его в базе.
     *
     * @return ответ с режимом делегирования и доступными параметрами либо ошибкой доступа
     */
    @GET
    public Response get() {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!UserAccess.allows(settings, user)) return UserSettingsResource.forbidden();

        if (!AdminSettingsService.delegationEnabled(settings)) return Response.ok(DelegationDto.disabled()).build();
        log.debug("{} запросил своё делегирование", user.getKey());
        Optional<DelegationInfo> delegation = delegationService.getDelegation(user);
        if (delegation.isEmpty()) {
            return Response.ok(new DelegationDto(List.of(), null)).build();
        }

        DelegationInfo info = delegation.get();
        Instant activeUntil = info.getActiveUntil();
        String activeUntilStr = activeUntil == null ? null
                : activeUntil.atOffset(ZoneOffset.UTC).toLocalDate().minusDays(1).toString();

        return Response.ok(new DelegationDto(info.getToUserKeys(), activeUntilStr)).build();
    }

    public static final int MAX_DELEGATES = 5;

    /**
     * Проверяет делегатов и дату до замены правила. Ошибка одного адресата отклоняет весь запрос.
     *
     * @param dto данные, полученные из формы пользователя
     * @return HTTP 204 после записи либо ответ с причиной отказа
     */
    @PUT
    public Response set(DelegationDto dto) {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!UserAccess.allows(settings, user)) return UserSettingsResource.forbidden();
        if (!AdminSettingsService.delegationEnabled(settings)) return UserSettingsResource.forbidden();
        log.debug("{} настраивает делегирование: получателей {}", user.getKey(),
                dto == null || dto.getToUserKeys() == null ? 0 : dto.getToUserKeys().size());
        if (dto == null || dto.getToUserKeys() == null || dto.getToUserKeys().isEmpty()) {
            return UserSettingsResource.badRequest("Поле toUserKeys обязательно и не может быть пустым");
        }
        // Каждый делегат увеличивает число отправок одного события. Проверяем размер списка до загрузки
        // профилей пользователей.
        if (dto.getToUserKeys().size() > MAX_DELEGATES) {
            return UserSettingsResource.badRequest(
                    "Получателей не больше " + MAX_DELEGATES + ", сохранить нельзя");
        }

        List<ApplicationUser> delegates = new ArrayList<>();
        for (String key : dto.getToUserKeys()) {
            ApplicationUser delegate = userManager.getUserByKey(key);
            if (delegate == null) {
                return UserSettingsResource.notFound("Пользователь не найден: " + key);
            }
            // О неактивном делегате сообщаем при сохранении. Право на просмотр конкретной задачи
            // проверим при отправке, когда задача уже известна.
            if (!delegate.isActive()) {
                return UserSettingsResource.badRequest(
                        "Пользователь неактивен и не может получать уведомления: "
                                + delegate.getDisplayName());
            }
            if (!UserAccess.allows(settings, delegate)) {
                return UserSettingsResource.badRequest("Нет доступа к уведомлениям у " + delegate.getDisplayName());
            }
            delegates.add(delegate);
        }

        Instant activeUntil = null;
        if (dto.getActiveUntil() != null) {
            try {
                // Выбранный день входит в срок делегирования. Если сравнивать с началом этого дня,
                // уведомления перестанут перенаправляться на сутки раньше.
                activeUntil = LocalDate.parse(dto.getActiveUntil())
                        .plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
            } catch (Exception e) {
                return UserSettingsResource.badRequest("Неверный формат даты, ожидается YYYY-MM-DD");
            }
        }

        try {
            delegationService.setDelegation(user, delegates, activeUntil);
        } catch (IllegalArgumentException e) {
            return UserSettingsResource.badRequest(e.getMessage());
        }
        return Response.noContent().build();
    }

    /**
     * Отменяет перенаправление для владельца текущей сессии. Личные каналы пользователя сохраняются.
     *
     * @return HTTP 204 после отмены либо ошибка доступа
     */
    @DELETE
    public Response remove() {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!UserAccess.allows(settings, user)) return UserSettingsResource.forbidden();
        if (!AdminSettingsService.delegationEnabled(settings)) return UserSettingsResource.forbidden();
        log.debug("{} снимает своё делегирование", user.getKey());
        delegationService.removeDelegation(user);
        return Response.noContent().build();
    }
}
