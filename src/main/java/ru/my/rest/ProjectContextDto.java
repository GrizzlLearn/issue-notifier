package ru.my.rest;

import com.fasterxml.jackson.annotation.JsonProperty;
import ru.my.model.NotificationAction;
import ru.my.model.ProjectContext;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Контекст проектов для админ-страницы. Клиент присылает и получает структуру,
 * а не ключи настроек: имя, состав и настройки действий.
 * <p>
 * Mutable POJO с {@code @JsonProperty} на каждом поле — Jira отключает автодетект
 * геттеров в своём Jackson, а {@code record} ломает сканирование JAR-а Jersey
 * (см. {@link UserSettingsDto}).
 */
@SuppressWarnings("unused")
public class ProjectContextDto {

    @JsonProperty
    private String id;
    @JsonProperty
    public List<ru.my.model.DigestRule> digests;
    @JsonProperty public boolean separateJsm;
    @JsonProperty public boolean selfAssignment;
    @JsonProperty
    private String name;
    @JsonProperty
    private List<String> projects;
    @JsonProperty
    private List<String> categories;
    /**
     * Хранит настройки по ключу действия. Например, у действия можно независимо указать признак
     * включения и источники адресатов.
     */
    @JsonProperty
    private Map<String, ActionDto> actions;

    @JsonProperty
    private Map<String, String> templates;

    /**
     * Возвращает тексты действий по ключам шаблонов.
     *
     * @return тексты действий по ключам шаблонов
     */
    public Map<String, String> getTemplates() { return templates; }
    /**
     * Задаёт тексты действий по ключам шаблонов.
     *
     * @param templates тексты действий по ключам шаблонов
     */
    public void setTemplates(Map<String, String> templates) { this.templates = templates; }
    /**
     * Связывает проект с идентификаторами закрывающих статусов. Один статус может завершать работу
     * только в части проектов контекста.
     */
    @JsonProperty
    private Map<String, List<String>> closedStatuses;

    /**
     * Передаёт параметры одного действия в составе контекста. Ключ действия хранится во внешней карте.
     */
    @SuppressWarnings("unused")
    public static class ActionDto {

        @JsonProperty
        private boolean enabled;
        @JsonProperty
        private boolean inheritTemplates;
        @JsonProperty
        private String recipients;
        @JsonProperty
        private Map<String, Set<String>> statuses;
        @JsonProperty
        private Map<String, String> portalIds;

        /**
         * Пустой конструктор нужен Jackson для чтения PUT. Поля объекта заполняются после создания
         * экземпляра.
         */
        public ActionDto() {
        }

        /**
         * Передаёт параметры одного действия. При отключении список источников получателей можно
         * сохранить для повторного включения.
         *
         * @param enabled включено ли действие в форме
         * @param recipients источники адресатов через запятую
         */
        public ActionDto(boolean enabled, String recipients) {
            this.enabled = enabled;
            this.recipients = recipients;
        }

        /**
         * Возвращает признак включения действия в данном контексте.
         *
         * @return признак включения действия в данном контексте
         */
        public boolean isEnabled() { return enabled; }
        /**
         * Задаёт признак включения действия в данном контексте.
         *
         * @param enabled включено ли действие в форме
         */
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        /**
         * Возвращает источники получателей действия в виде строки.
         *
         * @return источники получателей действия в виде строки
         */
        public String getRecipients() { return recipients; }
        /**
         * Задаёт источники получателей действия в виде строки.
         *
         * @param recipients источники адресатов через запятую
         */
        public void setRecipients(String recipients) { this.recipients = recipients; }
    }

    public ProjectContextDto() {
    }

    /**
     * Преобразует сохранённые параметры в ответ GET. Клиент получает значения в том же формате, который
     * использует при редактировании.
     *
     * @param context настройки контекста проекта
     * @return представление контекста для формы администратора
     */
    public static ProjectContextDto from(ProjectContext context) {
        ProjectContextDto dto = new ProjectContextDto();
        dto.id = context.id();
        dto.digests = context.digests();
        dto.separateJsm = context.separateJsm();
        dto.selfAssignment = context.selfAssignment();
        dto.name = context.name();
        dto.projects = new ArrayList<>(context.projects());
        dto.categories = new ArrayList<>(context.categories());

        dto.templates = context.templates();
        dto.actions = new LinkedHashMap<>();
        for (NotificationAction action : NotificationAction.values()) {
            ProjectContext.ActionSetting setting = context.action(action);
            if (setting != null) {
                ActionDto dtoAction = new ActionDto(setting.isEnabled(), setting.recipients());
                dtoAction.inheritTemplates = setting.inheritTemplates();
                dtoAction.statuses = setting.statuses();
                dtoAction.portalIds = setting.portalIds();
                dto.actions.put(action.key(), dtoAction);
            }
        }

        dto.closedStatuses = new LinkedHashMap<>();
        context.closedStatuses().forEach((project, ids) ->
                dto.closedStatuses.put(project, new ArrayList<>(ids)));
        return dto;
    }

