package ru.my.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.beehive.ClusterLockService;
import com.atlassian.cache.Cache;
import com.atlassian.cache.CacheException;
import com.google.common.base.Throwables;
import com.atlassian.cache.CacheManager;
import com.atlassian.cache.CacheSettingsBuilder;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.impl.util.AoUpsert;
import net.java.ao.Query;
import ru.my.ao.AdminSettingsEntity;
import ru.my.api.AdminSettingsService;
import ru.my.model.LoggingSettings.Area;
import ru.my.model.ChannelKeys;
import ru.my.model.TestingSettings;
import java.util.Map;
import java.util.HashMap;
import ru.my.model.NotificationChannel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.PostConstruct;
import javax.inject.Inject;
import javax.inject.Named;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;

/**
 * Реализация {@link AdminSettingsService} на базе Active Objects.
 * Настройки хранятся в таблице {@code ADMIN_SETTINGS} в формате key-value.
 * Запись создаётся при первом вызове {@link #set}, до этого {@link #get}
 * возвращает переданное значение по умолчанию.
 * <p>
 * Результаты кешируются на 60 секунд — настройки меняются редко и только вручную.
 * {@link #set} инвалидирует запись для изменённого ключа.
 * <p>
 * Кеш кластерный ({@code replicateViaInvalidation}): администратор правит настройки
 * на одной ноде, а канал должен выключиться на всех. Реплицируются только
 * инвалидации — значения остаются локальными, сериализовать их не требуется.
 */
@Named
@ExportAsService(AdminSettingsService.class)
public class AdminSettingsServiceImpl implements AdminSettingsService {

    private static final Logger log = LoggerFactory.getLogger(AdminSettingsServiceImpl.class);

    /** Сентинел в кеше: ключ отсутствует в БД — вернуть defaultValue вызывающему. */
    private static final String ABSENT = "\0";

    private static final String MM_CONFIG = "delivery";
    private static final Set<String> MM_KEYS = Set.of(ChannelKeys.MATTERMOST_DOMAIN,
            ChannelKeys.MATTERMOST_BOT_ID, ChannelKeys.MATTERMOST_TOKEN,
            TestingSettings.ENV, TestingSettings.STRIP, TestingSettings.PREFIX);
    private final Cache<String, Map<String, String>> mattermost;
    private final ActiveObjects ao;
    private final Cache<String, String> cache;
    private final PluginLogging pluginLogging;
    private final ClusterLockService clusterLockService;

    @Inject
    public AdminSettingsServiceImpl(@ComponentImport ActiveObjects ao,
                                    @ComponentImport CacheManager cacheManager,
                                    PluginLogging pluginLogging,
                                    @ComponentImport ClusterLockService clusterLockService) {
        this.ao = ao;
        this.pluginLogging = pluginLogging;
        this.clusterLockService = clusterLockService;
        this.mattermost = cacheManager.getCache(
                AdminSettingsServiceImpl.class.getName() + ".mattermost",
                ignored -> loadMattermost(),
                new CacheSettingsBuilder().expireAfterWrite(60, TimeUnit.SECONDS)
                        .replicateViaInvalidation().build());
        this.cache = cacheManager.getCache(
                AdminSettingsServiceImpl.class.getName() + ".settings",
                this::load,
                new CacheSettingsBuilder()
                        .maxEntries(1_000)
                        .expireAfterWrite(60, TimeUnit.SECONDS)
                        .replicateViaInvalidation()
                        .build());
    }

    /**
     * Настройки логирования хранятся здесь же, поэтому и применяются отсюда: они
     * пережили перезапуск Jira — значит уровни надо вернуть до первого уведомления.
     * Только при старте неготовый AO допускает INFO по умолчанию; ошибки чтения
     * настроек при рассылке передаются вызывающему коду для повторной попытки.
     */
    @PostConstruct
    public void applyLoggingSettings() {
        try {
            pluginLogging.applyAreas(enabledLogAreas());
        } catch (CacheException e) {
            if (!(Throwables.getRootCause(e) instanceof IllegalStateException)) throw e;
            log.warn("AO ещё не инициализирован: при старте применён уровень INFO");
            pluginLogging.applyAreas(Set.of());
        }
    }

    private Set<Area> enabledLogAreas() {
        Set<Area> enabled = EnumSet.noneOf(Area.class);
        Arrays.stream(Area.values())
                .filter(area -> Boolean.parseBoolean(get(area.key(), "false")))
                .forEach(enabled::add);
        return enabled;
    }

    @Override
    public String get(String key, String defaultValue) {
        String value = cache.get(key);
        return ABSENT.equals(value) ? defaultValue : value;
    }

