package ru.my.test.model;

import ru.my.model.DigestChannels;
import ru.my.model.DigestRule;
import ru.my.model.NotificationAction;
import ru.my.model.NotificationChannel;
import ru.my.model.ProjectContext;
import ru.my.model.ProjectContexts;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ProjectContextsTest {

    /**
     * Проверяет сохранение условий и независимых периодов в контексте.
     * Условия без исполнителя и без его комментария совместимы только в режиме ИЛИ.
     * Дробное число часов при чтении JSON не должно округляться до допустимого значения.
     *
     * @throws Exception если не удалось записать или прочитать условия рассылки
     */
    @Test
    public void digestConditionsRoundTripAndValidation() throws Exception {
        var rule = new DigestRule();
        rule.name = "Задачи";
        rule.unassigned = rule.missingComment = rule.noDueDate = true;
        rule.inactive = rule.staleStatus = true;
        rule.inactiveHours = 12;
        rule.statusHours = 72;
        assertNotNull(rule.error(null));
        rule.matchAny = true;
        assertNull(rule.error(null));
        var context = new ProjectContext("a1", "Test", Set.of("A"), Set.of(), Map.of(), Map.of(),
                Map.of(), List.of(rule));
        var saved = ProjectContexts.parse(ProjectContexts.format(List.of(context))).get(0).digests().get(0);
        assertTrue(saved.matchAny && saved.unassigned && saved.noDueDate && saved.missingComment);
        assertTrue(saved.inactive && saved.staleStatus);
        assertEquals(12, saved.inactiveHours);
        assertEquals(72, saved.statusHours);
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var invalid = mapper.readValue("""
                {"name":"Test","inactiveHours":1.5,"statusHours":0}
                """, DigestRule.class);
        assertEquals(0, invalid.inactiveHours);
        assertNotNull(invalid.error(null));
    }

    /**
     * Старые правила по умолчанию используют личную доставку. После переключения
     * на каналы правило сохраняется без личных получателей. Повторное имя канала
     * учитывается в лимите один раз, а переменная получателя в шаблоне недопустима.
     */
    @Test
    public void channelOnlyRuleRoundTrip() {
        var rule = new DigestRule();
        assertTrue(rule.personal);
        assertFalse(rule.channelsEnabled);
        rule.name = "Сводка";
        rule.personal = false;
        rule.enabled = rule.channelsEnabled = rule.manualChannels = true;
        rule.recipients = "";
        rule.statuses = Map.of("A", Set.of("1"));
        rule.channelNames = List.of("one", "two", "one");
        assertNull(rule.error(null));
        var context = new ProjectContext("a1", "Test", Set.of("A"), Set.of(), Map.of(), Map.of(),
                Map.of(), List.of(rule));
        var saved = ProjectContexts.parse(ProjectContexts.format(List.of(context))).get(0).digests().get(0);
        assertFalse(saved.personal);
        assertEquals(2, DigestChannels.parse(Map.of()).required(saved));
        saved.channelTemplate = "Проверьте задачи";
        assertNull(saved.error(null));
        saved.channelTemplate = "{digest}";
        assertNull(saved.error(null));
        saved.channelTemplate = "   ";
        assertNotNull(saved.error(null));
        saved.channelTemplate = "{recipient} {list_of_tasks}";
        assertNotNull(saved.error(null));
    }

    @Test
    public void fractionalCommentHoursAreNotRoundedByJackson() throws Exception {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        var rule = mapper.readValue("{\"name\":\"Test\",\"commentHours\":1.5}", DigestRule.class);
        assertEquals("Укажите положительное целое число часов для проверки комментариев",
                rule.error(NotificationChannel.EMAIL));
        rule.commentHours = 12;
        assertEquals(12, mapper.readTree(mapper.writeValueAsString(rule)).get("commentHours").asInt());
    }

    @Test
    public void digestCommentHoursRoundTripAndLegacyDefault() {
        var rule = new DigestRule();
        rule.name = "Напоминание";
        rule.missingComment = true;
        rule.enabled = true;
        rule.commentHours = 0;
        assertEquals("Укажите положительное целое число часов для проверки комментариев",
                rule.error(NotificationChannel.EMAIL));
        rule.commentHours = 37;
        assertEquals("Выберите проекты и статусы", rule.error(NotificationChannel.EMAIL));
        var context = new ProjectContext("a1", "Test", Set.of("A"), Set.of(), Map.of(), Map.of(),
                Map.of(), List.of(rule));
        String raw = ProjectContexts.format(List.of(context));
        assertEquals(37, ProjectContexts.parse(raw).get(0).digests().get(0).commentHours);
        String legacy = "[{\"id\":\"a1\",\"digests\":[{\"missingComment\":true}]}]";
        assertEquals(24, ProjectContexts.parse(legacy).get(0).digests().get(0).commentHours);
    }

    @Test
    public void jsmInheritsOnlyTemplatesWithinContextAfterRoundTrip() {
        for (NotificationAction action : NotificationAction.values()) {
            if (!action.isJsmComment()) continue;
            var saved = context("a1", Set.of("HELP"), Set.of(), Map.of(action.key(),
                    new ProjectContext.ActionSetting(true, "assignee", null, null, true)));
            var loaded = ProjectContexts.parse(ProjectContexts.format(List.of(saved))).get(0);
            var base = action.isMention() ? NotificationAction.MENTION : NotificationAction.COMMENT_ADDED;
            assertEquals(base, loaded.templateAction(action));
            assertFalse(loaded.isEnabled(base));
            assertTrue(loaded.isEnabled(action));
            assertEquals("assignee", loaded.recipients(action));
            assertEquals(action, context("a2", Set.of(), Set.of(), Map.of(action.key(),
                    new ProjectContext.ActionSetting(true, ""))).templateAction(action));
        }
    }

    /**
     * Задаёт состав проектов и правила до записи в JSON. Позволяет сравнить их с восстановленной
     * моделью.
     *
     * @param id идентификатор записи
     * @param projects ключи выбранных проектов
     * @param categories идентификаторы категорий проектов
     * @param actions настройки действий по их ключам
     * @return контекст с переданными привязками
     */
    private static ProjectContext context(String id, Set<String> projects, Set<String> categories,
                                          Map<String, ProjectContext.ActionSetting> actions) {
        return new ProjectContext(id, "Контекст " + id, projects, categories, actions, Map.of());
    }

    /**
     * Оставляет только действие упоминания, чтобы отделить его состояние от параметров соседних
     * действий.
     *
     * @return настройки упоминания для тестового контекста
     */
    private static Map<String, ProjectContext.ActionSetting> mentionOnly() {
        return Map.of(NotificationAction.MENTION.key(), new ProjectContext.ActionSetting(true, ""));
    }

    @Test
    public void parseReturnsDefaultContextWhenSettingIsEmpty() {
        List<ProjectContext> contexts = ProjectContexts.parse("");

        assertEquals(1, contexts.size());
        assertTrue(contexts.get(0).isDefault());
    }

    @Test
    public void parseAppendsDefaultContextLast() {
        String raw = ProjectContexts.format(List.of(context("a1", Set.of("HELP"), Set.of(), Map.of())));

        List<ProjectContext> contexts = ProjectContexts.parse(raw);

        assertEquals(2, contexts.size());
        assertEquals("a1", contexts.get(0).id());
        assertTrue(contexts.get(1).isDefault());
    }

    /**
     * В имени контекста могут встретиться кавычки и разделители. Проверяем восстановление исходного
     * названия после записи и чтения JSON.
     */
    @Test
    public void roundTripKeepsNameWithJsonSpecialCharacters() {
        String name = "Категория \"А\": поддержка, 1-я линия; \\ конец";
        ProjectContext saved = new ProjectContext("a1", name, Set.of("HELP"), Set.of("10000"),
                mentionOnly(), Map.of("HELP", Set.of("10001", "3")));

        List<ProjectContext> contexts = ProjectContexts.parse(ProjectContexts.format(List.of(saved)));

        ProjectContext loaded = contexts.get(0);
        assertEquals(name, loaded.name());
        assertEquals(Set.of("HELP"), loaded.projects());
        assertEquals(Set.of("10000"), loaded.categories());
        assertTrue(loaded.isEnabled(NotificationAction.MENTION));
        assertEquals(Set.of("10001", "3"), loaded.closingStatuses("HELP"));
    }

    @Test
    public void roundTripKeepsActionRecipients() {
        ProjectContext saved = context("a1", Set.of("HELP"), Set.of(),
                Map.of(NotificationAction.CLOSED.key(),
                        new ProjectContext.ActionSetting(true, "reporter,assignee")));

        ProjectContext loaded = ProjectContexts.parse(ProjectContexts.format(List.of(saved))).get(0);

        assertEquals("reporter,assignee", loaded.recipients(NotificationAction.CLOSED));
    }

    /**
     * Одни и те же настройки должны давать одинаковую последовательность проектов. Случайная
     * перестановка создала бы ложное изменение при сравнении версий.
     */
    @Test
    public void roundTripKeepsProjectOrder() {
        java.util.Set<String> ordered = new java.util.LinkedHashSet<>(
                List.of("ZED", "ALPHA", "MID", "BETA"));
        ProjectContext saved = new ProjectContext("a1", "Контекст", ordered, Set.of(), Map.of(), Map.of());

        ProjectContext loaded = ProjectContexts.parse(ProjectContexts.format(List.of(saved))).get(0);

        assertEquals(List.of("ZED", "ALPHA", "MID", "BETA"), List.copyOf(loaded.projects()));
    }

    @Test
    public void parseIgnoresGarbage() {
        assertEquals(1, ProjectContexts.parse("не json").size());
        assertEquals(1, ProjectContexts.parse("{\"id\":\"a1\"}").size());
        assertEquals(1, ProjectContexts.parse("[\"строка\", 42, null]").size());
    }

    @Test
    public void parseDropsContextWithoutId() {
        List<ProjectContext> contexts = ProjectContexts.parse("[{\"name\":\"Без id\"}]");

        assertEquals(1, contexts.size());
        assertTrue(contexts.get(0).isDefault());
    }

    @Test
    public void parseDropsUnknownActionKey() {
        String raw = "[{\"id\":\"a1\",\"actions\":{\"mentoin\":{\"enabled\":true}}}]";

        ProjectContext loaded = ProjectContexts.parse(raw).get(0);

        assertTrue(loaded.actionKeys().isEmpty());
    }

    @Test
    public void actionIsDisabledWhenThereIsNoRecord() {
        ProjectContext loaded = ProjectContexts.parse("[{\"id\":\"a1\"}]").get(0);

        assertFalse(loaded.isEnabled(NotificationAction.MENTION));
        assertEquals("", loaded.recipients(NotificationAction.MENTION));
    }

    @Test
    public void resolveReturnsContextOfExplicitProject() {
        List<ProjectContext> contexts = List.of(
                context("a1", Set.of("HELP"), Set.of(), Map.of()),
                ProjectContexts.emptyDefault());

        assertEquals("a1", ProjectContexts.resolve(contexts, "HELP", null).id());
    }

    @Test
    public void resolveReturnsContextOfProjectCategory() {
        List<ProjectContext> contexts = List.of(
                context("a1", Set.of(), Set.of("10000"), Map.of()),
                ProjectContexts.emptyDefault());

        assertEquals("a1", ProjectContexts.resolve(contexts, "HELP", 10000L).id());
    }

    /**
     * Проект состоит в категории, но для него есть отдельная настройка. Проверяем, что явное назначение
     * имеет приоритет над категорией.
     */
    @Test
    public void resolvePrefersExplicitProjectOverCategory() {
        List<ProjectContext> contexts = List.of(
                context("byCategory", Set.of(), Set.of("10000"), Map.of()),
                context("byProject", Set.of("HELP"), Set.of(), Map.of()),
                ProjectContexts.emptyDefault());

        assertEquals("byProject", ProjectContexts.resolve(contexts, "HELP", 10000L).id());
    }

    /**
     * Новые конфликты отклоняются при сохранении. Для старых данных с повторяющимися привязками
     * проверяем выбор первой записи.
     */
    @Test
    public void resolveTakesFirstContextWhenProjectIsDuplicated() {
        List<ProjectContext> contexts = List.of(
                context("first", Set.of("HELP"), Set.of(), Map.of()),
                context("second", Set.of("HELP"), Set.of(), Map.of()),
                ProjectContexts.emptyDefault());

        assertEquals("first", ProjectContexts.resolve(contexts, "HELP", 10000L).id());
    }

    @Test
    public void resolveFallsBackToDefaultContext() {
        List<ProjectContext> contexts = ProjectContexts.parse(
                ProjectContexts.format(List.of(context("a1", Set.of("HELP"), Set.of(), mentionOnly()))));

        ProjectContext resolved = ProjectContexts.resolve(contexts, "OTHER", 99999L);

        assertTrue(resolved.isDefault());
        assertFalse(resolved.isEnabled(NotificationAction.MENTION));
    }

    /**
     * После удаления категории в Jira её ключ может остаться в настройках. Обработка остальных проектов
     * должна продолжаться.
     */
    @Test
    public void resolveHandlesMissingCategory() {
        List<ProjectContext> contexts = List.of(
                context("a1", Set.of(), Set.of("10000"), Map.of()),
                ProjectContexts.emptyDefault());

        assertTrue(ProjectContexts.resolve(contexts, "HELP", null).isDefault());
    }

    @Test
    public void closingStatusesAreKeptPerProject() {
        ProjectContext saved = new ProjectContext("a1", "Портал", Set.of("HELP", "SUP"), Set.of(),
                Map.of(), Map.of("HELP", Set.of("10001")));

        ProjectContext loaded = ProjectContexts.parse(ProjectContexts.format(List.of(saved))).get(0);

        assertTrue(loaded.isClosing("HELP", "10001"));
        assertFalse(loaded.isClosing("HELP", "3"));
        assertFalse("проект без выбранных статусов о закрытии не уведомляет",
                loaded.isClosing("SUP", "10001"));
    }

    @Test
    public void byIdFindsContextAndReturnsNullForUnknown() {
        List<ProjectContext> contexts = ProjectContexts.parse(
                ProjectContexts.format(List.of(context("a1", Set.of(), Set.of(), Map.of()))));

        ProjectContext found = ProjectContexts.byId(contexts, "a1");
        ProjectContext builtIn = ProjectContexts.byId(contexts, ProjectContexts.DEFAULT_ID);

        assertNotNull(found);
        assertEquals("a1", found.id());
        assertNotNull(builtIn);
        assertEquals(ProjectContexts.DEFAULT_ID, builtIn.id());
        assertNull(ProjectContexts.byId(contexts, "нет такого"));
    }

    /**
     * Встроенный контекст уже сохранён в настройках. При чтении нельзя добавить ещё один экземпляр с
     * начальными значениями.
     */
    @Test
    public void parseKeepsSingleDefaultContext() {
        String raw = ProjectContexts.format(List.of(
                context("a1", Set.of("HELP"), Set.of(), Map.of()),
                new ProjectContext(ProjectContexts.DEFAULT_ID, "Остальные проекты",
                        Set.of(), Set.of(), mentionOnly(), Map.of())));

        List<ProjectContext> contexts = ProjectContexts.parse(raw);

        assertEquals(2, contexts.size());
        assertTrue(contexts.get(1).isDefault());
        assertTrue("настройки встроенного контекста должны сохраняться",
                contexts.get(1).isEnabled(NotificationAction.MENTION));
    }
    @Test
    public void closingStatusesAreCopiedFromCaller() {
        Set<String> statuses = new java.util.LinkedHashSet<>(Set.of("done"));
        ProjectContext context = new ProjectContext("a1", "Context", Set.of(), Set.of(),
                Map.of(), Map.of("PROJ", statuses));

        statuses.clear();
        statuses.add("open");

        assertTrue(context.isClosing("PROJ", "done"));
        assertFalse(context.isClosing("PROJ", "open"));
    }

}