    /**
     * DTO → модель без проверки ключей действий. При сохранении их проверяет
     * {@link ProjectContextResource}; здесь только приведение типов.
     *
     * @return модель контекста проекта с параметрами действий и рассылок
     */
    public ProjectContext toModel() {
        Map<String, ProjectContext.ActionSetting> settings = new LinkedHashMap<>();
        if (actions != null) {
            actions.forEach((key, value) -> {
                if (key != null && value != null) {
                    settings.put(key.trim(), new ProjectContext.ActionSetting(
                            value.isEnabled(), value.getRecipients(), value.statuses, value.portalIds, value.inheritTemplates));
                }
            });
        }

        Map<String, Set<String>> statuses = new LinkedHashMap<>();
        if (closedStatuses != null) {
            closedStatuses.forEach((project, ids) -> {
                if (project != null && ids != null && !ids.isEmpty()) {
                    statuses.put(project.trim(), new LinkedHashSet<>(ids));
                }
            });
        }

        return new ProjectContext(id == null ? "" : id.trim(), name,
                projects == null ? Set.of() : new LinkedHashSet<>(projects),
                categories == null ? Set.of() : new LinkedHashSet<>(categories),
                settings, statuses, templates, digests, separateJsm, selfAssignment);
    }

    /**
     * Возвращает идентификатор контекста для сопоставления с сохранённой записью.
     *
     * @return идентификатор контекста для сопоставления с сохранённой записью
     */
    public String getId() { return id; }
    /**
     * Задаёт идентификатор контекста для сопоставления с сохранённой записью.
     *
     * @param id идентификатор контекста для сопоставления с сохранённой записью
     */
    public void setId(String id) { this.id = id; }
    /**
     * Возвращает название контекста в интерфейсе администратора.
     *
     * @return название контекста в интерфейсе администратора
     */
    public String getName() { return name; }
    /**
     * Задаёт название контекста в интерфейсе администратора.
     *
     * @param name название контекста в интерфейсе администратора
     */
    public void setName(String name) { this.name = name; }
    /**
     * Возвращает ключи проектов, выбранных в форме.
     *
     * @return ключи проектов, выбранных в форме
     */
    public List<String> getProjects() { return projects; }
    /**
     * Задаёт ключи проектов, выбранных в форме.
     *
     * @param projects ключи проектов, выбранных в форме
     */
    public void setProjects(List<String> projects) { this.projects = projects; }
    /**
     * Возвращает идентификаторы категорий, включённых в контекст.
     *
     * @return идентификаторы категорий, включённых в контекст
     */
    public List<String> getCategories() { return categories; }
    /**
     * Задаёт идентификаторы категорий, включённых в контекст.
     *
     * @param categories идентификаторы категорий, включённых в контекст
     */
    public void setCategories(List<String> categories) { this.categories = categories; }
    /**
     * Возвращает параметры действий по их ключам.
     *
     * @return параметры действий по их ключам
     */
    public Map<String, ActionDto> getActions() { return actions; }
    /**
     * Задаёт параметры действий по их ключам.
     *
     * @param actions параметры действий по их ключам
     */
    public void setActions(Map<String, ActionDto> actions) { this.actions = actions; }
    /**
     * Возвращает идентификаторы закрывающих статусов по проектам.
     *
     * @return идентификаторы закрывающих статусов по проектам
     */
    public Map<String, List<String>> getClosedStatuses() { return closedStatuses; }
    /**
     * Задаёт идентификаторы закрывающих статусов по проектам.
     *
     * @param closedStatuses идентификаторы закрывающих статусов по проектам
     */
    public void setClosedStatuses(Map<String, List<String>> closedStatuses) { this.closedStatuses = closedStatuses; }
}
