package ru.my.impl;

import com.atlassian.jira.user.ApplicationUser;
import ru.my.api.AdminSettingsService;

public final class UserAccess {
    public static final String KEY = "access.userKeys";

    public static final String ALL = "access.all";

    public static final String DISABLED = "access.disabled";

    /** У старых установок без флага продолжают действовать прежние права. */
    public static boolean disabled(AdminSettingsService settings) {
        return "true".equals(settings.get(DISABLED, "false"));
    }

    private UserAccess() {}

    public static boolean allows(AdminSettingsService settings, ApplicationUser user) {
        if (user == null || !user.isActive() || disabled(settings)) return false;
        if ("true".equals(settings.get(ALL, "false"))) return true;
        String keys = settings.get(KEY, "");
        return keys != null && keys.lines().anyMatch(user.getKey()::equals);
    }
}
