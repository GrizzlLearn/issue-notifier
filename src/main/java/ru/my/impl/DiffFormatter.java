package ru.my.impl;

import org.ofbiz.core.entity.GenericEntityException;
import org.ofbiz.core.entity.GenericValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.my.model.DiffResult;

import java.util.ArrayList;
import java.util.List;

/**
 * Преобразует записи {@code ChildChangeItem} в {@link DiffResult}. Текстовые значения нужны для
 * отображения, а идентификаторы позволяют определить назначение и смену статуса без повторного чтения
 * задачи.
 */
public final class DiffFormatter {

    private static final Logger log = LoggerFactory.getLogger(DiffFormatter.class);

    private DiffFormatter() {
    }

    /**
     * Читает изменения полей из истории события. Если история отсутствует или Jira возвращает {@link
     * GenericEntityException}, результат пуст. Остальные ошибки передаются вызывающему коду.
     *
     * @param changeLog объект changelog из {@code IssueEvent.getChangeLog()}, может быть null
     * @return набор изменений, никогда не null
     */
    public static DiffResult parse(GenericValue changeLog) {
        if (changeLog == null) {
            return new DiffResult(List.of());
        }
        try {
            List<GenericValue> items = changeLog.getRelated("ChildChangeItem");
            return parseItems(items);
        } catch (GenericEntityException e) {
            log.warn("Не удалось прочитать ChildChangeItem из changelog: {}", e.getMessage());
            return new DiffResult(List.of());
        }
    }

    /**
     * Преобразует записи {@code ChildChangeItem} в изменения полей. Отдельный метод позволяет проверить
     * преобразование без загрузки журнала из Jira.
     *
     * @param items записи ChildChangeItem
     * @return набор изменений, никогда не null
     */
    public static DiffResult parseItems(List<GenericValue> items) {
        List<DiffResult.FieldChange> changes = new ArrayList<>();
        for (GenericValue item : items) {
            String field = item.getString("field");
            if (field == null || field.isBlank()) {
                continue;
            }
            String oldString = item.getString("oldstring");
            String newString = item.getString("newstring");
            // Сохраняем идентификатор из истории. К моменту обработки очереди у задачи уже может быть
            // другой исполнитель или статус.
            String newValue = item.getString("newvalue");
            // Системное и пользовательское поля могут называться одинаково. Для фильтрации по группе
            // используем тип поля из истории.
            boolean custom = "custom".equalsIgnoreCase(item.getString("fieldtype"));
            changes.add(new DiffResult.FieldChange(field, oldString, newString, newValue, custom));
        }
        return new DiffResult(changes);
    }
}
