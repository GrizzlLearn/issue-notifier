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

    /**
     * Объединяет параметры одного действия для проектов контекста. Одно и то же действие в соседнем
     * контексте может иметь других адресатов и шаблоны.
     */
    public static final class ActionSetting {

        private final boolean enabled;
        private final boolean inheritTemplates;
        private final String recipients;
        private final Map<String, Set<String>> statuses;
        private final Map<String, String> portalIds;

        /**
         * Предоставляет статусы из прежней настройки действия для переноса правил.
         *
         * @return статусы по проектам
         */
        public Map<String, Set<String>> statuses() { return statuses; }
        /**
         * Сохраняет совместимость с правилами до подключения службы порталов.
         *
         * @return прежние номера порталов по проектам
         */
        public Map<String, String> portalIds() { return portalIds; }

        /**
         * @param enabled    уведомлять ли об этом действии в этом контексте
         * @param recipients получатели через запятую в формате
         *                   {@link ru.my.impl.IssueRecipients}; пустая строка — по умолчанию
         */
        public ActionSetting(boolean enabled, String recipients) {
            this(enabled, recipients, null, null);
        }

        /**
         * Связывает состояние действия с источниками адресатов. Отключение действия сохраняет
         * выбранные параметры для следующего включения.
         *
         * @param enabled включено ли действие в этом контексте
         * @param recipients ключи источников получателей через запятую
         * @param statuses идентификаторы статусов, выбранных для проекта
         * @param portalIds прежние идентификаторы порталов по проектам
         */
        public ActionSetting(boolean enabled, String recipients, Map<String, Set<String>> statuses,
                             Map<String, String> portalIds) {
            this(enabled, recipients, statuses, portalIds, false);
        }

        /**
         * Определяет источник текста внутри контекста. Выбор получателей остаётся независимым.
         *
         * @return {@code true}, если используются шаблоны базового действия
         */
        public boolean inheritTemplates() { return inheritTemplates; }

        /**
         * Связывает состояние действия с источниками адресатов. Отключение действия сохраняет
         * выбранные параметры для следующего включения.
         *
         * @param enabled включено ли действие в этом контексте
         * @param recipients ключи источников получателей через запятую
         * @param statuses идентификаторы статусов, выбранных для проекта
         * @param portalIds прежние идентификаторы порталов по проектам
         * @param inheritTemplates использовать ли текст базового действия для комментариев JSM
         */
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

        /**
         * Возвращает признак включения действия в данном контексте.
         *
         * @return признак включения действия в данном контексте
         */
        public boolean isEnabled() {
            return enabled;
        }

        /**
         * Определяет источники, из которых нужно собрать адресатов действия.
         *
         * @return строка ключей источников
         */
        public String recipients() {
            return recipients;
        }
    }

    private final boolean separateJsm;
    private final boolean selfAssignment;

    /**
     * Выбирает раздельную обработку внешних и внутренних комментариев для проектов JSM.
     *
     * @return {@code true}, если для JSM действуют отдельные действия
     */
    public boolean separateJsm() { return separateJsm; }
    /**
     * Позволяет сохранить назначение самому себе среди уведомлений автора.
     *
     * @return {@code true}, если разрешено уведомление о собственном назначении
     */
    public boolean selfAssignment() { return selfAssignment; }

    private final List<DigestRule> digests;

    /**
     * Предоставляет правила рассылок, привязанные к проектам контекста.
     *
     * @return список настроенных сводок
     */
    public List<DigestRule> digests() { return digests; }

    private final Map<String, String> templates;

    /**
     * Сохраняет различие между прежним общим шаблоном и собственными текстами контекста.
     *
     * @return карта шаблонов или {@code null} для старого формата
     */
    public Map<String, String> templates() {
        return templates;
    }

    /**
     * Наследуем только текст шаблона в пределах текущего контекста. Отключение исходного действия не
     * отменяет использование его текста другими действиями.
     *
     * @param action действие, для которого формируется уведомление
     * @return действие, из которого следует брать текст и тему с учётом наследования
     */
    public NotificationAction templateAction(NotificationAction action) {
        ActionSetting setting = action(action);
        if (!action.isJsmComment() || setting == null || !setting.inheritTemplates()) return action;
        return action.isMention() ? NotificationAction.MENTION : NotificationAction.COMMENT_ADDED;
    }

    /**
     * Использует прежнее значение только для контекста без собственной карты шаблонов.
     *
     * @param key ключ текста или темы письма
     * @param legacy функция чтения общего шаблона по ключу для контекста старого формата
     * @return текст для указанного ключа с учётом формата настроек
     */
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

    /**
     * Объединяет область проектов и действующие в ней правила. Явное назначение проекта проверяется
     * до совпадения по категории.
     *
     * @param id постоянный идентификатор контекста
     * @param name название контекста для администратора
     * @param projects ключи выбранных проектов
     * @param categories идентификаторы категорий проектов
     * @param actions настройки действий по их ключам
     * @param closedStatuses идентификаторы закрывающих статусов по ключам проектов
     * @param templates тексты шаблонов по ключам действий и каналов
     */
    public ProjectContext(String id, String name, Set<String> projects, Set<String> categories,
                          Map<String, ActionSetting> actions, Map<String, Set<String>> closedStatuses,
                          Map<String, String> templates) {
        this(id, name, projects, categories, actions, closedStatuses, templates, List.of());
    }

    /**
     * Объединяет область проектов и действующие в ней правила. Явное назначение проекта проверяется
     * до совпадения по категории.
     *
     * @param id постоянный идентификатор контекста
     * @param name название контекста для администратора
     * @param projects ключи выбранных проектов
     * @param categories идентификаторы категорий проектов
     * @param actions настройки действий по их ключам
     * @param closedStatuses идентификаторы закрывающих статусов по ключам проектов
     * @param templates тексты шаблонов по ключам действий и каналов
     * @param digests правила рассылок по расписанию
     */
    public ProjectContext(String id, String name, Set<String> projects, Set<String> categories,
                          Map<String, ActionSetting> actions, Map<String, Set<String>> closedStatuses,
                          Map<String, String> templates, List<DigestRule> digests) {
        this(id, name, projects, categories, actions, closedStatuses, templates, digests, false, false);
    }

    /**
     * Объединяет область проектов и действующие в ней правила. Явное назначение проекта проверяется
     * до совпадения по категории.
     *
     * @param id постоянный идентификатор контекста
     * @param name название контекста для администратора
     * @param projects ключи выбранных проектов
     * @param categories идентификаторы категорий проектов
     * @param actions настройки действий по их ключам
     * @param closedStatuses идентификаторы закрывающих статусов по ключам проектов
     * @param templates тексты шаблонов по ключам действий и каналов
     * @param digests правила рассылок по расписанию
     * @param separateJsm применять ли отдельные правила к внешним и внутренним комментариям JSM
     * @param selfAssignment уведомлять ли автора при назначении задачи самому себе
     */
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

    /**
     * Связывает контекст с его сохранёнными правилами при переименовании.
     *
     * @return постоянный идентификатор контекста
     */
    public String id() {
        return id;
    }

    /**
     * Предоставляет подпись для списка настроек. Ссылки на контекст используют отдельный
     * идентификатор.
     *
     * @return название контекста
     */
    public String name() {
        return name;
    }

    /**
     * Порядок сохраняется: {@code Set.copyOf} отдавал элементы в произвольном
     * порядке, из-за чего список проектов в GET и в сохранённом JSON менялся
     * между запусками JVM, а дифф настроек в БД шумел без причины.
     *
     * @return ключи явно выбранных проектов
     */
    public Set<String> projects() {
        return Collections.unmodifiableSet(projects);
    }

    /**
     * Определяет область правила через категории. Явное назначение проекта имеет приоритет.
     *
     * @return выбранные идентификаторы категорий
     */
    public Set<String> categories() {
        return Collections.unmodifiableSet(categories);
    }

    /**
     * Возвращает ключи сохранённых действий. Наличие записи само по себе не означает, что рассылка
     * включена.
     *
     * @return ключи действий с сохранёнными настройками, включая отключённые
     */
    public Set<String> actionKeys() {
        return Collections.unmodifiableSet(actions.keySet());
    }

    /**
     * Определяет встроенный контекст «Остальные проекты». Он применяется, когда проект не входит ни в
     * один явный список и не выбран по категории.
     *
     * @return {@code true}, если это встроенный контекст остальных проектов
     */
    public boolean isDefault() {
        return ProjectContexts.DEFAULT_ID.equals(id);
    }

    /**
     * Уведомлять ли об этом действии. Записи нет — не уведомляем: свежая
     * установка должна молчать, пока администратор не включил действие сам.
     *
     * @param action действие, для которого формируется уведомление
     * @return {@code true}, если действие включено в этом контексте
     */
    public boolean isEnabled(NotificationAction action) {
        ActionSetting setting = actions.get(action.key());
        return setting != null && setting.isEnabled();
    }

    /**
     * Получатели действия в формате {@link ru.my.impl.IssueRecipients};
     * пустая строка — записи нет, получателей определяет вызывающий код.
     *
     * @param action действие, для которого формируется уведомление
     * @return настройка источников получателей для действия
     */
    public String recipients(NotificationAction action) {
        ActionSetting setting = actions.get(action.key());
        return setting == null ? "" : setting.recipients();
    }

    /**
     * Возвращает сохранённые параметры действия для REST и сериализации. Значение {@code null} позволяет
     * отличить отсутствие записи от отключённого действия.
     *
     * @param action действие, для которого формируется уведомление
     * @return сохранённые параметры или {@code null} при отсутствии записи
     */
    public ActionSetting action(NotificationAction action) {
        return actions.get(action.key());
    }

    /**
     * Возвращает идентификаторы закрывающих статусов проекта. При пустом списке ни один переход не
     * запускает уведомление о закрытии.
     *
     * @param projectKey ключ проекта Jira
     * @return идентификаторы закрывающих статусов или пустое множество при отсутствии настройки
     */
    public Set<String> closingStatuses(String projectKey) {
        Set<String> statuses = closedStatuses.get(projectKey);
        return statuses == null ? Set.of() : Collections.unmodifiableSet(statuses);
    }

    /**
     * Возвращает настройки статусов сразу для всех проектов контекста. Так при сохранении формы
     * сохраняются и списки других проектов.
     *
     * @return закрывающие статусы по ключам проектов
     */
    public Map<String, Set<String>> closedStatuses() {
        Map<String, Set<String>> copy = new LinkedHashMap<>();
        closedStatuses.forEach((project, statuses) -> copy.put(project, Collections.unmodifiableSet(statuses)));
        return copy;
    }

    /**
     * Считается ли переход в статус закрывающим для проекта в этом контексте.
     * Правила по категории статуса нет намеренно: в разных workflow закрытие
     * называется по-разному, поэтому закрывающим считается только выбранный статус.
     *
     * @param projectKey ключ проекта Jira
     * @param statusId идентификатор нового статуса
     * @return {@code true}, если статус входит в список закрывающих для данного проекта
     */
    public boolean isClosing(String projectKey, String statusId) {
        return closingStatuses(projectKey).contains(statusId);
    }

    /**
     * Проверяет прямое включение проекта. Совпадение по категории обрабатывается отдельно и имеет
     * меньший приоритет.
     *
     * @param projectKey ключ проекта Jira
     * @return {@code true}, если проект выбран явно
     */
    public boolean hasProject(String projectKey) {
        return projectKey != null && projects.contains(projectKey);
    }

    /**
     * Проверяет выбор категории целиком. Проект с явным назначением может относиться к другому
     * контексту.
     *
     * @param categoryId идентификатор категории проекта в Jira
     * @return {@code true}, если категория включена в контекст
     */
    public boolean hasCategory(Long categoryId) {
        return categoryId != null && categories.contains(String.valueOf(categoryId));
    }
}
