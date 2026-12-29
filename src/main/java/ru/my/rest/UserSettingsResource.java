package ru.my.rest;

import ru.my.impl.UserAccess;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.api.AdminSettingsService;
import ru.my.api.UserSettingsService;
import ru.my.model.ActionTemplates;
import ru.my.model.ChannelKeys;
import ru.my.model.CommentTextMode;
import ru.my.model.NotificationChannel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.*;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Читает и сохраняет личные настройки текущего пользователя. При записи проверяет каналы и область
 * наблюдения. Общие ограничения берёт из настроек администратора, поскольку открытая форма может
 * устареть.
 */
@Named
@Path("/user/settings")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class UserSettingsResource {

    private static final Logger log = LoggerFactory.getLogger(UserSettingsResource.class);

    /**
     * Telegram chat_id — целое число, у групп со знаком минус. Поле правит
     * пользователь руками, и мусор в нём иначе виден только в логах отправки.
     */
    static final Pattern CHAT_ID = Pattern.compile("-?\\d{1,20}");

    /**
     * Список проектов хранится одной строкой Active Objects. Ограничиваем число элементов до объединения
     * ключей.
     */
    public static final int MAX_PROJECTS = 500;

    /**
     * Ключ проекта Jira: буква, дальше буквы, цифры и подчёркивание. Звёздочка —
     * «все проекты». Предела на количество недостаточно: список склеивается
     * в колонку без ограничения длины, и без этой проверки любой авторизованный
     * пишет в хранилище пятьсот строк произвольного размера.
     * <p>
     * Длина ограничена щедро, а не десятью символами по умолчанию Jira: шаблон
     * ключа настраивается администратором (`jira.projectkey.pattern`), и на
     * инстансе с расширенным шаблоном жёсткий предел отбивал бы сохранение
     * настроек целиком — интерфейс присылает обратно весь сохранённый список.
     */
    private static final Pattern PROJECT_KEY = Pattern.compile("\\*|[A-Za-z][A-Za-z0-9_]{0,254}");

    private final JiraAuthenticationContext authContext;
    private final UserSettingsService userSettingsService;
    private final AdminSettingsService adminSettingsService;

    /**
     * Подключает личный профиль и общие ограничения. Доступ к профилю определяется по текущей сессии
     * Jira.
     *
     * @param authContext контекст текущего пользователя Jira
     * @param userSettingsService служба чтения личных настроек получателей
     * @param adminSettingsService общие настройки плагина и каналов доставки
     */
    @Inject
    public UserSettingsResource(
            @ComponentImport JiraAuthenticationContext authContext,
            UserSettingsService userSettingsService,
            AdminSettingsService adminSettingsService) {
        this.authContext = authContext;
        this.userSettingsService = userSettingsService;
        this.adminSettingsService = adminSettingsService;
    }

    /**
     * Повторно проверяет доступ при открытии меню на давно загруженной странице.
     *
     * @return HTTP 204 при наличии доступа или ошибка авторизации
     */
    @GET
    @Path("/access")
    public Response access() {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return unauthorized();
        return UserAccess.allows(adminSettingsService, user) ? Response.noContent().build() : forbidden();
    }

    /**
     * Загружает личные настройки и доступные каналы для текущей сессии. Учитывает ограничения
     * установки при построении формы.
     *
     * @return профиль пользователя либо ошибка доступа
     */
    @GET
    public Response get() {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return unauthorized();
        if (!UserAccess.allows(adminSettingsService, user)) return UserSettingsResource.forbidden();
        log.debug("{} открыл свои настройки уведомлений", user.getKey());
        String botUsername = adminSettingsService.get(ChannelKeys.TELEGRAM_BOT_USERNAME, "");
        List<String> enabledChannels = Arrays.stream(NotificationChannel.values())
                .filter(adminSettingsService::isChannelEnabled)
                .map(NotificationChannel::name)
                .collect(Collectors.toList());
        CommentTextMode commentTextMode = CommentTextMode.resolve(
                adminSettingsService.get(CommentTextMode.KEY, ""));
        boolean watchersEnabled = Boolean.parseBoolean(
                adminSettingsService.get(ActionTemplates.WATCHERS_ENABLED_KEY, "false"));
        NotificationChannel required = NotificationChannel.required(
                adminSettingsService.get(NotificationChannel.REQUIRED_KEY, ""),
                channel -> enabledChannels.contains(channel.name()));
        return Response.ok(UserSettingsDto.from(userSettingsService.getSettings(user), botUsername, enabledChannels,
                commentTextMode, watchersEnabled, required)).build();
    }

    /**
     * Проверяет список проектов и адрес Telegram до изменения профиля. Назначение обязательного
     * канала остаётся в общих настройках.
     *
     * @param dto данные, полученные из формы пользователя
     * @return HTTP 204 после записи либо ответ с причиной отказа
     */
    @PUT
    public Response save(UserSettingsDto dto) {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return unauthorized();
        if (!UserAccess.allows(adminSettingsService, user)) return UserSettingsResource.forbidden();
        if (dto == null) return badRequest("Тело запроса не задано");
        log.debug("{} сохраняет свои настройки уведомлений", user.getKey());

        if (dto.getChannels() != null && dto.getChannels().stream().anyMatch(java.util.Objects::isNull)) {
            return badRequest("Список каналов не должен содержать null");
        }

        String chatId = dto.getTelegramChatId();
        if (chatId != null && !chatId.isBlank() && !CHAT_ID.matcher(chatId.trim()).matches()) {
            return badRequest("Telegram chat_id — это число; его присылает бот в ответ на /start");
        }
        // REST доступен и без формы плагина. Проверяем число и формат ключей на сервере, чтобы
        // ограничение действовало для любого клиента.
        if (dto.getProjects() != null && dto.getProjects().size() > MAX_PROJECTS) {
            return badRequest("Слишком много проектов: не больше " + MAX_PROJECTS);
        }
        if (dto.getProjects() != null) {
            for (String key : dto.getProjects()) {
                if (key == null || !PROJECT_KEY.matcher(key).matches()) {
                    return badRequest("Это не похоже на ключ проекта: " + abbreviate(key));
                }
            }
        }
        // Пустой список превратится в пустую строку, которую старый формат трактует как выбор всех
        // проектов. Отклоняем такой список. Для отсутствующего поля сохраняем прежнее поведение и
        // подставляем «*».
        if (dto.getProjects() != null && dto.getProjects().isEmpty()) {
            return badRequest("Выберите хотя бы один проект или отметьте «Все проекты»");
        }

        NotificationChannel required = NotificationChannel.required(
                adminSettingsService.get(NotificationChannel.REQUIRED_KEY, ""), adminSettingsService::isChannelEnabled);
        if (dto.getRequiredChannel() != null && !dto.getRequiredChannel().equals(required == null ? null : required.name())) {
            return Response.status(Response.Status.CONFLICT).entity(Map.of("error",
                    "Администратор изменил обязательный канал. Откройте настройки заново.")).build();
        }
        if (chatId != null) dto.setTelegramChatId(chatId.trim());
        boolean optionalTelegram = dto.isEnabled() && dto.getChannels() != null
                && dto.getChannels().contains(NotificationChannel.TELEGRAM.name())
                && adminSettingsService.isChannelEnabled(NotificationChannel.TELEGRAM);
        if ((required == NotificationChannel.TELEGRAM || optionalTelegram) && (chatId == null || chatId.isBlank())) {
            return badRequest("Для получения уведомлений в Telegram укажите Chat ID");
        }
        // Обязательный канал добавляется при доставке. Если записать его в профиль как личный выбор,
        // пользователь продолжит получать сообщения после смены обязательного канала.
        if (required != null) {
            var previous = userSettingsService.getSettings(user);
            var personal = new java.util.LinkedHashSet<String>();
            if (dto.getChannels() != null) personal.addAll(dto.getChannels());
            personal.remove(required.name());
            if (previous != null && previous.getChannels().contains(required)) {
                personal.add(required.name());
            }
            dto.setChannels(List.copyOf(personal));
        }
        userSettingsService.saveSettings(user, dto.toModel());
        return Response.noContent().build();
    }

    /**
     * Ограничиваем размер ошибочного значения в ответе. Иначе короткая диагностика может повторить
     * целиком большой запрос клиента.
     *
     * @param value ошибочное значение из запроса пользователя
     * @return ограниченный по длине фрагмент для сообщения об ошибке
     */
    private static String abbreviate(String value) {
        if (value == null) {
            return "null";
        }
        return value.length() <= 20 ? value : value.substring(0, 20) + "…";
    }

    /**
     * Сообщает клиенту, что для выполнения запроса нужно войти в Jira.
     *
     * @return ответ HTTP 401
     */
    static Response unauthorized() {
        return Response.status(Response.Status.UNAUTHORIZED)
                .entity(Map.of("error", "Требуется аутентификация")).build();
    }

    /**
     * Передаёт форме причину отказа, которую пользователь может устранить до повторного запроса.
     *
     * @param message текст сообщения
     * @return ответ HTTP 400 с текстом ошибки
     */
    static Response badRequest(String message) {
        return Response.status(Response.Status.BAD_REQUEST)
                .entity(Map.of("error", message)).build();
    }

    /**
     * Сообщает, что запрошенный объект недоступен по указанному ключу.
     *
     * @param message текст сообщения
     * @return ответ HTTP 404 с пояснением
     */
    static Response notFound(String message) {
        return Response.status(Response.Status.NOT_FOUND)
                .entity(Map.of("error", message)).build();
    }

    /**
     * Завершает запрос вошедшего пользователя без требуемого разрешения.
     *
     * @return ответ HTTP 403
     */
    static Response forbidden() {
        return Response.status(Response.Status.FORBIDDEN)
                .entity(Map.of("error", "Недостаточно прав")).build();
    }
}
