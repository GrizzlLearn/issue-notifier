package ru.my.test.model;

import ru.my.model.CommentTextMode;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class CommentTextModeTest {

    @Test
    public void resolvesConfiguredModeOrUserChoice() {
        for (CommentTextMode mode : CommentTextMode.values()) {
            assertEquals(mode, CommentTextMode.resolve(mode.key()));
        }
        assertEquals(CommentTextMode.USER, CommentTextMode.resolve(null));
        assertEquals(CommentTextMode.USER, CommentTextMode.resolve(""));
        assertEquals(CommentTextMode.USER, CommentTextMode.resolve("invalid"));
    }
}