    private String load(String key) {
        AdminSettingsEntity[] rows = ao.find(AdminSettingsEntity.class,
                Query.select().where("SETTING_KEY = ?", key));
        return rows.length > 0 ? rows[0].getSettingValue() : ABSENT;
    }

    @Override
    public void set(String key, String value) {
        Lock lock = lockFor("configuration");
        lock.lock();
        try {
            store(key, value);
        } finally {
            lock.unlock();
        }
        applyLoggingIfNeeded(key);
    }

    @Override
    public java.util.Map<String, String> snapshot() {
        Lock lock = lockFor("configuration");
        lock.lock();
        try {
            return loadSnapshot();
        } finally {
            lock.unlock();
        }
    }

    @Override
    public Map<String, String> mattermostConfiguration() {
        return mattermost.get(MM_CONFIG);
    }

    // Одна выборка всех полей: домен и токен должны относиться к одной версии настроек.
    private Map<String, String> loadMattermost() {
        Map<String, String> values = new HashMap<>();
        String params = String.join(",", java.util.Collections.nCopies(MM_KEYS.size(), "?"));
        Query query = Query.select("ID, SETTING_KEY, SETTING_VALUE").where("SETTING_KEY IN (" + params + ")", MM_KEYS.toArray());
        for (AdminSettingsEntity row : ao.find(AdminSettingsEntity.class, query)) {
            if (row.getSettingValue() != null) values.put(row.getSettingKey(), row.getSettingValue());
        }
        return Map.copyOf(values);
    }

    private void invalidate(Set<String> keys) {
        if (keys.stream().anyMatch(MM_KEYS::contains)) mattermost.remove(MM_CONFIG);
        keys.forEach(cache::remove);
    }

    private java.util.Map<String, String> loadSnapshot() {
        return ao.executeInTransaction(() -> {
                java.util.Map<String, String> values = new java.util.HashMap<>();
                for (AdminSettingsEntity row : ao.find(AdminSettingsEntity.class, Query.select())) {
                    if (row.getSettingKey() != null && row.getSettingValue() != null) values.put(row.getSettingKey(), row.getSettingValue());
                }
                return java.util.Map.copyOf(values);
            });
    }

    @Override
    public void setAll(java.util.Map<String, String> values) {
        Lock lock = lockFor("configuration");
        lock.lock();
        try {
            storeAll(values);
        } finally {
            try { invalidate(values.keySet()); } finally { lock.unlock(); }
        }
        values.keySet().forEach(this::applyLoggingIfNeeded);
    }

    private void storeAll(java.util.Map<String, String> values) {
            ao.executeInTransaction(() -> {
                values.forEach((key, value) -> {
                    AdminSettingsEntity[] rows = ao.find(AdminSettingsEntity.class,
                            Query.select().where("SETTING_KEY = ?", key));
                    AdminSettingsEntity row = rows.length == 0
                            ? ao.create(AdminSettingsEntity.class, new net.java.ao.DBParam("SETTING_KEY", key)) : rows[0];
                    row.setSettingValue(value);
                    row.save();
                });
                return null;
            });
    }

    @Override
    public boolean setAllIfUnchanged(java.util.Map<String, String> expected, java.util.Map<String, String> values) {
        Lock lock = lockFor("configuration");
        lock.lock();
        try {
            java.util.Map<String, String> current = loadSnapshot();
            if (expected.entrySet().stream().anyMatch(e -> !Objects.equals(current.get(e.getKey()), e.getValue()))) return false;
            storeAll(values);
        } finally {
            try { invalidate(values.keySet()); } finally { lock.unlock(); }
        }
        values.keySet().forEach(this::applyLoggingIfNeeded);
        return true;
    }

    @Override
    public boolean compareAndSet(String key, String expectedValue, String value) {
        Lock lock = lockFor("configuration");
        lock.lock();
        try {
            String current = load(key);
            if (!Objects.equals(ABSENT.equals(current) ? "" : current, expectedValue)) {
                invalidate(Set.of(key));
                return false;
            }
            store(key, value);
        } finally {
            lock.unlock();
        }
        applyLoggingIfNeeded(key);
        return true;
    }

    private Lock lockFor(String key) {
        return clusterLockService.getLockForName(AdminSettingsServiceImpl.class.getName() + "." + key);
    }

    private void store(String key, String value) {
        AoUpsert.save(ao, AdminSettingsEntity.class, "SETTING_KEY", key,
                entity -> entity.setSettingValue(value));
        invalidate(Set.of(key));
    }

    private void applyLoggingIfNeeded(String key) {
        if (Area.byKey(key).isPresent()) {
            pluginLogging.applyAreas(enabledLogAreas());
        }
    }

    @Override
    public boolean isChannelEnabled(NotificationChannel channel) {
        return Boolean.parseBoolean(get(channel.enabledKey(), "false"));
    }
}
