package ru.my.test.impl;

import ru.my.impl.IssueRecipients;
import ru.my.impl.JsmAccess;
import ru.my.impl.NotificationServiceImpl;
import ru.my.impl.UserAccess;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.CustomFieldManager;
import com.atlassian.jira.issue.comments.Comment;
import com.atlassian.jira.issue.comments.CommentManager;
import com.atlassian.jira.issue.comments.CommentPermissionManager;
import com.atlassian.jira.issue.watchers.WatcherManager;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.security.PermissionManager;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.user.MockApplicationUser;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import ru.my.api.AdminSettingsService;
import ru.my.api.DelegationService;
import ru.my.api.MessageFormatter;
import ru.my.api.NotificationSender;
import ru.my.api.UserSettingsService;
import ru.my.model.DiffResult;
import ru.my.model.NotificationAction;
import ru.my.model.NotificationChannel;
import ru.my.model.UserSettings;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import ru.my.model.ActionTemplates;
import ru.my.model.CommentScope;
import ru.my.model.CommentTextMode;
import ru.my.model.WatchedFields;
import ru.my.model.ProjectContext;
import ru.my.model.ProjectContexts;

/**
 * Проверяет оркестрацию: фильтрацию наблюдателей, делегирование,
 * выбор каналов, исключение автора события и изоляцию ошибок отправщика.
 */
@RunWith(MockitoJUnitRunner.class)
public class NotificationServiceTest {

    @Mock private JsmAccess jsm;
    @Mock private WatcherManager watcherManager;
    @Mock private CustomFieldManager customFieldManager;
    @Mock private PermissionManager permissionManager;
    @Mock private CommentManager commentManager;
    @Mock private CommentPermissionManager commentPermissionManager;
    @Mock private UserSettingsService userSettingsService;
    @Mock private DelegationService delegationService;
    @Mock private AdminSettingsService adminSettingsService;
    @Mock private MessageFormatter formatter;
    @Mock private NotificationSender sender;
    @Mock private MessageFormatter emailFormatter;
    @Mock private NotificationSender emailSender;

    private NotificationServiceImpl service;
    private ApplicationUser watcher;
    private Issue issue;

    // diff-фикстуры: с изменениями и без
    private static final DiffResult EMPTY_DIFF = new DiffResult(List.of());
    private static final DiffResult NON_EMPTY_DIFF = new DiffResult(
            List.of(new DiffResult.FieldChange("Status", "Open", "In Progress")));

    @Before
    public void setUp() {
        org.mockito.Mockito.lenient().when(adminSettingsService.get(ru.my.impl.UserAccess.KEY, "")).thenReturn("alice\nbob\ncarol");
        Map<NotificationChannel, MessageFormatter> formatters = new EnumMap<>(NotificationChannel.class);
        formatters.put(NotificationChannel.MATTERMOST, formatter);
        Map<NotificationChannel, NotificationSender> senders = new EnumMap<>(NotificationChannel.class);
        senders.put(NotificationChannel.MATTERMOST, sender);

        lenient().when(adminSettingsService.get(org.mockito.ArgumentMatchers.startsWith("features."), eq("false")))
                .thenReturn("true");
        // рассылка наблюдателям выключена по умолчанию — в тестах processEvent включаем,
        // кроме теста, который эту дефолтную выключенность и проверяет.
        // Матчер на дефолтное значение любой: иначе смена дефолта в коде оставила бы
        // мок без стаба, processEvent тихо выходил бы, а негативные тесты остались
        // бы зелёными по неверной причине
        lenient().when(adminSettingsService.get(eq(ActionTemplates.WATCHERS_ENABLED_KEY), anyString()))
                .thenReturn("true");

        // право видеть задачу есть у всех, кроме отдельно оговорённых тестов
        lenient().when(permissionManager.hasPermission(
                eq(ProjectPermissions.BROWSE_PROJECTS), any(Issue.class), any(ApplicationUser.class)))
                .thenReturn(true);

        service = new NotificationServiceImpl(
                watcherManager, customFieldManager, permissionManager,
                commentManager, commentPermissionManager, userSettingsService,
                delegationService, adminSettingsService, formatters, senders, jsm);

        watcher = new MockApplicationUser("alice", "Alice", "alice@example.com");

        Project project = mock(Project.class);
        when(project.getKey()).thenReturn("PROJ");
        issue = mock(Issue.class);
        when(issue.getProjectObject()).thenReturn(project);
    }

    @Test
    public void skipsWhenDiffIsEmpty() {
        service.processEvent(issue, null, EMPTY_DIFF);

        verify(watcherManager, never()).getWatchers(any(), any());
    }

    @Test
    public void skipsWhenNoFormattersRegistered() {
        // Пустые карты — гонка инициализации или незарегистрированные каналы
        NotificationServiceImpl emptyService = new NotificationServiceImpl(
                watcherManager, customFieldManager, permissionManager,
                commentManager, commentPermissionManager, userSettingsService,
                delegationService, adminSettingsService, Map.of(), Map.of(), jsm);

        emptyService.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void skipsEventWhenWatcherNotificationsDisabledByAdmin() {
        when(adminSettingsService.get(eq(ActionTemplates.WATCHERS_ENABLED_KEY), anyString())).thenReturn("false");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender, never()).send(any(), any());
    }

