package ru.my.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.cache.Cache;
import com.atlassian.cache.CacheManager;
import com.atlassian.cache.CacheSettingsBuilder;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.impl.util.AoUpsert;
import net.java.ao.Query;
import ru.my.ao.UserNotificationSettingsEntity;
import ru.my.api.UserSettingsService;
import ru.my.model.NotificationChannel;
import ru.my.model.UserSettings;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.inject.Named;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Реализация {@link UserSettingsService} на базе Active Objects.
 * Использует upsert-паттерн: при сохранении ищет существующую запись по
 * {@code USER_KEY} и обновляет её, либо создаёт новую.
 * <p>
 * Кеш кластерный: пользователь меняет настройки на той ноде, куда попал его
 * запрос, а рассылку может вести другая — реплицируемая инвалидация не даёт ей
 * работать со старым списком каналов.
 */
@Named
@ExportAsService(UserSettingsService.class)
public class UserSettingsServiceImpl implements UserSettingsService {

    private static final Logger log = LoggerFactory.getLogger(UserSettingsServiceImpl.class);

    private final ActiveObjects ao;
    private final Cache<String, UserSettings> cache;

    /**
     * Подключает хранилище профилей и кеш по ключу пользователя. После изменения профиля старая
     * запись кеша больше не должна участвовать в отправке.
     *
     * @param ao хранилище Active Objects текущей установки Jira
     * @param cacheManager менеджер кешей Jira для повторного чтения настроек
     */
    @Inject
    public UserSettingsServiceImpl(@ComponentImport ActiveObjects ao,
                                   @ComponentImport CacheManager cacheManager) {
        this.ao = ao;
        // Число записей растёт вместе с числом пользователей Jira. Ограничиваем размер кеша, чтобы редко
        // используемые профили не занимали память постоянно.
        this.cache = cacheManager.getCache(
                UserSettingsServiceImpl.class.getName() + ".settings",
                this::loadFromAO,
                new CacheSettingsBuilder()
                        .maxEntries(10_000)
                        .expireAfterWrite(5, TimeUnit.MINUTES)
                        .replicateViaInvalidation()
                        .build());
    }

    /**
     * Читает настройки пользователя через кеш. Отсутствие профиля и сбой чтения обрабатываются
     * раздельно.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @return сохранённые или начальные личные настройки
     */
    @Override
    public UserSettings getSettings(ApplicationUser user) {
        return cache.get(user.getKey());
    }

    /**
     * Сохраняет личные параметры и сбрасывает прежнее значение в кеше. Следующее чтение должно
     * увидеть новую версию.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @param settings сохраняемые личные настройки пользователя
     */
    @Override
    public void saveSettings(ApplicationUser user, UserSettings settings) {
        log.debug("Настройки {}: дополнительные каналы {}, каналы {}, проектов {}, текст комментария {}",
                user.getKey(), settings.isEnabled() ? "включены" : "выключены",
                settings.getChannels(), settings.getProjects().size(),
                settings.isCommentTextHidden() ? "скрыт" : "показывается");
        AoUpsert.save(ao, UserNotificationSettingsEntity.class, "USER_KEY", user.getKey(), entity -> {
            entity.setEnabled(settings.isEnabled());
            entity.setProjectsRaw(String.join(",", settings.getProjects()));
            entity.setChannelsRaw(settings.getChannels().stream()
                    .map(NotificationChannel::name)
                    .collect(Collectors.joining(",")));
            entity.setTelegramChatId(settings.getTelegramChatId());
            entity.setCommentTextHidden(settings.isCommentTextHidden());
        });
        cache.remove(user.getKey());
    }

    /**
     * Ищет профиль по постоянному ключу Jira. Для пользователя без записи применяет начальные
     * настройки.
     *
     * @param userKey ключ пользователя Jira
     * @return личные настройки пользователя
     */
    private UserSettings loadFromAO(String userKey) {
        UserNotificationSettingsEntity[] rows = ao.find(
                UserNotificationSettingsEntity.class,
                Query.select().where("USER_KEY = ?", userKey));
        return rows.length == 0 ? UserSettings.defaultSettings() : toModel(rows[0]);
    }

    /**
     * Восстанавливает личные настройки из строки Active Objects. Списки в хранилище записаны как текст,
     * а сервис доставки работает с отдельными значениями.
     *
     * @param entity запись личных настроек из Active Objects
     * @return личные настройки с восстановленными списками каналов и проектов
     */
    private UserSettings toModel(UserNotificationSettingsEntity entity) {
        return UserSettings.builder()
                .enabled(entity.isEnabled())
                .projects(parseList(entity.getProjectsRaw()))
                .channels(parseChannels(entity.getChannelsRaw()))
                .telegramChatId(entity.getTelegramChatId())
                .commentTextHidden(entity.isCommentTextHidden())
                .build();
    }

    /**
     * Разбирает список проектов по запятым. Для совместимости с прежними настройками пустая строка
     * означает выбор всех проектов.
     *
     * @param raw исходное значение из хранилища
     * @return ключи проектов или список с {@code *} для пустой настройки
     */
    private List<String> parseList(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of("*");
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /**
     * Разбирает строку через запятую в список каналов; пустая строка → пустой список.
     * Неизвестные значения (удалённый канал, опечатка при ручной правке) пропускаются
     * с предупреждением — пользователь не теряет оставшиеся каналы.
     *
     * @param raw исходное значение из хранилища
     * @return известные каналы без устаревших имён или пустой список
     */
    private List<NotificationChannel> parseChannels(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        return Arrays.stream(raw.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .flatMap(name -> {
                    try {
                        return java.util.stream.Stream.of(NotificationChannel.valueOf(name));
                    } catch (IllegalArgumentException e) {
                        log.warn("Неизвестный канал '{}' в настройках пользователя, пропускаем", name);
                        return java.util.stream.Stream.empty();
                    }
                })
                .toList();
    }
}
