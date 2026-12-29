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
 * Проверяет путь от выбора исходных адресатов до подтверждения доставки. Сценарии различают совпадение
 * получателей, повторы каналов в профиле и восстановление после частичной ошибки.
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
        // Рассылка наблюдателям при первой установке выключена. Включаем её для проверки фильтров, кроме
        // сценария, который проверяет исходное состояние.
        // Не привязываем ответ Mockito ко второму аргументу чтения настройки. Иначе смена значения по
        // умолчанию остановит обработку до проверяемого фильтра, а тест на отсутствие отправки всё равно
        // пройдёт.
        lenient().when(adminSettingsService.get(eq(ActionTemplates.WATCHERS_ENABLED_KEY), anyString()))
                .thenReturn("true");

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

    /**
     * В базе ещё нет переключателя наблюдения. Проверяем начальное состояние отдельно от случая, когда
     * администратор явно отключил функцию.
     */
    @Test
    public void skipsEventWhenWatcherNotificationsNotConfigured() {
        when(adminSettingsService.get(eq(ActionTemplates.WATCHERS_ENABLED_KEY), anyString())).thenReturn("");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender, never()).send(any(), any());
    }

    /**
     * Изменился статус, а в фильтре выбрано только описание. Проверяем ранний выход до загрузки списка
     * наблюдателей.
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

    @Test
    public void skipsWatcherIfIsAuthorOfChange() {
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));

        service.processEvent(issue, watcher, NON_EMPTY_DIFF);

        verify(sender, never()).send(any(), any());
    }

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
     * Без делегирования исходный и конечный адресаты совпадают. Их настройки достаточно прочитать один
     * раз.
     */
    @Test
    public void doesNotCallGetSettingsTwiceWhenNoDelegate() {
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
        when(formatter.format(any(), any())).thenReturn("msg");

        service.processEvent(issue, null, NON_EMPTY_DIFF);

        verify(userSettingsService, times(1)).getSettings(watcher);
    }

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
     * Два наблюдателя передали уведомления одному коллеге. Проверяем число фактических отправок после
     * объединения адресатов.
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
     * Добавляем нескольких получателей одного события. Число чтений общих настроек каналов должно
     * остаться прежним.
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

    @Test
    public void excludedRecipientGetsNoFieldChangeMail() {
        when(watcherManager.getWatchers(issue, Locale.ROOT)).thenReturn(List.of(watcher));
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processEvent(issue, null, NON_EMPTY_DIFF, List.of(watcher));

        verify(sender, never()).send(any(), any());
    }


    @Test
    public void actionIsSkippedWhenNoContextEnablesIt() {
        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher), Map.of());

        verify(watcherManager, never()).getWatchers(any(), any());
        verify(sender, never()).send(any(), any());
    }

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
     * Администратор выбрал обязательный показ текста. Сохранённое личное предпочтение не должно
     * переключить шаблон в этом режиме.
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

    /**
     * Намеренно оставляем параметр комментария в шаблоне без текста. Проверяем, что содержимое удалено
     * ещё до подстановки значений.
     */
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

    @Test
    public void actionReturnsRecipientsItReached() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        assertEquals(List.of(watcher), service.processAction(issue, null,
                NotificationAction.COMMENT_ADDED, List.of(), Map.of()));
    }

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
     * Все способы доставки завершились ошибкой. Обработчик должен сообщить о сбое очереди, чтобы она
     * сохранила задание для повтора.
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
     * Правило включено только в другом контексте. Встроенный контекст не должен перенимать его настройки
     * для остальных проектов.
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
     * В качестве источника выбран автор задачи. Отсутствие запроса наблюдателей подтверждает, что сервер
     * не подменил явную настройку значением по умолчанию.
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

    /**
     * Автор комментария одновременно замещает одного из получателей. Проверяем, что после подстановки
     * делегата сообщение не вернётся автору.
     */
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

    /**
     * Личный список проектов ограничивает только наблюдение за полями. Уведомления о действиях следуют
     * правилам контекста.
     */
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


    /**
     * Готовит оба варианта шаблона Mattermost. Благодаря этому тест отличает запрет показа текста от
     * пропуска отправки из-за пустого шаблона.
     *
     * @param action действие, для которого формируется уведомление
     * @param template текст шаблона до подстановки параметров
     */
    private void enableAction(NotificationAction action, String template) {
        enableActionInContext(action, "", "");
        for (NotificationChannel channel : NotificationChannel.actionChannels()) {
            lenient().when(adminSettingsService.get(
                    ActionTemplates.templateKey(action, channel), "")).thenReturn(template);
            lenient().when(adminSettingsService.get(
                    ActionTemplates.templateKeyNoText(action, channel), "")).thenReturn(template);
        }
        // Имитируем чтение отсутствующей темы письма. Сервис настроек возвращает переданное значение по
        // умолчанию, тогда как Mockito без явной настройки вернул бы null.
        lenient().when(adminSettingsService.get(ActionTemplates.subjectKey(action), "")).thenReturn("");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.MATTERMOST)).thenReturn(true);
    }

    /**
     * Включает действие в контексте проектов: во встроенном «Остальные проекты»,
     * если {@code projects} пуст, иначе в контексте с этими проектами. Получатели
     * задаются строкой в формате {@link IssueRecipients}; пустая — по умолчанию.
     *
     * @param action действие, для которого формируется уведомление
     * @param projects ключи выбранных проектов
     * @param recipients исходные получатели до делегирования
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
     * Проверяем права фактического адресата после делегирования. Доступ наблюдателя к задаче не
     * распространяется на его коллегу.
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

    /**
     * После деактивации сотрудника запись о делегировании могла сохраниться. Проверяем поведение при
     * выборе адресата по такой записи.
     */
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


    /**
     * Право на просмотр проекта не снимает ограничение комментария по группе. Проверяем отсутствие
     * самого уведомления для пользователя вне группы.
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
     * Делегат может не иметь прав агента Service Desk. Проверяем, что внутреннюю заметку не пересылают
     * даже при действующем делегировании.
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
     * Комментарий удалили после записи события. Без него нельзя проверить права по текущим ограничениям,
     * поэтому рассылка должна остановиться.
     */
    @Test
    public void doesNotNotifyWhenCommentCannotBeRead() {
        enableAction(NotificationAction.COMMENT_ADDED, "Комментарий в {issueKey}");
        when(commentManager.getCommentById(7L)).thenReturn(null);

        service.processAction(issue, null, NotificationAction.COMMENT_ADDED, List.of(watcher),
                Map.of("issueKey", "PROJ-1"), List.of(), new CommentScope(7L, false));

        verify(sender, never()).send(any(), any());
    }


    /**
     * Ошибка одного адресата не должна останавливать обход. Проверяем и сообщение об ошибке, и отправку
     * оставшимся получателям.
     */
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

    /**
     * Адресаты одного канала получают одинаковое описание полей. Проверяем, что повторная доставка
     * другому человеку не запускает сравнение текста заново.
     */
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


    /**
     * Значения темы передаются как обычный текст. HTML-экранирование здесь привело бы к появлению
     * служебных последовательностей в списке входящих.
     */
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

    @Test
    public void emailActionFallsBackToDefaultSubject() {
        enableAction(NotificationAction.MENTION, "<p>Упомянули в {issueKey}</p>");
        when(adminSettingsService.isChannelEnabled(NotificationChannel.EMAIL)).thenReturn(true);
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.EMAIL));

        emailService().processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueKey", "PROJ-1", "summary", "Заголовок"));

        verify(emailSender).send(watcher, "Jira: PROJ-1 — Заголовок", "<p>Упомянули в PROJ-1</p>");
    }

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

    @Test
    public void chatChannelsGetNoSubject() {
        enableAction(NotificationAction.MENTION, "Упомянули в {issueKey}");
        setupStandardWatcher(List.of("*"), List.of(NotificationChannel.MATTERMOST));

        service.processAction(issue, null, NotificationAction.MENTION, List.of(watcher),
                Map.of("issueKey", "PROJ-1"));

        verify(sender).send(watcher, "Упомянули в PROJ-1");
        verify(sender, never()).send(any(), any(), any());
    }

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

    /**
     * Подключает отправку по почте для проверки темы и HTML-письма отдельно от сообщений чата.
     *
     * @return сервис с почтовым каналом
     */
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

    /**
     * Ограничивает доступные каналы заданным набором. Это позволяет воспроизвести частичный сбой
     * рассылки.
     *
     * @param senders доступные отправщики уведомлений
     * @return сервис с переданными отправщиками
     */
    private NotificationServiceImpl serviceWithSenders(Map<NotificationChannel, NotificationSender> senders) {
        Map<NotificationChannel, MessageFormatter> formatters = new EnumMap<>(NotificationChannel.class);
        formatters.put(NotificationChannel.MATTERMOST, formatter);
        return new NotificationServiceImpl(
                watcherManager, customFieldManager, permissionManager,
                commentManager, commentPermissionManager, userSettingsService,
                delegationService, adminSettingsService, formatters, senders, jsm);
    }

    /**
     * Назначает наблюдателю каналы для проверки выбора доставки при изменении полей.
     *
     * @param channels выбранные каналы доставки
     */
    private void setupWatcherWithChannels(List<NotificationChannel> channels) {
        setupStandardWatcher(List.of("*"), channels);
    }

    /**
     * Связывает личный фильтр проектов и каналы с наблюдателем проверяемой задачи.
     *
     * @param projects ключи выбранных проектов
     * @param channels выбранные каналы доставки
     */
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
