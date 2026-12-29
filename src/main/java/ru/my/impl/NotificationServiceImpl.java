package ru.my.impl;

import com.atlassian.jira.issue.CustomFieldManager;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.comments.Comment;
import com.atlassian.jira.issue.comments.CommentManager;
import com.atlassian.jira.issue.comments.CommentPermissionManager;
import com.atlassian.jira.issue.watchers.WatcherManager;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.api.AdminSettingsService;
import ru.my.api.DelegationService;
import ru.my.api.MessageFormatter;
import ru.my.api.NotificationSender;
import ru.my.api.NotificationService;
import ru.my.api.UserSettingsService;
import ru.my.model.CommentScope;
import ru.my.impl.util.NotificationErrors;
import ru.my.model.DiffResult;
import ru.my.model.DeliveryProgress;
import ru.my.model.NotificationDeliveryException;
import ru.my.model.NotificationAction;
import ru.my.model.NotificationChannel;
import ru.my.model.UserSettings;

import javax.inject.Inject;
import javax.inject.Named;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import ru.my.model.ActionTemplates;
import ru.my.model.CommentTextMode;
import ru.my.model.ProjectContext;
import ru.my.model.ProjectContexts;
import ru.my.model.WatchedFields;
import ru.my.model.TestingSettings;

import static ru.my.impl.util.NotificationErrors.login;

/**
 * Выбирает получателей и каналы для уведомлений о действиях и об изменениях полей.
 * <p>
 * Сначала сервис определяет исходных адресатов. После делегирования несколько адресатов могут указывать
 * на одного коллегу. Сервис объединяет такие записи и проверяет права фактического получателя. Для
 * прямого упоминания с ограниченным доступом предусмотрено отдельное сообщение без данных задачи.
 * <p>
 * Для каждого канала сервис выбирает {@link MessageFormatter} и {@link NotificationSender}. Ошибка
 * одного канала не прерывает остальные отправки. При повторе {@link DeliveryProgress} позволяет
 * пропустить уже подтверждённые доставки.
 */
