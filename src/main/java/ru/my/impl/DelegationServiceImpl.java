package ru.my.impl;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.cache.Cache;
import com.atlassian.cache.CacheManager;
import com.atlassian.cache.CacheSettingsBuilder;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.user.util.UserManager;
import com.atlassian.plugin.spring.scanner.annotation.export.ExportAsService;
import com.atlassian.plugin.spring.scanner.annotation.imports.ComponentImport;
import ru.my.impl.util.AoUpsert;
import ru.my.impl.util.NotificationErrors;
import net.java.ao.Query;
import ru.my.ao.NotificationDelegationEntity;
import ru.my.api.DelegationService;
import ru.my.model.DelegationInfo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.inject.Named;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Реализация {@link DelegationService} на базе Active Objects.
 * <p>
 * Для разрешения ключа делегата в {@link ApplicationUser} используется
 * Jira {@link UserManager}. Если делегат был удалён из системы —
 * {@link #getEffectiveRecipients} прозрачно исключает его из результата.
 * <p>
 * Делегирование однозвенное: метод {@link #getEffectiveRecipients} смотрит только
 * одну запись в таблице делегаций и не рекурсирует дальше. Это сознательное
 * ограничение — транзитивные цепочки создают риск циклов и непредсказуемого
 * поведения при одновременном отпуске нескольких сотрудников.
 * <p>
 * Схема AO не меняется ради поддержки нескольких получателей: колонка
 * {@code TO_USER_KEY} хранит ключи через запятую. Это сознательный компромисс —
 * менять схему (например, снимать {@code @Unique} с {@code FROM_USER_KEY} и заводить
 * по строке на получателя) рискованно на живых базах, а для маленького списка
 * получателей на пользователя CSV полностью достаточен.
 */
@Named
@ExportAsService(DelegationService.class)
public class DelegationServiceImpl implements DelegationService {

    private static final Logger log = LoggerFactory.getLogger(DelegationServiceImpl.class);
    private static final String KEY_SEPARATOR = ",";

    private final ActiveObjects ao;
    private final UserManager userManager;

    /**
     * Кеш делегаций: {@link #getEffectiveRecipients} вызывается на каждого
     * наблюдателя задачи, и без кеша задача с полусотней наблюдателей давала
     * полсотни запросов в БД на одно изменение поля. {@link Optional} в значении
     * кешируется тоже — «делегации нет» это самый частый ответ.
     * <p>
     * Кеш кластерный: делегирование настраивают на одной ноде, а рассылку ведёт
     * та, что взяла событие.
     */
    private final Cache<String, Optional<DelegationInfo>> cache;

    /**
     * Подключает правила делегирования и каталог Jira. Из кеша берутся ключи, а действующие учётные
     * записи определяются при выборе адресатов.
     *
     * @param ao хранилище Active Objects текущей установки Jira
     * @param userManager служба поиска профилей Jira по ключу и логину
     * @param cacheManager менеджер кешей Jira для повторного чтения настроек
     */
    @Inject
    public DelegationServiceImpl(
            @ComponentImport ActiveObjects ao,
            @ComponentImport UserManager userManager,
            @ComponentImport CacheManager cacheManager) {
        this.ao = ao;
        this.userManager = userManager;
        this.cache = cacheManager.getCache(
                DelegationServiceImpl.class.getName() + ".delegations",
                this::load,
                new CacheSettingsBuilder()
                        .maxEntries(10_000)
                        .expireAfterWrite(5, TimeUnit.MINUTES)
                        .replicateViaInvalidation()
                        .build());
    }

    /**
     * Проверяет срок делегирования и доступность коллег. Если активных делегатов не осталось,
     * возвращает исходного пользователя.
     *
     * @param user пользователь Jira, для которого выполняется проверка
     * @return активные делегаты или список с владельцем правила
     */
    @Override
    public List<ApplicationUser> getEffectiveRecipients(ApplicationUser user) {
        List<ApplicationUser> recipients = getDelegation(user)
                .filter(DelegationInfo::isActive)
                .map(d -> resolveDelegates(d.getToUserKeys()))
                .orElse(List.of());
        if (!recipients.isEmpty() && log.isDebugEnabled()) {
            log.debug("Делегирование {} → {}", NotificationErrors.login(user),
                    recipients.stream().map(NotificationErrors::login).collect(Collectors.joining(", ")));
        }
        return recipients.isEmpty() ? List.of(user) : recipients;
    }

    /**
     * Находит действующие учётные записи по сохранённым ключам. Пропускает удалённых и неактивных
     * пользователей.
     *
     * @param keys ключи записей для поиска
     * @return список доступных делегатов
     */
    private List<ApplicationUser> resolveDelegates(List<String> keys) {
        List<ApplicationUser> resolved = new ArrayList<>();
        for (String key : keys) {
            ApplicationUser delegate = userManager.getUserByKey(key);
            if (delegate != null) {
                resolved.add(delegate);
            } else {
                log.warn("Делегат '{}' не найден, пропускаем", key);
            }
        }
        return resolved;
    }

    /**
     * Сохраняет единый срок для всех выбранных коллег. После изменения следующие события должны
     * использовать обновлённый список.
     *
     * @param from пользователь, который перенаправляет свои уведомления
     * @param to список замещающих пользователей Jira
     * @param activeUntil момент завершения замещения или {@code null} для бессрочного правила
     */
    @Override
    public void setDelegation(ApplicationUser from, List<ApplicationUser> to, @Nullable Instant activeUntil) {
        if (to == null || to.isEmpty()) {
            throw new IllegalArgumentException("Список получателей не может быть пустым");
        }
        for (ApplicationUser delegate : to) {
            if (from.getKey().equals(delegate.getKey())) {
                throw new IllegalArgumentException(
                        "Нельзя делегировать уведомления самому себе: " + from.getDisplayName());
            }
        }
        log.debug("{} делегирует уведомления {} получателям до {}",
                NotificationErrors.login(from), to.size(), activeUntil == null ? "отмены" : activeUntil);
        String toUserKeysCsv = to.stream()
                .map(ApplicationUser::getKey)
                .distinct()
                .collect(Collectors.joining(KEY_SEPARATOR));
        Date dateUntil = activeUntil != null ? Date.from(activeUntil) : null;
        AoUpsert.save(ao, NotificationDelegationEntity.class, "FROM_USER_KEY", from.getKey(), entity -> {
            entity.setToUserKey(toUserKeysCsv);
            entity.setActiveUntil(dateUntil);
        });
        cache.remove(from.getKey());
        log.debug("Делегирование {} сохранено", NotificationErrors.login(from));
    }

    /**
     * Удаляет правило владельца и освобождает связанную запись кеша.
     *
     * @param from пользователь, который перенаправляет свои уведомления
     */
    @Override
    public void removeDelegation(ApplicationUser from) {
        ao.executeInTransaction(() -> {
            NotificationDelegationEntity[] rows = ao.find(
                    NotificationDelegationEntity.class,
                    Query.select().where("FROM_USER_KEY = ?", from.getKey()));
            for (NotificationDelegationEntity row : rows) {
                ao.delete(row);
            }
            return null;
        });
        cache.remove(from.getKey());
    }

    /**
     * Читает сохранённое правило без фильтра по сроку. Форма может показать и завершившееся
     * делегирование.
     *
     * @param from пользователь, который перенаправляет свои уведомления
     * @return правило либо пустой {@link Optional}, если записи нет
     */
    @Override
    public Optional<DelegationInfo> getDelegation(ApplicationUser from) {
        return cache.get(from.getKey());
    }

    /**
     * Загружает запись по ключу владельца для последующего чтения через кеш.
     *
     * @param userKey ключ пользователя Jira
     * @return правило или пустой {@link Optional}
     */
    private Optional<DelegationInfo> load(String userKey) {
        return toInfo(ao.find(NotificationDelegationEntity.class,
                Query.select().where("FROM_USER_KEY = ?", userKey)));
    }

    /**
     * Преобразует строку Active Objects в модель с ключами делегатов и моментом окончания.
     *
     * @param rows результат поиска правила по ключу владельца
     * @return сохранённое правило или пустой {@link Optional} при отсутствии строки
     */
    private static Optional<DelegationInfo> toInfo(NotificationDelegationEntity[] rows) {
        if (rows.length == 0) {
            return Optional.empty();
        }
        NotificationDelegationEntity entity = rows[0];
        Date rawDate = entity.getActiveUntil();
        Instant until = rawDate != null ? rawDate.toInstant() : null;
        return Optional.of(new DelegationInfo(parseKeys(entity.getToUserKey()), until));
    }

    /**
     * Восстанавливает отдельные ключи из строки делегирования.
     *
     * @param csv ключи получателей через запятую
     * @return список ключей без пустых элементов
     */
    private static List<String> parseKeys(String csv) {
        if (csv == null || csv.isBlank()) {
            return List.of();
        }
        return Arrays.stream(csv.split(KEY_SEPARATOR))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toList());
    }
}
