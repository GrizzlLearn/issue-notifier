package ru.my.test.impl;

import ru.my.impl.EventIntakeDiagnostics;
import ru.my.impl.IssueEventListener;
import ru.my.impl.PersistentNotificationQueue;

import com.atlassian.jira.entity.property.EntityProperty;
import com.atlassian.jira.entity.property.JsonEntityPropertyManager;
import com.atlassian.jira.event.issue.IssueEvent;
import com.atlassian.jira.event.type.EventType;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.MutableIssue;
import com.atlassian.jira.issue.comments.Comment;
import com.atlassian.jira.project.Project;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.user.util.UserManager;
import com.atlassian.sal.api.ApplicationProperties;
import com.atlassian.sal.api.UrlMode;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnitRunner;
import org.ofbiz.core.entity.GenericValue;
import ru.my.api.AdminSettingsService;
import ru.my.api.NotificationService;
import ru.my.model.DiffResult;
import ru.my.model.DeliveryProgress;
import ru.my.model.CommentScope;
import ru.my.model.NotificationAction;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import com.atlassian.jira.issue.IssueManager;
import com.atlassian.event.api.EventPublisher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import ru.my.model.ProjectContext;
import ru.my.model.ProjectContexts;

/**
 * Проверяет, какие события Jira передаются в очередь и как восстанавливается их содержимое. После чтения
 * снимка слушатель должен сохранить приоритет упоминаний, назначений и изменений полей.
 */
@RunWith(MockitoJUnitRunner.class)
public class IssueEventListenerTest {

    @Mock private PersistentNotificationQueue queue;
    @Mock private IssueManager issueManager;
    @Mock private EventPublisher eventPublisher;
    @Mock private NotificationService notificationService;
    @Mock private UserManager userManager;
    @Mock private AdminSettingsService adminSettingsService;
    @Mock private ApplicationProperties applicationProperties;
    @Mock private JsonEntityPropertyManager entityProperties;

    private IssueEventListener listener;

    @Before
    public void setUp() {
        org.mockito.Mockito.lenient().when(adminSettingsService.get(org.mockito.ArgumentMatchers.startsWith("features."), eq("false")))
                .thenReturn("true");
        var on = new ProjectContext.ActionSetting(true, "");
        var context = new ProjectContext(ProjectContexts.DEFAULT_ID, "Default", java.util.Set.of(), java.util.Set.of(),
                Map.of("mention", on, "commentAdded", on), Map.of());
        org.mockito.Mockito.lenient().when(adminSettingsService.get(ProjectContexts.KEY, ""))
                .thenReturn(ProjectContexts.format(List.of(context)));
        listener = new IssueEventListener(eventPublisher, queue, issueManager, userManager,
                applicationProperties, entityProperties, notificationService, adminSettingsService, new EventIntakeDiagnostics());
        doAnswer(inv -> {
            listener.processQueuedEvent(inv.getArgument(0), new DeliveryProgress());
            return null;
        }).when(queue).enqueue(any(String.class));
    }

    /**
     * Передаёт подготовленное событие слушателю для проверки дальнейшей маршрутизации.
     *
     * @param event событие Jira, поступившее слушателю
     */
    private void route(IssueEvent event) {
        org.mockito.Mockito.lenient().when(event.getIssue().getId()).thenReturn(1L);
        org.mockito.Mockito.lenient().when(issueManager.getIssueObject(1L)).thenReturn((MutableIssue) event.getIssue());
        if (event.getUser() != null) {
            org.mockito.Mockito.lenient().when(event.getUser().getKey()).thenReturn("event-author");
            org.mockito.Mockito.lenient().when(userManager.getUserByKey("event-author")).thenReturn(event.getUser());
        }
        listener.onIssueEvent(event);
    }

