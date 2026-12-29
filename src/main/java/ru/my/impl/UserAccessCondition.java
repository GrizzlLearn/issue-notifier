package ru.my.impl;

import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.plugin.web.Condition;
import ru.my.api.AdminSettingsService;

import javax.inject.Inject;
import java.util.Map;

/**
 * Определяет видимость пункта «Уведомления» для текущего пользователя Jira. Уже открытая страница
 * может сохранить ссылку после отзыва доступа, поэтому проверку прав повторяют при открытии настроек.
 */
public class UserAccessCondition implements Condition {
    private final JiraAuthenticationContext auth;
    private final AdminSettingsService settings;

    /**
     * Связывает проверку видимости меню с текущей сессией Jira и общей политикой доступа.
     *
     * @param auth контекст текущего пользователя Jira
     * @param settings общие настройки плагина
     */
    @Inject
    public UserAccessCondition(@ComponentImport JiraAuthenticationContext auth, AdminSettingsService settings) {
        this.auth = auth;
        this.settings = settings;
    }

    /**
     * Принимает параметры при регистрации условия. Доступ определяется текущими настройками плагина,
     * поэтому параметры модуля не сохраняются.
     *
     * @param params параметры условия из дескриптора плагина
     */
    @Override public void init(Map<String, String> params) {}

    /**
     * Проверяет доступ текущего пользователя при построении меню Jira.
     *
     * @param context контекст меню Jira, доступ определяется по текущему пользователю
     * @return {@code true}, если пункт личных настроек можно показать
     */
    @Override public boolean shouldDisplay(Map<String, Object> context) {
        return UserAccess.allows(settings, auth.getLoggedInUser());
    }
}
