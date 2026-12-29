package ru.my.model;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Общие настройки рассылок в каналы Mattermost.
 * Карта связывает ключ проекта Jira со списком системных имён и ID каналов.
 * При запуске рассылки плагин читает карту заново, поэтому правила не хранят её копию.
 */
public final class DigestChannels {
    public static final String LIMIT = "digest.channelLimit";
    public static final String MAP = "digest.channelMap";
    private static final ObjectMapper JSON = new ObjectMapper();

    private final int limit;
    private final Map<String, List<String>> projects;

    /**
     * Создаёт настройки из готовой карты. Для проверки данных формы используйте {@link #parse(Map)}.
     *
     * @param limit максимальное число каналов для одного правила
     * @param projects карта каналов по ключам проектов. Конструктор сохраняет ссылку на карту
     */
    public DigestChannels(int limit, Map<String, List<String>> projects) {
        this.limit = limit;
        this.projects = projects;
    }

    /**
     * Определяет общий предел числа каналов для одной рассылки. Его применяют и к ручному списку, и к
     * настройкам проектов.
     *
     * @return действующий лимит каналов
     */
    public int limit() {
        return limit;
    }

    /**
     * Читает привязки каналов к проектам до обращения к Mattermost. Разные имена и идентификаторы в этой
     * карте могут указывать на один канал.
     *
     * @return сохранённая карта каналов по проектам
     */
    public Map<String, List<String>> projects() {
        return projects;
    }

    /**
     * Читает настройки из снимка административных параметров.
     * Если ключи отсутствуют, использует лимит 5 и пустую карту.
     *
     * @param settings общие настройки плагина
     * @return проверенная карта проектов и действующий лимит каналов
     * @throws IllegalArgumentException если лимит не является положительным целым числом или карта
     *     содержит некорректные данные
     */
    public static DigestChannels parse(Map<String, String> settings) {
        try {
            int limit = Integer.parseInt(settings.getOrDefault(LIMIT, "5"));
            var root = JSON.readTree(settings.getOrDefault(MAP, "{}"));
            if (limit < 1 || !root.isObject()) throw new IllegalArgumentException();
            Map<String, List<String>> projects = new LinkedHashMap<>();
            root.fields().forEachRemaining(entry -> {
                if (entry.getKey().isBlank() || !entry.getValue().isArray()) throw new IllegalArgumentException();
                List<String> names = new ArrayList<>();
                entry.getValue().forEach(node -> names.add(node.textValue()));
                if (invalid(names)) throw new IllegalArgumentException();
                projects.put(entry.getKey(), names);
            });
            return new DigestChannels(limit, projects);
        } catch (Exception e) {
            throw new IllegalArgumentException("Проверьте карту каналов Mattermost и положительный целый лимит", e);
        }
    }

    /**
     * Проверяет формат непустого списка без обращения к Mattermost. Права бота на публикацию проверяются
     * при отправке.
     *
     * @param names имена и идентификаторы каналов Mattermost
     * @return {@code true}, если список отсутствует, пуст или содержит недопустимое значение
     */
    static boolean invalid(List<String> names) {
        return names == null || names.isEmpty() || names.stream().anyMatch(
                name -> name == null || !name.matches("[a-zA-Z0-9._-]+"));
    }

    /**
     * В ручном режиме все проекты используют один список из правила.
     * В автоматическом режиме проект без записи в карте получает пустой список.
     *
     * @param rule параметры рассылки для текущего запуска
     * @param project ключ проекта Jira
     * @return имена и ID каналов до исключения повторов
     */
    public List<String> targets(DigestRule rule, String project) {
        return rule.manualChannels ? rule.channelNames : projects.getOrDefault(project, List.of());
    }

    /**
     * Вычисляет минимальный лимит для сохранения правила без обращения к Mattermost.
     * Учитывает только проекты с выбранными статусами. Имя и ID одного канала
     * считаются отдельно до получения справочника каналов бота.
     *
     * @param rule параметры рассылки для текущего запуска
     * @return число разных обозначений или ноль, если отправка в каналы выключена
     */
    public int required(DigestRule rule) {
        if (!rule.channelsEnabled) return 0;
        Set<String> names = new HashSet<>();
        rule.statuses.forEach((key, ids) -> {
            if (ids != null && !ids.isEmpty()) names.addAll(targets(rule, key));
        });
        return names.size();
    }

    /**
     * Сравнивает лимит и привязки каналов, которые определяют доставку по проектам.
     *
     * @param other объект для сравнения
     * @return {@code true}, если обе настройки совпадают
     */
    @Override
    public boolean equals(Object other) {
        return other instanceof DigestChannels that
                && limit == that.limit && Objects.equals(projects, that.projects);
    }

    /**
     * Учитывает те же данные, что и сравнение настроек.
     *
     * @return хеш карты каналов и лимита
     */
    @Override
    public int hashCode() {
        return 31 * Integer.hashCode(limit) + Objects.hashCode(projects);
    }

    /**
     * Представляет параметры карты каналов в текстовом виде.
     *
     * @return строковое представление настроек
     */
    @Override
    public String toString() {
        return "DigestChannels[limit=" + limit + ", projects=" + projects + "]";
    }
}
