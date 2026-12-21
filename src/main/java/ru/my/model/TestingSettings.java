package ru.my.model;

import ru.my.api.AdminSettingsService;
import java.util.Set;

/** Тестовые опции не меняют идентификаторы и права пользователей Jira. */
public final class TestingSettings {
    public static final String ENV = "testing.environment";
    public static final String PROD = "prod";
    public static final String STAGE = "stage";
    public static final String SELF = "testing.selfMention";
    public static final String STRIP = "testing.stripPrefix";
    public static final String PREFIX = "testing.prefix";
    public static final Set<String> PREFIXES = Set.of("stg", "stg-", "stg_", "stg.");

    private TestingSettings() {}

    public static boolean allowSelfMention(AdminSettingsService settings) {
        return STAGE.equals(settings.get(ENV, PROD)) && Boolean.parseBoolean(settings.get(SELF, "false"));
    }

    public static String mentionLogin(String login, AdminSettingsService settings) {
        if (!STAGE.equals(settings.get(ENV, PROD)) || !Boolean.parseBoolean(settings.get(STRIP, "false"))) {
            return login;
        }
        String prefix = settings.get(PREFIX, "stg");
        if (prefix == null || !PREFIXES.contains(prefix)) return login;
        return login.regionMatches(true, 0, prefix, 0, prefix.length())
                ? login.substring(prefix.length()) : login;
    }
}
