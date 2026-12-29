package ru.my.api;

import com.atlassian.jira.user.ApplicationUser;
import ru.my.model.UserSettings;

/**
 * Читает и сохраняет личные настройки уведомлений. Пока пользователь не сохранил их впервые, сервис
 * применяет значения по умолчанию.
 */
public interface UserSettingsService {

    /**
     * Возвращает настройки пользователя из БД.
     * Если пользователь ещё не настраивал плагин — возвращает {@link UserSettings#defaultSettings()}.
     *
     * @param user пользователь Jira
     * @return настройки; никогда не {@code null}
     */
    UserSettings getSettings(ApplicationUser user);

    /**
     * Сохраняет личные настройки пользователя. При первом сохранении создаёт запись, при последующих
     * обновляет её.
     *
     * @param user     пользователь Jira
     * @param settings новые настройки
     */
    void saveSettings(ApplicationUser user, UserSettings settings);
}