@Named
@ExportAsService(NotificationService.class)
public class NotificationServiceImpl implements NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationServiceImpl.class);

    private final JsmAccess jsm;
    private final WatcherManager watcherManager;
    private final CustomFieldManager customFieldManager;
    private final PermissionManager permissionManager;
    private final CommentManager commentManager;
    private final CommentPermissionManager commentPermissionManager;
    private final UserSettingsService userSettingsService;
    private final DelegationService delegationService;
    private final AdminSettingsService adminSettingsService;

    private final Map<NotificationChannel, MessageFormatter> formatters;
    private final Map<NotificationChannel, NotificationSender> senders;

    /**
     * Собирает службы отбора получателей и доставки. При обработке события сервис использует
     * зарегистрированные для каждого канала компоненты.
     *
     * @param watcherManager служба чтения списка наблюдателей задачи
     * @param customFieldManager справочник пользовательских полей Jira
     * @param permissionManager проверка прав пользователя Jira
     * @param commentManager служба чтения комментариев Jira
     * @param commentPermissionManager проверка доступа к комментариям с ограничением по группе или
     *     роли
     * @param userSettingsService служба чтения личных настроек получателей
     * @param delegationService служба выбора получателей на время замещения
     * @param adminSettingsService общие настройки плагина и каналов доставки
     * @param formatters средства подготовки текста по каналам
     * @param senders доступные отправщики уведомлений
     * @param jsm служба проверки доступа к комментариям и порталу JSM
     */
    @Inject
    public NotificationServiceImpl(
            @ComponentImport WatcherManager watcherManager,
            @ComponentImport CustomFieldManager customFieldManager,
            @ComponentImport PermissionManager permissionManager,
            @ComponentImport CommentManager commentManager,
            @ComponentImport CommentPermissionManager commentPermissionManager,
            UserSettingsService userSettingsService,
            DelegationService delegationService,
            AdminSettingsService adminSettingsService,
            List<MessageFormatter> formatters,
            NotificationSenderRegistry senders, JsmAccess jsm) {
        this.jsm = jsm;
        this.watcherManager = watcherManager;
        this.customFieldManager = customFieldManager;
        this.permissionManager = permissionManager;
        this.commentManager = commentManager;
        this.commentPermissionManager = commentPermissionManager;
        this.userSettingsService = userSettingsService;
        this.delegationService = delegationService;
        this.adminSettingsService = adminSettingsService;
        this.formatters = buildFormatterMap(formatters);
        this.senders = senders.byChannel();
        log.info("Зарегистрированы каналы: форматтеры={}, отправщики={}",
                this.formatters.keySet(), this.senders.keySet());
    }

    /**
     * Позволяет тестам передать готовые наборы отправщиков и форматировщиков. Так можно проверить
     * отсутствие конкретного канала без запуска Spring.
     *
     * @param watcherManager служба чтения списка наблюдателей задачи
     * @param customFieldManager справочник пользовательских полей Jira
     * @param permissionManager проверка прав пользователя Jira
     * @param commentManager служба чтения комментариев Jira
     * @param commentPermissionManager проверка доступа к комментариям с ограничением по группе или
     *     роли
     * @param userSettingsService служба чтения личных настроек получателей
     * @param delegationService служба выбора получателей на время замещения
     * @param adminSettingsService общие настройки плагина и каналов доставки
     * @param formatters средства подготовки текста по каналам
     * @param senders доступные отправщики уведомлений
     * @param jsm служба проверки доступа к комментариям и порталу JSM
     */
    public NotificationServiceImpl(
            WatcherManager watcherManager,
            CustomFieldManager customFieldManager,
            PermissionManager permissionManager,
            CommentManager commentManager,
            CommentPermissionManager commentPermissionManager,
            UserSettingsService userSettingsService,
            DelegationService delegationService,
            AdminSettingsService adminSettingsService,
            Map<NotificationChannel, MessageFormatter> formatters,
            Map<NotificationChannel, NotificationSender> senders, JsmAccess jsm) {
        this.jsm = jsm;
        this.watcherManager = watcherManager;
        this.customFieldManager = customFieldManager;
        this.permissionManager = permissionManager;
        this.commentManager = commentManager;
        this.commentPermissionManager = commentPermissionManager;
        this.userSettingsService = userSettingsService;
        this.delegationService = delegationService;
        this.adminSettingsService = adminSettingsService;
        this.formatters = Map.copyOf(formatters);
        this.senders = Map.copyOf(senders);
    }

    /**
     * Индексирует форматировщики до начала рассылки. Канал сообщения определяет используемую
     * разметку.
     *
     * @param list список форматировщиков, зарегистрированных в Spring
     * @return форматировщики по каналам доставки
     */
    private static Map<NotificationChannel, MessageFormatter> buildFormatterMap(List<MessageFormatter> list) {
        Map<NotificationChannel, MessageFormatter> map = new EnumMap<>(NotificationChannel.class);
        for (MessageFormatter f : list) {
            MessageFormatter prev = map.put(f.channel(), f);
            if (prev != null) {
                log.warn("Конфликт форматтеров для канала {}: {} перезаписан {}",
                        f.channel(), prev.getClass().getSimpleName(), f.getClass().getSimpleName());
            }
        }
        return Map.copyOf(map);
    }

    /**
     * Отбирает поля для наблюдателей, затем применяет личные настройки и исключения предыдущих шагов.
     * Подтверждения сохраняются для каждой успешной отправки.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param diff изменения полей на момент события
     * @param exclude адресаты более приоритетного уведомления в этом событии
     * @param progress подтверждения и ограничения текущей попытки доставки
     */
    @Override
    public void processEvent(Issue issue, ApplicationUser author, DiffResult diff,
                             Collection<ApplicationUser> exclude, DeliveryProgress progress) {
        Objects.requireNonNull(progress, "progress");
        if (diff.isEmpty()) {
            log.debug("Задача {}: изменений нет, уведомление не формируем", issue.getKey());
            return;
        }
        if (!Boolean.parseBoolean(adminSettingsService.get(ActionTemplates.WATCHERS_ENABLED_KEY, "false"))) {
            log.debug("Задача {}: рассылка наблюдателям выключена администратором", issue.getKey());
            return;
        }

        // Фильтр групп полей влияет только на текст для наблюдателей. Назначение и смену статуса
        // определяем по полной истории, даже если администратор скрыл эти поля.
        DiffResult watched = WatchedFields.filter(adminSettingsService.get(WatchedFields.KEY, ""), diff);
        if (watched.isEmpty()) {
            log.debug("Задача {}: все изменённые поля исключены настройкой отслеживаемых полей",
                    issue.getKey());
            return;
        }
        if (formatters.isEmpty()) {
            log.warn("Нет зарегистрированных каналов доставки — уведомление по задаче {} пропущено",
                    issue.getKey());
            return;
        }

        List<ApplicationUser> watchers = watcherManager.getWatchers(issue, Locale.ROOT);

        // Читаем общие настройки каналов один раз. Все адресаты этого шага получают одинаковый набор
        // доступных каналов.
        Map<NotificationChannel, Boolean> channelCache = buildChannelCache();

        Set<String> excludedKeys = exclude.stream().map(ApplicationUser::getKey).collect(Collectors.toSet());

        List<Exception> failures = new ArrayList<>();
        Collection<Recipient> selected = collectRecipients(issue, author, watchers, RecipientSource.WATCHERS, false,
                CommentScope.NONE, null, failures, channelCache);

        // Построчное сравнение длинных значений зависит от канала и содержимого изменения. Сохраняем
        // результат для остальных адресатов с тем же форматом сообщения.
        Map<NotificationChannel, String> messages = new EnumMap<>(NotificationChannel.class);
        log.debug("Задача {}: наблюдателей {}, получателей после отбора {}, исключено ранее уведомлённых {}",
                issue.getKey(), watchers.size(), selected.size(), excludedKeys.size());

        for (Recipient r : selected) {
            checkInterrupted();
            // Уведомление о действии имеет приоритет. Если адресат уже получил его, пропускаем общее
            // сообщение об изменениях этого события.
            if (excludedKeys.contains(r.user().getKey())) {
                log.debug("{} уже получил уведомление о действии по задаче {}, изменения полей не дублируем",
                        login(r.user()), issue.getKey());
                continue;
            }
            sendToRecipient(issue, watched, r.user(), r.channels(), channelCache, messages, failures, progress);
        }
        requireDelivered(failures, List.of());
    }

    /**
     * Связывает диагностическое сообщение с действием, которое сейчас обрабатывает сервис.
     *
     * @param action действие, для которого формируется уведомление
     * @param message текст сообщения для канала или шаблон записи журнала
     * @param args значения для подстановки в сообщение журнала
     */
    private static void logAction(NotificationAction action, String message, Object... args) {
        if (action.isMention()) log.info(message, args);
        else log.debug(message, args);
    }

    /**
     * Проверяет правила проекта и доступ к комментарию перед подстановкой значений. Учитывает
     * подтверждения предыдущих попыток этого события.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param action действие, для которого формируется уведомление
     * @param recipients исходные получатели до делегирования
     * @param placeholders значения для подстановки по именам параметров без фигурных скобок
     * @param exclude адресаты более приоритетного уведомления в этом событии
     * @param scope ограничения комментария на момент события
     * @param progress подтверждения и ограничения текущей попытки доставки
     * @return получатели с доставкой хотя бы по одному каналу
     */
    @Override
    public List<ApplicationUser> processAction(Issue issue, ApplicationUser author, NotificationAction action,
                                               List<ApplicationUser> recipients, Map<String, String> placeholders,
                                               Collection<ApplicationUser> exclude, CommentScope scope, DeliveryProgress progress) {
        Objects.requireNonNull(progress, "progress");
        // Выбираем контекст один раз для задачи. Из него берём согласованные правила действия и
        // источники получателей.
        ProjectContext context = contextOf(issue, adminSettingsService);
        if (!AdminSettingsService.actionEnabled(adminSettingsService, action) || !context.isEnabled(action)) {
            logAction(action, "Задача {}: действие {} выключено в контексте проектов «{}»",
                    issue.getKey(), action, context.name());
            return List.of();
        }

        if (action.isJsmComment() && (!context.separateJsm() || !JsmAccess.isServiceDesk(issue)
                || scope == null || scope.commentId() == null
                || scope.isServiceDeskInternal() != (action == NotificationAction.INTERNAL_COMMENT
                        || action == NotificationAction.INTERNAL_MENTION))) return List.of();
        if (action.isMention() && (recipients == null || recipients.isEmpty())) return List.of();

        // Упоминание адресовано конкретному человеку. Явный список из события имеет приоритет над общими
        // правилами проекта.
        List<ApplicationUser> base = (recipients == null || recipients.isEmpty())
                ? IssueRecipients.resolve(context.recipients(action),
                        issue, watcherManager, customFieldManager)
                : recipients;

        Map<NotificationChannel, Boolean> channelCache = buildChannelCache();

        List<ApplicationUser> notified = new ArrayList<>();
        Set<String> excludedKeys = exclude.stream().map(ApplicationUser::getKey).collect(Collectors.toSet());

        // Для шаблона с текстом нужны разрешение администратора и доступное тело комментария. При
        // отсутствии любого из условий выбираем вариант без текста.
        CommentTextMode textMode = CommentTextMode.resolve(
                adminSettingsService.get(CommentTextMode.KEY, ""));

        // Доступа к задаче недостаточно для чтения комментария с ограничением по группе или роли.
        // Проверяем права каждого конечного адресата.
        Comment comment = commentOf(scope);
        if (scope != null && scope.commentId() != null && comment == null) {
            // Без исходного комментария нельзя проверить права на него. Если комментарий удалён,
            // прекращаем эту рассылку.
            logAction(action, "Задача {}: комментарий {} недоступен, уведомления о действии {} не рассылаем",
                    issue.getKey(), scope.commentId(), action);
            return List.of();
        }

        // После правки комментария прежний текст мог устареть. При повторе не показываем его и не
        // добавляем пользователей, которых упомянули только в новой редакции.
        String currentBody = comment == null ? null : comment.getBody();
        boolean changed = comment != null && scope.changedSinceEvent(currentBody);
        if (changed && action.isMention()) {
            List<String> current = ru.my.impl.util.MentionParser.parse(currentBody);
            base = base.stream().filter(user -> user != null &&
                    current.stream().anyMatch(login -> login.equalsIgnoreCase(user.getName()))).toList();
            if (base.isEmpty()) return List.of();
        }
        List<ApplicationUser> reserved = new ArrayList<>();
        // Загружаем данные автора из Jira. Так прямой вызов через OSGi использует тот же источник, что и
        // обработка события из очереди.
        placeholders = new LinkedHashMap<>(placeholders);
        ApplicationUser commentAuthor = comment == null ? null : comment.getAuthorApplicationUser();
        putUserFields(placeholders, "author", commentAuthor == null ? author : commentAuthor);
        putUserFields(placeholders, "reporter", issue.getReporter());
        if (action == NotificationAction.ASSIGNED && recipients != null && !recipients.isEmpty()) {
            // Проверяем назначение до подстановки делегатов. Иначе личность нового исполнителя может
            // подмениться получателем уведомления.
            putUserFields(placeholders, "assignee", recipients.get(0));
        }

        // За время ожидания в очереди автор мог ограничить доступ к комментарию. Учитываем ограничения,
        // действующие в момент отправки.
        boolean textAllowed = !changed && placeholders.containsKey("comment") && textMode != CommentTextMode.HIDDEN
                && (comment == null || !CommentVisibility.isRestrictedByLevel(comment));

        // Область действия задаёт администратор. Личный список проектов влияет только на уведомления об
        // изменениях полей.
        List<Exception> failures = new ArrayList<>();
        RecipientSource source = action.isMention()
                ? RecipientSource.MENTION : RecipientSource.ACTION;
        boolean allowSelf = author != null && ((action.isMention() && TestingSettings.allowSelfMention(adminSettingsService))
                || (action == NotificationAction.ASSIGNED && context.selfAssignment()));
        for (Recipient r : collectRecipients(issue, author, base, source, allowSelf, scope, comment, failures, channelCache)) {
            checkInterrupted();
            if (excludedKeys.contains(r.user().getKey())) {
                continue;
            }
            // При ошибке JSM доступ конкретного адресата остаётся неизвестным. Отмечаем сбой для повтора
            // и продолжаем проверять остальных.
            try {
                if (comment != null && JsmAccess.isServiceDesk(issue)
                        && !jsm.canRead(r.user(), comment, scope.isServiceDeskInternal())) continue;
                // В режиме SHOWN показ текста задаёт администратор. Личный выбор учитываем только в
                // режиме, который это разрешает.
                boolean withText = !r.linkOnly() && textAllowed
                        && (textMode == CommentTextMode.SHOWN || !r.settings().isCommentTextHidden());
                Map<String, String> values = new LinkedHashMap<>(placeholders);
                // В шаблоне без текста может остаться параметр комментария. Убираем само значение, чтобы
                // ошибка шаблона не раскрыла текст.
                if (!withText && values.containsKey("comment")) values.put("comment", "");
                putUserFields(values, "recipient", r.user());
                if (r.channels().isEmpty()) {
                    logAction(action, "Задача {}: {} пропущено для {}, в личных настройках не выбраны каналы",
                            issue.getKey(), action, login(r.user()));
                    continue;
                }
                boolean sent = false;
                int before = failures.size();
                // Список каналов может содержать повторы. Множество оставляет одну отправку на канал для
                // этого адресата.
                for (NotificationChannel channel : r.channels()) {
                    checkInterrupted();
                    if (Boolean.TRUE.equals(channelCache.get(channel))) {
                        sent |= sendAction(context, issue, action, channel, r.user(), values, withText, r.linkOnly(), failures, progress);
                    } else {
                        logAction(action, "Задача {}: {} пропущено для {}, канал {} отключён", issue.getKey(),
                                action, login(r.user()), channel);
                    }
                }
                // Ошибки применимых каналов уже собирает sendAction. Отсутствие подходящего шаблона само
                // по себе не требует повторной попытки.
                if (sent || failures.size() > before) reserved.add(r.user());
                if (sent) {
                    notified.add(r.user());
                }
            } catch (Exception e) {
                reserved.add(r.user());
                log.warn("Задача {}: уведомление о действии {} для {} не отправлено: {}",
                        issue.getKey(), action, login(r.user()), NotificationErrors.summarize(e));
                failures.add(NotificationErrors.context(action.title() + "; получатель " + login(r.user()), e));
            }
        }
        logAction(action, "Задача {}: {}, кандидатов {}, уведомлено {}, ошибок {}", issue.getKey(), action,
                base.size(), notified.size(), failures.size());
        if (!failures.isEmpty()) throw new NotificationDeliveryException(failures, notified, reserved);
        return List.copyOf(notified);
    }

    /**
     * Комментарий события — один запрос в БД на всю рассылку, а не на получателя.
     *
     * @param scope ограничения комментария на момент события
     * @return {@code null}, если комментария нет в событии или его удалили; ошибки чтения
     *     пробрасываются для повторной обработки события
     */
    private Comment commentOf(CommentScope scope) {
        if (scope == null || scope.commentId() == null) {
            return null;
        }
        try {
            return commentManager.getCommentById(scope.commentId());
        } catch (RuntimeException e) {
            log.debug("Комментарий {} не прочитан: {}", scope.commentId(), NotificationErrors.summarize(e));
            throw e;
        }
    }

    /**
     * Контекст проектов, по которому работают действия для этой задачи.
     * <p>
     * Статический и с сервисом в параметрах, потому что тем же контекстом
     * пользуется {@link IssueEventListener} при проверке закрывающего статуса:
     * правило выбора контекста должно быть одно на оба места.
     *
     * @param issue задача Jira, к которой относится событие
     * @param adminSettingsService общие настройки плагина и каналов доставки
     * @return контекст проекта с учётом категории и правил для остальных проектов
     */
    static ProjectContext contextOf(Issue issue, AdminSettingsService adminSettingsService) {
        var project = issue.getProjectObject();
        var category = project != null ? project.getProjectCategoryObject() : null;
        return ProjectContexts.resolve(
                ProjectContexts.parse(adminSettingsService.get(ProjectContexts.KEY, "")),
                project != null ? project.getKey() : null,
                category != null ? category.getId() : null);
    }

    /**
     * Добавляет параметры пользователя под именем его роли в шаблоне. Отдельные имена позволяют
     * одновременно вывести автора и конечного получателя.
     *
     * @param values значения для подстановки по именам параметров
     * @param role имя параметра пользователя, например {@code author}
     * @param user пользователь Jira, для которого выполняется проверка
     */
    static void putUserFields(Map<String, String> values, String role, ApplicationUser user) {
        String name = user == null ? "" : Objects.toString(user.getDisplayName(), "");
        values.put(role, name);
        values.put(role + ".displayName", name);
        values.put(role + ".email", user == null ? "" : Objects.toString(user.getEmailAddress(), ""));
        values.put(role + ".username", user == null ? "" : Objects.toString(user.getName(), ""));
    }

    /**
     * Проверяет подтверждение перед отправкой сообщения о действии. При повторной обработке прежнее
     * подтверждение также считается успехом.
     *
     * @param context настройки контекста проекта
     * @param issue задача Jira, к которой относится событие
     * @param action действие, для которого формируется уведомление
     * @param channel канал, для которого выполняется операция
     * @param recipient фактический получатель сообщения
     * @param placeholders значения для подстановки по именам параметров без фигурных скобок
     * @param withText разрешено ли включить текст комментария в сообщение
     * @param linkOnly ограничить ли сообщение ключом и ссылкой на задачу
     * @param failures ошибки, накопленные на предыдущих шагах обработки
     * @param progress подтверждения и ограничения текущей попытки доставки
     * @return {@code true}, если доставка подтверждена сейчас или ранее
     */
    private boolean sendAction(ProjectContext context, Issue issue, NotificationAction action, NotificationChannel channel,
                               ApplicationUser recipient, Map<String, String> placeholders,
                               boolean withText, boolean linkOnly, List<Exception> failures, DeliveryProgress progress) {
        String issueKey = issue.getKey();
        if (progress.delivered(action, channel, recipient.getKey())) return true;
        NotificationAction source = context.templateAction(action);
        String templateKey = action.carriesCommentText() && !withText
                ? ActionTemplates.templateKeyNoText(source, channel)
                : ActionTemplates.templateKey(source, channel);
        String template = context.template(templateKey, k -> adminSettingsService.get(k, ""));
        if (template.isBlank()) {
            logAction(action, "Задача {}: {} через {} пропущено, пустой шаблон {}", issueKey, action, channel, templateKey);
            return false;
        }
        NotificationSender sender = senders.get(channel);
        if (sender == null) {
            log.warn("Задача {}: нет отправителя для {}, действие {} пропущено", issueKey, channel, action);
            return false;
        }
        try {
            if (linkOnly) {
                // Оба шаблона могут раскрыть сведения о задаче. Для ограниченного сообщения формируем
                // отдельно и тему, и тело.
                String url = Objects.toString(placeholders.get("issueUrl"), "");
                String body = ActionTemplates.render("{issueKey} — {issueUrl}",
                        Map.of("issueKey", issueKey, "issueUrl", url), channel);
                deliver(sender, recipient, channel == NotificationChannel.EMAIL ? "Jira: " + issueKey : null, body);
            } else {
                String subject = subjectTemplate(context, source, channel);
                if (template.contains("{portalUrl}") || (subject != null && subject.contains("{portalUrl}"))) {
                    placeholders.computeIfAbsent("portalUrl", key ->
                            jsm.portalUrl(recipient, issue, placeholders.getOrDefault("issueUrl", "")));
                }
                deliver(sender, recipient, subject == null ? null : ActionTemplates.renderPlain(subject, placeholders),
                        ActionTemplates.render(template, placeholders, channel));
            }
            // Записываем успех сразу после возврата отправщика. Если прервать работу между этими
            // шагами, журнал не сможет отличить уже принятое каналом сообщение от неотправленного.
            progress.record(action, channel, recipient.getKey());
            log.info("Задача {}: {} отправлено через {} для {}", issueKey, action, channel, login(recipient));
            return true;
        } catch (Exception e) {
            log.warn("Задача {}: ошибка отправки {} через {} для {}: {}",
                    issueKey, action, channel, login(recipient), NotificationErrors.summarize(e));
            failures.add(NotificationErrors.delivery(action, channel, login(recipient), e));
            return false;
        }
    }

    /**
     * Выбирает тему письма из настроек действия. Если тема не задана, использует стандартную. Для чатов
     * настройка темы не нужна.
     *
     * @param context настройки контекста проекта
     * @param action действие, для которого формируется уведомление
     * @param channel канал, для которого выполняется операция
     * @return {@code null} для канала без темы
     */
    private String subjectTemplate(ProjectContext context, NotificationAction action, NotificationChannel channel) {
        if (channel != NotificationChannel.EMAIL) {
            return null;
        }
        String template = context.template(ActionTemplates.subjectKey(action), k -> adminSettingsService.get(k, ""));
        if (template == null || template.isBlank()) {
            template = ActionTemplates.DEFAULT_EMAIL_SUBJECT;
        }
        return template;
    }

    /**
     * Добавляет данные задачи в тему письма об изменениях полей. Так получатель может различить
     * уведомления в списке входящих.
     *
     * @param issue задача Jira, к которой относится событие
     * @param channel канал, для которого выполняется операция
     * @return {@code null} для канала без темы
     */
    private static String subjectFor(Issue issue, NotificationChannel channel) {
        if (channel != NotificationChannel.EMAIL) {
            return null;
        }
        return ActionTemplates.renderPlain(ActionTemplates.DEFAULT_EMAIL_SUBJECT,
                Map.of("issueKey", issue.getKey(),
                       "summary", issue.getSummary() == null ? "" : issue.getSummary()));
    }

    /**
     * Передаёт тему отдельно от тела письма. Для чатов вызывает обычный метод отправки, чтобы заголовок
     * не повторялся в сообщении.
     *
     * @param sender отправщик для выбранного канала
     * @param recipient фактический получатель сообщения
     * @param subject тема письма
     * @param message текст сообщения для канала или шаблон записи журнала
     */
    private static void deliver(NotificationSender sender, ApplicationUser recipient,
                                String subject, String message) {
        if (subject == null) {
            sender.send(recipient, message);
        } else {
            sender.send(recipient, subject, message);
        }
    }

    private enum RecipientSource { WATCHERS, MENTION, ACTION }

    /**
     * Отбирает итоговых получателей: отсеивает неактивных, автора события
     * применяет делегирование и дедуплицирует —
     * каждый получатель попадает в результат ровно один раз, даже если на него
     * делегировали несколько наблюдателей.
     * <p>
     * Исключение для упоминаний относится только к самому упомянутому пользователю.
     * Делегатам и остальным получателям по-прежнему нужен доступ к задаче.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param candidates исходные адресаты до проверки прав и делегирования
     * @param source источник получателей определяет правила доступа и фильтрации проектов
     * @param allowSelf разрешено ли уведомить автора о собственном действии
     * @param scope ограничения комментария события
     * @param comment сам комментарий или {@code null}, если событие не про комментарий
     * @param failures ошибки, накопленные на предыдущих шагах обработки
     * @param channelCache признаки доступности каналов для этой рассылки
     * @return уникальные адресаты с их настройками и ограничениями на текст сообщения
     */
    private Collection<Recipient> collectRecipients(Issue issue, ApplicationUser author,
                                                    List<ApplicationUser> candidates,
                                                    RecipientSource source, boolean allowSelf,
                                                    CommentScope scope, Comment comment, List<Exception> failures,
                                                    Map<NotificationChannel, Boolean> channelCache) {
        NotificationChannel required = NotificationChannel.required(
                adminSettingsService.get(NotificationChannel.REQUIRED_KEY, ""), channelCache::get);
        Map<String, Recipient> uniqueRecipients = new LinkedHashMap<>();

        boolean allowDelegation = (scope == null || !scope.blocksDelegation())
                && AdminSettingsService.delegationEnabled(adminSettingsService);

        for (ApplicationUser candidate : candidates) {
            checkInterrupted();
            try {
                collectCandidate(issue, author, candidate, source,
                        allowDelegation, allowSelf, required, comment, uniqueRecipients);
            } catch (Exception e) {
                // Проверка прав или настроек одного кандидата может завершиться ошибкой. Сохраняем её
                // для повтора и продолжаем отбор остальных адресатов.
                log.warn("Задача {}: кандидат {} пропущен из-за ошибки: {}",
                        issue.getKey(), login(candidate), NotificationErrors.summarize(e));
                failures.add(NotificationErrors.context("Отбор получателей; пользователь " + login(candidate), e));
            }
        }
        return uniqueRecipients.values();
    }

    /**
     * Разделяет настройки исходного адресата и фактического получателя. Область наблюдения определяет
     * владелец подписки. После делегирования проверяем права коллеги и выбираем его каналы. Ключ
     * коллеги в общей карте исключает повтор, даже если его выбрали несколько владельцев подписок.
     *
     * @param issue задача Jira, к которой относится событие
     * @param author инициатор события или {@code null}, если он неизвестен
     * @param candidate исходный адресат до применения делегирования
     * @param source источник адресата в правиле
     * @param allowDelegation разрешено ли перенаправление этого сообщения коллегам
     * @param allowSelf разрешено ли уведомить автора о собственном действии
     * @param required обязательный канал доставки или {@code null}, если он не задан
     * @param comment комментарий события для проверки доступа
     * @param uniqueRecipients уже выбранные получатели по ключам Jira
     */
    private void collectCandidate(Issue issue, ApplicationUser author, ApplicationUser candidate,
                                  RecipientSource source, boolean allowDelegation, boolean allowSelf, NotificationChannel required,
                                  Comment comment, Map<String, Recipient> uniqueRecipients) {
        if (!UserAccess.allows(adminSettingsService, candidate)) return;
        boolean isAuthor = author != null && Objects.equals(candidate.getKey(), author.getKey());
        if (isAuthor && allowSelf) {
            log.debug("Задача {}: разрешено самоуведомление для {}", issue.getKey(), login(candidate));
        }
        if (isAuthor && !allowSelf) {
            if (source == RecipientSource.WATCHERS) {
                log.debug("Задача {}: {} отсеян как автор изменения", issue.getKey(), login(candidate));
            } else {
                log.info("Задача {}: {} отсеян как автор, самоуведомление не разрешено", issue.getKey(), login(candidate));
            }
            return;
        }

        UserSettings candidateSettings = userSettingsService.getSettings(candidate);
        if (source == RecipientSource.WATCHERS && !isProjectIncluded(candidateSettings, issue)) {
            log.debug("{} отсеян: проект задачи {} не входит в его список проектов",
                    login(candidate), issue.getKey());
            return;
        }

        // Внутреннюю заметку направляем без делегирования. Полномочия агента Service Desk не переходят к
        // коллеге вместе с уведомлениями.
        List<ApplicationUser> effective = allowDelegation
                ? delegationService.getEffectiveRecipients(candidate).stream()
                        .filter(user -> UserAccess.allows(adminSettingsService, user)).toList()
                : List.of(candidate);
        // Если ни один делегат недоступен, возвращаемся к исходному получателю. Он проходит те же
        // проверки прав, что и остальные адресаты.
        if (effective.isEmpty()) effective = List.of(candidate);

        for (ApplicationUser recipient : effective) {
            if (uniqueRecipients.containsKey(recipient.getKey())) {
                continue;
            }
            // Повторно проверяем автора после делегирования. Иначе автор может получить собственный
            // комментарий как заместитель другого пользователя.
            if (!isAuthor && author != null && Objects.equals(recipient.getKey(), author.getKey())) {
                log.debug("Делегат {} отсеян: это автор изменения", login(recipient));
                continue;
            }
            boolean directMention = source == RecipientSource.MENTION && !JsmAccess.isServiceDesk(issue)
                    && Objects.equals(recipient.getKey(), candidate.getKey());
            boolean canBrowse = permissionManager.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, recipient);
            if (!directMention && !canBrowse) {
                log.debug("У {} нет прав на задачу {}, уведомление не отправляем",
                        login(recipient), issue.getKey());
                continue;
            }
            // Для прямого упоминания без доступа допускаются только ключ и ссылка. Ограничения
            // комментария по группе и роли проверяем и в этом случае.
            if (comment != null && (!directMention || CommentVisibility.isRestrictedByLevel(comment))
                    && !commentPermissionManager.hasBrowsePermission(recipient, comment)) {
                log.debug("У {} нет прав на комментарий по задаче {}, уведомление не отправляем",
                        login(recipient), issue.getKey());
                continue;
            }

            // Если получатель не изменился, его настройки уже загружены. Для делегата нужны собственные
            // параметры доставки.
            UserSettings recipientSettings = Objects.equals(recipient.getKey(), candidate.getKey())
                    ? candidateSettings
                    : userSettingsService.getSettings(recipient);

            if (!Objects.equals(recipient.getKey(), candidate.getKey())) {
                log.debug("{} получит уведомление вместо {} (делегирование)",
                        login(recipient), login(candidate));
            }
            // Добавляем обязательный канал только для текущей отправки. Личный выбор пользователя
            // сохраняется и не включает лишние каналы.
            Set<NotificationChannel> channels = new LinkedHashSet<>();
            if (recipientSettings.isEnabled()) channels.addAll(recipientSettings.getChannels());
            if (required != null) channels.add(required);
            uniqueRecipients.put(recipient.getKey(), new Recipient(recipient, recipientSettings, channels, !canBrowse));
        }
    }

    /**
     * Обходит каналы одного получателя с учётом общих переключателей. Ошибки собирает отдельно, чтобы
     * продолжить доставку остальным адресатам.
     *
     * @param issue задача Jira, к которой относится событие
     * @param diff изменения полей на момент события
     * @param recipient фактический получатель сообщения
     * @param channels выбранные каналы доставки
     * @param channelCache признаки доступности каналов для этой рассылки
     * @param messages готовые сообщения по каналам для повторного использования
     * @param failures ошибки, накопленные на предыдущих шагах обработки
     * @param progress подтверждения и ограничения текущей попытки доставки
     */
    private void sendToRecipient(Issue issue, DiffResult diff, ApplicationUser recipient,
                                 Set<NotificationChannel> channels, Map<NotificationChannel, Boolean> channelCache,
                                 Map<NotificationChannel, String> messages, List<Exception> failures,
                                 DeliveryProgress progress) {
        // Список каналов может содержать повторы. Множество оставляет одну отправку на канал для этого
        // адресата.
        for (NotificationChannel channel : channels) {
            checkInterrupted();
            if (Boolean.TRUE.equals(channelCache.get(channel))) {
                sendViaChannel(issue, diff, recipient, channel, messages, failures, progress);
            }
        }
    }

    /**
     * Проверяет подтверждение до подготовки текста. При первой отправке сохраняет результат
     * форматирования для других получателей этого канала.
     *
     * @param issue задача Jira, к которой относится событие
     * @param diff изменения полей на момент события
     * @param recipient фактический получатель сообщения
     * @param channel канал, для которого выполняется операция
     * @param messages готовые сообщения по каналам для повторного использования
     * @param failures ошибки, накопленные на предыдущих шагах обработки
     * @param progress подтверждения и ограничения текущей попытки доставки
     */
    private void sendViaChannel(Issue issue, DiffResult diff, ApplicationUser recipient,
                                NotificationChannel channel, Map<NotificationChannel, String> messages,
                                List<Exception> failures, DeliveryProgress progress) {
        if (progress.delivered(null, channel, recipient.getKey())) return;
        MessageFormatter formatter = formatters.get(channel);
        NotificationSender sender = senders.get(channel);

        if (formatter == null || sender == null) {
            log.warn("Задача {}: нет форматтера или отправителя для {}", issue.getKey(), channel);
            return;
        }

        try {
            String message = messages.computeIfAbsent(channel, c -> formatter.format(issue, diff));
            deliver(sender, recipient, subjectFor(issue, channel), message);
            progress.record(null, channel, recipient.getKey());
            log.info("Задача {}: уведомление отправлено {} через {}",
                    issue.getKey(), login(recipient), channel);
        } catch (Exception e) {
            log.warn("Задача {}: ошибка отправки уведомления через {} для {}: {}",
                    issue.getKey(), channel, login(recipient), NotificationErrors.summarize(e));
            failures.add(NotificationErrors.delivery(null, channel, login(recipient), e));
        }
    }

    /**
     * Читает признаки доступности каналов до обхода получателей. Число обращений к настройкам не зависит
     * от числа наблюдателей.
     *
     * @return признаки включения каналов для повторного использования при обходе получателей
     */
    private Map<NotificationChannel, Boolean> buildChannelCache() {
        Map<NotificationChannel, Boolean> cache = new EnumMap<>(NotificationChannel.class);
        for (NotificationChannel channel : NotificationChannel.values()) {
            cache.put(channel, adminSettingsService.isChannelEnabled(channel));
        }
        return cache;
    }

    /**
     * Сопоставляет проект задачи с личным фильтром наблюдателя. Специальный ключ разрешает все
     * проекты.
     *
     * @param settings личный фильтр исходного наблюдателя
     * @param issue задача Jira, к которой относится событие
     * @return {@code true}, если пользователь подписан на изменения этого проекта
     */
    private boolean isProjectIncluded(UserSettings settings, Issue issue) {
        List<String> projects = settings.getProjects();
        if (projects.contains("*")) {
            return true;
        }
        var project = issue.getProjectObject();
        if (project == null) {
            log.debug("getProjectObject() вернул null для задачи {}", issue.getKey());
            return false;
        }
        return projects.contains(project.getKey());
    }

    /**
     * Прерывает обработку перед следующим шагом доставки. Флаг прерывания остаётся доступным
     * вызывающему коду.
     *
     * @throws java.util.concurrent.CancellationException если поток получил сигнал прерывания
     */
    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new java.util.concurrent.CancellationException("Обработка уведомления прервана");
        }
    }

    /**
     * Передаёт накопленные сбои очереди после обхода адресатов. Успешные отправки при этом сохраняют
     * приоритет над следующими действиями.
     *
     * @param failures ошибки, накопленные на предыдущих шагах обработки
     * @param notified адресаты, для которых подтверждена хотя бы одна отправка
     */
    private static void requireDelivered(List<Exception> failures, List<ApplicationUser> notified) {
        if (!failures.isEmpty()) throw new NotificationDeliveryException(failures, notified);
    }

    /**
     * Связывает конечного получателя с его настройками и ограничением на содержание сообщения. После
     * делегирования эти данные могут отличаться от настроек исходного адресата.
     */
    private record Recipient(ApplicationUser user, UserSettings settings, Set<NotificationChannel> channels,
                             boolean linkOnly) {}
}
