package ru.my.test.impl.util;

import ru.my.impl.util.TextDiff;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

/**
 * Сравнивает порядок строк и признаки добавления или удаления. Неизменившиеся строки нужны как
 * контекст, по которому получатель найдёт нужный фрагмент.
 */
public class TextDiffTest {

    @Test
    public void emptyInputsProduceEmptyDiff() {
        assertTrue(TextDiff.diff(null, null).isEmpty());
        assertTrue(TextDiff.diff("", "").isEmpty());
        assertTrue(TextDiff.diff(null, "").isEmpty());
    }

    @Test
    public void identicalTextProducesOnlyContextLines() {
        List<TextDiff.Line> lines = TextDiff.diff("a\nb\nc", "a\nb\nc");

        assertEquals(3, lines.size());
        assertTrue(lines.stream().allMatch(l -> l.marker() == ' '));
    }

    @Test
    public void additionFromEmptyProducesAllPlusLines() {
        List<TextDiff.Line> lines = TextDiff.diff(null, "x\ny");

        assertEquals(2, lines.size());
        assertEquals('+', lines.get(0).marker());
        assertEquals('+', lines.get(1).marker());
        assertEquals("x", lines.get(0).text());
        assertEquals("y", lines.get(1).text());
    }

    @Test
    public void removalToEmptyProducesAllMinusLines() {
        List<TextDiff.Line> lines = TextDiff.diff("x\ny", null);

        assertEquals(2, lines.size());
        assertEquals('-', lines.get(0).marker());
        assertEquals('-', lines.get(1).marker());
    }

    @Test
    public void singleLineChangeProducesMinusThenPlus() {
        List<TextDiff.Line> lines = TextDiff.diff("old", "new");

        assertEquals(2, lines.size());
        assertEquals('-', lines.get(0).marker());
        assertEquals("old", lines.get(0).text());
        assertEquals('+', lines.get(1).marker());
        assertEquals("new", lines.get(1).text());
    }

    @Test
    public void changeInMiddlePreservesContextLines() {
        List<TextDiff.Line> lines = TextDiff.diff("a\nb\nc", "a\nB\nc");

        assertEquals(4, lines.size());
        assertEquals(' ', lines.get(0).marker());
        assertEquals('-', lines.get(1).marker());
        assertEquals('+', lines.get(2).marker());
        assertEquals(' ', lines.get(3).marker());
    }

    @Test
    public void insertedLineInMiddle() {
        List<TextDiff.Line> lines = TextDiff.diff("a\nc", "a\nb\nc");

        assertEquals(3, lines.size());
        assertEquals(' ', lines.get(0).marker());
        assertEquals('+', lines.get(1).marker());
        assertEquals(' ', lines.get(2).marker());
    }

    @Test
    public void deletedLineInMiddle() {
        List<TextDiff.Line> lines = TextDiff.diff("a\nb\nc", "a\nc");

        assertEquals(3, lines.size());
        assertEquals(' ', lines.get(0).marker());
        assertEquals('-', lines.get(1).marker());
        assertEquals(' ', lines.get(2).marker());
    }

    /**
     * Матрица сравнения растёт как произведение длин двух списков строк. На большом тексте проверяем
     * переход к выводу обеих версий целиком.
     */
    @Test
    public void returnsWholeVersionsWhenTooManyLines() {
        String from = "x\n".repeat(TextDiff.MAX_LINES + 10);
        String to = "y\n".repeat(TextDiff.MAX_LINES + 10);

        List<TextDiff.Line> lines = TextDiff.diff(from, to);

        assertTrue(lines.stream().noneMatch(l -> l.marker() == ' '));
        assertEquals('-', lines.get(0).marker());
        assertEquals('+', lines.get(lines.size() - 1).marker());
    }
}
