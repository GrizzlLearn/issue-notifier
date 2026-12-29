package ru.my.impl.util;

import com.atlassian.activeobjects.external.ActiveObjects;
import net.java.ao.DBParam;
import net.java.ao.Entity;
import net.java.ao.Query;

import java.util.function.Consumer;

/**
 * Создаёт или обновляет запись по уникальному ключу. Если два узла одновременно создают первую запись,
 * повторно ищет строку после конфликта.
 */
public final class AoUpsert {
    private AoUpsert() {
    }

    /**
     * Обновляет строку по уникальному ключу. Если создание завершилось ошибкой, проверяет в новой
     * транзакции, не создал ли строку другой узел. При отсутствии строки передаёт исходную ошибку
     * выше.
     *
     * @param <T> тип объекта, с которым работает операция
     * @param ao хранилище Active Objects текущей установки Jira
     * @param type класс сохраняемой сущности Active Objects
     * @param column имя столбца с уникальным ключом записи
     * @param key значение уникального столбца для поиска или создания строки
     * @param update операция заполнения найденной или новой записи
     */
    public static <T extends Entity> void save(ActiveObjects ao, Class<T> type,
                                              String column, String key, Consumer<T> update) {
        try {
            ao.executeInTransaction(() -> {
                T[] rows = ao.find(type, Query.select().where(column + " = ?", key));
                T entity;
                if (rows.length > 0) {
                    entity = rows[0];
                } else {
                    try {
                        entity = ao.create(type, new DBParam(column, key));
                    } catch (RuntimeException e) {
                        throw new CreateFailed(e);
                    }
                }
                update.accept(entity);
                entity.save();
                return null;
            });
        } catch (CreateFailed failure) {
            // За время отката другой узел мог создать строку с тем же ключом. Повторяем чтение вне
            // отменённой транзакции.
            ao.executeInTransaction(() -> {
                T[] rows = ao.find(type, Query.select().where(column + " = ?", key));
                if (rows.length == 0) {
                    throw (RuntimeException) failure.getCause();
                }
                update.accept(rows[0]);
                rows[0].save();
                return null;
            });
        }
    }

    private static final class CreateFailed extends RuntimeException {
        /**
         * Отмечает сбой именно при создании строки. Повторный поиск нужен только на этом этапе.
         *
         * @param cause исходное исключение для диагностики причины
         */
        private CreateFailed(RuntimeException cause) {
            super(cause);
        }
    }
}
