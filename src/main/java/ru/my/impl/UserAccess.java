package ru.my.impl;

import com.atlassian.jira.user.ApplicationUser;
import ru.my.api.AdminSettingsService;

/**
 * Определяет, кому доступны функции плагина. Проверка учитывает состояние учётной записи Jira, общий
 * запрет и список разрешённых ключей. Права на конкретные задачи проверяются при доставке.
 */
public final class UserAccess {
    public static final String KEY = "access.userKeys";

    public static final String ALL = "access.all";

    public static final String DISABLED = "access.disabled";

    /**
     * Проверяет общий запрет на отправку уведомлений. Если настройка отсутствует, плагин остаётся
     * включённым.
     *
     * @param settings общие настройки плагина
     * @return {@code true}, если администратор явно отключил плагин для всех пользователей
     */
    public static boolean disabled(AdminSettingsService settings) {
        return "true".equals(settings.get(DISABLED, "false"));
    }

    private UserAccess() {}

    /**
     * Проверяет доступ к плагину до выбора каналов. Общий запрет действует и для пользователей из
     * списка. Если доступ открыт не всем, ключ должен совпасть с целой строкой, иначе похожие ключи
     * дадут доступ другому человеку.
     *
     * @param settings общие настройки плагина
     * @param user пользователь Jira, для которого выполняется проверка
     * @return {@code true}, если активному пользователю открыт доступ к плагину
     */
    public static boolean allows(AdminSettingsService settings, ApplicationUser user) {
        if (user == null || !user.isActive() || disabled(settings)) return false;
        if ("true".equals(settings.get(ALL, "false"))) return true;
        String keys = settings.get(KEY, "");
        return keys != null && keys.lines().anyMatch(user.getKey()::equals);
    }
}