    @Test
    public void ignoresIssueCreatedEvent() {
        IssueEvent event = emptyEvent(EventType.ISSUE_CREATED_ID);

        route(event);

        verify(queue, never()).enqueue(any(String.class));
        verify(notificationService, never()).processEvent(any(), any(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void ignoresIssueDeletedEvent() {
        IssueEvent event = emptyEvent(EventType.ISSUE_DELETED_ID);

        route(event);

        verify(queue, never()).enqueue(any(String.class));
        verify(notificationService, never()).processEvent(any(), any(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void skipsEventWithEmptyChangelog() {
        IssueEvent event = emptyEvent(EventType.ISSUE_UPDATED_ID);

        route(event);

        verify(queue, never()).enqueue(any(String.class));
    }

    @Test
    public void processesIssueUpdatedEvent() {
        IssueEvent event = eventWithChanges(EventType.ISSUE_UPDATED_ID);

        route(event);

        verify(notificationService).processEvent(any(Issue.class), isNull(), any(DiffResult.class), any(), any(DeliveryProgress.class));
    }

    @Test
    public void processesIssueAssignedEvent() {
        IssueEvent event = eventWithChanges(EventType.ISSUE_ASSIGNED_ID);

        route(event);

        verify(notificationService).processEvent(any(Issue.class), isNull(), any(DiffResult.class), any(), any(DeliveryProgress.class));
    }

    @Test
    public void processesIssueResolvedEvent() {
        IssueEvent event = eventWithChanges(EventType.ISSUE_RESOLVED_ID);

        route(event);

        verify(notificationService).processEvent(any(Issue.class), isNull(), any(DiffResult.class), any(), any(DeliveryProgress.class));
    }

    @Test
    public void continuesAfterNotificationServiceThrows() {
        IssueEvent event = eventWithChanges(EventType.ISSUE_UPDATED_ID);
        org.mockito.Mockito.doThrow(new RuntimeException("ошибка"))
                .when(notificationService).processEvent(any(), any(), any(), any(), any(DeliveryProgress.class));

        route(event);

        verify(notificationService).processEvent(any(Issue.class), isNull(), any(DiffResult.class), any(), any(DeliveryProgress.class));
    }

    @Test
    public void doesNotPropagateQueueWriteFailure() {
        // Ошибка приёма происходит до передачи события в очередь. Слушатель должен обработать её
        // локально, чтобы Jira продолжила вызов других слушателей.
        IssueEvent event = eventWithChanges(EventType.ISSUE_UPDATED_ID);
        org.mockito.Mockito.doThrow(new IllegalStateException("database unavailable"))
                .when(queue).enqueue(any(String.class));

        route(event);

        verify(notificationService, never()).processEvent(any(), any(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void commentWithMentionNotifiesMentionedUser() {
        ApplicationUser mentioned = mock(ApplicationUser.class);
        org.mockito.Mockito.when(mentioned.getDisplayName()).thenReturn("Иван Петров");
        org.mockito.Mockito.when(userManager.getUserByName("ipetrov")).thenReturn(mentioned);

        org.mockito.Mockito.when(notificationService.processAction(
                        any(), any(), eq(NotificationAction.MENTION), any(), anyMap(), any(), any(), any(DeliveryProgress.class)))
                .thenReturn(List.of(mentioned));

        route(commentEvent("[~ipetrov] посмотри пожалуйста"));

        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.MENTION), eq(List.of(mentioned)),
                org.mockito.ArgumentMatchers.argThat(values -> "@Иван Петров посмотри пожалуйста".equals(values.get("comment"))),
                any(), any(), any(DeliveryProgress.class));
        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of()), anyMap(),
                eq(List.of(mentioned)), any(), any(DeliveryProgress.class));
    }

    @Test
    public void plainCommentCarriesItsText() {
        route(commentEvent("посмотри пожалуйста"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> values = ArgumentCaptor.forClass(Map.class);
        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of()),
                values.capture(), eq(List.of()), any(), any(DeliveryProgress.class));
        assertEquals("посмотри пожалуйста", values.getValue().get("comment"));
    }

    @Test
    public void commentRestrictedByRoleGoesWithoutText() {
        Comment comment = mock(Comment.class);
        org.mockito.Mockito.when(comment.getBody()).thenReturn("секрет");
        org.mockito.Mockito.when(comment.getRoleLevelId()).thenReturn(10100L);

        route(new IssueEvent(mock(MutableIssue.class), mock(ApplicationUser.class), comment, null, null,
                Collections.<String, Object>emptyMap(), EventType.ISSUE_COMMENTED_ID));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> values = ArgumentCaptor.forClass(Map.class);
        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of()),
                values.capture(), any(), any(), any(DeliveryProgress.class));
        assertFalse(values.getValue().containsKey("comment"));
    }

    @Test
    public void commentWithoutMentionNotifiesWatchers() {
        route(commentEvent("обычный комментарий"));

        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of()), anyMap(), eq(List.of()), any(), any(DeliveryProgress.class));
    }

    @Test
    public void mentionsAlwaysResolveOriginalJiraLogin() {
        ApplicationUser user = mock(ApplicationUser.class);
        org.mockito.Mockito.when(userManager.getUserByName("stgAlice")).thenReturn(user);
        route(commentEvent("[~stgAlice]"));
        verify(userManager, never()).getUserByName("Alice");
        verify(notificationService).processAction(any(), any(), eq(NotificationAction.MENTION),
                eq(List.of(user)), anyMap(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void unknownMentionFallsBackToCommentAction() {
        org.mockito.Mockito.when(userManager.getUserByName("nobody")).thenReturn(null);

        route(commentEvent("[~nobody] ау"));

        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of()), anyMap(), eq(List.of()), any(), any(DeliveryProgress.class));
    }

    @Test
    public void serviceDeskInternalCommentNotifiesAssigneeOnly() {
        ApplicationUser assignee = mock(ApplicationUser.class);
        EntityProperty property = mock(EntityProperty.class);
        org.mockito.Mockito.when(property.getValue()).thenReturn("{\"internal\": true}");
        org.mockito.Mockito.when(entityProperties.get("CommentProperty", 42L, "sd.public.comment"))
                .thenReturn(property);

        route(commentEvent("внутренняя заметка", 42L, assignee));

        ArgumentCaptor<CommentScope> scope = ArgumentCaptor.forClass(CommentScope.class);
        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of(assignee)), anyMap(),
                eq(List.of()), scope.capture(), any(DeliveryProgress.class));
        verify(notificationService, never()).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of()), anyMap(), any(), any(), any(DeliveryProgress.class));
        // Передаём признак внутренней заметки вместе с адресатом. Без него сервис мог бы перенаправить
        // сообщение делегату, которому переписка команды недоступна.
        assertTrue(scope.getValue().isServiceDeskInternal());
        assertTrue(scope.getValue().blocksDelegation());
        assertEquals(Long.valueOf(42L), scope.getValue().commentId());
    }

    /**
     * Внутреннюю заметку дополнительно ограничили группой. Проверяем, что слушатель не включает её
     * содержимое даже в данные уведомления исполнителю.
     */
    @Test
    public void serviceDeskInternalCommentRespectsGroupRestriction() {
        ApplicationUser assignee = mock(ApplicationUser.class);
        EntityProperty property = mock(EntityProperty.class);
        org.mockito.Mockito.when(property.getValue()).thenReturn("{\"internal\": true}");
        org.mockito.Mockito.when(entityProperties.get("CommentProperty", 42L, "sd.public.comment"))
                .thenReturn(property);

        Issue issue = mock(MutableIssue.class);
        org.mockito.Mockito.when(issue.getAssignee()).thenReturn(assignee);
        Comment comment = mock(Comment.class);
        org.mockito.Mockito.when(comment.getBody()).thenReturn("секрет");
        org.mockito.Mockito.when(comment.getId()).thenReturn(42L);
        org.mockito.Mockito.when(comment.getGroupLevel()).thenReturn("jira-developers");

        route(new IssueEvent(issue, mock(ApplicationUser.class), comment, null, null,
                Collections.<String, Object>emptyMap(), EventType.ISSUE_COMMENTED_ID));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> values = ArgumentCaptor.forClass(Map.class);
        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of(assignee)),
                values.capture(), eq(List.of()), any(), any(DeliveryProgress.class));
        assertFalse(values.getValue().containsKey("comment"));
    }

    /**
     * Ограничение по группе исключает текст из параметров сообщения. Доступ конкретного получателя
     * проверяется отдельно на этапе доставки.
     */
    @Test
    public void commentRestrictedByGroupGoesWithoutText() {
        Comment comment = mock(Comment.class);
        org.mockito.Mockito.when(comment.getBody()).thenReturn("секрет");
        org.mockito.Mockito.when(comment.getGroupLevel()).thenReturn("jira-developers");
        org.mockito.Mockito.when(applicationProperties.getBaseUrl(UrlMode.CANONICAL)).thenReturn("https://jira.example.com");

        route(new IssueEvent(mock(MutableIssue.class), mock(ApplicationUser.class), comment, null, null,
                Collections.<String, Object>emptyMap(), EventType.ISSUE_COMMENTED_ID));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, String>> values = ArgumentCaptor.forClass(Map.class);
        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.COMMENT_ADDED), eq(List.of()), values.capture(), any(), any(), any(DeliveryProgress.class));
        assertFalse(values.getValue().containsKey("comment"));
    }

    /**
     * Связывает исходную и новую редакции комментария. Слушатель должен обнаружить только добавленные
     * упоминания.
     *
     * @param before текст комментария до правки
     * @param after текст комментария после правки
     * @return событие изменения комментария
     */
    private IssueEvent edit(String before, String after) {
        Comment original = mock(Comment.class);
        Comment current = mock(Comment.class);
        org.mockito.Mockito.when(original.getBody()).thenReturn(before);
        org.mockito.Mockito.when(current.getBody()).thenReturn(after);
        return new IssueEvent(mock(MutableIssue.class), mock(ApplicationUser.class), current, null, null,
                Map.of(com.atlassian.jira.issue.comments.CommentManager.EVENT_ORIGINAL_COMMENT_PARAMETER, original),
                EventType.ISSUE_COMMENT_EDITED_ID);
    }

    @Test
    public void editOnlyNotifiesNewMentions() {
        ApplicationUser bob = mock(ApplicationUser.class);
        org.mockito.Mockito.when(userManager.getUserByName("bob")).thenReturn(bob);
        route(edit("[~alice] bob", "[~Alice] [~bob] [~bob]"));
        verify(userManager, never()).getUserByName("Alice");
        verify(notificationService).processAction(any(), any(), eq(NotificationAction.MENTION),
                eq(List.of(bob)), anyMap(), eq(List.of()), any(), any(DeliveryProgress.class));
        org.mockito.Mockito.verifyNoMoreInteractions(notificationService);
    }

    @Test
    public void editWithoutNewMentionsSkipsQueue() {
        route(edit("[~alice] [~bob]", "Привет [~bob]"));
        verify(queue, never()).enqueue(any(String.class));
    }

    @Test
    public void internalEditDoesNotNotifyMentionedUsersOrAssignee() {
        IssueEvent event = edit("bob", "[~bob]");
        org.mockito.Mockito.when(event.getComment().getId()).thenReturn(42L);
        EntityProperty property = mock(EntityProperty.class);
        org.mockito.Mockito.when(property.getValue()).thenReturn("{\"internal\": true}");
        org.mockito.Mockito.when(entityProperties.get("CommentProperty", 42L, "sd.public.comment"))
                .thenReturn(property);
        route(event);
        verify(userManager, never()).getUserByName("bob");
        org.mockito.Mockito.verifyNoInteractions(notificationService);
    }

    /**
     * После правки нужно сравнить две версии комментария. Без исходного текста нельзя надёжно
     * определить, кого упомянули впервые.
     */
    @Test
    public void editedCommentWithoutOriginalIsIgnored() {
        Comment comment = mock(Comment.class);
        org.mockito.Mockito.lenient().when(comment.getBody()).thenReturn("[~bob]");

        route(new IssueEvent(mock(MutableIssue.class), mock(ApplicationUser.class), comment, null, null,
                Collections.<String, Object>emptyMap(), EventType.ISSUE_COMMENT_EDITED_ID));

        verify(notificationService, never()).processAction(any(), any(), any(), any(), anyMap(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void statusSelectedForProjectTriggersClosedAction() {
        closingStatusesInContext();

        route(statusChangedTo(CLOSING_STATUS_ID, issueInProject()));

        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.CLOSED), eq(List.of()), anyMap(), eq(List.of()), any(), any(DeliveryProgress.class));
    }

    @Test
    public void otherStatusDoesNotTriggerClosedAction() {
        closingStatusesInContext();

        route(statusChangedTo("10001", issueInProject()));

        verify(notificationService, never()).processAction(
                any(), any(), eq(NotificationAction.CLOSED), any(), anyMap(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void projectWithoutConfiguredStatusesDoesNotTriggerClosedAction() {
        route(statusChangedTo("10001", issueInProject()));

        verify(notificationService, never()).processAction(
                any(), any(), eq(NotificationAction.CLOSED), any(), anyMap(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void assigneeChangeNotifiesNewAssignee() {
        ApplicationUser assignee = mock(ApplicationUser.class);
        org.mockito.Mockito.when(assignee.getDisplayName()).thenReturn("Пётр");
        org.mockito.Mockito.when(userManager.getUserByKey("petr")).thenReturn(assignee);

        route(assignedTo("petr", issueInProject()));

        verify(notificationService).processAction(
                any(), any(), eq(NotificationAction.ASSIGNED), eq(List.of(assignee)), anyMap(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void clearedAssigneeNotifiesNobody() {
        route(assignedTo(null, issueInProject()));

        verify(notificationService, never()).processAction(
                any(), any(), eq(NotificationAction.ASSIGNED), any(), anyMap(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void assigneeIsExcludedFromFieldChangeMail() {
        ApplicationUser assignee = mock(ApplicationUser.class);
        org.mockito.Mockito.when(userManager.getUserByKey("petr")).thenReturn(assignee);
        org.mockito.Mockito.when(notificationService.processAction(
                        any(), any(), eq(NotificationAction.ASSIGNED), any(), anyMap(), any(), any(), any(DeliveryProgress.class)))
                .thenReturn(List.of(assignee));

        route(assignedTo("petr", issueInProject()));

        verify(notificationService).processEvent(
                any(Issue.class), isNull(), any(DiffResult.class), eq(List.of(assignee)), any(DeliveryProgress.class));
    }

    @Test
    public void assignedRecipientIsExcludedFromClosingAction() throws Exception {
        closingStatusesInContext();
        ApplicationUser assignee = mock(ApplicationUser.class);
        org.mockito.Mockito.when(userManager.getUserByKey("petr")).thenReturn(assignee);
        org.mockito.Mockito.when(notificationService.processAction(
                any(), any(), eq(NotificationAction.ASSIGNED), any(), anyMap(), any(), any(), any(DeliveryProgress.class)))
                .thenReturn(List.of(assignee));
        GenericValue assigned = mock(GenericValue.class);
        org.mockito.Mockito.when(assigned.getString("field")).thenReturn("assignee");
        org.mockito.Mockito.when(assigned.getString("newvalue")).thenReturn("petr");
        GenericValue closed = mock(GenericValue.class);
        org.mockito.Mockito.when(closed.getString("field")).thenReturn("status");
        org.mockito.Mockito.when(closed.getString("newvalue")).thenReturn(CLOSING_STATUS_ID);
        GenericValue changes = mock(GenericValue.class);
        org.mockito.Mockito.when(changes.getRelated("ChildChangeItem")).thenReturn(List.of(assigned, closed));

        route(new IssueEvent(issueInProject(), null, null, null, changes,
                Collections.<String, Object>emptyMap(), EventType.ISSUE_UPDATED_ID));

        verify(notificationService).processAction(any(), any(), eq(NotificationAction.CLOSED),
                eq(List.of()), anyMap(), eq(List.of(assignee)), any(), any(DeliveryProgress.class));
    }

    @Test
    public void statusChangeDoesNotTriggerAssignedAction() {
        route(statusChangedTo("10001", issueInProject()));

        verify(notificationService, never()).processAction(
                any(), any(), eq(NotificationAction.ASSIGNED), any(), anyMap(), any(), any(), any(DeliveryProgress.class));
    }

    @Test
    public void invalidVisibilityStopsCommentNotification() {
        EntityProperty property = mock(EntityProperty.class);
        org.mockito.Mockito.when(property.getValue()).thenReturn("{broken");
        org.mockito.Mockito.when(entityProperties.get("CommentProperty", 42L, "sd.public.comment"))
                .thenReturn(property);
        Comment comment = mock(Comment.class);
        org.mockito.Mockito.when(comment.getId()).thenReturn(42L);
        route(new IssueEvent(mock(MutableIssue.class), mock(ApplicationUser.class),
                comment, null, null, Collections.<String, Object>emptyMap(), EventType.ISSUE_COMMENTED_ID));
        org.mockito.Mockito.verifyNoInteractions(notificationService);
    }


    /**
     * Исключает влияние полей задачи на проверку типа события.
     *
     * @param typeId идентификатор типа события Jira
     * @return событие Jira без истории изменений
     */
    private IssueEvent emptyEvent(Long typeId) {
        return new IssueEvent(mock(MutableIssue.class), Collections.emptyMap(), null, typeId);
    }

    /**
     * Воспроизводит добавление комментария без изменения полей задачи.
     *
     * @param body текст комментария
     * @return событие с подготовленным комментарием
     */
    private IssueEvent commentEvent(String body) {
        return commentEvent(body, null, null);
    }

    /**
     * Воспроизводит добавление комментария без изменения полей задачи.
     *
     * @param body текст комментария
     * @param commentId идентификатор комментария или {@code null} для события без комментария
     * @param assignee текущий исполнитель задачи
     * @return событие с подготовленным комментарием
     */
    private IssueEvent commentEvent(String body, Long commentId, ApplicationUser assignee) {
        Comment comment = mock(Comment.class);
        org.mockito.Mockito.when(comment.getBody()).thenReturn(body);
        // Для обычного комментария явно возвращаем null. Нулевой идентификатор роли от Mockito включил
        // бы ограничение видимости и изменил бы смысл проверки.
        org.mockito.Mockito.when(comment.getRoleLevelId()).thenReturn(null);
        if (commentId != null) {
            org.mockito.Mockito.when(comment.getId()).thenReturn(commentId);
        }
        Issue issue = mock(MutableIssue.class);
        if (assignee != null) {
            org.mockito.Mockito.when(issue.getAssignee()).thenReturn(assignee);
        }
        org.mockito.Mockito.when(applicationProperties.getBaseUrl(UrlMode.CANONICAL)).thenReturn("https://jira.example.com");

        return new IssueEvent(issue, mock(ApplicationUser.class), comment, null, null,
                Collections.<String, Object>emptyMap(), EventType.ISSUE_COMMENTED_ID);
    }

    private static final String PROJECT_KEY = "PROJ";
    private static final String CLOSING_STATUS_ID = "3";

    /**
     * Привязываем проект к контексту явно. Тогда выбор закрывающего статуса не зависит от совпадения по
     * категории.
     */
    private void closingStatusesInContext() {
        ProjectContext context = new ProjectContext("a1b2c3d4", "Портал",
                java.util.Set.of(PROJECT_KEY), java.util.Set.of(), java.util.Map.of(),
                java.util.Map.of(PROJECT_KEY, java.util.Set.of(CLOSING_STATUS_ID)));
        org.mockito.Mockito.when(adminSettingsService.get(ProjectContexts.KEY, ""))
                .thenReturn(ProjectContexts.format(java.util.List.of(context)));
    }

    /**
     * При массовой правке Jira передаёт флаг sendMail. Если автор отключил уведомления, событие не
     * должно попадать и в очередь плагина.
     */
    @Test
    public void ignoresEventWithoutSendMail() {
        IssueEvent event = eventWithChanges(EventType.ISSUE_UPDATED_ID);
        IssueEvent silent = new IssueEvent(event.getIssue(), event.getUser(), null, null,
                event.getChangeLog(), Collections.<String, Object>emptyMap(),
                EventType.ISSUE_UPDATED_ID, false);

        route(silent);

        verify(notificationService, never()).processEvent(any(), any(), any(), any(), any(DeliveryProgress.class));
        verify(notificationService, never()).processAction(any(), any(), any(), any(), anyMap(), any(), any(), any(DeliveryProgress.class));
    }

    /**
     * Привязывает задачу к проекту с правилами проверки статусов.
     *
     * @return задача для проверки выбора контекста
     */
    private Issue issueInProject() {
        Project project = mock(Project.class);
        org.mockito.Mockito.when(project.getKey()).thenReturn(PROJECT_KEY);
        Issue issue = mock(MutableIssue.class);
        org.mockito.Mockito.when(issue.getProjectObject()).thenReturn(project);
        org.mockito.Mockito.when(applicationProperties.getBaseUrl(UrlMode.CANONICAL)).thenReturn("https://jira.example.com");
        return issue;
    }

    /**
     * Добавляет запись истории, которую слушатель может разобрать без чтения текущих значений задачи.
     *
     * @param typeId идентификатор типа события Jira
     * @return событие с изменением поля
     */
    private IssueEvent eventWithChanges(Long typeId) {
        return eventWithChanges(typeId, mock(MutableIssue.class));
    }

    /**
     * Добавляет запись истории, которую слушатель может разобрать без чтения текущих значений задачи.
     *
     * @param typeId идентификатор типа события Jira
     * @param issue задача Jira, к которой относится событие
     * @return событие с изменением поля
     */
    private IssueEvent eventWithChanges(Long typeId, Issue issue) {
        return eventWithChanges(typeId, issue, "Status", null);
    }

    /**
     * Передаёт идентификатор статуса через историю события. Именно по нему слушатель проверяет
     * закрытие задачи.
     *
     * @param statusId идентификатор нового статуса
     * @param issue задача Jira, к которой относится событие
     * @return событие перехода в указанный статус
     */
    private IssueEvent statusChangedTo(String statusId, Issue issue) {
        return eventWithChanges(typeId(), issue, "Status", statusId);
    }

    /**
     * Воспроизводит назначение по ключу исполнителя из истории изменений.
     *
     * @param userKey ключ пользователя Jira
     * @param issue задача Jira, к которой относится событие
     * @return событие со сменой исполнителя
     */
    private IssueEvent assignedTo(String userKey, Issue issue) {
        return eventWithChanges(typeId(), issue, "assignee", userKey);
    }

    /**
     * Определяет тип события для проверки маршрутизации изменений полей.
     *
     * @return идентификатор события для сценария
     */
    private static Long typeId() {
        return EventType.ISSUE_UPDATED_ID;
    }

    /**
     * Добавляет запись истории, которую слушатель может разобрать без чтения текущих значений задачи.
     *
     * @param typeId идентификатор типа события Jira
     * @param issue задача Jira, к которой относится событие
     * @param fieldName имя поля в истории изменений Jira
     * @param newValue идентификатор нового значения поля
     * @return событие с изменением поля
     */
    private IssueEvent eventWithChanges(Long typeId, Issue issue, String fieldName, String newValue) {
        GenericValue item = mock(GenericValue.class);
        org.mockito.Mockito.when(item.getString("field")).thenReturn(fieldName);
        org.mockito.Mockito.when(item.getString("oldstring")).thenReturn("Open");
        org.mockito.Mockito.when(item.getString("newstring")).thenReturn("In Progress");
        org.mockito.Mockito.when(item.getString("newvalue")).thenReturn(newValue);

        GenericValue changeLog = mock(GenericValue.class);
        try {
            org.mockito.Mockito.when(changeLog.getRelated("ChildChangeItem")).thenReturn(List.of(item));
        } catch (org.ofbiz.core.entity.GenericEntityException e) {
            throw new RuntimeException(e);
        }

        return new IssueEvent(issue, null, null, null, changeLog,
                Collections.emptyMap(), typeId);
    }

    private void mentionsOnly() {
        org.mockito.Mockito.lenient().when(adminSettingsService.get(org.mockito.ArgumentMatchers.startsWith("features."), eq("false")))
                .thenReturn("false");
    }

    @Test
    public void mentionsOnlyDropsOrdinaryCommentsAndChangesBeforeEnqueue() {
        mentionsOnly();
        Comment comment = mock(Comment.class);
        org.mockito.Mockito.when(comment.getBody()).thenReturn("Текст с @ и без разметки Jira");
        route(new IssueEvent(mock(MutableIssue.class), null, comment, null, null,
                Collections.emptyMap(), EventType.ISSUE_COMMENTED_ID));
        route(eventWithChanges(EventType.ISSUE_UPDATED_ID));
        route(assignedTo("petrov", mock(MutableIssue.class)));
        verify(queue, never()).enqueue(any(String.class));
        org.mockito.Mockito.verifyNoInteractions(notificationService);
    }

    @Test
    public void mentionsOnlyDeliversOnCreateAndEditWithoutCommentBroadcast() {
        mentionsOnly();
        ApplicationUser mentioned = mock(ApplicationUser.class);
        org.mockito.Mockito.when(userManager.getUserByName("alice")).thenReturn(mentioned);
        route(commentEvent("[~alice]"));
        route(edit("alice", "[~alice]"));
        verify(queue, org.mockito.Mockito.times(2)).enqueue(any(String.class));
        verify(notificationService, org.mockito.Mockito.times(2)).processAction(any(), any(),
                eq(NotificationAction.MENTION), eq(List.of(mentioned)), anyMap(), any(), any(), any(DeliveryProgress.class));
        org.mockito.Mockito.verifyNoMoreInteractions(notificationService);
    }

    @Test
    public void disabledContextSkipsMentionBeforeEnqueue() {
        mentionsOnly();
        org.mockito.Mockito.when(adminSettingsService.get(ProjectContexts.KEY, "")).thenReturn("[]");
        route(edit("alice", "[~alice]"));
        verify(queue, never()).enqueue(any(String.class));
    }

    @Test
    public void settingsReadFailureKeepsMentionForWorker() {
        mentionsOnly();
        org.mockito.Mockito.when(adminSettingsService.get(ProjectContexts.KEY, "")).thenThrow(new IllegalStateException());
        route(edit("alice", "[~alice]"));
        verify(queue).enqueue(any(String.class));
    }
}
