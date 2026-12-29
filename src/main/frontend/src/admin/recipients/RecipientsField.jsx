import React from 'react';
import { PAGE_DATA, hintStyle } from '../adminData';
import { BUILT_IN_RECIPIENTS, NO_RECIPIENTS, selectedRecipients } from './recipientUtils';

/**
 * Адресатов определяем по полям задачи. Кроме встроенных источников разрешаем поля, где можно выбрать
 * одного или нескольких пользователей.
 *
 * @param {Object} props Данные компонента.
 * @param props.raw сохранённая строка со значениями через запятую
 * @param props.disabled запрещено ли редактирование
 * @param props.onChange обработчик изменения значения
 * @param props.projects проекты, доступные в текущем контексте
 * @returns {React.ReactNode} элементы выбора источников получателей
 */
export default function RecipientsField({ raw, disabled, onChange, projects }) {
  // Без ограничения по проектам показываем все поля. Явно переданный пустой
  // список оставляет только глобальные поля.
  const scope = projects && new Set(projects);
  const userFields = (PAGE_DATA.userFields || []).filter(field =>
    !scope || field.global || field.projects?.some(key => scope.has(key)));
  const selected = selectedRecipients(raw);

  // Пустая строка включает наблюдателей для совместимости со старыми настройками.
  // Явный отказ от всех получателей сохраняем отдельным значением.
  /**
   * @param value ключ источника получателей
   * @param checked добавить ли источник в список
   */
  function toggle(value, checked) {
    const next = checked ? [...selected, value] : selected.filter(v => v !== value);
    onChange((next.length ? next : [NO_RECIPIENTS]).join(','));
  }

  return (
    <div className="field-group" style={{ marginBottom: 12 }}>
      <div className="label">Кому отправлять</div>

      <div className="in-check-grid">
        {BUILT_IN_RECIPIENTS.map(([value, label]) => (
          <label key={value} className="in-check">
            <input
              type="checkbox"
              checked={selected.includes(value)}
              disabled={disabled}
              onChange={e => toggle(value, e.target.checked)}
            />
            <span>{label}</span>
          </label>
        ))}
      </div>

      <div style={{ marginTop: 8 }}>
        <div style={{ fontWeight: 600, marginBottom: 4 }}>Поля с пользователями</div>
        {userFields.length === 0 && <div style={hintStyle}>Нет доступных полей с пользователями.</div>}
        <div className="in-check-grid">
          {userFields.map(field => (
            <label key={field.value} className="in-check">
              <input
                type="checkbox"
                checked={selected.includes(field.value)}
                disabled={disabled}
                onChange={e => toggle(field.value, e.target.checked)}
              />
              <span>
                {field.label}{' '}
                <span className="in-field-id" title={field.value}>ID {field.value.replace(/^customfield_/, '')}</span>
                <span className="in-check-note"> · {field.scope}</span>
              </span>
            </label>
          ))}
        </div>
      </div>

      <div style={hintStyle}>
        Поле без значения в конкретной задаче получателя не даёт —
        выбирать поля отдельно на каждый тип задачи не нужно.
      </div>
    </div>
  );
}
