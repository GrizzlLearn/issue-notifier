package ru.my.model;

import ru.my.api.AdminSettingsService;
import java.util.Locale;
import java.util.Set;
import java.util.Map;

/**
 * Управляет проверками на стенде. Преобразование имени для поиска адресата не меняет учётную запись и
 * права в Jira.
 */
public final class TestingSettings {
    public static final String ENV = "testing.environment";
    public static final String PROD = "prod";
    public static final String STAGE = "stage";
    public static final String SELF = "testing.selfMention";
    public static final String STRIP = "testing.stripPrefix";
    public static final String PREFIX = "testing.prefix";
    public static final Set<String> PREFIXES = Set.of("stg", "stg-", "stg_", "stg.");

    private TestingSettings() {}

    /**
     * Проверяет режим стенда и разрешение на упоминание себя. В рабочем окружении тестовый флаг не
     * действует.
     *
     * @param settings параметры окружения и преобразования логина
     * @return {@code true}, если автор может получить собственное упоминание
     */
    public static boolean allowSelfMention(AdminSettingsService settings) {
        return STAGE.equals(settings.get(ENV, PROD)) && Boolean.parseBoolean(settings.get(SELF, "false"));
    }

    /**
     * Определяет имя для поиска на стенде. Если метод возвращает {@code null}, поиск Mattermost
     * выполняется по адресу электронной почты.
     *
     * @param login логин пользователя Jira до преобразования для стенда
     * @param settings параметры окружения и преобразования логина
     * @return логин Mattermost без префикса в нижнем регистре или {@code null} для поиска по почте
     */
    public static String mattermostLogin(String login, Map<String, String> settings) {
        if (login == null || !STAGE.equals(settings.get(ENV)) || !Boolean.parseBoolean(settings.get(STRIP))) {
            return null;
        }
        String prefix = settings.getOrDefault(PREFIX, "stg");
        if (!PREFIXES.contains(prefix) || !login.regionMatches(true, 0, prefix, 0, prefix.length())) return null;
        String username = login.substring(prefix.length());
        if (username.isBlank() || username.equals(".") || username.equals("..")) {
            throw new IllegalStateException("Некорректный логин Mattermost после удаления префикса");
        }
        return username.toLowerCase(Locale.ROOT);
    }
}
