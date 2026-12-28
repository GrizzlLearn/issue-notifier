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
 * Оркестратор уведомлений.
 * <p>
 * Pipeline обработки одного события:
 * <ol>
 *   <li>Проверяем diff — если пуст, выходим. Парсинг выполнен в потоке Jira-события.</li>
 *   <li>Снимаем кеш admin-флагов каналов один раз на всё событие.</li>
 *   <li>Обходим наблюдателей: пропускаем неактивных, автора события, отключённых,
 *       тех, кто не следит за этим проектом.</li>
 *   <li>Определяем эффективного получателя через делегирование.</li>
 *   <li>Дедуплицируем: каждый получатель обрабатывается ровно один раз,
 *       даже если на него делегировали несколько наблюдателей.</li>
 *   <li>Для каждого уникального получателя: проверяем его enabled,
 *       берём его каналы, форматируем и отправляем.</li>
 *   <li>Сбой одного канала не останавливает остальные.</li>
 * </ol>
 * <p>
 * Форматтеры ({@link MessageFormatter}) и отправщики ({@link NotificationSender})
 * инжектируются Spring-ом как {@code List<>} через конструктор: Spring собирает все
 * бины нужного типа из контекста плагина. Если их не окажется ни одного, контекст
 * не поднимется вовсе — обязательная зависимость на пустую коллекцию бросает
 * {@code NoSuchBeanDefinitionException}, так что через Spring карты пустыми не бывают.
 * Проверка на пустоту в {@link #processEvent} остаётся страховкой для тестового
 * конструктора. Карты строятся в конструкторе и после этого неизменяемы.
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

    /** Конструктор для unit-тестов — принимает готовые карты, обходя Spring-инжекцию. */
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

        // Группы полей, которые админ отключил, в сообщение не попадают. Фильтр стоит
        // только здесь: логика действий смотрит в changelog сама (исполнитель, статус),
        // и снятая галка «Прочие поля» не должна выключать уведомление о назначении.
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

        // admin-флаги читаются один раз на всё событие, а не на каждого получателя
        Map<NotificationChannel, Boolean> channelCache = buildChannelCache();

        Set<String> excludedKeys = exclude.stream().map(ApplicationUser::getKey).collect(Collectors.toSet());

        List<Exception> failures = new ArrayList<>();
        Collection<Recipient> selected = collectRecipients(issue, author, watchers, RecipientSource.WATCHERS, false,
                CommentScope.NONE, null, failures, channelCache);

        // текст сообщения одинаков для всех получателей канала, а построчный diff
        // считается алгоритмом LCS — форматируем один раз на канал, а не на получателя
        Map<NotificationChannel, String> messages = new EnumMap<>(NotificationChannel.class);
        log.debug("Задача {}: наблюдателей {}, получателей после отбора {}, исключено ранее уведомлённых {}",
                issue.getKey(), watchers.size(), selected.size(), excludedKeys.size());

        for (Recipient r : selected) {
            checkInterrupted();
            // тому, кому по этому событию уже ушло уведомление о действии,
            // второе сообщение об изменении полей не отправляем
            if (excludedKeys.contains(r.user().getKey())) {
                log.debug("{} уже получил уведомление о действии по задаче {}, изменения полей не дублируем",
                        login(r.user()), issue.getKey());
                continue;
            }
            sendToRecipient(issue, watched, r.user(), r.channels(), channelCache, messages, failures, progress);
        }
        requireDelivered(failures, List.of());
    }

    private static void logAction(NotificationAction action, String message, Object... args) {
        if (action.isMention()) log.info(message, args);
        else log.debug(message, args);
    }

    @Override
    public List<ApplicationUser> processAction(Issue issue, ApplicationUser author, NotificationAction action,
                                               List<ApplicationUser> recipients, Map<String, String> placeholders,
                                               Collection<ApplicationUser> exclude, CommentScope scope, DeliveryProgress progress) {
        Objects.requireNonNull(progress, "progress");
        // всё про «где и кому» лежит в контексте проектов задачи: одно чтение
        // настроек вместо чтения флага, области и получателей по отдельности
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

        // явный список получателей (например, упомянутые в комментарии) имеет
        // приоритет над настройкой — он относится к конкретному событию
        List<ApplicationUser> base = (recipients == null || recipients.isEmpty())
                ? IssueRecipients.resolve(context.recipients(action),
                        issue, watcherManager, customFieldManager)
                : recipients;

        Map<NotificationChannel, Boolean> channelCache = buildChannelCache();

        List<ApplicationUser> notified = new ArrayList<>();
        Set<String> excludedKeys = exclude.stream().map(ApplicationUser::getKey).collect(Collectors.toSet());

        // текст комментария запрещён администратором — или его нет в значениях,
        // например у комментария с ограничением по группе или роли
        CommentTextMode textMode = CommentTextMode.resolve(
                adminSettingsService.get(CommentTextMode.KEY, ""));

        // комментарий с ограничением по группе или роли виден не всем: каждый
        // получатель проверяется на право видеть именно этот комментарий, а не
        // только проект задачи
        Comment comment = commentOf(scope);
        if (scope != null && scope.commentId() != null && comment == null) {
            // комментарий удалён или не прочитан: рассказывать не о чем, а рассылка
            // без него молча осталась бы без проверки прав на него
            logAction(action, "Задача {}: комментарий {} недоступен, уведомления о действии {} не рассылаем",
                    issue.getKey(), scope.commentId(), action);
            return List.of();
        }

        // При повторе не рассылаем старый текст и не добавляем адресатов из новой редакции.
        String currentBody = comment == null ? null : comment.getBody();
        boolean changed = comment != null && scope.changedSinceEvent(currentBody);
        if (changed && action.isMention()) {
            List<String> current = ru.my.impl.util.MentionParser.parse(currentBody);
            base = base.stream().filter(user -> user != null &&
                    current.stream().anyMatch(login -> login.equalsIgnoreCase(user.getName()))).toList();
            if (base.isEmpty()) return List.of();
        }
        List<ApplicationUser> reserved = new ArrayList<>();
        // Поля автора берём из Jira и для прямых вызовов сервиса через OSGi.
        placeholders = new LinkedHashMap<>(placeholders);
        ApplicationUser commentAuthor = comment == null ? null : comment.getAuthorApplicationUser();
        putUserFields(placeholders, "author", commentAuthor == null ? author : commentAuthor);
        putUserFields(placeholders, "reporter", issue.getReporter());
        if (action == NotificationAction.ASSIGNED && recipients != null && !recipients.isEmpty()) {
            // Исполнитель из события назначения, до подстановки делегатов.
            putUserFields(placeholders, "assignee", recipients.get(0));
        }

        // Ограничение могло появиться, пока событие ждало в очереди.
        boolean textAllowed = !changed && placeholders.containsKey("comment") && textMode != CommentTextMode.HIDDEN
                && (comment == null || !CommentVisibility.isRestrictedByLevel(comment));

        // Пользовательский фильтр проектов здесь не применяется: он относится
        // к наблюдению за изменениями задач, а область действий задаёт администратор.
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
            // Техническая ошибка JSM оставляет доставку на повтор только для этого адресата.
            try {
                if (comment != null && JsmAccess.isServiceDesk(issue)
                        && !jsm.canRead(r.user(), comment, scope.isServiceDeskInternal())) continue;
                // в режиме SHOWN личная настройка не спрашивается: текст получают все
                boolean withText = !r.linkOnly() && textAllowed
                        && (textMode == CommentTextMode.SHOWN || !r.settings().isCommentTextHidden());
                Map<String, String> values = new LinkedHashMap<>(placeholders);
                // Не раскрываем комментарий даже при ошибке в шаблоне без текста.
                if (!withText && values.containsKey("comment")) values.put("comment", "");
                putUserFields(values, "recipient", r.user());
                if (r.channels().isEmpty()) {
                    logAction(action, "Задача {}: {} пропущено для {}, в личных настройках не выбраны каналы",
                            issue.getKey(), action, login(r.user()));
                    continue;
                }
                boolean sent = false;
                int before = failures.size();
                // Set защищает от двойной отправки при дублях в List<NotificationChannel>
                for (NotificationChannel channel : r.channels()) {
                    checkInterrupted();
                    if (Boolean.TRUE.equals(channelCache.get(channel))) {
                        sent |= sendAction(context, issue, action, channel, r.user(), values, withText, r.linkOnly(), failures, progress);
                    } else {
                        logAction(action, "Задача {}: {} пропущено для {}, канал {} отключён", issue.getKey(),
                                action, login(r.user()), channel);
                    }
                }
                // sendAction добавляет ошибку только для применимого шаблона и канала.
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
     * @return {@code null}, если комментария нет в событии или его удалили;
     *         ошибки чтения пробрасываются для повторной обработки события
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
     */
    static ProjectContext contextOf(Issue issue, AdminSettingsService adminSettingsService) {
        var project = issue.getProjectObject();
        var category = project != null ? project.getProjectCategoryObject() : null;
        return ProjectContexts.resolve(
                ProjectContexts.parse(adminSettingsService.get(ProjectContexts.KEY, "")),
                project != null ? project.getKey() : null,
                category != null ? category.getId() : null);
    }

    static void putUserFields(Map<String, String> values, String role, ApplicationUser user) {
        String name = user == null ? "" : Objects.toString(user.getDisplayName(), "");
        values.put(role, name);
        values.put(role + ".displayName", name);
        values.put(role + ".email", user == null ? "" : Objects.toString(user.getEmailAddress(), ""));
        values.put(role + ".username", user == null ? "" : Objects.toString(user.getName(), ""));
    }

    /** @return {@code true} — сообщение ушло; иначе шаблон пуст, канала нет или отправка упала. */
    // В логах — ключ пользователя, а не имя и не email: WARN в issue-notifier.log доступен
    // всем, кто читает логи, а связка «кто получает уведомления + его email» лишняя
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
                // Не используем ни тему, ни тело из настроек: оба могут содержать данные задачи.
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
     * Тема письма для действия: настроенная администратором либо дефолтная.
     * Остальные каналы темы не имеют, и настройку для них мы не читаем — это
     * лишний запрос на каждый канал и каждого получателя.
     *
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
     * Тема письма об изменениях полей. Раньше у всех таких писем была одна
     * константа, и по ящику нельзя было понять, какая задача изменилась.
     *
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
     * Отправка: с темой — только туда, где тема есть. У чатов вызываем обычный
     * {@code send}, чтобы канал не получал параметр, которого у него не бывает.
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
     * @param source источник получателей определяет правила доступа и фильтрации проектов
     * @param scope   ограничения комментария события
     * @param comment сам комментарий или {@code null}, если событие не про комментарий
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
                // сбой у одного кандидата (чтение настроек, делегирование, права)
                // не должен стоить уведомлений всем остальным
                log.warn("Задача {}: кандидат {} пропущен из-за ошибки: {}",
                        issue.getKey(), login(candidate), NotificationErrors.summarize(e));
                failures.add(NotificationErrors.context("Отбор получателей; пользователь " + login(candidate), e));
            }
        }
        return uniqueRecipients.values();
    }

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

        // внутренний комментарий Service Desk делегату не уходит: право видеть
        // его даёт роль агента, а делегат её не обязан иметь
        List<ApplicationUser> effective = allowDelegation
                ? delegationService.getEffectiveRecipients(candidate).stream()
                        .filter(user -> UserAccess.allows(adminSettingsService, user)).toList()
                : List.of(candidate);
        // Все делегаты удалены, деактивированы или лишены доступа к плагину.
        if (effective.isEmpty()) effective = List.of(candidate);

        for (ApplicationUser recipient : effective) {
            if (uniqueRecipients.containsKey(recipient.getKey())) {
                continue;
            }
            // автор отсеивается и среди делегатов: иначе B, которому A делегировал
            // уведомления, получал бы сообщение о своём же комментарии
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
            // Прямое упоминание без доступа получает только ключ и ссылку.
            // Ограничения комментария по группе и роли остаются в силе.
            if (comment != null && (!directMention || CommentVisibility.isRestrictedByLevel(comment))
                    && !commentPermissionManager.hasBrowsePermission(recipient, comment)) {
                log.debug("У {} нет прав на комментарий по задаче {}, уведомление не отправляем",
                        login(recipient), issue.getKey());
                continue;
            }

            // переиспользуем настройки кандидата, если делегирования нет
            UserSettings recipientSettings = Objects.equals(recipient.getKey(), candidate.getKey())
                    ? candidateSettings
                    : userSettingsService.getSettings(recipient);

            if (!Objects.equals(recipient.getKey(), candidate.getKey())) {
                log.debug("{} получит уведомление вместо {} (делегирование)",
                        login(recipient), login(candidate));
            }
            // Обязательная доставка не меняет личный выбор и не включает другие каналы.
            Set<NotificationChannel> channels = new LinkedHashSet<>();
            if (recipientSettings.isEnabled()) channels.addAll(recipientSettings.getChannels());
            if (required != null) channels.add(required);
            uniqueRecipients.put(recipient.getKey(), new Recipient(recipient, recipientSettings, channels, !canBrowse));
        }
    }

    private void sendToRecipient(Issue issue, DiffResult diff, ApplicationUser recipient,
                                 Set<NotificationChannel> channels, Map<NotificationChannel, Boolean> channelCache,
                                 Map<NotificationChannel, String> messages, List<Exception> failures,
                                 DeliveryProgress progress) {
        // Set защищает от двойной отправки при дублях в List<NotificationChannel>
        for (NotificationChannel channel : channels) {
            checkInterrupted();
            if (Boolean.TRUE.equals(channelCache.get(channel))) {
                sendViaChannel(issue, diff, recipient, channel, messages, failures, progress);
            }
        }
    }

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
     * Снимает флаги включённости каналов один раз на событие.
     * Защищает от N×M запросов в БД при большом числе наблюдателей.
     */
    private Map<NotificationChannel, Boolean> buildChannelCache() {
        Map<NotificationChannel, Boolean> cache = new EnumMap<>(NotificationChannel.class);
        for (NotificationChannel channel : NotificationChannel.values()) {
            cache.put(channel, adminSettingsService.isChannelEnabled(channel));
        }
        return cache;
    }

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

    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new java.util.concurrent.CancellationException("Обработка уведомления прервана");
        }
    }

    private static void requireDelivered(List<Exception> failures, List<ApplicationUser> notified) {
        if (!failures.isEmpty()) throw new NotificationDeliveryException(failures, notified);
    }

    /** Пара (получатель, его настройки) для однократной отправки. */
    private record Recipient(ApplicationUser user, UserSettings settings, Set<NotificationChannel> channels,
                             boolean linkOnly) {}
}
