import React from 'react';
import { validHours, conditionError } from '../adminData';

const filters = [
  { key: 'missingComment', title: 'Без комментария исполнителя', hours: 'commentHours',
    hint: 'Учитываются публичные и внутренние комментарии текущего исполнителя. Задачи без исполнителя этому условию не соответствуют.' },
  { key: 'inactive', title: 'Без обновлений', hours: 'inactiveHours',
    hint: 'Период отсчитывается от даты в поле Jira «Обновлено».' },
  { key: 'staleStatus', title: 'Без смены статуса', hours: 'statusHours',
    hint: 'Время в текущем статусе отсчитывается от последнего перехода. Если переходов не было, отсчёт идёт от создания задачи.' },
  { key: 'unassigned', title: 'Без исполнителя',
    hint: 'Для личной рассылки выберите получателя, которому можно отправить задачу без исполнителя.' },
  { key: 'noDueDate', title: 'Без срока исполнения' },
  { key: 'overdue', title: 'Просроченные задачи' },
  { key: 'dueToday', title: 'Срок исполнения сегодня' },
  { key: 'dueSoon', title: 'Приближается срок исполнения', hours: 'dueDays',
    hint: 'От сегодняшней даты до конца указанного периода включительно. Просроченные задачи не учитываются.' },
];

/**
 * Каждое условие использует свой период. При отключении фильтра сохраняем последнее корректное число,
 * чтобы вернуть его при повторном включении.
 *
 * @param {Object} props Данные компонента.
 * @param props.rule параметры правила рассылки
 * @param props.patch обработчик изменения отдельных полей правила
 * @returns {React.ReactNode} форма отбора задач для рассылки
 */
export default function DigestConditions({ rule, patch }) {
  const count = filters.filter(({ key }) => rule[key]).length;
  const error = conditionError(rule);
  const invalidPeriod = filters.some(({ hours }) => hours && !validHours(rule[hours]));
  return (
    <fieldset className="in-digest-conditions">
      <legend><strong>Дополнительные условия</strong></legend>
      {count > 1 && <label className="in-condition-row">Учитывать условия
        <select className="select" value={rule.matchAny ? 'any' : 'all'}
          onChange={e => patch({ matchAny: e.target.value === 'any' })}>
          <option value="all">И — все выбранные</option>
          <option value="any">ИЛИ — хотя бы одно</option>
        </select>
      </label>}
      {error && !invalidPeriod && <div className="in-field-error">{error}</div>}
      {filters.map(({ key, title, hours, hint }) => (
        <div key={key}>
          <div className="in-condition-row">
            <label className="in-check">
              <input type="checkbox" checked={!!rule[key]} onChange={e => {
                const change = { [key]: e.target.checked };
                if (hours && !validHours(rule[hours])) change[hours] = hours === 'dueDays' ? 3 : 24;
                patch(change);
              }} />
              {title}
            </label>
            {hours && rule[key] && <label className="in-condition-hours">{hours === 'dueDays' ? 'Период, дней' : 'Период проверки, ч'}
              <input className="text" type="number" min="1" step="1" required
                aria-label={title + (hours === 'dueDays' ? ' — период в днях' : ' — период в часах')} aria-invalid={!validHours(rule[hours])}
                value={rule[hours] ?? (hours === 'dueDays' ? 3 : 24)}
                onChange={e => patch({ [hours]: e.target.value === '' ? '' : Number(e.target.value) })} />
            </label>}
          </div>
          {hours && !validHours(rule[hours]) && <div className="in-field-error">{error}</div>}
          {rule[key] && hint && <p className="in-condition-hint">{hint}</p>}
        </div>
      ))}
      {!count && <p className="in-condition-hint">Плагин отберёт все задачи в выбранных проектах и статусах.</p>}
    </fieldset>
  );
}
