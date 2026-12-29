package ru.my.test.servlet;

import ru.my.servlet.AdminPageData;

import com.atlassian.jira.action.issue.customfields.MockCustomFieldType;
import com.atlassian.jira.issue.fields.CustomField;
import com.atlassian.jira.issue.fields.MockCustomField;
import com.atlassian.jira.issue.status.Status;
import com.atlassian.jira.issue.status.category.StatusCategory;
import com.atlassian.jira.project.MockProject;
import com.atlassian.jira.project.ProjectCategory;
import com.atlassian.jira.project.Project;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Проверяет справочники, которые сервлет встраивает в страницу. Данные должны сохранить связь
 * проектов со статусами и полями, а имена из Jira должны остаться строками внутри скрипта.
 */
public class AdminPageDataTest {

    /**
     * Создаёт проект для проверки доступности и отображения в справочнике Jira.
     *
     * @param id идентификатор записи
     * @param key ключ проекта Jira
     * @param name название объекта в интерфейсе Jira
     * @param typeKey ключ типа объекта Jira
     * @return проект с заданным ключом и названием
     */
    private static Project project(long id, String key, String name, String typeKey) {
        MockProject p = new MockProject(id, key, name);
        p.setProjectTypeKey(typeKey);
        return p;
    }

    /**
     * Связывает рабочий статус с категорией для проверки данных формы.
     *
     * @param id идентификатор записи
     * @param name название объекта в интерфейсе Jira
     * @param categoryKey ключ категории статуса Jira
     * @return статус Jira с заданной категорией
     */
    private static Status status(String id, String name, String categoryKey) {
        StatusCategory category = mock(StatusCategory.class);
        when(category.getKey()).thenReturn(categoryKey);
        Status status = mock(Status.class);
        when(status.getId()).thenReturn(id);
        when(status.getName()).thenReturn(name);
        when(status.getStatusCategory()).thenReturn(category);
        return status;
    }

    /**
     * Связывает поле со списком проектов для проверки доступности источника получателей.
     *
     * @param id идентификатор записи
     * @param name название объекта в интерфейсе Jira
     * @param typeKey ключ типа объекта Jira
     * @param projects ключи выбранных проектов
     * @return пользовательское поле с заданной областью действия
     */
    private static CustomField customField(String id, String name, String typeKey, List<Project> projects) {
        MockCustomFieldType type = new MockCustomFieldType();
        type.setKey(typeKey);
        return new MockCustomField(id, name, type).setAssociatedProjectObjects(projects)
                .setIsAllProjects(projects.isEmpty());
    }

    @Test
    public void jsonContainsProjectsWithServiceDeskFlag() {
        String json = AdminPageData.toJson(
                List.of(project(1L, "SUP", "Поддержка", "service_desk"),
                        project(2L, "DEV", "Разработка", "software")),
                List.of(), List.of(), List.of(), Map.of("SUP", Set.of("3")));

        assertTrue(json.contains("{\"value\":\"SUP\",\"label\":\"Поддержка (SUP)\",\"serviceDesk\":true,\"category\":null}"));
        assertTrue(json.contains("{\"value\":\"DEV\",\"label\":\"Разработка (DEV)\",\"serviceDesk\":false,\"category\":null}"));
        assertTrue(json.contains("\"projectStatuses\":{\"SUP\":[\"3\"]}"));
        assertTrue(json.indexOf("SUP") < json.indexOf("DEV"));
    }

    @Test
    public void jsonMarksStatusesOfDoneCategory() {
        String json = AdminPageData.toJson(List.of(),
                List.of(status("3", "В работе", "indeterminate"), status("10001", "Готово", "done")),
                List.of(), List.of(), Map.of());

        assertTrue(json.contains("{\"value\":\"3\",\"label\":\"В работе\",\"done\":false}"));
        assertTrue(json.contains("{\"value\":\"10001\",\"label\":\"Готово\",\"done\":true}"));
    }

