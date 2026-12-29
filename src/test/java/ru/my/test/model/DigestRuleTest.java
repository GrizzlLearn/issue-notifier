package ru.my.test.model;

import ru.my.model.DigestRule;
import ru.my.model.ProjectContext;
import ru.my.model.ProjectContexts;

import org.junit.Test;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;
import static ru.my.model.NotificationChannel.TELEGRAM;

/**
 * Проверяет расписание по местному календарю. Если выбранного числа в месяце нет, запуск
 * пропускается. Отдельная проверка сохраняет независимость правил после записи и чтения.
 */
public class DigestRuleTest {
    /**
     * Создаёт исходное расписание, которое тест меняет для конкретного календарного случая.
     *
     * @return правило для проверки плановых запусков
     */
    private DigestRule rule() {
        var rule = new DigestRule();
        rule.name = "Сводка";
        rule.enabled = true;
        rule.time = "09:17";
        rule.day = 31;
        rule.recipients = "reporter,assignee,customfield_10001";
        rule.statuses = Map.of("ITSD", Set.of("123"));
        rule.templates = Map.of("TELEGRAM", "{recipient} {list_of_tasks}");
        return rule;
    }

    @Test
    public void monthlySkipsShortMonthsAndDailyIgnoresDate() {
        var rule = rule();
        var time = ZonedDateTime.parse("2026-03-31T09:17:12+03:00");
        assertTrue(rule.due(time));
        assertFalse(rule.due(time.plusMinutes(1)));
        assertFalse(rule.due(time.plusMonths(1)));
        rule.day = 0;
        assertTrue(rule.due(time.plusMonths(1)));
        rule.enabled = false;
        assertFalse(rule.due(time));
    }

    @Test
    public void weeklyUsesLocalWeekdayAndRejectsConflictingSchedules() {
        var rule = rule();
        rule.weekday = 1;
        assertNotNull(rule.error(TELEGRAM));
        rule.day = 0;
        assertNull(rule.error(TELEGRAM));
        var monday = ZonedDateTime.parse("2026-12-07T09:17:30+03:00");
        assertTrue(rule.due(monday));
        assertTrue(rule.due(monday.plusWeeks(1)));
        assertFalse(rule.due(monday.plusMinutes(1)));
        assertFalse(rule.due(monday.minusDays(1)));
        rule.weekday = 7;
        assertTrue(rule.due(monday.minusDays(1)));
        rule.weekday = 8;
        assertNotNull(rule.error(TELEGRAM));
    }

    @Test
    public void independentRulesRoundTrip() {
        var first = rule();
        var second = rule();
        second.time = "22:01";
        second.day = 0;
        second.weekday = 5;
        second.portal = true;
        second.portalIds = Map.of("ITSD", "7");
        var context = new ProjectContext("default", "", Set.of(), Set.of(), Map.of(), Map.of(),
                Map.of(), List.of(first, second));
        var rules = ProjectContexts.parse(ProjectContexts.format(List.of(context))).get(0).digests();
        assertEquals(2, rules.size());
        assertEquals("09:17", rules.get(0).time);
        assertEquals("22:01", rules.get(1).time);
        assertEquals(5, rules.get(1).weekday);
        assertEquals(first.recipients, rules.get(0).recipients);
        assertEquals(second.portalIds, rules.get(1).portalIds);
        assertEquals(first.statuses, rules.get(0).statuses);
        assertNull(rules.get(1).error(TELEGRAM));
    }

    @Test
    public void rejectIncompleteActiveRules() {
        var rule = rule();
        assertNull(rule.error(TELEGRAM));
        rule.portal = true;
        assertNull(rule.error(TELEGRAM));
        rule.portal = false;
        rule.time = "24:00";
        assertNotNull(rule.error(TELEGRAM));
        rule.time = "00:00";
        rule.day = 32;
        assertNotNull(rule.error(TELEGRAM));
        rule.day = 0;
        rule.recipients = "none";
        assertNotNull(rule.error(TELEGRAM));
        rule.recipients = "watchers";
        rule.templates = Map.of("TELEGRAM", "Забыли список");
        assertNotNull(rule.error(TELEGRAM));
    }

    @Test
    public void portalSourcesDoNotRequireManualIds() {
        var rule = rule();
        rule.portalRecipients = Set.of("customfield_10001");
        assertNull(rule.error(TELEGRAM));
        rule.recipients = "assignee";
        assertNull(rule.error(TELEGRAM));
        rule.portal = true;
        rule.portalRecipients = Set.of();
        assertNull(rule.error(TELEGRAM));
        rule.portalRecipients = null;
        assertNull(rule.error(TELEGRAM));
    }
}
