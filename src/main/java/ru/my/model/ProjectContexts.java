package ru.my.model;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Чтение, запись и резолв контекстов проектов — настройка {@value #KEY}.
 * <p>
 * Все контексты лежат в одном ключе настроек JSON-массивом, а не россыпью
 * ключей {@code ctx.<id>.*}: создание, переименование, удаление и порядок — это
 * запись одного ключа. Поэтому нет полусобранного контекста на соседней ноде
 * Data Center, не бывает мусорных ключей от удалённого контекста, а на событие
 * в задаче уходит одно чтение настроек вместо чтения на каждое поле.
 * <p>
 * JSON разбирается тем же Jackson 2, что Jira даёт своему REST-слою
 * (см. {@code com.fasterxml.jackson.annotation.JsonProperty} в DTO) — своей зависимости не добавляется.
 */
public final class ProjectContexts {

    public static final String KEY = "contexts";

    /**
     * Встроенный контекст «Остальные проекты» — задачи, не попавшие ни в один
     * явный контекст. Заменяет прежнюю область «Во всех проектах»: поведение
     * всего инстанса задаётся здесь, а отдельные категории выносятся в свои
     * контексты. Удалить его нельзя, {@link #parse} создаёт его при отсутствии.
     */
    public static final String DEFAULT_ID = "default";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private ProjectContexts() {
    }

    /**
     * Разбирает значение настройки.
     * <p>
     * Мусор пропускается, как и в остальных настройках: строку пишет только
     * админ-страница, ломать всю рассылку из-за одного битого контекста не за что.
     * Контекст без id отбрасывается — по нему нельзя ни настроить, ни удалить.
     *
     * @param raw значение настройки; может быть null или пустым
     * @return явные контексты в порядке сохранения, последним — {@link #DEFAULT_ID}
     */
    public static List<ProjectContext> parse(String raw) {
        List<ProjectContext> result = new ArrayList<>();
        ProjectContext defaultContext = null;

        for (Object element : readArray(raw)) {
            if (!(element instanceof Map)) {
                continue;
            }
            ProjectContext context = toContext((Map<?, ?>) element);
            if (context == null) {
                continue;
            }
            if (context.isDefault()) {
                defaultContext = context;
            } else {
                result.add(context);
            }
        }

        // Контекст «Остальные проекты» нужен даже при пустом списке настроек. Он задаёт правила для
        // проектов, которые администратор не выбрал явно или по категории.
        result.add(defaultContext != null ? defaultContext : emptyDefault());
        return result;
    }

    /**
     * Преобразует список контекстов в значение общей настройки. Встроенный контекст {@link #DEFAULT_ID}
     * сохраняется вместе с остальными, чтобы не потерять его правила.
     *
     * @param contexts список контекстов для определения правил проекта
     * @return список контекстов в формате JSON для записи в настройки
     */
    public static String format(List<ProjectContext> contexts) {
        List<Map<String, Object>> raw = new ArrayList<>();
        for (ProjectContext context : contexts) {
            raw.add(toMap(context));
        }
        try {
            return MAPPER.writeValueAsString(raw);
        } catch (IOException e) {
            throw new IllegalStateException("Не удалось сохранить контексты проектов", e);
        }
    }

    /**
     * Контекст, по которому работают действия для задачи.
     * <p>
     * Правило — специфичность, без слияния настроек: явно отмеченный проект
     * побеждает категорию, выбранный контекст применяется целиком. Слияние
     * молча включало бы лишние уведомления и делало невыразимым исключение
     * вида «категория целиком, кроме одного проекта».
     * <p>
     * Уникальность проекта и категории между контекстами проверяется при
     * сохранении. Если в хранилище всё же оказались дубли, побеждает первый
     * по порядку — результат предсказуем.
     *
     * @param contexts   список из {@link #parse}
     * @param projectKey ключ проекта задачи
     * @param categoryId id категории проекта; {@code null} — проект вне категорий
     * @return подходящий контекст; если ни один не подошёл — {@link #DEFAULT_ID}
     */
    public static ProjectContext resolve(List<ProjectContext> contexts, String projectKey, Long categoryId) {
        ProjectContext defaultContext = null;
        for (ProjectContext context : contexts) {
            if (context.isDefault()) {
                defaultContext = context;
            } else if (context.hasProject(projectKey)) {
                return context;
            }
        }
        for (ProjectContext context : contexts) {
            if (!context.isDefault() && context.hasCategory(categoryId)) {
                return context;
            }
        }
        return defaultContext != null ? defaultContext : emptyDefault();
    }

    /**
     * Ищет контекст по идентификатору. Если запись удалена, возвращает {@code null} без подстановки
     * правил другого контекста.
     *
     * @param contexts список контекстов для определения правил проекта
     * @param id идентификатор искомого контекста
     * @return найденный контекст или {@code null}, если такого идентификатора нет
     */
    public static ProjectContext byId(List<ProjectContext> contexts, String id) {
        for (ProjectContext context : contexts) {
            if (context.id().equals(id)) {
                return context;
            }
        }
        return null;
    }

    /**
     * Создаёт контекст для остальных проектов без включённых действий. При первой установке плагин не
     * начинает рассылку до настройки правил.
     *
     * @return встроенный контекст без включённых действий
     */
    public static ProjectContext emptyDefault() {
        return new ProjectContext(DEFAULT_ID, "Остальные проекты",
                Set.of(), Set.of(), Map.of(), Map.of());
    }

    /**
     * Разбирает внешний массив настроек. Ошибка чтения старого формата не должна прерывать открытие
     * формы.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return элементы массива или пустой список при ошибке
     */
    private static List<?> readArray(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        try {
            Object parsed = MAPPER.readValue(raw, Object.class);
            return parsed instanceof List ? (List<?>) parsed : List.of();
        } catch (IOException e) {
            return List.of();
        }
    }

    /**
     * Проверяет идентификатор до загрузки вложенных правил.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return контекст либо {@code null} для записи без идентификатора
     */
    private static ProjectContext toContext(Map<?, ?> raw) {
        String id = str(raw.get("id"));
        if (id.isEmpty()) {
            return null;
        }
        return new ProjectContext(id, str(raw.get("name")),
                stringSet(raw.get("projects")), stringSet(raw.get("categories")),
                actions(raw.get("actions")), statusMap(raw.get("closedStatuses")), stringMap(raw.get("templates")),
                digestRules(raw),
                Boolean.TRUE.equals(raw.get("separateJsm")), Boolean.TRUE.equals(raw.get("selfAssignment")));
    }

    /**
     * Читает правила и связанные с ними данные прежних версий.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return список правил или пустой список при отсутствии раздела
     */
    private static List<DigestRule> digestRules(Map<?, ?> raw) {
        if (!(raw.get("digests") instanceof List<?> list)) return List.of();
        List<DigestRule> rules = new ArrayList<>();
        for (Object item : list) {
            var rule = MAPPER.convertValue(item, DigestRule.class);
            if (raw.get("digestIdentity") instanceof List<?> ids && rules.size() < ids.size()
                    && ids.get(rules.size()) instanceof Map<?, ?> identity) {
                if (identity.containsKey("delivery") || identity.containsKey("conditions")) {
                    var merged = (com.fasterxml.jackson.databind.node.ObjectNode) MAPPER.valueToTree(rule);
                    for (String section : List.of("delivery", "conditions", "format")) {
                        if (identity.get(section) instanceof Map<?, ?> fields)
                            merged.setAll((com.fasterxml.jackson.databind.node.ObjectNode) MAPPER.valueToTree(fields));
                    }
                    rule = MAPPER.convertValue(merged, DigestRule.class);
                }
                rule.id = str(identity.get("id"));
                if (identity.get("activeFrom") instanceof Number time) rule.activeFrom = time.longValue();
                if (identity.get("commentHours") instanceof Number hours) rule.commentHours = hours.intValue();
            }
            rules.add(rule);
        }
        return rules;
    }

    /**
     * Отличает отсутствующую карту старого формата от явно сохранённой пустой карты.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return строковые значения по ключам или {@code null} для другого типа
     */
    private static Map<String, String> stringMap(Object raw) {
        if (!(raw instanceof Map<?, ?> values)) return null;
        Map<String, String> result = new LinkedHashMap<>();
        values.forEach((key, value) -> {
            if (key instanceof String k && value instanceof String text) result.put(k, text);
        });
        return result;
    }

    /**
     * Восстанавливает параметры известных действий. Пропускает устаревшие ключи, которые не
     * поддерживает текущая версия.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return настройки по ключам действий
     */
    private static Map<String, ProjectContext.ActionSetting> actions(Object raw) {
        Map<String, ProjectContext.ActionSetting> result = new LinkedHashMap<>();
        if (!(raw instanceof Map)) {
            return result;
        }
        ((Map<?, ?>) raw).forEach((key, value) -> {
            String actionKey = str(key);
            // Пропускаем неизвестное действие при разборе. Иначе опечатка в ключе будет переходить из
            // одной сохранённой версии в другую.
            if (NotificationAction.byKey(actionKey) == null || !(value instanceof Map<?, ?> setting)) {
                return;
            }
            result.put(actionKey, new ProjectContext.ActionSetting(
                    Boolean.TRUE.equals(setting.get("enabled")),
                    str(setting.get("recipients")), statusMap(setting.get("statuses")),
                    stringMap(setting.get("portalIds")), Boolean.TRUE.equals(setting.get("inheritTemplates"))));
        });
        return result;
    }

    /**
     * Группирует выбранные статусы по ключам проектов.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return идентификаторы статусов каждого проекта
     */
    private static Map<String, Set<String>> statusMap(Object raw) {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        if (!(raw instanceof Map)) {
            return result;
        }
        ((Map<?, ?>) raw).forEach((key, value) -> {
            String projectKey = str(key);
            Set<String> statuses = stringSet(value);
            if (!projectKey.isEmpty() && !statuses.isEmpty()) {
                result.put(projectKey, statuses);
            }
        });
        return result;
    }

    /**
     * Преобразует значения из настроек в уникальный набор с устойчивым порядком.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return множество строк без повторов
     */
    private static Set<String> stringSet(Object raw) {
        Set<String> result = new LinkedHashSet<>();
        if (!(raw instanceof List)) {
            return result;
        }
        for (Object element : (List<?>) raw) {
            String value = str(element);
            if (!value.isEmpty()) {
                result.add(value);
            }
        }
        return result;
    }

    /**
     * Приводит значение настройки к текстовому представлению.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return строковое значение для модели контекста
     */
    private static String str(Object raw) {
        return raw == null ? "" : String.valueOf(raw).trim();
    }

    /**
     * Собирает представление контекста для сохранения вместе с правилами и шаблонами.
     *
     * @param context настройки контекста проекта
     * @return поля контекста для сериализации в JSON
     */
    private static Map<String, Object> toMap(ProjectContext context) {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("id", context.id());
        if (context.separateJsm()) raw.put("separateJsm", true);
        if (context.selfAssignment()) raw.put("selfAssignment", true);
        // Старые узлы отклоняют неизвестные поля DigestRule. Сохраняем метаданные рядом с массивом
        // правил в одной транзакции, чтобы прежняя версия могла прочитать правила.
        if (!context.digests().isEmpty()) {
            List<Object> rules = new ArrayList<>();
            List<Object> identities = new ArrayList<>();
            for (var rule : context.digests()) {
                com.fasterxml.jackson.databind.node.ObjectNode data = MAPPER.valueToTree(rule);
                data.remove(List.of("id", "activeFrom", "commentHours"));
                var delivery = MAPPER.createObjectNode();
                for (String key : List.of("personal", "channelsEnabled", "manualChannels", "channelNames", "channelTemplate"))
                    delivery.set(key, data.remove(key));
                var conditions = MAPPER.createObjectNode();
                for (String key : List.of("matchAny", "unassigned", "noDueDate", "inactive",
                        "inactiveHours", "staleStatus", "statusHours"))
                    conditions.set(key, data.remove(key));
                var format = MAPPER.createObjectNode();
                for (String key : List.of("rowTemplate", "weekdaysOnly", "overdue", "dueToday", "dueSoon", "dueDays"))
                    format.set(key, data.remove(key));
                rules.add(data);
                identities.add(Map.of("id", str(rule.id), "activeFrom", rule.activeFrom,
                        "commentHours", rule.commentHours, "delivery", delivery, "conditions", conditions, "format", format));
            }
            raw.put("digests", rules);
            raw.put("digestIdentity", identities);
        }
        if (context.templates() != null) raw.put("templates", context.templates());
        raw.put("name", context.name());
        raw.put("projects", new ArrayList<>(context.projects()));
        raw.put("categories", new ArrayList<>(context.categories()));

        Map<String, Object> actions = new LinkedHashMap<>();
        for (NotificationAction action : NotificationAction.values()) {
            ProjectContext.ActionSetting setting = context.action(action);
            if (setting == null) {
                continue;
            }
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("enabled", setting.isEnabled());
            if (action.isJsmComment() && setting.inheritTemplates()) value.put("inheritTemplates", true);
            value.put("recipients", setting.recipients());
            if (!setting.statuses().isEmpty()) value.put("statuses", setting.statuses());
            if (!setting.portalIds().isEmpty()) value.put("portalIds", setting.portalIds());
            actions.put(action.key(), value);
        }
        raw.put("actions", actions);

        Map<String, Object> statuses = new LinkedHashMap<>();
        context.closedStatuses().forEach((project, ids) -> statuses.put(project, new ArrayList<>(ids)));
        raw.put("closedStatuses", statuses);
        return raw;
    }

    /**
     * Определяет версию общей конфигурации для ETag. По этой же версии можно обнаружить изменение
     * настроек между запросом и выполнением отложенного запуска.
     *
     * @param raw исходные данные контекстов до преобразования в модель
     * @return значение версии для сравнения снимков конфигурации
     */
    public static String version(String raw) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("Нет SHA-256 для версии контекстов", e);
        }
    }
}