    @Test
    public void jsonContainsActionCatalog() {
        String json = AdminPageData.toJson(List.of(), List.of(), List.of(), List.of(), Map.of());

        assertTrue(json.contains("\"key\":\"mention\""));
        assertTrue(json.contains("\"templateKey\":\"action.closed.template.telegram\""));
        assertTrue(json.contains("\"placeholders\":[\"issueKey\",\"issueUrl\",\"summary\",\"project\",\"author\",\"status\",\"portalUrl\",\"reporter\",\"recipient\",\"author.displayName\",\"author.email\",\"author.username\",\"reporter.displayName\",\"reporter.email\",\"reporter.username\",\"recipient.displayName\",\"recipient.email\",\"recipient.username\"]"));
    }

    /**
     * Адресаты берутся только из полей с пользователями. Поля другого типа не должны появляться среди
     * источников получателей.
     */
    @Test
    public void jsonContainsOnlyUserPickerFields() {
        String json = AdminPageData.toJson(List.of(), List.of(), List.of(
                customField("customfield_10100", "Согласующий",
                        "com.atlassian.jira.plugin.system.customfieldtypes:userpicker",
                        List.of(project(1L, "SUP", "Поддержка", "service_desk"))),
                customField("customfield_10200", "Срок",
                        "com.atlassian.jira.plugin.system.customfieldtypes:datepicker", List.of())),
                List.of(), Map.of());

        assertTrue(json.contains("{\"value\":\"customfield_10100\",\"label\":\"Согласующий\",\"scope\":\"SUP\",\"global\":false,\"projects\":[\"SUP\"]}"));
        assertFalse(json.contains("customfield_10200"));
    }

    /**
     * У поля без ограничения по проектам нет перечня привязок. Форма должна предлагать его в любом
     * контексте.
     */
    @Test
    public void globalUserPickerFieldIsMarkedAsAllProjects() {
        String json = AdminPageData.toJson(List.of(), List.of(), List.of(
                customField("customfield_10300", "Ответственный",
                        "com.atlassian.jira.plugin.system.customfieldtypes:multiuserpicker", List.of())),
                List.of(), Map.of());

        assertTrue(json.contains("\"scope\":\"все проекты\",\"global\":true,\"projects\":[]"));
    }

    /**
     * У некоторых действий адресата определяет само событие. Проверяем, что редактор получит признак
     * доступности ручного выбора.
     */
    @Test
    public void jsonMarksActionsWithConfigurableRecipients() {
        String json = AdminPageData.toJson(List.of(), List.of(), List.of(), List.of(), Map.of());

        assertTrue(json.contains("\"key\":\"closed\",\"title\":\"Переход в закрывающий статус\","
                + "\"recipientsConfigurable\":true"));
        assertTrue(json.contains("\"key\":\"assigned\",\"title\":\"Назначение исполнителем\","
                + "\"recipientsConfigurable\":false"));
    }

    /**
     * Для выбора целой категории клиенту нужна связь с проектами. Проверяем наличие этой связи в
     * исходных данных страницы.
     */
    @Test
    public void jsonContainsCategoriesAndProjectCategory() {
        ProjectCategory category = mock(ProjectCategory.class);
        when(category.getId()).thenReturn(10000L);
        when(category.getName()).thenReturn("Портал");
        MockProject portal = new MockProject(1L, "SUP", "Поддержка");
        portal.setProjectCategory(category);

        String json = AdminPageData.toJson(
                List.of(portal, project(2L, "DEV", "Разработка", "software")),
                List.of(), List.of(), List.of(category), Map.of());

        assertTrue(json.contains("\"categories\":[{\"value\":\"10000\",\"label\":\"Портал\"}]"));
        assertTrue(json.contains("\"SUP\",\"label\":\"Поддержка (SUP)\",\"serviceDesk\":false,\"category\":\"10000\""));
        assertTrue(json.contains("\"DEV\",\"label\":\"Разработка (DEV)\",\"serviceDesk\":false,\"category\":null"));
    }

    /**
     * Имя проекта встраивается в скрипт начальной загрузки. Специально включаем в имя закрывающий тег,
     * чтобы проверить границу между данными и разметкой.
     */
    @Test
    public void embedEscapesClosingTagSequence() {
        String json = AdminPageData.toJson(
                List.of(project(1L, "XSS", "</script><img src=x>", "software")),
                List.of(), List.of(), List.of(), Map.of());

        String embedded = AdminPageData.embed(json);

        assertFalse(embedded.contains("</script><img"));
        assertTrue(embedded.contains("<\\/script>"));
        assertTrue(embedded.endsWith(";</script>"));
    }
}
