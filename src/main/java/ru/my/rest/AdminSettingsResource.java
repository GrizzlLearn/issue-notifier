package ru.my.rest;

import ru.my.impl.UserAccess;
import com.atlassian.jira.permission.GlobalPermissionKey;
import com.atlassian.jira.security.GlobalPermissionManager;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.user.util.UserManager;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.api.NotificationSender;
import ru.my.impl.NotificationSenderRegistry;
import ru.my.model.ActionTemplates;
import ru.my.model.ProjectContexts;
import com.fasterxml.jackson.annotation.JsonProperty;
import ru.my.model.CommentTextMode;
import ru.my.model.LoggingSettings.Area;
import ru.my.model.WatchedFields;
import ru.my.model.ChannelKeys;
import ru.my.model.DigestChannels;
import ru.my.model.NotificationAction;
import ru.my.model.NotificationChannel;
import ru.my.model.TestMessages;
import ru.my.model.TestingSettings;

import javax.inject.Inject;
import javax.inject.Named;
import javax.ws.rs.*;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Принимает настройки администратора и проверяет их совместимость до записи. Для пробной отправки
 * разрешает использовать несохранённые поля, а при включении канала сверяет их с последней успешной
 * проверкой.
 */
@Named
@Path("/admin/settings")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class AdminSettingsResource {

    private static final Logger log = LoggerFactory.getLogger(AdminSettingsResource.class);

    /**
     * Обозначает признак наличия секрета, например {@code mattermost.token.isSet}. Форма показывает этот
     * признак без доступа к самому токену.
     */
    public static final String IS_SET_SUFFIX = ".isSet";

    /**
     * Задаёт базовый адрес Mattermost. Клиент добавляет путь {@code /api/v4/...}, поэтому адрес должен
     * быть абсолютным и без завершающей косой черты.
     */
    private static final Pattern DOMAIN = Pattern.compile("https?://[^\\s/]+(/[^\\s]*[^\\s/])?");

    public static final List<String> KNOWN_KEYS = buildKnownKeys();

    /**
     * Постоянные ключи плюс ключи каталога действий — они генерируются из
     * {@link NotificationAction}, чтобы новое действие не требовало правок здесь.
     *
     * @return ключи настроек, которые распознаёт REST-ресурс
     */
    private static List<String> buildKnownKeys() {
        List<String> keys = new ArrayList<>(List.of(
                DigestChannels.LIMIT, DigestChannels.MAP,
                UserAccess.KEY, UserAccess.ALL, UserAccess.DISABLED, NotificationChannel.REQUIRED_KEY,
                ChannelKeys.MATTERMOST_DOMAIN,
                ChannelKeys.MATTERMOST_BOT_ID,
                ChannelKeys.MATTERMOST_TOKEN,
                ChannelKeys.MATTERMOST_TOKEN + IS_SET_SUFFIX,
                ChannelKeys.TELEGRAM_BOT_USERNAME,
                ChannelKeys.TELEGRAM_BOT_TOKEN,
                ChannelKeys.TELEGRAM_BOT_TOKEN + IS_SET_SUFFIX,
                ActionTemplates.WATCHERS_ENABLED_KEY,
                AdminSettingsService.DELEGATION_ENABLED_KEY,
                TestingSettings.ENV, TestingSettings.SELF, TestingSettings.STRIP, TestingSettings.PREFIX,
                WatchedFields.KEY,
                CommentTextMode.KEY));
        for (Area area : Area.values()) {
            keys.add(area.key());
        }
        for (NotificationChannel channel : NotificationChannel.values()) {
            keys.add(channel.enabledKey());
        }
        for (NotificationAction action : NotificationAction.values()) {
            if (!action.isJsmComment() && action != NotificationAction.MENTION) keys.add("features." + action.key());
        }
        return List.copyOf(keys);
    }

    // Секреты доступны только для записи. Пустое поле при сохранении означает, что администратор оставил
    // прежнее значение.
    static final Set<String> SECRETS = Set.of(
            ChannelKeys.MATTERMOST_TOKEN,
            ChannelKeys.TELEGRAM_BOT_TOKEN
    );

    // Проверяем переключатели до преобразования строки в логическое значение. Иначе опечатка может
    // незаметно отключить функцию.
    public static final Set<String> BOOLEAN_KEYS = buildBooleanKeys();

    /**
     * Выделяет переключатели из общего набора параметров. Для них требуется отдельная проверка
     * значений при записи.
     *
     * @return ключи настроек с логическими значениями
     */
    private static Set<String> buildBooleanKeys() {
        Set<String> keys = new LinkedHashSet<>(Set.of(
                ActionTemplates.WATCHERS_ENABLED_KEY,
                UserAccess.ALL, UserAccess.DISABLED, AdminSettingsService.DELEGATION_ENABLED_KEY, TestingSettings.SELF, TestingSettings.STRIP));
        for (Area area : Area.values()) {
            keys.add(area.key());
        }
        for (NotificationChannel channel : NotificationChannel.values()) {
            keys.add(channel.enabledKey());
        }

        for (NotificationAction action : NotificationAction.values()) {
            if (!action.isJsmComment() && action != NotificationAction.MENTION) keys.add("features." + action.key());
        }
        return Set.copyOf(keys);
    }

    /**
     * Проверяем только форму адреса. Узнать, принимает ли он письма, можно при отправке.
     */
    private static final Pattern EMAIL = Pattern.compile("[^@\\s]+@[^@\\s.]+\\.[^@\\s]+");

    private final JiraAuthenticationContext authContext;
    private final GlobalPermissionManager globalPermissionManager;
    private final AdminSettingsService adminSettingsService;
    private final UserManager userManager;
    private final Map<NotificationChannel, NotificationSender> senders;

    /**
     * Связывает форму с общими настройками и отправщиками. Для проверки конкретного адресата
     * использует каталог пользователей Jira.
     *
     * @param authContext контекст текущего пользователя Jira
     * @param globalPermissionManager проверка глобальных прав Jira
     * @param adminSettingsService общие настройки плагина и каналов доставки
     * @param userManager служба поиска профилей Jira по ключу и логину
     * @param senders доступные отправщики уведомлений
     */
    @Inject
    public AdminSettingsResource(
            @ComponentImport JiraAuthenticationContext authContext,
            @ComponentImport GlobalPermissionManager globalPermissionManager,
            AdminSettingsService adminSettingsService,
            @ComponentImport UserManager userManager,
            NotificationSenderRegistry senders) {
        this.authContext = authContext;
        this.globalPermissionManager = globalPermissionManager;
        this.adminSettingsService = adminSettingsService;
        this.userManager = userManager;
        this.senders = senders.byChannel();
    }

    /**
     * Подготавливает значения общей формы. Для каждого секрета возвращает только признак его наличия
     * и пустое поле ввода.
     *
     * @return снимок настроек для администратора либо ошибка доступа
     */
    @GET
    public Response get() {
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();

        Map<String, String> saved = adminSettingsService.snapshot();
        Map<String, String> settings = new LinkedHashMap<>();
        for (String key : KNOWN_KEYS) {
            if (SECRETS.contains(key)) {
                settings.put(key, "");
            } else if (isIsSetKey(key)) {
                String secretKey = key.substring(0, key.length() - IS_SET_SUFFIX.length());
                boolean isSet = !saved.getOrDefault(secretKey, "").isBlank();
                settings.put(key, String.valueOf(isSet));
            } else {
                settings.put(key, saved.getOrDefault(key, defaultFor(key, saved)));
            }
        }
        // Диагностика меняется независимо от настроек. Если включить её в версию формы, новые события
        // будут вызывать ложный конфликт сохранения.
        String result = saved.get(ru.my.impl.TaskDigestJob.LAST_RESULT);
        if (result != null) settings.put(ru.my.impl.TaskDigestJob.LAST_RESULT, result);
        return Response.ok(settings).build();
    }

    /**
     * Сохраняет известные настройки и при успехе возвращает HTTP 204. Пропускает вычисляемые признаки
     * {@code .isSet} и пустые значения секретов. Если значение переключателя недопустимо, отклоняет весь
     * запрос до записи.
     *
     * @param request параметры, переданные администратором
     * @return HTTP 204 после сохранения или ответ с описанием ошибки
     */
    @PUT
    public Response set(Map<String, String> request) {
        return save(request, null, null);
    }

    public static final class Configuration {
        @JsonProperty public Map<String, String> settings;
        @JsonProperty public List<ProjectContextDto> contexts;
    }

    /**
     * Проверяет общие настройки и контексты как единое изменение. Если версия формы устарела, ни одна
     * часть запроса не должна заменить более свежие данные.
     *
     * @param request параметры, переданные администратором
     * @param ifMatch версия контекстов из заголовка {@code If-Match}
     * @return сохранённые контексты с новой версией или ответ с причиной отказа
     */
    @PUT
    @Path("/configuration")
    public Response configure(Configuration request, @HeaderParam("If-Match") String ifMatch) {
        if (request == null || request.contexts == null) return UserSettingsResource.badRequest("Не заданы контексты");
        return save(request.settings, request.contexts, ifMatch);
    }

    /**
     * Проверяет совместимость настроек из формы и при наличии контекстов сохраняет обе части вместе.
     *
     * @param request параметры, переданные администратором
     * @param contexts список контекстов для совместной записи или {@code null} для отдельных настроек
     * @param ifMatch версия контекстов из заголовка {@code If-Match}
     * @return подтверждение записи или ответ с причиной отказа
     */
    private Response save(Map<String, String> request, List<ProjectContextDto> contexts, String ifMatch) {
        log.debug("Сохранение настроек плагина: ключей {}", request == null ? 0 : request.size());
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        if (request == null || (request.isEmpty() && contexts == null)) return UserSettingsResource.badRequest("Тело запроса не задано");

        Map<String, String> body = new LinkedHashMap<>(request);
        normalizeServerUrls(body);
        for (Map.Entry<String, String> e : body.entrySet()) {
            // Кеш не принимает null. Отклоняем такое значение до записи, иначе каждое чтение
            // сохранённого ключа завершится ошибкой.
            if (e.getValue() == null) {
                return UserSettingsResource.badRequest(
                        "Пустое значение (null) для '" + e.getKey() + "': передайте строку");
            }
            if (isBlankBoolean(e.getKey(), e.getValue())) {
                continue;
            }
            if (BOOLEAN_KEYS.contains(e.getKey())
                    && !"true".equals(e.getValue()) && !"false".equals(e.getValue())) {
                return UserSettingsResource.badRequest(
                        "Недопустимое значение для '" + e.getKey() + "': ожидается 'true' или 'false'");
            }
            if (TestingSettings.ENV.equals(e.getKey())
                    && !Set.of(TestingSettings.PROD, TestingSettings.STAGE).contains(e.getValue())) {
                return UserSettingsResource.badRequest("Неизвестный стенд");
            }
            if (TestingSettings.PREFIX.equals(e.getKey()) && !TestingSettings.PREFIXES.contains(e.getValue())) {
                return UserSettingsResource.badRequest("Недопустимый префикс учётной записи");
            }
            if (ActionTemplates.actionOfTemplateKey(e.getKey()) != null) {
                return UserSettingsResource.badRequest("Шаблоны сохраняются в контексте проекта");
            }
            Response invalidMode = validateCommentTextMode(e.getKey(), e.getValue());
            if (invalidMode != null) {
                return invalidMode;
            }
            Response invalidDomain = validateDomain(e.getKey(), e.getValue());
            if (invalidDomain != null) {
                return invalidDomain;
            }
        }

        Map<String, String> saved = adminSettingsService.snapshot();
        String required = body.getOrDefault(NotificationChannel.REQUIRED_KEY,
                saved.getOrDefault(NotificationChannel.REQUIRED_KEY, ""));
        if (body.containsKey(NotificationChannel.REQUIRED_KEY) && required.isBlank()) {
            return UserSettingsResource.badRequest("Выберите обязательный канал");
        }
        if (!required.isBlank() && NotificationChannel.required(required, channel ->
                "true".equals(body.getOrDefault(channel.enabledKey(), saved.get(channel.enabledKey())))) == null) {
            return UserSettingsResource.badRequest("Обязательный канал должен быть включён. Выберите другой канал.");
        }
        Response untested = requireSuccessfulTest(body, saved);
        if (untested != null) {
            return untested;
        }

        java.util.Map<String, String> updates = body.entrySet().stream()
                .filter(e -> KNOWN_KEYS.contains(e.getKey()))
                .filter(e -> !isBlankBoolean(e.getKey(), e.getValue()))
                .filter(e -> !isIsSetKey(e.getKey()))
                .filter(e -> !SECRETS.contains(e.getKey()) || !e.getValue().isBlank())
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        // Сначала сверяем версию формы с прочитанными настройками. Повторная проверка в транзакции
        // обнаружит правку другого администратора между чтением и записью.
        List<String> access = List.of(UserAccess.DISABLED, UserAccess.ALL, UserAccess.KEY);
        if (access.stream().anyMatch(updates::containsKey)) {
            for (String key : access) {
                if (!saved.getOrDefault(key, defaultFor(key, saved)).equals(body.get("expected." + key))) {
                    boolean disabled = "true".equals(saved.getOrDefault(UserAccess.DISABLED, defaultFor(UserAccess.DISABLED, saved)));
                    String mode = disabled ? "выключено" : "true".equals(saved.get(UserAccess.ALL)) ? "все" : "выбранные";
                    return Response.status(409).entity(Map.of("error",
                            "Настройки доступа устарели. Текущий режим — " + mode + ". Обновите страницу.")).build();
                }
            }
        }
        if (contexts != null) {
            return ProjectContextResource.saveWithSettings(adminSettingsService, contexts, ifMatch, saved, updates);
        }
        return storeValidated(adminSettingsService, saved, updates);
    }

    /**
     * Проверяет все правила с учётом изменений общих настроек и контекстов.
     * Если правилу нужно больше каналов, добавляет новый лимит в тот же набор изменений.
     *
     * @param service служба чтения и записи общих настроек
     * @param saved снимок до правки для проверки одновременных изменений
     * @param updates изменяемая карта параметров для одной транзакции
     * @return 204 при сохранении, 400 при ошибке проверки или 409 при конфликте версий
     */
    public static Response storeValidated(AdminSettingsService service, Map<String, String> saved, Map<String, String> updates) {
        Map<String, String> effective = new LinkedHashMap<>(saved);
        effective.putAll(updates);
        NotificationChannel required = NotificationChannel.required(effective.get(NotificationChannel.REQUIRED_KEY),
                channel -> "true".equals(effective.get(channel.enabledKey())));
        DigestChannels channels;
        try {
            channels = DigestChannels.parse(effective);
        } catch (IllegalArgumentException e) {
            return UserSettingsResource.badRequest(e.getMessage());
        }
        int limit = channels.limit();
        var contexts = ProjectContexts.parse(effective.get(ProjectContexts.KEY));
        for (var context : contexts) {
            for (var rule : context.digests()) {
                String error = rule.error(required);
                if (error == null) limit = Math.max(limit, channels.required(rule));
                if (error != null) return UserSettingsResource.badRequest(context.name() + " / " + rule.name + " — " + error);
            }
            for (NotificationAction action : NotificationAction.values()) {
                if (!context.isEnabled(action)) continue;
                if (action.isJsmComment()) {
                    if (!context.separateJsm()) continue;
                    if ("none".equals(context.recipients(action)))
                        return UserSettingsResource.badRequest(action.title() + " — выберите получателей");
                } else if (action != NotificationAction.MENTION && !"true".equals(effective.get("features." + action.key()))) continue;
                if (required == null) return UserSettingsResource.badRequest("Выберите обязательный канал для активных действий");
                String prefix = "«" + (context.isDefault() ? "Остальные проекты" : context.name())
                        + "», «" + action.title() + "», " + required + " — ";
                if (context.template(ActionTemplates.templateKey(context.templateAction(action), required), k -> effective.getOrDefault(k, "")).isBlank()) {
                    return UserSettingsResource.badRequest(prefix + "заполните основной шаблон");
                }
                if (action.carriesCommentText() && context.template(ActionTemplates.templateKeyNoText(context.templateAction(action), required),
                        k -> effective.getOrDefault(k, "")).isBlank()) {
                    return UserSettingsResource.badRequest(prefix + "заполните шаблон без текста комментария");
                }
            }
        }
        if (limit > channels.limit()) updates.put(DigestChannels.LIMIT, Integer.toString(limit));
        // Период отключения исключаем даже при простое всего кластера. Во время простоя узлы
        // не обновляют время последнего обхода.
        if ("false".equals(updates.get(UserAccess.DISABLED)) && "true".equals(saved.get(UserAccess.DISABLED))) {
            updates.put(ru.my.impl.TaskDigestJob.COVERAGE_START, Long.toString(System.currentTimeMillis()));
        }
        if (!service.setAllIfUnchanged(validationKeys(saved), updates)) {
            return Response.status(409).entity(Map.of("error", "Настройки изменились. Обновите страницу и повторите сохранение.")).build();
        }

        return Response.noContent().build();
    }

    /**
     * Отправляет пробное сообщение выбранному адресату до включения канала. Использует значения из формы
     * и дополняет их сохранёнными настройками. После успеха записывает только отпечаток проверенной
     * конфигурации.
     *
     * @param request параметры канала, адресат и способ поиска для пробной отправки
     * @return {@code 200} с полем {@code message} — что именно произошло, {@code 400} с полем
     *     {@code error} — текст ошибки канала
     */
    @POST
    @Path("/test")
    public Response test(ChannelTestDto request) {
        log.debug("Проверочная отправка: канал {}",
                request == null ? "не указан" : request.getChannel());
        ApplicationUser user = authContext.getLoggedInUser();
        if (user == null) return UserSettingsResource.unauthorized();
        if (!globalPermissionManager.hasPermission(GlobalPermissionKey.ADMINISTER, user)) return UserSettingsResource.forbidden();
        if (!UserAccess.allows(adminSettingsService, user)) return UserSettingsResource.forbidden();
        if (request == null || request.getChannel() == null) return UserSettingsResource.badRequest("Канал не указан");

        NotificationChannel channel;
        try {
            channel = NotificationChannel.valueOf(request.getChannel());
        } catch (IllegalArgumentException e) {
            return UserSettingsResource.badRequest("Неизвестный канал: " + request.getChannel());
        }
        NotificationSender sender = senders.get(channel);
        if (sender == null) {
            return UserSettingsResource.badRequest("Для канала " + channel + " нет отправщика");
        }

        String type = request.getRecipientType() == null || request.getRecipientType().isBlank()
                ? "me" : request.getRecipientType().trim();
        String target = request.getRecipient() == null ? "" : request.getRecipient().trim();
        Map<String, String> saved = adminSettingsService.snapshot();
        Map<String, String> settings = new LinkedHashMap<>(formSettings(request.getSettings()));
        for (String key : configKeys(channel)) {
            if (!settings.containsKey(key) || settings.get(key).isBlank()) {
                settings.put(key, saved.getOrDefault(key, ""));
            }
        }
        if (channel == NotificationChannel.MATTERMOST) {
            for (String key : List.of(TestingSettings.ENV, TestingSettings.STRIP, TestingSettings.PREFIX)) {
                if (saved.containsKey(key)) settings.putIfAbsent(key, saved.get(key));
            }
        }
        normalizeServerUrls(settings);
        settings = Map.copyOf(settings);
        // Пробная отправка использует адрес из несохранённой формы. Проверяем его до HTTP-запроса по тем
        // же правилам, что и при сохранении.
        Response invalidDomain = validateDomain(ChannelKeys.MATTERMOST_DOMAIN,
                settings.get(ChannelKeys.MATTERMOST_DOMAIN));
        if (invalidDomain != null) {
            return invalidDomain;
        }
        // Проверяем и доставку, и разметку конкретного канала. Для Mattermost нужен Markdown, для
        // Telegram и письма нужны разные варианты HTML.
        String message = TestMessages.forChannel(channel, user.getDisplayName());

        try {
            switch (type) {
                case "me" -> sender.sendTest(user, message, settings);
                case "user" -> {
                    ApplicationUser recipient = resolveUser(target);
                    if (recipient == null) {
                        return UserSettingsResource.badRequest("Пользователь Jira не найден: " + target);
                    }
                    if (!UserAccess.allows(adminSettingsService, recipient)) return UserSettingsResource.forbidden();
                    sender.sendTest(recipient, message, settings);
                }
                case "chatId" -> {
                    if (channel != NotificationChannel.TELEGRAM || !UserSettingsResource.CHAT_ID.matcher(target).matches()) {
                        return UserSettingsResource.badRequest("Укажите числовой Chat ID для Telegram");
                    }
                    sender.sendTestTo(target, message, settings);
                }
                case "email" -> {
                    if (!EMAIL.matcher(target).matches()) {
                        return UserSettingsResource.badRequest("Это не похоже на адрес почты: " + target);
                    }
                    sender.sendTestTo(target, message, settings);
                }
                default -> {
                    return UserSettingsResource.badRequest("Неизвестный получатель проверки: " + type);
                }
            }
        } catch (UnsupportedOperationException e) {
            return UserSettingsResource.badRequest(e.getMessage());
        } catch (Exception e) {
            log.warn("Проверка канала {} не удалась: {}", channel, e.getMessage());
            return UserSettingsResource.badRequest(
                    e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        // Запоминаем проверенную конфигурацию. При включении канала сравним её с отправленными на
        // сохранение значениями.
        adminSettingsService.set(testedKey(channel), fingerprint(channel, settings, saved));

        return Response.ok(Map.of("message", channel == NotificationChannel.EMAIL
                ? "Письмо поставлено в очередь Jira — проверьте ящик"
                : "Сообщение отправлено — проверьте " + channel)).build();
    }

    /**
     * Хранит отпечаток последней успешной проверки канала. Только сервер может записать этот ключ после
     * пробной отправки. Форма не получает его и не может подменить через PUT.
     *
     * @param channel канал, для которого выполняется операция
     * @return служебный ключ отметки об успешной проверке
     */
    public static String testedKey(NotificationChannel channel) {
        return channel.name().toLowerCase(Locale.ROOT) + ".testedConfig";
    }

    /**
     * Ключи настроек канала, кроме флага включённости: по ним считается отпечаток.
     * У email своих ключей нет — его отпечаток одинаков всегда, и это верно:
     * проверять там нечего, кроме самой отправки через почту Jira.
     *
     * @param channel канал, для которого выполняется операция
     * @return ключи параметров, от которых зависит результат проверки канала
     */
    private static List<String> configKeys(NotificationChannel channel) {
        String prefix = channel.name().toLowerCase(Locale.ROOT) + ".";
        List<String> keys = new ArrayList<>();
        for (String key : KNOWN_KEYS) {
            if (key.startsWith(prefix) && !key.equals(channel.enabledKey()) && !isIsSetKey(key)) {
                keys.add(key);
            }
        }
        return keys;
    }

    /**
     * Отпечаток конфигурации канала: SHA-256 от «ключ=значение» в порядке ключей.
     * Нужен, чтобы отметка «проверено» относилась именно к проверенным значениям —
     * иначе админ проверил бы рабочий токен, а включил канал с другим.
     * Хеш односторонний, поэтому секреты в настройках он не раскрывает.
     *
     * @param channel канал, для которого выполняется операция
     * @param overrides значения, которые переопределяют сохранённые (форма или тело PUT)
     * @param saved снимок общих настроек до применения изменений
     * @return отпечаток проверяемой конфигурации для сравнения при включении канала
     */
    private String fingerprint(NotificationChannel channel, Map<String, String> overrides, Map<String, String> saved) {
        StringBuilder canonical = new StringBuilder();
        for (String key : configKeys(channel)) {
            String value = overrides.get(key);
            if (value == null || value.isBlank()) {
                value = saved.getOrDefault(key, "");
            }
            canonical.append(key).append('=').append(value).append('\n');
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            // Если вычислить отпечаток не удалось, подтвердить проверку нельзя. Оставляем канал без
            // разрешения на включение.
            throw new IllegalStateException("Нет SHA-256 для отпечатка настроек канала", e);
        }
    }

    /**
     * Определяет, пытается ли клиент включить канал с непроверенными параметрами. Для уже работающего
     * канала обычное изменение настроек не считается новым включением.
     *
     * @param saved снимок общих настроек до применения изменений
     * @return ответ 400 или {@code null}, если включать можно
     */
    private static Map<String, String> validationKeys(Map<String, String> saved) {
        Map<String, String> expected = new LinkedHashMap<>();
        expected.put(ProjectContexts.KEY, saved.get(ProjectContexts.KEY));
        for (String key : KNOWN_KEYS) expected.put(key, saved.get(key));
        for (NotificationChannel channel : NotificationChannel.values()) expected.put(testedKey(channel), saved.get(testedKey(channel)));
        return expected;
    }

    /**
     * Сверяет отпечатки каналов, которые администратор включает в этом запросе. Проверка должна
     * относиться к тем же параметрам подключения.
     *
     * @param body проверяемые изменения общих настроек
     * @param saved снимок общих настроек до применения изменений
     * @return ответ об ошибке или {@code null}, если включение допустимо
     */
    private Response requireSuccessfulTest(Map<String, String> body, Map<String, String> saved) {
        for (NotificationChannel channel : NotificationChannel.values()) {
            boolean turningOn = "true".equals(body.get(channel.enabledKey()))
                    && !Boolean.parseBoolean(saved.getOrDefault(channel.enabledKey(), "false"));
            if (!turningOn) {
                continue;
            }
            String tested = saved.getOrDefault(testedKey(channel), "");
            if (!fingerprint(channel, body, saved).equals(tested)) {
                return UserSettingsResource.badRequest("Отправьте проверку канала "
                        + channel + " с этими настройками — без успешной проверки включить его нельзя");
            }
        }
        return null;
    }

    /**
     * Значения с формы, которые разрешено использовать в проверке: только известные
     * ключи настроек. Всё остальное игнорируется, чтобы через проверку нельзя было
     * подсунуть произвольную настройку.
     *
     * @param fromForm параметры подключения из черновика формы
     * @return разрешённые параметры пробной отправки
     */
    private static Map<String, String> formSettings(Map<String, String> fromForm) {
        if (fromForm == null) {
            return Map.of();
        }
        Map<String, String> allowed = new LinkedHashMap<>();
        fromForm.forEach((key, value) -> {
            if (KNOWN_KEYS.contains(key) && value != null && !value.isBlank()) {
                allowed.put(key, value);
            }
        });
        return Map.copyOf(allowed);
    }

    /**
     * Проверяет имена параметров до сохранения шаблона. Опечатка в регистре оставила бы в сообщении
     * получателя буквальный текст вроде {@code {issuekey}}.
     *
     * @param key ключ настройки
     * @param value введённое значение настройки
     * @return ответ 400 при ошибке или {@code null}, если проверять нечего
     */
    static Response validateTemplate(String key, String value) {
        NotificationAction action = ActionTemplates.actionOfTemplateKey(key);
        if (action == null || value == null || value.isBlank()) {
            return null;
        }
        List<String> unknown = ActionTemplates.unknownPlaceholders(value, action);
        if (unknown.isEmpty()) {
            return null;
        }
        return UserSettingsResource.badRequest(
                "Неизвестные плейсхолдеры в шаблоне '" + key + "': " + String.join(", ", unknown)
                        + ". Допустимые: " + String.join(", ", action.placeholders()));
    }

    /**
     * Значение по умолчанию для ключа, которого нет в базе.
     * <p>
     * Для булевых ключей нужен явный ответ: клиент отправляет
     * полученное значение обратно, и {@code ""} не прошло бы валидацию PUT.
     *
     * @param key ключ настройки
     * @param saved снимок общих настроек до применения изменений
     * @return начальное значение для формы при отсутствии сохранённого ключа
     */
    private String defaultFor(String key, Map<String, String> saved) {
        if (DigestChannels.MAP.equals(key)) return "{}";
        if (DigestChannels.LIMIT.equals(key)) return "5";
        if (UserAccess.DISABLED.equals(key)) {
            return String.valueOf(!"true".equals(saved.get(UserAccess.ALL))
                    && saved.getOrDefault(UserAccess.KEY, "").isBlank());
        }
        if (NotificationChannel.REQUIRED_KEY.equals(key)) {
            return "true".equals(saved.get(NotificationChannel.MATTERMOST.enabledKey())) ? "MATTERMOST" : "";
        }
        if (TestingSettings.ENV.equals(key)) return TestingSettings.PROD;
        if (TestingSettings.PREFIX.equals(key)) return "stg";
        if (BOOLEAN_KEYS.contains(key)) {
            return "false";
        }
        if (CommentTextMode.KEY.equals(key)) return CommentTextMode.USER.key();
        return "";
    }

    /**
     * Ищет пользователя по логину, а если не нашёлся — по ключу: администратор
     * копирует то, что видит в профиле, а это разные строки.
     *
     * @param nameOrKey логин или ключ пользователя Jira
     * @return пользователь Jira или {@code null}, если оба способа поиска не дали результата
     */
    private ApplicationUser resolveUser(String nameOrKey) {
        if (nameOrKey.isEmpty()) {
            return null;
        }
        ApplicationUser found = userManager.getUserByName(nameOrKey);
        return found != null ? found : userManager.getUserByKey(nameOrKey);
    }

    /**
     * Убирает завершающие косые черты в адресе подключения. Оставляет одиночную черту для проверки
     * ошибочного адреса.
     *
     * @param settings изменяемые параметры подключения из формы
     */
    private static void normalizeServerUrls(Map<String, String> settings) {
        settings.computeIfPresent(ChannelKeys.MATTERMOST_DOMAIN, (key, value) -> {
            String url = value.trim();
            int end = url.length();
            while (end > 0 && url.charAt(end - 1) == '/') end--;
            // Одиночная косая черта обозначает некорректный адрес. Удаление её до проверки превратит
            // ошибку ввода в команду очистить поле.
            return end == 0 ? url : url.substring(0, end);
        });
    }

    /**
     * Домен Mattermost должен быть абсолютным URL: {@code URI.create(domain + path)}
     * на пустом или относительном значении бросает {@link IllegalArgumentException},
     * и в логе отправки это выглядит как «неизвестная ошибка» вместо внятной причины.
     *
     * @param key ключ настройки
     * @param value введённое значение настройки
     * @return ответ об ошибке адреса или {@code null}, если запрос допустим
     */
    private static Response validateDomain(String key, String value) {
        if (!ChannelKeys.MATTERMOST_DOMAIN.equals(key) || value == null || value.isBlank()) {
            return null;
        }
        if (DOMAIN.matcher(value.trim()).matches()) {
            return null;
        }
        return UserSettingsResource.badRequest(
                "Домен Mattermost должен начинаться с http:// или https:// и не содержать пробелов");
    }

    /**
     * Принимает только режимы из {@link CommentTextMode}. При неизвестном значении форма должна показать
     * ошибку до сохранения.
     *
     * @param key ключ настройки
     * @param value введённое значение настройки
     * @return ответ об ошибке режима или {@code null}, если запрос допустим
     */
    private static Response validateCommentTextMode(String key, String value) {
        if (!CommentTextMode.KEY.equals(key) || value == null || value.isBlank()) {
            return null;
        }
        if (CommentTextMode.byKey(value) != null) {
            return null;
        }
        return UserSettingsResource.badRequest(
                "Недопустимое значение для '" + key + "': ожидается 'hidden', 'shown' или 'user'");
    }

    /**
     * Распознаёт пустое значение переключателя из формы, открытой до обновления. Старый клиент мог
     * вернуть пустую строку для отсутствующего ключа. Пропускаем такую правку, чтобы не менять
     * действующее значение.
     *
     * @param key ключ настройки
     * @param value введённое значение настройки
     * @return {@code true}, если для переключателя передано пустое значение
     */
    private static boolean isBlankBoolean(String key, String value) {
        return BOOLEAN_KEYS.contains(key) && (value == null || value.isBlank());
    }

    /**
     * Распознаёт производные признаки наличия секретов. Их нельзя изменять через общую запись формы.
     *
     * @param key ключ настройки
     * @return {@code true}, если ключ обозначает доступный только для чтения признак
     */
    private static boolean isIsSetKey(String key) {
        String candidate = key.endsWith(IS_SET_SUFFIX)
                ? key.substring(0, key.length() - IS_SET_SUFFIX.length())
                : null;
        return candidate != null && SECRETS.contains(candidate);
    }
}
