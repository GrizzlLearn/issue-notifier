package ru.my.impl;

import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import com.atlassian.plugin.web.Condition;
import ru.my.api.AdminSettingsService;

import javax.inject.Inject;
import java.util.Map;

public class UserAccessCondition implements Condition {
    private final JiraAuthenticationContext auth;
    private final AdminSettingsService settings;

    @Inject
    public UserAccessCondition(@ComponentImport JiraAuthenticationContext auth, AdminSettingsService settings) {
        this.auth = auth;
        this.settings = settings;
    }

    @Override public void init(Map<String, String> params) {}

    @Override public boolean shouldDisplay(Map<String, Object> context) {
        return UserAccess.allows(settings, auth.getLoggedInUser());
    }
}
