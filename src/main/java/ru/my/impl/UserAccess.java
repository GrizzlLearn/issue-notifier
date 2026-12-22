package ru.my.impl;

import com.atlassian.jira.user.ApplicationUser;
import ru.my.api.AdminSettingsService;

public final class UserAccess {
    public static final String KEY = "access.userKeys";

    public static final String ALL = "access.all";

    private UserAccess() {}

    public static boolean allows(AdminSettingsService settings, ApplicationUser user) {
        if (user == null || !user.isActive()) return false;
        if ("true".equals(settings.get(ALL, "false"))) return true;
        String keys = settings.get(KEY, "");
        return keys != null && keys.lines().anyMatch(user.getKey()::equals);
    }
}
