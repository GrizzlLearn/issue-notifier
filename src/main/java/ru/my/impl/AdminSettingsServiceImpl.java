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

    /**
     * Отмечает в кеше отсутствие строки в базе. Каждый вызов может вернуть своё значение по умолчанию
     * для одного и того же ключа.
     */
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

    /**
     * Настраивает чтение общих параметров через кеш. Запись согласуется между узлами и обновляет
     * уровни журналирования.
     *
     * @param ao хранилище Active Objects текущей установки Jira
     * @param cacheManager менеджер кешей Jira для повторного чтения настроек
     * @param pluginLogging служба применения настроек журналирования
     * @param clusterLockService служба общих блокировок узлов Jira
     */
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

    /**
     * Собирает все действующие переключатели перед обновлением уровней журналов.
     *
     * @return набор включённых областей диагностики
     */
    private Set<Area> enabledLogAreas() {
        Set<Area> enabled = EnumSet.noneOf(Area.class);
        Arrays.stream(Area.values())
                .filter(area -> Boolean.parseBoolean(get(area.key(), "false")))
                .forEach(enabled::add);
        return enabled;
    }

    /**
     * Читает параметр через кеш. При отсутствии строки каждый вызов использует своё начальное
     * значение.
     *
     * @param key ключ настройки
     * @param defaultValue значение при отсутствии ключа в хранилище
     * @return сохранённое значение или {@code defaultValue}
     */
    @Override
    public String get(String key, String defaultValue) {
        String value = cache.get(key);
        return ABSENT.equals(value) ? defaultValue : value;
    }

    /**
     * Загружает один параметр из Active Objects для кеша.
     *
     * @param key ключ настройки
     * @return значение строки или внутренний признак отсутствующего ключа
     */
    private String load(String key) {
        AdminSettingsEntity[] rows = ao.find(AdminSettingsEntity.class,
                Query.select().where("SETTING_KEY = ?", key));
        return rows.length > 0 ? rows[0].getSettingValue() : ABSENT;
    }

    /**
     * Сохраняет один параметр через общий механизм записи настроек.
     *
     * @param key ключ настройки
     * @param value новое значение общей настройки
     */
    @Override
    public void set(String key, String value) {
        Lock lock = configurationLock();
        lock.lock();
        try {
            store(key, value);
        } finally {
            lock.unlock();
        }
        applyLoggingIfNeeded(key);
    }

    /**
     * Согласует чтение с записью настроек на остальных узлах.
     *
     * @return снимок всех сохранённых ключей
     */
    @Override
    public java.util.Map<String, String> snapshot() {
        Lock lock = configurationLock();
        lock.lock();
        try {
            return loadSnapshot();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Читает настройки одного подключения из кеша. Снимок сохраняет согласованность параметров до
     * завершения отправки.
     *
     * @return параметры Mattermost для текущей отправки
     */
    @Override
    public Map<String, String> mattermostConfiguration() {
        return mattermost.get(MM_CONFIG);
    }

    // Читаем домен и токен одной выборкой. Иначе параллельное сохранение может подставить токен от
    // другого сервера.
    /**
     * Загружает связанные параметры подключения без последовательного чтения отдельных ключей.
     *
     * @return снимок подключения для кеша Mattermost
     */
    private Map<String, String> loadMattermost() {
        Map<String, String> values = new HashMap<>();
        String params = String.join(",", java.util.Collections.nCopies(MM_KEYS.size(), "?"));
        Query query = Query.select("ID, SETTING_KEY, SETTING_VALUE").where("SETTING_KEY IN (" + params + ")", MM_KEYS.toArray());
        for (AdminSettingsEntity row : ao.find(AdminSettingsEntity.class, query)) {
            if (row.getSettingValue() != null) values.put(row.getSettingKey(), row.getSettingValue());
        }
        return Map.copyOf(values);
    }

    /**
     * Удаляет устаревшие значения после операции записи. Связанные параметры Mattermost должны
     * обновляться вместе.
     *
     * @param keys ключи записей для поиска
     */
    private void invalidate(Set<String> keys) {
        if (keys.stream().anyMatch(MM_KEYS::contains)) mattermost.remove(MM_CONFIG);
        keys.forEach(cache::remove);
    }

    /**
     * Читает весь набор в одной транзакции. Обновление соседних полей не должно разделять версии
     * формы.
     *
     * @return неизменяемая карта сохранённых параметров
     */
    private java.util.Map<String, String> loadSnapshot() {
        return ao.executeInTransaction(() -> {
                java.util.Map<String, String> values = new java.util.HashMap<>();
                for (AdminSettingsEntity row : ao.find(AdminSettingsEntity.class, Query.select())) {
                    if (row.getSettingKey() != null && row.getSettingValue() != null) values.put(row.getSettingKey(), row.getSettingValue());
                }
                return java.util.Map.copyOf(values);
            });
    }

    /**
     * Согласует пакетное сохранение с остальными узлами и обновляет зависимые настройки
     * журналирования.
     *
     * @param values новые значения общих настроек по ключам
     */
    @Override
    public void setAll(java.util.Map<String, String> values) {
        Lock lock = configurationLock();
        lock.lock();
        try {
            storeAll(values);
        } finally {
            try { invalidate(values.keySet()); } finally { lock.unlock(); }
        }
        values.keySet().forEach(this::applyLoggingIfNeeded);
    }

    /**
     * Записывает переданный набор в одной транзакции. При сбое отдельного ключа изменения всего
     * набора откатываются.
     *
     * @param values новые значения общих настроек по ключам
     */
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

    /**
     * Под общей блокировкой повторно читает настройки. При расхождении хотя бы одного ожидаемого
     * значения оставляет все данные без изменений.
     *
     * @param expected значения проверяемых ключей до изменения
     * @param values новые значения общих настроек по ключам
     * @return {@code true}, если изменения записаны
     */
    @Override
    public boolean setAllIfUnchanged(java.util.Map<String, String> expected, java.util.Map<String, String> values) {
        Lock lock = configurationLock();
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

    /**
     * Проверяет значение в базе под кластерной блокировкой. Отсутствующая строка при сравнении
     * соответствует пустой строке.
     *
     * @param key ключ настройки
     * @param expectedValue значение, с которым нужно сравнить текущую запись
     * @param value новое значение общей настройки
     * @return {@code true}, если ожидаемое значение совпало и новое записано
     */
    @Override
    public boolean compareAndSet(String key, String expectedValue, String value) {
        Lock lock = configurationLock();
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

    /**
     * Использует общее имя блокировки для всех узлов, изменяющих настройки.
     *
     * @return блокировка конфигурации плагина
     */
    private Lock configurationLock() {
        return clusterLockService.getLockForName(AdminSettingsServiceImpl.class.getName() + ".configuration");
    }

    /**
     * Обновляет существующую строку или создаёт её при первом сохранении ключа.
     *
     * @param key ключ настройки
     * @param value новое значение общей настройки
     */
    private void store(String key, String value) {
        AoUpsert.save(ao, AdminSettingsEntity.class, "SETTING_KEY", key,
                entity -> entity.setSettingValue(value));
        invalidate(Set.of(key));
    }

    /**
     * После изменения переключателя диагностики повторно применяет весь набор областей. Остальные
     * параметры не меняют уровень журналов.
     *
     * @param key ключ настройки
     */
    private void applyLoggingIfNeeded(String key) {
        if (Area.byKey(key).isPresent()) {
            pluginLogging.applyAreas(enabledLogAreas());
        }
    }

    /**
     * Проверяет общий переключатель независимо от личного выбора пользователя.
     *
     * @param channel канал, для которого выполняется операция
     * @return {@code true}, если администратор включил канал
     */
    @Override
    public boolean isChannelEnabled(NotificationChannel channel) {
        return Boolean.parseBoolean(get(channel.enabledKey(), "false"));
    }
}
