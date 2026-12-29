import React from 'react';
import { hintStyle } from '../adminData';

const WATCHED_FIELDS_KEY = 'watchers.fields';

// Группы соответствуют ключам WatchedFields. Пояснения перечисляют примеры полей, чтобы администратор
// мог выбрать группу без знания названий из истории Jira.
const FIELD_GROUPS = [
  ['description', 'Описание', 'Поле «Описание» задачи.'],
  ['custom', 'Кастомные поля',
    'Поля, созданные у вас в Администрирование → Поля задач: «Заказчик», «Тип обращения», '
    + 'а также Sprint, Epic Link, Story Points. Обычно самый шумный источник уведомлений.'],
  ['other', 'Прочие поля задачи',
    'Встроенные поля Jira, кроме описания: тема, статус, исполнитель, автор, приоритет, '
    + 'срок, метки, компоненты, версии, резолюция, вложения, связи задач, оценки времени.'],
];
const NO_FIELDS = 'none';

/**
 * @param raw сохранённая строка со значениями через запятую
 * @returns список ключей без пустых элементов
 */
const parseKeys = raw => (raw || '').split(',').filter(Boolean);

/**
 * Пустая настройка в старом формате включает все группы. Учитываем это при первом открытии, чтобы форма
 * показывала действующий фильтр.
 *
 * @param values значения полей формы с учётом несохранённых правок
 * @returns выбранные группы полей или все группы для пустой настройки
 */
function watchedGroups(values) {
  const chosen = parseKeys(values[WATCHED_FIELDS_KEY]);
  if (chosen.length === 0) {
    return FIELD_GROUPS.map(([value]) => value);
  }
  return chosen.filter(v => v !== NO_FIELDS);
}

/**
 * Рассылка наблюдателям об изменениях задач: общий выключатель и группы полей,
 * которые считаются поводом для уведомления.
 *
 * @param {Object} props Данные компонента.
 * @param props.values значения полей формы с учётом несохранённых правок
 * @param props.setValue обработчик изменения поля по ключу
 * @returns {React.ReactNode} настройки отслеживания изменений полей задачи
 */
export default function IssueChangesSection({ values, setValue }) {
  const groups = watchedGroups(values);

  // Для пустого выбора передаём отдельное значение. Пустую строку сервер прочитает как подписку на все
  // группы полей.
  /**
   * @param value ключ группы полей
   * @param checked включить ли группу в наблюдение
   */
  function toggleGroup(value, checked) {
    const next = checked ? [...groups, value] : groups.filter(v => v !== value);
    setValue(WATCHED_FIELDS_KEY, (next.length ? next : [NO_FIELDS]).join(','));
  }

  return (
    <fieldset className="in-section">
      <legend>Изменения задач</legend>
        <div style={{ marginTop: 10, marginLeft: 20 }}>
          <div className="label">Какие изменения считать поводом</div>
          {FIELD_GROUPS.map(([value, label, note]) => (
            <label key={value} className="in-check" style={{ marginBottom: 6 }}>
              <input
                type="checkbox"
                checked={groups.includes(value)}
                onChange={e => toggleGroup(value, e.target.checked)}
              />
              <span>{label}
                <span className="in-check-note" style={{ display: 'block' }}>{note}</span>
              </span>
            </label>
          ))}
          <div style={hintStyle}>
            Снятая галка убирает такие поля из сообщения; если после этого менять
            нечего — уведомление не отправляется. Комментарии сюда не входят — это
            отдельное действие ниже. На уведомления о действиях (назначение,
            закрытие) галки не влияют.
          </div>
          {groups.length === 0 && (
            <div className="aui-message aui-message-warning" style={{ marginTop: 8 }}>
              Ни одна группа полей не выбрана — уведомления об изменениях приходить не будут.
            </div>
          )}
        </div>
    </fieldset>
  );
}
