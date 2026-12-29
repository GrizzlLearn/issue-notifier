package ru.my.test.impl.util;

import ru.my.impl.util.TextLimit;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Проверяет границу в единицах UTF-16. Если ограничение проходит внутри пары, результат должен
 * закончиться перед всем символом.
 */
public class TextLimitTest {

    @Test
    public void shortTextIsNotTouched() {
        assertEquals("коротко", TextLimit.cut("коротко", 100));
        assertNull(TextLimit.cut(null, 10));
    }

    @Test
    public void cutsToLimit() {
        assertEquals("абвг", TextLimit.cut("абвгде", 4));
    }

    /**
     * Граница проходит между двумя частями эмодзи. Проверяем, что после сокращения не останется
     * одиночный суррогат.
     */
    @Test
    public void doesNotSplitSurrogatePair() {
        String text = "аб😀вг";

        String cut = TextLimit.cut(text, 3);

        assertEquals("аб", cut);
        assertTrue(cut.codePoints().allMatch(Character::isDefined));
    }

    @Test
    public void keepsWholePairWhenItFits() {
        assertEquals("аб😀", TextLimit.cut("аб😀вг", 4));
    }
}
