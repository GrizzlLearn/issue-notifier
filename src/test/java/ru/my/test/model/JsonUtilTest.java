package ru.my.test.model;

import ru.my.model.JsonUtil;

import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Проверяет, что экранирование сохраняет исходные данные в строке JSON. Управляющие символы,
 * корректные пары и отдельные суррогаты требуют разной обработки.
 */
public class JsonUtilTest {

    @Test
    public void escapesNewlineAndQuote() {
        assertEquals("\"hello\\nworld\"", JsonUtil.jsonString("hello\nworld"));
        assertEquals("\"say \\\"hi\\\"\"", JsonUtil.jsonString("say \"hi\""));
        assertEquals("\"a\\\\b\"", JsonUtil.jsonString("a\\b"));
    }

    @Test
    public void escapesCarriageReturnAndTab() {
        assertEquals("\"a\\rb\"", JsonUtil.jsonString("a\rb"));
        assertEquals("\"a\\tb\"", JsonUtil.jsonString("a\tb"));
    }

    @Test
    public void escapesControlCharsBelowU0020() {
        assertEquals("\"\\u000b\"", JsonUtil.jsonString(""));
        assertEquals("\"\\u0001\"", JsonUtil.jsonString(""));
        assertEquals("\"\\u001f\"", JsonUtil.jsonString(""));
    }

    @Test
    public void passesEmojiThrough() {
        String rocket = "🚀";
        String result = JsonUtil.jsonString("Fix " + rocket + " deployment");
        assertEquals("\"Fix 🚀 deployment\"", result);
    }

    @Test
    public void escapesLoneSurrogate() {
        String lone = "\uD83D";
        assertEquals("\"\\ud83d\"", JsonUtil.jsonString(lone));
    }

    @Test
    public void handlesNull() {
        assertEquals("null", JsonUtil.jsonString(null));
    }

    @Test
    public void handlesEmptyString() {
        assertEquals("\"\"", JsonUtil.jsonString(""));
    }

    @Test
    public void handlesPlainAscii() {
        assertEquals("\"hello world\"", JsonUtil.jsonString("hello world"));
    }
}