    /** Записи в настройках нет — рассылка наблюдателям не идёт: это дефолт плагина. */
    @Test
    public void skipsEventWhenWatcherNotificationsNotConfigured() {
        when(adminSettingsService.get(eq(ActionTemplates.WATCHERS_ENABLED_KEY), anyString())).thenReturn("");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender, never()).send(any(), any());
    }

    /**
     * Админ оставил только «Описание», а менялся статус — уведомлять не о чем,
     * наблюдателей даже не спрашиваем.
     */
    @Test
    public void skipsEventWhenChangedFieldGroupIsUnchecked() {
        when(adminSettingsService.get(WatchedFields.KEY, "")).thenReturn(WatchedFields.DESCRIPTION);

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void sendsEventWhenChangedFieldGroupIsChecked() {
        when(adminSettingsService.get(WatchedFields.KEY, "")).thenReturn(WatchedFields.OTHER);
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender).send(watcher, "msg");
    }

    @Test
    public void revokedWatcherCannotReceiveOrForwardNotifications() {
        when(adminSettingsService.get(UserAccess.KEY, "")).thenReturn("bob");
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(delegationService, never()).getEffectiveRecipients(any());
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void doesNotSendTwiceWhenChannelIsDuplicated() {
        // channels содержит MATTERMOST дважды — LinkedHashSet защищает от двойной отправки
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder()
                        .projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST, NotificationChannel.MATTERMOST))
                        .build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender, times(1)).send(watcher, "msg");
    }

    @Test
    public void disabledDelegationSendsDirectlyToWatcher() {
        when(adminSettingsService.get(AdminSettingsService.DELEGATION_ENABLED_KEY, "false")).thenReturn("false");
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));
        when(userSettingsService.getSettings(watcher)).thenReturn(UserSettings.builder()
                .projects(List.of("*")).channels(List.of(NotificationChannel.MATTERMOST)).build());
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(delegationService, never()).getEffectiveRecipients(any());
        verify(sender).send(watcher, "msg");
    }

    @Test
    public void skipsWatcherWithoutChannels() {
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().build());

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender, never()).send(any(), any());
    }

    @Test
    public void skipsWatcherIfProjectNotInList() {
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().projects(List.of("OTHER")).build());

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender, never()).send(any(), any());
    }

    @Test
    public void sendsWhenProjectMatchesWildcard() {
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender).send(watcher, "msg");
    }

    @Test
    public void sendsWhenProjectExplicitlyListed() {
        setupStandardWatcher(List.of("PROJ", "TEST"), List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender).send(watcher, "msg");
    }

    /**
     * Автор изменения — наблюдатель: он не должен получать уведомление о собственном действии.
     */
    @Test
    public void skipsWatcherIfIsAuthorOfChange() {
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));

        service.processEvent(issue, watcher, NON_EMPTY_DIFF);

        verify(sender, never()).send(any(), any());
    }

    /**
     * Другой наблюдатель получает уведомление, даже если автор тоже наблюдатель.
     */
    @Test
    public void sendsToOtherWatcherWhenAuthorIsAlsoWatcher() {
        ApplicationUser other = new MockApplicationUser("bob");
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher, other));
        when(userSettingsService.getSettings(other))
                .thenReturn(UserSettings.builder()
                        .projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST))
                        .build());
        when(delegationService.getEffectiveRecipients(other)).thenReturn(List.of(other));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, watcher, NON_EMPTY_DIFF);

        verify(sender, never()).send(eq(watcher), any());
        verify(sender).send(other, "msg");
    }

    @Test
    public void sendsToDelegateInsteadOfWatcher() {
        ApplicationUser delegate = new MockApplicationUser("bob");
        setupStandardWatcher(List.of("*"), List.of());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(delegate));
        when(userSettingsService.getSettings(delegate))
                .thenReturn(UserSettings.builder()
                        .projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST))
                        .build());
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("delegated");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender).send(delegate, "delegated");
        verify(sender, never()).send(eq(watcher), any());
    }

    /**
     * Делегат без каналов не должен получать делегированные уведомления.
     */
    @Test
    public void skipsDelegateWithoutChannels() {
        ApplicationUser delegate = new MockApplicationUser("bob");
        setupStandardWatcher(List.of("*"), List.of());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(delegate));
        when(userSettingsService.getSettings(delegate))
                .thenReturn(UserSettings.builder().build());

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender, never()).send(any(), any());
    }

    @Test
    public void skipsChannelIfAdminDisabled() {
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(false);

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender, never()).send(any(), any());
    }

    @Test
    public void continuesDeliveryWhenSenderThrows() {
        ApplicationUser watcher2 = new MockApplicationUser("carol");
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher, watcher2));
        UserSettings settings = UserSettings.builder()
                .projects(List.of("*"))
                .channels(List.of(NotificationChannel.MATTERMOST))
                .build();
        when(userSettingsService.getSettings(watcher)).thenReturn(settings);
        when(userSettingsService.getSettings(watcher2)).thenReturn(settings);
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(delegationService.getEffectiveRecipients(watcher2)).thenReturn(List.of(watcher2));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");
        org.mockito.Mockito.doThrow(new RuntimeException("сеть недоступна"))
                .when(sender).send(watcher, "msg");

        assertThrows(IllegalStateException.class, () -> service.processEvent(issue, null, NON_EMPTY_DIFF));

        verify(sender).send(watcher2, "msg");
    }

    /**
     * Если watcher == recipient (нет делегирования) — второй вызов getSettings не делается.
     */
    @Test
    public void doesNotCallGetSettingsTwiceWhenNoDelegate() {
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(userSettingsService, times(1)).getSettings(watcher);
    }

    /**
     * Неактивный пользователь-наблюдатель должен быть пропущен ещё до обращения к его настройкам.
     */
    @Test
    public void skipsInactiveWatcher() {
        ApplicationUser inactive = mock(ApplicationUser.class);
        when(inactive.isActive()).thenReturn(false);
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(inactive));

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(userSettingsService, never()).getSettings(inactive);
        verify(sender, never()).send(any(), any());
    }

    /**
     * Если два наблюдателя делегировали уведомления одному получателю,
     * сообщение должно уйти ровно один раз, а не дважды.
     */
    @Test
    public void sendsOnceWhenTwoWatchersDelegateToSameRecipient() {
        ApplicationUser otherWatcher = new MockApplicationUser("bob");
        ApplicationUser sharedDelegate = new MockApplicationUser("carol");

        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher, otherWatcher));
        UserSettings baseSettings = UserSettings.builder().projects(List.of("*")).channels(List.of()).build();
        when(userSettingsService.getSettings(watcher)).thenReturn(baseSettings);
        when(userSettingsService.getSettings(otherWatcher)).thenReturn(baseSettings);
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(sharedDelegate));
        when(delegationService.getEffectiveRecipients(otherWatcher)).thenReturn(List.of(sharedDelegate));
        when(userSettingsService.getSettings(sharedDelegate))
                .thenReturn(UserSettings.builder()
                        .projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST))
                        .build());
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender, times(1)).send(sharedDelegate, "msg");
    }

    /**
     * Admin-флаги каналов должны читаться один раз на всё событие,
     * независимо от числа получателей.
     */
    @Test
    public void checksAdminChannelFlagsOncePerEvent() {
        ApplicationUser watcher2 = new MockApplicationUser("carol");
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher, watcher2));
        UserSettings settings = UserSettings.builder()
                .projects(List.of("*"))
                .channels(List.of(NotificationChannel.MATTERMOST))
                .build();
        when(userSettingsService.getSettings(watcher)).thenReturn(settings);
        when(userSettingsService.getSettings(watcher2)).thenReturn(settings);
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(delegationService.getEffectiveRecipients(watcher2)).thenReturn(List.of(watcher2));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(adminSettingsService, times(1)).isChannelEnabled(NotificationChannel.MATTERMOST);
    }

    /** Получателю уведомления о действии второе сообщение об изменении полей не уходит. */
    @Test
    public void excludedRecipientGetsNoFieldChangeMail() {
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processEvent(issue, null, NON_EMPTY_DIFF, List.of(watcher));

        verify(sender, never()).send(any(), any());
    }

    // ---- уведомления о действиях ----------------------------------------

    /** Контекстов нет вообще — значит действие нигде не включено, и плагин молчит. */
    @Test
    public void actionIsSkippedWhenNoContextEnablesIt() {
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());

        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender, never()).send(any(), any());
    }

    /** Действие есть в контексте, но выключено — уведомления не уходят. */
    @Test
    public void actionIsSkippedWhenDisabledInContext() {
        ProjectContext context = new ProjectContext(ProjectContexts.DEFAULT_ID, "Остальные проекты",
                Set.of(), Set.of(),
                Map.of(NotificationAction.MENTION.key(), new ProjectContext.ActionSetting(false, "")),
                Map.of());
        when(adminSettingsService.get(ProjectContexts.KEY, ""))
                .thenReturn(ProjectContexts.format(List.of(context)));

        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());

        verify(sender, never()).send(any(), any());
    }

    @Test
    public void stageSelfMentionRequiresExplicitOptIn() {
        enableAction(NotificationAction.MENTION, "Упомянули в {issueKey}");
        when(adminSettingsService.get("testing.environment", "prod")).thenReturn("prod", "stage", "stage");
        when(adminSettingsService.get("testing.selfMention", "false")).thenReturn("false", "true");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        for (int i = 0; i < 2; i++) {
            service.processAction(issue, watcher, NotificationAction.MENTION, List.of(watcher), Map.of("issueKey", "PROJ-1"));
            verify(sender, never()).send(any(), any());
        }
        service.processAction(issue, watcher, NotificationAction.MENTION, List.of(watcher), Map.of("issueKey", "PROJ-1"));
        verify(sender).send(watcher, "Упомянули в PROJ-1");
    }

    @Test
    public void selfMentionOptionDoesNotEnableOwnComments() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий");
        lenient().when(adminSettingsService.get("testing.environment", "prod")).thenReturn("stage");
        lenient().when(adminSettingsService.get("testing.selfMention", "false")).thenReturn("true");
        service.processAction(issue, watcher, NotificationAction.COMMENT_ADDED, List.of(watcher), Map.of());
        verify(userSettingsService, never()).getSettings(watcher);
    }

    @Test
    public void mandatoryEmailReplacesImplicitMattermostForNewUsers() {
        enableAction(NotificationAction.MENTION, "hello");
        when(adminSettingsService.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn("EMAIL");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        when(userSettingsService.getSettings(watcher)).thenReturn(UserSettings.defaultSettings());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        serviceWithSenders(Map.of(NotificationChannel.EMAIL, emailSender, NotificationChannel.MATTERMOST, sender))
                .processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of("issueKey", "P-1", "summary", "Задача"));
        verify(emailSender).send(watcher, "Jira: P-1 — Задача", "hello");
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void defaultMattermostFollowsAccessAndChannelSwitch() {
        enableAction(NotificationAction.MENTION, "hello");
        when(userSettingsService.getSettings(watcher)).thenReturn(UserSettings.defaultSettings());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(adminSettingsService.get(UserAccess.KEY, "")).thenReturn("");
        when(adminSettingsService.get(UserAccess.ALL, "false")).thenReturn("false");
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(sender, never()).send(any(), any());
        when(adminSettingsService.get(UserAccess.ALL, "false")).thenReturn("true");
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(sender).send(watcher, "hello");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(false);
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(sender, times(1)).send(any(), any());
    }

    @Test
    public void emailBodyAndSubjectFollowProjectContext() {
        var action = NotificationAction.MENTION;
        enableAction(action, "global");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        when(adminSettingsService.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn("EMAIL");
        setupWatcherWithChannels(List.of(NotificationChannel.EMAIL));
        var project = org.mockito.Mockito.mock(com.atlassian.jira.project.Project.class);
        when(issue.getProjectObject()).thenReturn(project);
        var actions = Map.of(action.key(), new ProjectContext.ActionSetting(true, ""));
        var contexts = new java.util.ArrayList<ProjectContext>();
        for (String key : List.of("DEV", "HELP")) {
            contexts.add(new ProjectContext(key, key, java.util.Set.of(key), java.util.Set.of(), actions, Map.of(),
                    Map.of(ActionTemplates.templateKey(action, NotificationChannel.EMAIL), key + " body",
                            ActionTemplates.templateKeyNoText(action, NotificationChannel.EMAIL), key + " body",
                            ActionTemplates.subjectKey(action), key + " subject")));
        }
        when(adminSettingsService.get(ProjectContexts.KEY, "")).thenReturn(ProjectContexts.format(contexts));
        for (String key : List.of("DEV", "HELP")) {
            when(project.getKey()).thenReturn(key);
            emailService().processAction(issue, null, action, List.of(watcher), Map.of());
            verify(emailSender).send(watcher, key + " subject", key + " body");
        }
    }

    @Test
    public void disabledPersonalChannelsStillDeliverRequiredEmail() {
        enableAction(NotificationAction.MENTION, "hello");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        when(adminSettingsService.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn("EMAIL");
        setupWatcherWithChannels(List.of(NotificationChannel.MATTERMOST));
        when(userSettingsService.getSettings(watcher)).thenReturn(UserSettings.builder()
                .enabled(false).channels(List.of(NotificationChannel.MATTERMOST)).build());
        serviceWithSenders(Map.of(NotificationChannel.EMAIL, emailSender, NotificationChannel.MATTERMOST, sender))
                .processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(emailSender).send(eq(watcher), any(), any());
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void requiredMattermostOverridesEmptyProfileOnlyWhenChannelEnabled() {
        enableAction(NotificationAction.MENTION, "hello");
        when(userSettingsService.getSettings(watcher)).thenReturn(UserSettings.builder().build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true, false);
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(sender).send(watcher, "hello");
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(sender, times(1)).send(any(), any());
    }

    @Test
    public void enabledMattermostOverridesEmptyPersonalChannels() {
        enableAction(NotificationAction.MENTION, "АААА");
        when(userSettingsService.getSettings(watcher)).thenReturn(UserSettings.builder().channels(List.of()).build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(sender).send(watcher, "АААА");
    }

    @Test
    public void delegateAndOriginalAssigneeHaveSeparateFields() {
        enableAction(NotificationAction.ASSIGNED, "{assignee}.{username} / {recipient}{displayName} / {recipient}.{email}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        ApplicationUser delegate = new MockApplicationUser("bob", "Борис", "bob@example.org");
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(delegate));
        UserSettings settings = userSettingsService.getSettings(watcher);
        when(userSettingsService.getSettings(delegate)).thenReturn(settings);
        service.processAction(issue, null, NotificationAction.ASSIGNED, List.of(watcher), Map.of());
        verify(sender).send(delegate, "alice / Борис / bob@example.org");
    }

    @Test
    public void authorFieldsComeFromJira() {
        enableAction(NotificationAction.MENTION, "{author} / {author}.{displayName} / {author}.{email} / {author}.{username}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        ApplicationUser author = new MockApplicationUser("bob", "Борис Иванов", "bob@example.org");
        service.processAction(issue, author, NotificationAction.MENTION, List.of(watcher), Map.of("author", "bob"));
        verify(sender).send(watcher, "Борис Иванов / Борис Иванов / bob@example.org / bob");
    }

    @Test
    public void actionRendersTemplateForExplicitRecipients() {
        enableAction(NotificationAction.MENTION, "Упомянули в {issueKey}");
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST)).build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));

        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueKey", "PROJ-1"));

        // получатели переданы явно — наблюдателей задачи не спрашиваем
        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender).send(watcher, "Упомянули в PROJ-1");
    }

    @Test
    public void actionFallsBackToWatchersWhenRecipientsEmpty() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("issueKey", "PROJ-1"));

        verify(sender).send(watcher, "Комментарий в PROJ-1");
    }

    /** Запрет администратора переключает сообщение на шаблон без текста комментария. */
    @Test
    public void adminBanOnCommentTextSwitchesTemplate() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий: {comment}");
        when(adminSettingsService.get(
                ActionTemplates.templateKeyNoText(NotificationAction.COMMENT_ADDED, NotificationChannel.MATTERMOST), ""))
                .thenReturn("Новый комментарий в {issueKey}");
        when(adminSettingsService.get(CommentTextMode.KEY, "")).thenReturn("hidden");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("issueKey", "PROJ-1", "comment", "секрет"));

        verify(sender).send(watcher, "Новый комментарий в PROJ-1");
    }

    /** Личная настройка получателя действует, даже если администратор текст разрешил. */
    @Test
    public void userCanHideCommentTextForThemselves() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий: {comment}");
        when(adminSettingsService.get(
                ActionTemplates.templateKeyNoText(NotificationAction.COMMENT_ADDED, NotificationChannel.MATTERMOST), ""))
                .thenReturn("Комментарий в {issueKey}");
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST))
                        .commentTextHidden(true).build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("issueKey", "PROJ-1", "comment", "секрет"));

        verify(sender).send(watcher, "Комментарий в PROJ-1");
    }

    /**
     * Режим «всегда с текстом»: личная галка получателя не спрашивается — иначе
     * администратор не может гарантировать, что текст дойдёт до всех.
     */
    @Test
    public void shownModeIgnoresUserHiddenFlag() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий: {comment}");
        when(adminSettingsService.get(CommentTextMode.KEY, "")).thenReturn(CommentTextMode.SHOWN.key());
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST))
                        .commentTextHidden(true).build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("issueKey", "PROJ-1", "comment", "секрет"));

        verify(sender).send(watcher, "Комментарий: секрет");
    }

    /** Режим «всегда без текста» переключает на шаблон без комментария. */
    @Test
    public void hiddenModeSwitchesTemplateEvenIfUserAllowsText() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий: {comment}");
        when(adminSettingsService.get(
                ActionTemplates.templateKeyNoText(NotificationAction.COMMENT_ADDED, NotificationChannel.MATTERMOST), ""))
                .thenReturn("Новый комментарий в {issueKey}");
        when(adminSettingsService.get(CommentTextMode.KEY, "")).thenReturn(CommentTextMode.HIDDEN.key());
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("issueKey", "PROJ-1", "comment", "секрет"));

        verify(sender).send(watcher, "Новый комментарий в PROJ-1");
    }

    /** Текст не должен уехать через шаблон «без текста», даже если в нём оставили {comment}. */
    @Test
    public void noTextTemplateNeverCarriesCommentBody() {
        enableAction(NotificationAction.COMMENT_ADDED, "неважно");
        when(adminSettingsService.get(
                ActionTemplates.templateKeyNoText(NotificationAction.COMMENT_ADDED, NotificationChannel.MATTERMOST), ""))
                .thenReturn("Комментарий: {comment}");
        when(adminSettingsService.get(CommentTextMode.KEY, "")).thenReturn("hidden");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("comment", "секрет"));

        verify(sender).send(watcher, "Комментарий: ");
    }

    /** Список получателей нужен слушателю, чтобы не слать им второе уведомление. */
    @Test
    public void actionReturnsRecipientsItReached() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        assertEquals(List.of(watcher), service.processAction(issue, null,
                NotificationAction.COMMENT_ADDED, List.of(), Map.of()));
    }

    /** Сбой одного канала не должен глушить остальные. */
    @Test
    public void actionContinuesOnOtherChannelWhenOneFails() {
        NotificationSender telegramSender = mock(NotificationSender.class);
        NotificationServiceImpl twoChannels = serviceWithSenders(Map.of(
                NotificationChannel.MATTERMOST, sender,
                NotificationChannel.TELEGRAM, telegramSender));

        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.TELEGRAM)).thenReturn(true);
        setupWatcherWithChannels(List.of(NotificationChannel.TELEGRAM, NotificationChannel.MATTERMOST));
        org.mockito.Mockito.doThrow(new RuntimeException("Telegram недоступен"))
                .when(telegramSender).send(eq(watcher), anyString());

        assertThrows(IllegalStateException.class, () -> twoChannels.processAction(
                issue, null, NotificationAction.COMMENT_ADDED, List.of(), Map.of()));

        verify(sender).send(eq(watcher), anyString());

    }

    /**
     * Упали все каналы — событие должно остаться в очереди для повторной попытки.
     */
    @Test
    public void actionDoesNotMarkRecipientNotifiedWhenDeliveryFails() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        setupWatcherWithChannels(List.of(NotificationChannel.MATTERMOST));
        org.mockito.Mockito.doThrow(new RuntimeException("Mattermost недоступен"))
                .when(sender).send(eq(watcher), anyString());

        assertThrows(IllegalStateException.class, () -> service.processAction(
                issue, null, NotificationAction.COMMENT_ADDED, List.of(), Map.of()));
    }

    /** Без шаблона сообщение не ушло — значит получателя в результате нет. */
    @Test
    public void actionWithoutTemplateReturnsNobody() {
        enableAction(NotificationAction.CLOSED, "");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        assertTrue(service.processAction(issue, null, NotificationAction.CLOSED, List.of(), Map.of()).isEmpty());
    }

    @Test
    public void actionIsSkippedWhenTemplateIsEmpty() {
        enableAction(NotificationAction.CLOSED, "");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processAction(issue, null, NotificationAction.CLOSED, List.of(), Map.of());

        verify(sender, never()).send(any(), any());
    }

    /**
     * Действие, включённое в чужом контексте, в этом проекте не работает:
     * задача попадёт во встроенный контекст, где оно выключено.
     */
    @Test
    public void actionEnabledInAnotherContextIsSkipped() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        enableActionInContext(NotificationAction.COMMENT_ADDED, "OTHER", "");

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(), Map.of());

        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void actionWorksInContextOfIssueProject() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        enableActionInContext(NotificationAction.COMMENT_ADDED, "PROJ,OTHER", "");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("issueKey", "PROJ-1"));

        verify(sender).send(watcher, "Комментарий в PROJ-1");
    }

    /**
     * Получателей задаёт контекст: выбран автор задачи, поэтому наблюдателей
     * даже не спрашиваем.
     */
    @Test
    public void actionSendsToRecipientsFromContext() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        enableActionInContext(NotificationAction.COMMENT_ADDED, "", IssueRecipients.REPORTER);
        MockApplicationUser reporter = new MockApplicationUser("carol", "Carol", "carol@example.com");
        when(issue.getReporter()).thenReturn(reporter);
        when(userSettingsService.getSettings(reporter))
                .thenReturn(UserSettings.builder().projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST)).build());
        when(delegationService.getEffectiveRecipients(reporter)).thenReturn(List.of(reporter));

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("issueKey", "PROJ-1"));

        verify(sender).send(reporter, "Комментарий в PROJ-1");
        verify(watcherManager, never()).getWatchers(any(), any());
    }

    /** A делегировал уведомления B; B прокомментировал — B не должен узнать о себе. */
    @Test
    public void skipsDelegateWhoIsTheAuthor() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        MockApplicationUser delegate = new MockApplicationUser("bob", "Bob", "bob@example.com");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(delegate));

        service.processAction(issue, delegate, NotificationAction.COMMENT_ADDED, List.of(),
                Map.of("issueKey", "PROJ-1"));

        verify(sender, never()).send(any(), any());
    }

    /** Список проектов в настройках получателя относится только к изменениям задач. */
    @Test
    public void actionIgnoresRecipientProjectFilter() {
        enableAction(NotificationAction.MENTION, "Упомянули в {issueKey}");
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().projects(List.of("OTHER"))
                        .channels(List.of(NotificationChannel.MATTERMOST)).build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));

        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueKey", "PROJ-1"));

        verify(sender).send(watcher, "Упомянули в PROJ-1");
    }

    // ---- вспомогательные методы ----------------------------------------

    /**
     * Включает действие и задаёт оба шаблона Mattermost — единственного канала в тестах:
     * обычный и на случай, когда текст комментария отправлять нельзя.
     */
    private void enableAction(NotificationAction action, String template) {
        enableActionInContext(action, "", "");
        for (NotificationChannel channel : NotificationChannel.actionChannels()) {
            lenient().when(adminSettingsService.get(
                    ActionTemplates.templateKey(action, channel), "")).thenReturn(template);
            lenient().when(adminSettingsService.get(
                    ActionTemplates.templateKeyNoText(action, channel), "")).thenReturn(template);
        }
        // тема письма по умолчанию не задана: сервис отдаёт дефолт, мок иначе вернул бы null
        lenient().when(adminSettingsService.get(ActionTemplates.subjectKey(action), "")).thenReturn("");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
    }

    /**
     * Включает действие в контексте проектов: во встроенном «Остальные проекты»,
     * если {@code projects} пуст, иначе в контексте с этими проектами. Получатели
     * задаются строкой в формате {@link IssueRecipients}; пустая — по умолчанию.
     */
    private void enableActionInContext(NotificationAction action, String projects, String recipients) {
        Set<String> projectKeys = projects.isEmpty()
                ? Set.of()
                : Set.of(projects.split(","));
        String id = projectKeys.isEmpty() ? ProjectContexts.DEFAULT_ID : "a1b2c3d4";
        ProjectContext context = new ProjectContext(id, "Контекст", projectKeys, Set.of(),
                Map.of(action.key(), new ProjectContext.ActionSetting(true, recipients)),
                Map.of());
        lenient().when(adminSettingsService.get(ProjectContexts.KEY, ""))
                .thenReturn(ProjectContexts.format(List.of(context)));
    }

    /**
     * Делегат прав на задачу не имеет: наблюдателем он не является, а содержимое
     * закрытой задачи иначе уехало бы человеку без доступа к проекту.
     */
    @Test
    public void skipsDelegateWithoutBrowsePermission() {
        MockApplicationUser delegate = new MockApplicationUser("bob", "Bob", "bob@example.com");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(delegate));
        when(permissionManager.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, delegate))
                .thenReturn(false);

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(sender, never()).send(any(), any());
    }

    /** Делегирование пережило увольнение делегата. */
    @Test
    public void revokedDelegateFallsBackToOriginalRecipient() {
        enableAction(NotificationAction.MENTION, "hello");
        when(adminSettingsService.get(UserAccess.KEY, "")).thenReturn("alice");
        when(userSettingsService.getSettings(watcher)).thenReturn(UserSettings.defaultSettings());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(new MockApplicationUser("bob")));
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(sender).send(watcher, "hello");
    }

    @Test
    public void restrictedMentionDoesNotUseEmailSubjectTemplate() {
        when(issue.getKey()).thenReturn("PROJ-1");
        enableAction(NotificationAction.MENTION, "{summary} {comment}");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        when(adminSettingsService.get(NotificationChannel.REQUIRED_KEY, "")).thenReturn("EMAIL");
        when(permissionManager.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, watcher)).thenReturn(false);
        setupWatcherWithChannels(List.of(NotificationChannel.EMAIL));
        emailService().processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueUrl", "https://jira/browse/PROJ-1", "summary", "secret", "comment", "hidden"));
        verify(emailSender).send(watcher, "Jira: PROJ-1", "PROJ-1 — https://jira/browse/PROJ-1");
    }

    @Test
    public void inactiveDelegateFallsBackToOriginalRecipient() {
        MockApplicationUser delegate = new MockApplicationUser("bob", "Bob", "bob@example.com");
        delegate.setActive(false);
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(delegate));
        service.processEvent(issue, null, NON_EMPTY_DIFF);
        verify(sender).send(watcher, "msg");
    }

    @Test
    public void directMentionWithoutPermissionSendsOnlyKeyAndLink() {
        when(issue.getKey()).thenReturn("PROJ-1");
        when(permissionManager.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, watcher)).thenReturn(false);
        enableAction(NotificationAction.MENTION, "{issueUrl} — {summary} — {comment}");
        setupWatcherWithChannels(List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.get(CommentTextMode.KEY, "")).thenReturn(CommentTextMode.SHOWN.key());
        Comment comment = mock(Comment.class);
        when(comment.getRoleLevelId()).thenReturn(null);
        when(commentManager.getCommentById(7L)).thenReturn(comment);

        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueUrl", "https://jira.example/browse/PROJ-1", "summary", "Задача", "comment", "Проверьте"),
                List.of(), new CommentScope(7L, false));

        verify(sender).send(watcher, "PROJ-1 — https://jira.example/browse/PROJ-1");
    }

    @Test
    public void ordinaryCommentStillRequiresIssuePermission() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий");
        setupWatcherWithChannels(List.of(NotificationChannel.MATTERMOST));
        when(permissionManager.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, watcher)).thenReturn(false);

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(watcher), Map.of());

        verify(sender, never()).send(any(), any());
    }

    @Test
    public void directMentionExceptionDoesNotApplyToDelegate() {
        enableAction(NotificationAction.MENTION, "Упоминание");
        setupWatcherWithChannels(List.of(NotificationChannel.MATTERMOST));
        ApplicationUser delegate = new MockApplicationUser("bob");
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(delegate));
        when(permissionManager.hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, delegate)).thenReturn(false);

        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());

        verify(permissionManager).hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, delegate);
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void directMentionRespectsRestrictedComment() {
        enableAction(NotificationAction.MENTION, "Упоминание");
        setupWatcherWithChannels(List.of(NotificationChannel.MATTERMOST));
        Comment comment = mock(Comment.class);
        when(commentManager.getCommentById(7L)).thenReturn(comment);
        when(comment.getGroupLevel()).thenReturn("support");
        when(commentPermissionManager.hasBrowsePermission(watcher, comment)).thenReturn(false);

        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("comment", "restricted"), List.of(), new CommentScope(7L, false));

        verify(sender, never()).send(any(), any());
    }

    // ---- ограничения комментария (К3) -----------------------------------

    /**
     * Комментарий с ограничением по группе: получателю, который в эту группу не
     * входит, уведомление не уходит вовсе. Раньше проверялось только право на
     * проект задачи, и текст резался у всех разом.
     */
    @Test
    public void skipsRecipientWithoutPermissionOnComment() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        Comment comment = mock(Comment.class);
        when(commentManager.getCommentById(7L)).thenReturn(comment);
        when(commentPermissionManager.hasBrowsePermission(watcher, comment)).thenReturn(false);

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(watcher),
                Map.of("issueKey", "PROJ-1"), List.of(), new CommentScope(7L, false));

        verify(sender, never()).send(any(), any());
    }

    @Test
    public void externalMentionRequiresJsmAccessAndDistinguishesCommentAuthorFromReporter() {
        var action = NotificationAction.EXTERNAL_MENTION;
        enableAction(action, "{reporter} / {author} / {portalUrl}");
        var context = new ProjectContext(ProjectContexts.DEFAULT_ID, "Контекст", Set.of(), Set.of(),
                Map.of(action.key(), new ProjectContext.ActionSetting(true, "")),
                Map.of(), null, List.of(), true, false);
        when(adminSettingsService.get(ProjectContexts.KEY, "")).thenReturn(ProjectContexts.format(List.of(context)));
        Project project = java.util.Objects.requireNonNull(issue.getProjectObject());
        when(project.getProjectTypeKey()).thenReturn(new com.atlassian.jira.project.type.ProjectTypeKey("service_desk"));
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        Comment comment = mock(Comment.class);
        when(commentManager.getCommentById(7L)).thenReturn(comment);
        when(commentPermissionManager.hasBrowsePermission(watcher, comment)).thenReturn(true);
        when(issue.getReporter()).thenReturn(new MockApplicationUser("bob", "Борис", "bob@example.org"));
        when(comment.getAuthorApplicationUser()).thenReturn(new MockApplicationUser("carol", "Анна", "carol@example.org"));
        when(jsm.canRead(watcher, comment, false)).thenReturn(false, true);
        when(jsm.portalUrl(watcher, issue, "jira")).thenReturn("portal");
        for (int i = 0; i < 2; i++) {
            service.processAction(issue, null, action, List.of(watcher),
                    Map.of("issueUrl", "jira"), List.of(), new CommentScope(7L, false));
            if (i == 0) org.mockito.Mockito.verifyNoInteractions(sender);
        }
        verify(sender).send(watcher, "Борис / Анна / portal");
    }

    @Test
    public void sendsToRecipientWithPermissionOnComment() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        Comment comment = mock(Comment.class);
        when(commentManager.getCommentById(7L)).thenReturn(comment);
        when(commentPermissionManager.hasBrowsePermission(watcher, comment)).thenReturn(true);

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(watcher),
                Map.of("issueKey", "PROJ-1"), List.of(), new CommentScope(7L, false));

        verify(sender).send(watcher, "Комментарий в PROJ-1");
    }

    @Test
    public void currentCommentRestrictionsHideQueuedTextEvenInShownMode() {
        enableAction(NotificationAction.COMMENT_ADDED, "Текст: {comment}");
        when(adminSettingsService.get(CommentTextMode.KEY, "")).thenReturn(CommentTextMode.SHOWN.key());
        when(adminSettingsService.get(
                ActionTemplates.templateKeyNoText(NotificationAction.COMMENT_ADDED, NotificationChannel.MATTERMOST), ""))
                .thenReturn("Без текста: {comment}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        Comment comment = mock(Comment.class);
        when(comment.getRoleLevelId()).thenReturn(null);
        when(commentManager.getCommentById(7L)).thenReturn(comment);
        when(commentPermissionManager.hasBrowsePermission(watcher, comment)).thenReturn(true);
        Map<String, String> snapshot = Map.of("comment", "секрет");
        CommentScope scope = new CommentScope(7L, false);

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED,
                List.of(watcher), snapshot, List.of(), scope);
        verify(sender).send(watcher, "Текст: секрет");

        when(comment.getGroupLevel()).thenReturn("restricted-group");
        service.processAction(issue, null, NotificationAction.COMMENT_ADDED,
                List.of(watcher), snapshot, List.of(), scope);

        when(comment.getGroupLevel()).thenReturn(null);
        when(comment.getRoleLevelId()).thenReturn(10000L);
        service.processAction(issue, null, NotificationAction.COMMENT_ADDED,
                List.of(watcher), snapshot, List.of(), scope);
        verify(sender, times(2)).send(watcher, "Без текста: ");
        verify(sender, times(1)).send(watcher, "Текст: секрет");
    }

    /**
     * Внутренний комментарий Service Desk делегату не пересылается: право видеть
     * его даёт роль агента, а делегат её не обязан иметь — поэтому делегирование
     * по такому комментарию вообще не спрашивается.
     */
    @Test
    public void internalServiceDeskCommentIsNotDelegated() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST)).build());
        Comment comment = mock(Comment.class);
        when(commentManager.getCommentById(7L)).thenReturn(comment);
        when(commentPermissionManager.hasBrowsePermission(watcher, comment)).thenReturn(true);

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(watcher),
                Map.of("issueKey", "PROJ-1"), List.of(), new CommentScope(7L, true));

        verify(delegationService, never()).getEffectiveRecipients(any());
        verify(sender).send(watcher, "Комментарий в PROJ-1");
    }

    /**
     * Комментарий удалили или не прочитали, пока событие ждало в очереди:
     * рассказывать не о чем, а рассылка без комментария осталась бы без проверки
     * прав на него.
     */
    @Test
    public void doesNotNotifyWhenCommentCannotBeRead() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        when(commentManager.getCommentById(7L)).thenReturn(null);

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(watcher),
                Map.of("issueKey", "PROJ-1"), List.of(), new CommentScope(7L, false));

        verify(sender, never()).send(any(), any());
    }

    // ---- изоляция сбоев и повторное использование сообщения --------------

    /** Сбой на одном получателе не должен стоить уведомления остальным (С7). */
    @Test
    public void failureOnOneRecipientDoesNotStopOthers() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        MockApplicationUser second = new MockApplicationUser("bob", "Bob", "bob@example.com");
        when(userSettingsService.getSettings(watcher))
                .thenThrow(new RuntimeException("БД недоступна"));
        when(userSettingsService.getSettings(second))
                .thenReturn(UserSettings.builder().projects(List.of("*"))
                        .channels(List.of(NotificationChannel.MATTERMOST)).build());
        when(delegationService.getEffectiveRecipients(second)).thenReturn(List.of(second));

        assertThrows(IllegalStateException.class, () -> service.processAction(
                issue, null, NotificationAction.COMMENT_ADDED, List.of(watcher, second),
                Map.of("issueKey", "PROJ-1")));

        verify(sender).send(second, "Комментарий в PROJ-1");
    }

    /** Сообщение об изменениях одинаково для всех: форматтер зовём один раз на канал (С12). */
    @Test
    public void formatsMessageOncePerChannel() {
        MockApplicationUser second = new MockApplicationUser("bob", "Bob", "bob@example.com");
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher, second));
        UserSettings settings = UserSettings.builder().projects(List.of("*"))
                .channels(List.of(NotificationChannel.MATTERMOST)).build();
        when(userSettingsService.getSettings(watcher)).thenReturn(settings);
        when(userSettingsService.getSettings(second)).thenReturn(settings);
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(delegationService.getEffectiveRecipients(second)).thenReturn(List.of(second));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(issue, NON_EMPTY_DIFF)).thenReturn("текст");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(formatter, times(1)).format(issue, NON_EMPTY_DIFF);
        verify(sender).send(watcher, "текст");
        verify(sender).send(second, "текст");
    }

    // ---- письмо: тема и тело ---------------------------------------------

    /** Тема письма берётся из настройки администратора и рендерится без экранирования. */
    @Test
    public void emailActionUsesConfiguredSubject() {
        enableAction(NotificationAction.MENTION, "<p>Упомянули в {issueKey}</p>");
        when(adminSettingsService.get(ActionTemplates.subjectKey(NotificationAction.MENTION), ""))
                .thenReturn("Jira: упоминание в {issueKey} — {summary}");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.EMAIL));

        emailService().processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueKey", "PROJ-1", "summary", "Заголовок & прочее"));

        verify(emailSender).send(watcher, "Jira: упоминание в PROJ-1 — Заголовок & прочее",
                "<p>Упомянули в PROJ-1</p>");
    }

    /** Темы нет в настройках — берётся дефолт с ключом задачи. */
    @Test
    public void emailActionFallsBackToDefaultSubject() {
        enableAction(NotificationAction.MENTION, "<p>Упомянули в {issueKey}</p>");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.EMAIL));

        emailService().processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueKey", "PROJ-1", "summary", "Заголовок"));

        verify(emailSender).send(watcher, "Jira: PROJ-1 — Заголовок", "<p>Упомянули в PROJ-1</p>");
    }

    /** Значения в теле письма экранируются: заголовок с разметкой не должен стать разметкой. */
    @Test
    public void emailBodyEscapesValues() {
        enableAction(NotificationAction.MENTION, "<p>{summary}</p>");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.EMAIL));

        emailService().processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueKey", "PROJ-1", "summary", "<b>жирно</b>"));

        verify(emailSender).send(watcher, "Jira: PROJ-1 — <b>жирно</b>",
                "<p>&lt;b&gt;жирно&lt;/b&gt;</p>");
    }

    /** У чатов темы не бывает — им уходит обычный send, без лишнего параметра. */
    @Test
    public void chatChannelsGetNoSubject() {
        enableAction(NotificationAction.MENTION, "Упомянули в {issueKey}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueKey", "PROJ-1"));

        verify(sender).send(watcher, "Упомянули в PROJ-1");
        verify(sender, never()).send(any(), any(), any());
    }

    /** Письмо об изменениях полей: в теме ключ задачи, а не одна константа на всех. */
    @Test
    public void fieldChangeEmailSubjectCarriesIssueKey() {
        when(issue.getKey()).thenReturn("PROJ-1");
        when(issue.getSummary()).thenReturn("Заголовок");
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().projects(List.of("*"))
                        .channels(List.of(NotificationChannel.EMAIL)).build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        when(emailFormatter.format(issue, NON_EMPTY_DIFF)).thenReturn("<html/>");

        emailService().processEvent(issue, null, NON_EMPTY_DIFF);

        verify(emailSender).send(watcher, "Jira: PROJ-1 — Заголовок", "<html/>");
    }

    /** Сервис с зарегистрированным каналом email — остальные тесты работают на Mattermost. */
    private NotificationServiceImpl emailService() {
        Map<NotificationChannel, MessageFormatter> formatters = new EnumMap<>(NotificationChannel.class);
        formatters.put(NotificationChannel.EMAIL, emailFormatter);
        Map<NotificationChannel, NotificationSender> senders = new EnumMap<>(NotificationChannel.class);
        senders.put(NotificationChannel.EMAIL, emailSender);
        return new NotificationServiceImpl(
                watcherManager, customFieldManager, permissionManager,
                commentManager, commentPermissionManager, userSettingsService,
                delegationService, adminSettingsService, formatters, senders, jsm);
    }

    private NotificationServiceImpl serviceWithSenders(Map<NotificationChannel, NotificationSender> senders) {
        Map<NotificationChannel, MessageFormatter> formatters = new EnumMap<>(NotificationChannel.class);
        formatters.put(NotificationChannel.MATTERMOST, formatter);
        return new NotificationServiceImpl(
                watcherManager, customFieldManager, permissionManager,
                commentManager, commentPermissionManager, userSettingsService,
                delegationService, adminSettingsService, formatters, senders, jsm);
    }

    private void setupWatcherWithChannels(List<NotificationChannel> channels) {
        setupStandardWatcher(List.of("*"), channels);
    }

    private void setupStandardWatcher(List<String> projects, List<NotificationChannel> channels) {
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));
        when(userSettingsService.getSettings(watcher))
                .thenReturn(UserSettings.builder().projects(projects).channels(channels).build());
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
    }
    @Test
    public void commentReadFailureIsRetried() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        when(commentManager.getCommentById(7L)).thenThrow(new IllegalStateException("database unavailable"));

        assertThrows(IllegalStateException.class, () -> service.processAction(issue, null,
                NotificationAction.COMMENT_ADDED, List.of(watcher), Map.of(), List.of(),
                new CommentScope(7L, false)));
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void interruptedProcessingDoesNotSendMoreMessages() {
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        boolean wasInterrupted;
        try {
            Thread.currentThread().interrupt();
            assertThrows(java.util.concurrent.CancellationException.class,
                    () -> service.processEvent(issue, null, NON_EMPTY_DIFF));
        } finally {
            wasInterrupted = Thread.interrupted();
        }
        assertTrue("Сервис должен сохранять флаг прерывания потока", wasInterrupted);
        verify(sender, never()).send(any(), any());
    }

    @Test
    public void deliveryFailurePreservesActionChannelRecipientAndSafeReason() {
        watcher = org.mockito.Mockito.spy(watcher);
        org.mockito.Mockito.doReturn("stgTest.User").when(watcher).getName();
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        setupWatcherWithChannels(List.of(NotificationChannel.MATTERMOST));
        org.mockito.Mockito.doThrow(new ru.my.impl.mattermost.MattermostClient.MattermostException(
                "Mattermost API вернул статус 403")).when(sender).send(eq(watcher), anyString());

        RuntimeException failure = assertThrows(IllegalStateException.class, () -> service.processAction(
                issue, null, NotificationAction.COMMENT_ADDED, List.of(), Map.of()));
        String detail = ru.my.impl.util.NotificationErrors.summarize(failure);
        assertTrue(detail.contains(NotificationAction.COMMENT_ADDED.title()));
        assertTrue(detail.contains(NotificationChannel.MATTERMOST.name()));
        assertTrue(detail.contains("получатель stgTest.User"));
        assertFalse(detail.contains("получатель " + watcher.getKey()));
        assertTrue(detail.contains("HTTP 403"));
    }

    @Test
    public void retrySkipsSuccessfulEmailAndTelegramButRetriesMattermost() {
        NotificationSender telegram = mock(NotificationSender.class);
        NotificationServiceImpl threeChannels = serviceWithSenders(Map.of(
                NotificationChannel.MATTERMOST, sender, NotificationChannel.TELEGRAM, telegram,
                NotificationChannel.EMAIL, emailSender));
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.TELEGRAM)).thenReturn(true);
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        setupWatcherWithChannels(List.of(NotificationChannel.EMAIL, NotificationChannel.TELEGRAM,
                NotificationChannel.MATTERMOST));
        org.mockito.Mockito.doThrow(new RuntimeException("network")).doNothing()
                .when(sender).send(eq(watcher), anyString());
        var snapshot = new java.util.concurrent.atomic.AtomicReference<String>();
        var first = new ru.my.model.DeliveryProgress(null, snapshot::set);
        var partial = assertThrows(ru.my.model.NotificationDeliveryException.class, () ->
                threeChannels.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(),
                        Map.of("issueKey", "PROJ-1"), List.of(), CommentScope.NONE, first));
        assertEquals(List.of(watcher), partial.getNotifiedRecipients());
        assertTrue(first.delivered(NotificationAction.COMMENT_ADDED, NotificationChannel.EMAIL, watcher.getKey()));
        assertTrue(first.delivered(NotificationAction.COMMENT_ADDED, NotificationChannel.TELEGRAM, watcher.getKey()));

        var restored = new ru.my.model.DeliveryProgress(snapshot.get(), snapshot::set);
        assertEquals(List.of(watcher), threeChannels.processAction(issue, null, NotificationAction.COMMENT_ADDED,
                List.of(), Map.of("issueKey", "PROJ-1"), List.of(), CommentScope.NONE, restored));

        verify(emailSender, times(1)).send(eq(watcher), anyString(), anyString());
        verify(telegram, times(1)).send(eq(watcher), anyString());
        verify(sender, times(2)).send(eq(watcher), anyString());
    }

    @Test
    public void retryDoesNotRepeatFieldChangesForAlreadyDeliveredRecipient() {
        ApplicationUser second = new MockApplicationUser("carol");
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher, second));
        UserSettings settings = UserSettings.builder().projects(List.of("*"))
                .channels(List.of(NotificationChannel.MATTERMOST)).build();
        when(userSettingsService.getSettings(watcher)).thenReturn(settings);
        when(userSettingsService.getSettings(second)).thenReturn(settings);
        when(delegationService.getEffectiveRecipients(watcher)).thenReturn(List.of(watcher));
        when(delegationService.getEffectiveRecipients(second)).thenReturn(List.of(second));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");
        org.mockito.Mockito.doThrow(new RuntimeException("network")).doNothing().when(sender).send(second, "msg");
        var snapshot = new java.util.concurrent.atomic.AtomicReference<String>();
        assertThrows(ru.my.model.NotificationDeliveryException.class, () -> service.processEvent(issue, null,
                NON_EMPTY_DIFF, List.of(), new ru.my.model.DeliveryProgress(null, snapshot::set)));

        service.processEvent(issue, null, NON_EMPTY_DIFF, List.of(),
                new ru.my.model.DeliveryProgress(snapshot.get(), snapshot::set));

        verify(sender, times(1)).send(watcher, "msg");
        verify(sender, times(2)).send(second, "msg");
    }


    @Test
    public void editedCommentDropsOldTextAndRemovedMention() {
        enableAction(NotificationAction.MENTION, "Текст: {comment}");
        when(adminSettingsService.get(ActionTemplates.templateKeyNoText(NotificationAction.MENTION,
                NotificationChannel.MATTERMOST), "")).thenReturn("Без текста: {comment}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        Comment comment = mock(Comment.class);
        when(commentManager.getCommentById(7L)).thenReturn(comment);
        when(commentPermissionManager.hasBrowsePermission(watcher, comment)).thenReturn(true);
        when(comment.getBody()).thenReturn("[~bob]", "[~alice] [~bob]");
        var scope = new CommentScope(7L, false, "[~alice] секрет");
        for (int i = 0; i < 2; i++) {
            service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                    Map.of("comment", "секрет"), List.of(), scope);
            if (i == 0) org.mockito.Mockito.verifyNoInteractions(sender);
        }
        verify(sender).send(watcher, "Без текста: ");
    }

    @Test
    public void failedMentionReservesRecipientWithoutConfirmingDelivery() {
        enableAction(NotificationAction.MENTION, "msg");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        org.mockito.Mockito.doThrow(new IllegalStateException("network")).when(sender).send(eq(watcher), anyString());
        var failure = assertThrows(ru.my.model.NotificationDeliveryException.class, () ->
                service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of()));
        assertEquals(List.of(watcher), failure.getReservedRecipients());
        assertTrue(failure.getNotifiedRecipients().isEmpty());
    }

    @Test
    public void missingOsgiServiceIsNotAnExplicitDenial() {
        assertThrows(IllegalStateException.class, () -> new JsmAccess().canRead(watcher, mock(Comment.class), false));
    }

    @Test
    public void disableEveryoneOverridesSelectedUsersAndMandatoryDelivery() {
        enableAction(NotificationAction.MENTION, "hello");
        when(adminSettingsService.get(UserAccess.DISABLED, "false")).thenReturn("true");
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());
        verify(sender, never()).send(any(), any());
        verify(sender, never()).send(any(), any(), any());
    }
}
