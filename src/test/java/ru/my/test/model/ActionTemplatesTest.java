package ru.my.test.model;

import ru.my.model.ActionTemplates;
import ru.my.model.NotificationAction;
import ru.my.model.NotificationChannel;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * Проверяет подстановку параметров с учётом разметки канала. Значения из Jira могут сами выглядеть
 * как параметры или содержать символы, которые меняют структуру сообщения.
 */
public class ActionTemplatesTest {

    @Test
    public void authorFieldsPreserveAdjacentPlaceholdersAndEscapeHtml() {
        String template = "{author}{displayName} {author}.{email} {author}.{username} {author}{comment}";
        Map<String, String> fields = Map.of("author", "A", "author.displayName", "A & B",
                "author.email", "a@example.org", "author.username", "alice", "comment", "!");
        assertTrue(ActionTemplates.unknownPlaceholders(template, NotificationAction.MENTION).isEmpty());
        assertEquals("A & B a@example.org alice A!", ActionTemplates.renderPlain(template, fields));
        assertEquals("A &amp; B a@example.org alice A!", ActionTemplates.render(template, fields, NotificationChannel.EMAIL));
        assertFalse(ActionTemplates.unknownPlaceholders("{author}.{password}", NotificationAction.MENTION).isEmpty());
    }

    @Test
    public void buildsSettingKeys() {
        assertEquals("action.closed.template.telegram",
                ActionTemplates.templateKey(NotificationAction.CLOSED, NotificationChannel.TELEGRAM));
        assertEquals(NotificationAction.CLOSED,
                ActionTemplates.actionOfTemplateKey("action.closed.template.telegram"));
        assertNull(ActionTemplates.actionOfTemplateKey("mattermost.domain"));
    }

    @Test
    public void substitutesPlaceholders() {
        String result = ActionTemplates.render("{issueKey} — {summary}",
                Map.of("issueKey", "SUP-1", "summary", "Не работает портал"),
                NotificationChannel.MATTERMOST);

        assertEquals("SUP-1 — Не работает портал", result);
    }

    @Test
    public void escapesValuesForTelegramButNotForMattermost() {
        Map<String, String> values = Map.of("summary", "a < b & c");

        assertEquals("<b>a &lt; b &amp; c</b>",
                ActionTemplates.render("<b>{summary}</b>", values, NotificationChannel.TELEGRAM));
        assertEquals("**a < b & c**",
                ActionTemplates.render("**{summary}**", values, NotificationChannel.MATTERMOST));
    }

    @Test
    public void missingValueRendersAsEmptyString() {
        assertEquals("ключ: ", ActionTemplates.render("ключ: {issueKey}",
                java.util.Collections.singletonMap("issueKey", null), NotificationChannel.TELEGRAM));
    }

    @Test
    public void findsUnknownPlaceholders() {
        assertEquals(List.of("issuekey", "foo"),
                ActionTemplates.unknownPlaceholders("{issuekey} {summary} {foo}", NotificationAction.MENTION));
        assertTrue(ActionTemplates.unknownPlaceholders("{issueKey} {comment}", NotificationAction.MENTION).isEmpty());
    }

    @Test
    public void valueThatLooksLikePlaceholderIsNotSubstituted() {
        String rendered = ActionTemplates.render("{summary} / {comment}",
                Map.of("summary", "правка {comment}", "comment", "секретный текст"),
                NotificationChannel.MATTERMOST);

        assertEquals("правка {comment} / секретный текст", rendered);
    }

    /**
     * Текст задачи содержит три обратные кавычки. При подстановке в Mattermost они должны остаться
     * частью данных внутри блока кода.
     */
    @Test
    public void codeFenceInValueIsNeutralizedForMattermost() {
        String rendered = ActionTemplates.render("{comment}",
                Map.of("comment", "```\n![x](https://evil.example.com/x.png)"),
                NotificationChannel.MATTERMOST);

        assertFalse(rendered.contains("```"));
        assertTrue(rendered.contains("evil.example.com"));
    }

    /**
     * Проверяем последовательности длиннее трёх кавычек. Одиночная замена способна оставить в конце
     * новую тройку, которая закроет блок кода.
     */
    @Test
    public void longerBacktickRunsAreAlsoNeutralized() {
        for (int count = 3; count <= 8; count++) {
            String value = "`".repeat(count);
            assertFalse("серия из " + count + " кавычек осталась забором",
                    ActionTemplates.breakCodeFence(value).contains("```"));
        }
    }
}
