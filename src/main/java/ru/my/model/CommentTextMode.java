package ru.my.model;

/**
 * Как поступать с текстом комментария в уведомлениях — глобальная настройка
 * администратора ({@link #KEY}).
 * <p>
 * Три состояния вместо галки: администратору нужно уметь не только запретить
 * текст, но и наоборот выдать его всем, не оставляя выбора пользователю.
 */
public enum CommentTextMode {

    /** Текста нет ни у кого; галки в настройках пользователя нет. */
    HIDDEN("hidden"),

    /** Текст есть у всех; личная настройка пользователя игнорируется. */
    SHOWN("shown"),

    /** Разрешены оба варианта — выбирает сам пользователь. */
    USER("user");

    /** Ключ настройки в {@link ru.my.api.AdminSettingsService}. */
    public static final String KEY = "comment.textMode";

    private final String key;

    CommentTextMode(String key) {
        this.key = key;
    }

    /** Значение настройки, например {@code "user"}. */
    public String key() {
        return key;
    }

    /** Режим по {@link #key()}; {@code null} — неизвестное значение. */
    public static CommentTextMode byKey(String key) {
        for (CommentTextMode mode : values()) {
            if (mode.key.equals(key)) {
                return mode;
            }
        }
        return null;
    }

    public static CommentTextMode resolve(String raw) {
        CommentTextMode mode = byKey(raw);
        return mode == null ? USER : mode;
    }
}
