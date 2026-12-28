package ru.my.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.List;
import java.util.Set;

/**
 * Контекст проектов: набор проектов и категорий плюс свой набор включённых
 * действий и получателей. Администратор ведёт контексты на вкладке
 * «Контекст проектов», а на вкладке «Действия» настраивает выбранный контекст.
 * <p>
 * Шаблоны и темы писем принадлежат конкретному контексту.
 * Объект неизменяемый; читается и пишется через {@link ProjectContexts}.
 */
public final class ProjectContext {

    /** Настройка одного действия внутри контекста. */
    public static final class ActionSetting {

        private final boolean enabled;
        private final boolean inheritTemplates;
        private final String recipients;
        private final Map<String, Set<String>> statuses;
        private final Map<String, String> portalIds;

        public Map<String, Set<String>> statuses() { return statuses; }
        public Map<String, String> portalIds() { return portalIds; }

        /**
         * @param enabled    уведомлять ли об этом действии в этом контексте
         * @param recipients получатели через запятую в формате
         *                   {@link ru.my.impl.IssueRecipients}; пустая строка — по умолчанию
         */
        public ActionSetting(boolean enabled, String recipients) {
            this(enabled, recipients, null, null);
        }

        public ActionSetting(boolean enabled, String recipients, Map<String, Set<String>> statuses,
                             Map<String, String> portalIds) {
            this(enabled, recipients, statuses, portalIds, false);
        }

        public boolean inheritTemplates() { return inheritTemplates; }

        public ActionSetting(boolean enabled, String recipients, Map<String, Set<String>> statuses,
                             Map<String, String> portalIds, boolean inheritTemplates) {
            this.inheritTemplates = inheritTemplates;
            Map<String, Set<String>> copy = new LinkedHashMap<>();
            if (statuses != null) statuses.forEach((key, ids) -> {
                if (key != null && ids != null && !ids.isEmpty()) copy.put(key, Set.copyOf(ids));
            });
            this.statuses = Collections.unmodifiableMap(copy);
            this.portalIds = portalIds == null ? Map.of() : Map.copyOf(portalIds);
            this.enabled = enabled;
            this.recipients = recipients == null ? "" : recipients;
        }

        public boolean isEnabled() {
            return enabled;
        }

        public String recipients() {
            return recipients;
        }
    }

    // null встречается только в формате до разделения шаблонов. Пустая карта — явный выбор.
    private final boolean separateJsm;
    private final boolean selfAssignment;

    public boolean separateJsm() { return separateJsm; }
    public boolean selfAssignment() { return selfAssignment; }

    private final List<DigestRule> digests;

    public List<DigestRule> digests() { return digests; }

    private final Map<String, String> templates;

    public Map<String, String> templates() {
        return templates;
    }

    /** Наследуется только текст в текущем контексте, даже если базовое действие выключено. */
    public NotificationAction templateAction(NotificationAction action) {
        ActionSetting setting = action(action);
        if (!action.isJsmComment() || setting == null || !setting.inheritTemplates()) return action;
        return action.isMention() ? NotificationAction.MENTION : NotificationAction.COMMENT_ADDED;
    }

    public String template(String key, java.util.function.Function<String, String> legacy) {
        return templates == null ? legacy.apply(key) : templates.getOrDefault(key, "");
    }

    private final String id;
    private final String name;
    private final Set<String> projects;
    private final Set<String> categories;
    private final Map<String, ActionSetting> actions;
    private final Map<String, Set<String>> closedStatuses;

    /**
     * @param id             идентификатор контекста или {@link ProjectContexts#DEFAULT_ID}
     * @param name           название для вкладки админки
     * @param projects       ключи проектов, отмеченных явно
     * @param categories     id категорий проектов
     * @param actions        ключ действия ({@link NotificationAction#key()}) → настройка
     * @param closedStatuses ключ проекта → id закрывающих статусов
     */
    public ProjectContext(String id, String name, Set<String> projects, Set<String> categories,
                          Map<String, ActionSetting> actions, Map<String, Set<String>> closedStatuses) {
        this(id, name, projects, categories, actions, closedStatuses, null);
    }

    public ProjectContext(String id, String name, Set<String> projects, Set<String> categories,
                          Map<String, ActionSetting> actions, Map<String, Set<String>> closedStatuses,
                          Map<String, String> templates) {
        this(id, name, projects, categories, actions, closedStatuses, templates, List.of());
    }

