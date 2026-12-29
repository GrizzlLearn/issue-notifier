package ru.my.impl;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.CustomFieldManager;
import com.atlassian.jira.issue.fields.CustomField;
import com.atlassian.jira.issue.watchers.WatcherManager;
import com.atlassian.jira.user.ApplicationUser;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Выбирает адресатов по источникам из контекста. Строка {@code reporter,assignee,customfield_10100}
 * объединяет автора, исполнителя и пользователей из указанного поля. Если человек встречается несколько
 * раз, достаточно одной записи.
 */
public final class IssueRecipients {

    private static final Logger log = LoggerFactory.getLogger(IssueRecipients.class);

    public static final String REPORTER = "reporter";
    public static final String CREATOR  = "creator";
    public static final String ASSIGNEE = "assignee";
    public static final String WATCHERS = "watchers";

    /**
     * Обозначает явный отказ от всех получателей. Пустое значение уже используется для выбора
     * наблюдателей в старых настройках.
     */
    public static final String NONE = "none";

    private IssueRecipients() {
    }

    /**
     * Разворачивает настройку в список получателей.
     * <p>
     * Пустая настройка — это наблюдатели: так действие вело себя до появления
     * выбора, и апгрейд плагина не должен молча отключать рассылку.
     * Дубли убираются здесь, потому что один и тот же человек легко оказывается
     * и автором, и исполнителем.
     *
     * @param raw значение настройки; пустое или {@code null} — наблюдатели
     * @param issue задача Jira, к которой относится событие
     * @param watcherManager служба чтения списка наблюдателей задачи
     * @param customFieldManager справочник пользовательских полей Jira
     * @return получатели в порядке источников; пустой список — отправлять некому
     */
    public static List<ApplicationUser> resolve(String raw, Issue issue,
                                                WatcherManager watcherManager,
                                                CustomFieldManager customFieldManager) {
        Map<String, ApplicationUser> unique = new LinkedHashMap<>();

        for (String source : sources(raw)) {
            switch (source) {
                case REPORTER -> add(unique, issue.getReporter());
                case CREATOR  -> add(unique, issue.getCreator());
                case ASSIGNEE -> add(unique, issue.getAssignee());
                case WATCHERS -> watcherManager.getWatchers(issue, Locale.ROOT).forEach(w -> add(unique, w));
                case NONE -> { }
                default -> addCustomField(unique, issue, customFieldManager, source);
            }
        }
        if (log.isDebugEnabled()) {
            log.debug("Задача {}: источники получателей {} дали {}", issue.getKey(), sources(raw),
                    unique.isEmpty() ? "пусто" : String.join(", ", unique.keySet()));
        }
        return List.copyOf(unique.values());
    }

    /**
     * Разбирает список источников получателей. Если настройка отсутствует или пуста, сохраняет прежнее
     * поведение и выбирает наблюдателей.
     *
     * @param raw исходное значение из хранилища
     * @return источники адресатов с учётом прежнего выбора наблюдателей по умолчанию
     */
    private static List<String> sources(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of(WATCHERS);
        }
        List<String> sources = new ArrayList<>();
        for (String chunk : raw.split(",")) {
            String trimmed = chunk.trim();
            if (!trimmed.isEmpty()) {
                sources.add(trimmed);
            }
        }
        return sources;
    }

    /**
     * Извлекает пользователей из значения поля. Поле с одиночным выбором возвращает пользователя, с
     * множественным — коллекцию. У незаполненного поля значение может быть {@code null}.
     *
     * @param unique уже выбранные получатели по ключам Jira
     * @param issue задача Jira, к которой относится событие
     * @param customFieldManager справочник пользовательских полей Jira
     * @param fieldId идентификатор пользовательского поля с получателями
     */
    private static void addCustomField(Map<String, ApplicationUser> unique, Issue issue,
                                       CustomFieldManager customFieldManager, String fieldId) {
        CustomField field = customFieldManager.getCustomFieldObject(fieldId);
        if (field == null) {
            return;
        }
        Object value = issue.getCustomFieldValue(field);
        if (value instanceof ApplicationUser user) {
            add(unique, user);
        } else if (value instanceof Collection<?> collection) {
            for (Object item : collection) {
                if (item instanceof ApplicationUser user) {
                    add(unique, user);
                }
            }
        }
    }

    /**
     * Объединяет совпадающие источники по ключу Jira. Сохранённая ранее запись исключает вторую
     * отправку тому же человеку.
     *
     * @param unique уже выбранные получатели по ключам Jira
     * @param user пользователь Jira, для которого выполняется проверка
     */
    private static void add(Map<String, ApplicationUser> unique, ApplicationUser user) {
        if (user != null) {
            unique.putIfAbsent(user.getKey(), user);
        }
    }
}
