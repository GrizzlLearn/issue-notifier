package ru.my.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Отбирает изменения для наблюдателей по группам полей. Этот фильтр не влияет на определение действий по
 * полной истории задачи.
 */
public final class WatchedFields {

    /**
     * Задаёт ключ общего фильтра полей в {@link ru.my.api.AdminSettingsService}. Личный список
     * наблюдаемых проектов хранится отдельно.
     */
    public static final String KEY = "watchers.fields";

    public static final String DESCRIPTION = "description";
    public static final String CUSTOM = "custom";
    public static final String OTHER = "other";

    /**
     * Отличает явное отключение всех групп от отсутствия настройки. Пустая строка сохраняет подписку на
     * все группы для старых установок.
     */
    public static final String NONE = "none";

    /**
     * Возвращает группы в порядке отображения на странице настроек. Форма использует этот порядок
     * независимо от выбора администратора.
     */
    public static final List<String> GROUPS = List.of(DESCRIPTION, CUSTOM, OTHER);

    private WatchedFields() {
    }

    /**
     * Оставляет изменения выбранных групп. Если после фильтрации список пуст, сервис может пропустить
     * отправку наблюдателям.
     *
     * @param raw значение настройки; пустое или {@code null} — все группы, как плагин вёл себя до
     *     появления галок
     * @param diff изменения полей на момент события
     * @return тот же {@link DiffResult}, если отфильтровывать нечего
     */
    public static DiffResult filter(String raw, DiffResult diff) {
        Set<String> groups = groups(raw);
        if (groups.containsAll(GROUPS)) {
            return diff;
        }
        List<DiffResult.FieldChange> kept = new ArrayList<>();
        for (DiffResult.FieldChange change : diff.getChanges()) {
            if (groups.contains(groupOf(change))) {
                kept.add(change);
            }
        }
        return kept.size() == diff.getChanges().size() ? diff : new DiffResult(kept);
    }

    /**
     * Проверяет, входит ли группа в фильтр. Пустая настройка сохраняет прежнее поведение и разрешает все
     * группы.
     *
     * @param raw исходное значение из хранилища
     * @param group ключ группы отслеживаемых полей
     * @return {@code true}, если изменения этой группы нужно включать в сообщение
     */
    public static boolean includes(String raw, String group) {
        return groups(raw).contains(group);
    }

    /**
     * Определяет группу по типу поля из истории Jira. Пользовательское поле может называться так же, как
     * системное, поэтому одного имени недостаточно.
     *
     * @param change изменение поля из истории Jira
     * @return ключ группы для настройки наблюдения за изменениями
     */
    static String groupOf(DiffResult.FieldChange change) {
        if (change.isCustom()) {
            return CUSTOM;
        }
        return DESCRIPTION.equals(change.fieldName()) ? DESCRIPTION : OTHER;
    }

    /**
     * Интерпретирует пустую настройку как разрешение всех групп. Явный отказ от всех групп имеет
     * отдельное обозначение.
     *
     * @param raw исходное значение из хранилища
     * @return выбранные группы изменений
     */
    private static Set<String> groups(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.copyOf(GROUPS);
        }
        Set<String> groups = new LinkedHashSet<>();
        for (String chunk : raw.split(",")) {
            String trimmed = chunk.trim();
            if (!trimmed.isEmpty() && GROUPS.contains(trimmed)) {
                groups.add(trimmed);
            }
        }
        return groups;
    }
}