    public ProjectContext(String id, String name, Set<String> projects, Set<String> categories,
                          Map<String, ActionSetting> actions, Map<String, Set<String>> closedStatuses,
                          Map<String, String> templates, List<DigestRule> digests) {
        this(id, name, projects, categories, actions, closedStatuses, templates, digests, false, false);
    }

    public ProjectContext(String id, String name, Set<String> projects, Set<String> categories,
                          Map<String, ActionSetting> actions, Map<String, Set<String>> closedStatuses,
                          Map<String, String> templates, List<DigestRule> digests,
                          boolean separateJsm, boolean selfAssignment) {
        this.separateJsm = separateJsm;
        this.selfAssignment = selfAssignment;
        this.digests = digests == null ? List.of() : List.copyOf(digests);
        this.templates = templates == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(templates));
        this.id = id;
        this.name = name == null ? "" : name;
        this.projects = projects == null ? Set.of() : new LinkedHashSet<>(projects);
        this.categories = categories == null ? Set.of() : new LinkedHashSet<>(categories);
        this.actions = actions == null ? Map.of() : new LinkedHashMap<>(actions);
        this.closedStatuses = new LinkedHashMap<>();
        if (closedStatuses != null) {
            closedStatuses.forEach((project, statuses) ->
                    this.closedStatuses.put(project, new LinkedHashSet<>(statuses)));
        }
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    /**
     * Порядок сохраняется: {@code Set.copyOf} отдавал элементы в произвольном
     * порядке, из-за чего список проектов в GET и в сохранённом JSON менялся
     * между запусками JVM, а дифф настроек в БД шумел без причины.
     */
    public Set<String> projects() {
        return Collections.unmodifiableSet(projects);
    }

    public Set<String> categories() {
        return Collections.unmodifiableSet(categories);
    }

    /** Ключи действий, у которых есть запись в этом контексте. */
    public Set<String> actionKeys() {
        return Collections.unmodifiableSet(actions.keySet());
    }

    /** {@code true} — встроенный контекст «Остальные проекты». */
    public boolean isDefault() {
        return ProjectContexts.DEFAULT_ID.equals(id);
    }

    /**
     * Уведомлять ли об этом действии. Записи нет — не уведомляем: свежая
     * установка должна молчать, пока администратор не включил действие сам.
     */
    public boolean isEnabled(NotificationAction action) {
        ActionSetting setting = actions.get(action.key());
        return setting != null && setting.isEnabled();
    }

    /**
     * Получатели действия в формате {@link ru.my.impl.IssueRecipients};
     * пустая строка — записи нет, получателей определяет вызывающий код.
     */
    public String recipients(NotificationAction action) {
        ActionSetting setting = actions.get(action.key());
        return setting == null ? "" : setting.recipients();
    }

    /** Настройка действия или {@code null} — нужна только сериализации и REST. */
    public ActionSetting action(NotificationAction action) {
        return actions.get(action.key());
    }

    /** id закрывающих статусов проекта в этом контексте; пусто — не заданы. */
    public Set<String> closingStatuses(String projectKey) {
        Set<String> statuses = closedStatuses.get(projectKey);
        return statuses == null ? Set.of() : Collections.unmodifiableSet(statuses);
    }

    /** Все закрывающие статусы контекста — нужно сериализации и админ-странице. */
    public Map<String, Set<String>> closedStatuses() {
        Map<String, Set<String>> copy = new LinkedHashMap<>();
        closedStatuses.forEach((project, statuses) -> copy.put(project, Collections.unmodifiableSet(statuses)));
        return copy;
    }

    /**
     * Считается ли переход в статус закрывающим для проекта в этом контексте.
     * Правила по категории статуса нет намеренно: в разных workflow закрытие
     * называется по-разному, поэтому закрывающим считается только выбранный статус.
     */
    public boolean isClosing(String projectKey, String statusId) {
        return closingStatuses(projectKey).contains(statusId);
    }

    /** Отмечен ли проект в контексте явно (не через категорию). */
    public boolean hasProject(String projectKey) {
        return projectKey != null && projects.contains(projectKey);
    }

    /** Отмечена ли категория проекта в контексте. */
    public boolean hasCategory(Long categoryId) {
        return categoryId != null && categories.contains(String.valueOf(categoryId));
    }
}
